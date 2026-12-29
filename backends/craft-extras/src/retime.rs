//! FilmCraft's TrackItem::source_time_at uses the item's constant speed and
//! ignores time_remap keys. Bake the integral at sequence frame boundaries in
//! a native nest. The outer clip stays a single editable item on the timeline.
use crate::curve::Curve;
use serde_json::{Value, json};

const TICKS_PER_SECOND: i128 = 254_016_000_000;
const MAX_FRAMES: i64 = 3600;
const INVALID: &str = "Invalid FilmCraft clip or sequence";
const LINK: &str = "Choose an unlinked video or one matching linked audio and video pair";

#[derive(Clone, Copy)]
struct Position {
    lane: &'static str,
    track: usize,
    index: usize,
}

impl Position {
    fn clip(self, seq: &Value) -> &Value {
        &seq[self.lane][self.track]["items"][self.index]
    }

    fn check(self, seq: &Value) -> Result<(), String> {
        let track = &seq[self.lane][self.track];
        let clip = self.clip(seq);
        let kind = if self.lane == "video_tracks" {
            "Video"
        } else {
            "Audio"
        };
        if track["kind"] != kind
            || !clip["label"].is_string()
            || clip["source_channels"]
                .as_array()
                .is_some_and(|p| p.len() > 6)
        {
            return Err(INVALID.into());
        }
        if track["locked"] != false || track["enabled"] != true || clip["enabled"] != true {
            return Err("Enable the clip and unlock and enable its track first".into());
        }
        if clip["speed"].as_f64() != Some(1.0)
            || clip["reverse"] == true
            || clip["maintain_pitch"] == true
            || ["group", "multicam", "frame_hold", "graphic"]
                .iter()
                .any(|k| !clip[*k].is_null())
        {
            return Err(
                "Choose ungrouped, normal-speed footage without a hold or pitch lock".into(),
            );
        }
        if track["transitions"]
            .as_array()
            .ok_or(INVALID)?
            .iter()
            .any(|t| t["from"] == clip["id"] || t["to"] == clip["id"])
        {
            return Err("Remove transitions from this clip before applying a speed ramp".into());
        }
        Ok(())
    }
}

fn positions(seq: &Value, id: u64) -> Result<(Position, Option<Position>), String> {
    let mut video = None;
    for lane in ["video_tracks", "audio_tracks"] {
        for (track, row) in seq[lane].as_array().ok_or(INVALID)?.iter().enumerate() {
            for (index, item) in row["items"].as_array().ok_or(INVALID)?.iter().enumerate() {
                if item["id"] == id {
                    if video.is_some() || lane != "video_tracks" {
                        return Err("Choose a unique video clip".into());
                    }
                    video = Some(Position { lane, track, index });
                }
            }
        }
    }
    let video = video.ok_or("Select a video clip for the speed ramp")?;
    video.check(seq)?;
    let clip = video.clip(seq);
    if clip["link"].is_null() {
        return Ok((video, None));
    }
    let link = clip["link"].as_u64().ok_or(LINK)?;
    let mut audio = None;
    for lane in ["video_tracks", "audio_tracks"] {
        for (track, row) in seq[lane].as_array().ok_or(INVALID)?.iter().enumerate() {
            for (index, item) in row["items"].as_array().ok_or(INVALID)?.iter().enumerate() {
                if item["link"] != link || item["id"] == id {
                    continue;
                }
                if lane != "audio_tracks"
                    || audio.is_some()
                    || ["item", "start", "duration", "source_in"]
                        .iter()
                        .any(|k| item[*k] != clip[*k])
                {
                    return Err(LINK.into());
                }
                let partner = Position { lane, track, index };
                partner.check(seq)?;
                audio = Some(partner);
            }
        }
    }
    Ok((video, Some(audio.ok_or(LINK)?)))
}

struct Timing {
    source_in: i64,
    length: i64,
    source_length: i64,
    frame: i64,
    count: i64,
}

impl Timing {
    fn read(clip: &Value, rate: &Value) -> Result<Self, String> {
        let num = rate["num"].as_i64().filter(|v| *v > 0).ok_or(INVALID)?;
        let den = rate["den"].as_i64().filter(|v| *v > 0).ok_or(INVALID)?;
        let ticks = TICKS_PER_SECOND * i128::from(den);
        if ticks % i128::from(num) != 0 || i128::from(num) > 1000 * i128::from(den) {
            return Err("Use a standard sequence frame rate for speed ramps".into());
        }
        let frame = i64::try_from(ticks / i128::from(num)).map_err(|_| INVALID)?;
        let start = clip["start"]
            .as_i64()
            .filter(|v| *v >= 0 && v % frame == 0)
            .ok_or("Align the clip start with a sequence frame")?;
        let length = clip["duration"]
            .as_i64()
            .filter(|v| *v > 0)
            .ok_or(INVALID)?;
        let source_in = clip["source_in"]
            .as_i64()
            .filter(|v| *v >= 0)
            .ok_or(INVALID)?;
        start.checked_add(length).ok_or(INVALID)?;
        source_in.checked_add(length).ok_or(INVALID)?;
        let count = (length - 1) / frame + 1;
        if !(3..=MAX_FRAMES).contains(&count) {
            return Err(format!(
                "Choose a clip between 3 and {MAX_FRAMES} frames for a speed ramp"
            ));
        }
        Ok(Self {
            source_in,
            length,
            source_length: length,
            frame,
            count,
        })
    }

    fn track(
        &self,
        clip: &Value,
        curve: Curve,
        next: &mut u64,
        video: bool,
    ) -> Result<Value, String> {
        let id = *next;
        *next += 1;
        let mut items = Vec::with_capacity(self.count as usize);
        let mut from = 0;
        for i in 0..self.count {
            let start = i * self.frame;
            let span = (self.length - start).min(self.frame);
            let offset = curve.source_offset(start + span, self.length);
            let to = ((i128::from(offset) * i128::from(self.source_length)
                + i128::from(self.length) / 2)
                / i128::from(self.length)) as i64;
            if to <= from {
                return Err("Trim the partial last frame before applying the ramp".into());
            }
            // Both tracks use identical source boundaries. FilmCraft advances
            // source time by round(duration * speed) within each interval.
            let speed = (to - from) as f64 / span as f64;
            let mut item = json!({
                "id": *next, "item": clip["item"], "name": if video { "Picture" } else { "Sound" },
                "label": clip["label"], "enabled": true, "effects": [],
                "start": self.source_in + start, "duration": span,
                "source_in": self.source_in + from, "speed": speed
            });
            for key in ["time_interpolation", "audio_stream", "source_channels"] {
                if let Some(value) = clip.get(key) {
                    item[key] = value.clone();
                }
            }
            items.push(item);
            from = to;
            *next += 1;
        }
        let mut track = json!({
            "id": id, "kind": if video { "Video" } else { "Audio" },
            "name": if video { "V1" } else { "A1" },
            "transitions": [], "locked": false, "sync_lock": true, "enabled": true,
            "muted": false, "solo": false, "channels": "Stereo", "volume_db": 0.0, "pan": 0.0
        });
        track["items"] = Value::Array(items);
        Ok(track)
    }
}

// Preserve source dimensions, pixel aspect and media-time origin. Existing
// motion, masks, keyframes, markers and grading stay on the outer clip.
fn source_settings(mut settings: Value, media: &Value, time: &mut Timing) -> Result<Value, String> {
    let info = &media["info"];
    let video = &info["video"];
    if info["kind"] != "Movie"
        || media["offline"] != false
        || ["width", "height"].iter().any(|key| {
            !video[*key]
                .as_u64()
                .is_some_and(|size| (1..=32768).contains(&size))
        })
    {
        return Err("Choose an online movie clip for a speed ramp".into());
    }
    // FilmCraft timeline.place snaps the end to the nearest sequence
    // frame. If it rounded up, map the actual remaining source to that end.
    let available = info["duration"]
        .as_i64()
        .filter(|d| *d > time.source_in)
        .ok_or(INVALID)?
        - time.source_in;
    time.source_length = time.length.min(available);
    if time.length - time.source_length > time.frame / 2 {
        return Err("The clip extends beyond the source movie".into());
    }
    settings["width"] = video["width"].clone();
    settings["height"] = video["height"].clone();
    settings["par"] = [&media["interpret"]["par"], &video["par"]]
        .into_iter()
        .find(|v| {
            v.as_array().is_some_and(|p| {
                p.len() == 2 && p.iter().all(|n| n.as_u64().is_some_and(|x| x > 0))
            })
        })
        .cloned()
        .unwrap_or_else(|| json!([1, 1]));
    Ok(settings)
}

pub fn apply(document: &mut Value, args: &Value) -> Result<(), String> {
    if args["kind"] != "retime" || args.as_object().map(|o| o.len()) != Some(5) {
        return Err("Invalid speed ramp request".into());
    }
    let preset = args["curve"].as_str().ok_or("Choose a speed curve")?;
    let strength = args["strength"]
        .as_u64()
        .filter(|v| (1..=95).contains(v))
        .ok_or("Speed ramp strength must be 1 to 95 percent")?;
    let curve = Curve::new(preset, strength as f64 / 100.0)?;
    let id = args["clip"].as_u64().filter(|id| *id > 0).ok_or(INVALID)?;
    let seq = crate::sequence_mut(document, args)?;
    let (video, audio) = positions(seq, id)?;
    let clip = video.clip(seq);
    let mut timing = Timing::read(clip, &seq["settings"]["frame_rate"])?;
    let source = clip["item"].as_u64().ok_or(INVALID)?;
    let sequence_key = args["sequence"].as_u64().ok_or(INVALID)?.to_string();
    let project = &document["project"];
    let seq = &project["items"][&sequence_key]["kind"]["Sequence"];
    let clip = video.clip(seq);
    let media = &project["items"][source.to_string()]["kind"]["Media"];
    let settings = source_settings(seq["settings"].clone(), media, &mut timing)?;
    if let Some(partner) = audio {
        let stream = partner.clip(seq)["audio_stream"]
            .as_u64()
            .unwrap_or_default();
        if media["info"]["audio_streams"]
            .as_array()
            .is_none_or(|streams| stream >= streams.len() as u64)
        {
            return Err("The linked audio stream is missing from this movie".into());
        }
    }
    let nest_id = project["next_id"].as_u64().ok_or(INVALID)?;
    let lanes = if audio.is_some() { 2 } else { 1 };
    let required = 1 + lanes * (1 + timing.count as u64);
    if nest_id
        .checked_add(required)
        .is_none_or(|end| end > u64::MAX / 2)
        || project["items"]
            .as_object()
            .ok_or(INVALID)?
            .keys()
            .any(|key| !key.parse::<u64>().is_ok_and(|id| id < nest_id))
        || nest_id <= id
        || nest_id <= audio.and_then(|a| a.clip(seq)["id"].as_u64()).unwrap_or(0)
    {
        return Err("Invalid FilmCraft ID counter".into());
    }
    let mut next = nest_id + 1;
    let picture = timing.track(clip, curve, &mut next, true)?;
    let sound = audio
        .map(|a| timing.track(a.clip(seq), curve, &mut next, false))
        .transpose()?;
    let mut nest = json!({
        "id": nest_id, "created": nest_id, "label": clip["label"],
        "name": format!("Speed ramp · {} · {}%", preset.replace('_', " "), strength),
        "metadata": {"hearthCurve": preset, "hearthStrength": strength.to_string()},
        "kind": {"Sequence":{
            "settings": settings, "markers": [], "mark_in": timing.source_in,
            "mark_out": timing.source_in + timing.length, "work_area": null, "start_timecode": 0
        }}
    });
    let child = &mut nest["kind"]["Sequence"];
    child["video_tracks"] = Value::Array(vec![picture]);
    child["audio_tracks"] = Value::Array(sound.into_iter().collect());

    // Commit only after every lane and source has been checked and built.
    let project = &mut document["project"];
    project
        .pointer_mut("/root/children")
        .and_then(Value::as_array_mut)
        .ok_or(INVALID)?
        .push(json!({"Item": nest_id}));
    project["items"][nest_id.to_string()] = nest;
    project["next_id"] = json!(next);
    let seq = &mut project["items"][sequence_key]["kind"]["Sequence"];
    for pos in [Some(video), audio].into_iter().flatten() {
        let outer = &mut seq[pos.lane][pos.track]["items"][pos.index];
        outer["item"] = json!(nest_id);
        if pos.lane == "audio_tracks" {
            // Channel mapping and stream selection are already on the inner
            // media clips. Read the nested mix directly to avoid applying twice.
            if let Some(map) = outer.as_object_mut() {
                map.remove("audio_stream");
                map.remove("source_channels");
            }
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    const FRAME: i64 = 254_016_000_000 * 1001 / 30_000;
    const SEQ: &str = "/project/items/1/kind/Sequence";
    const CHILD: &str = "/project/items/8/kind/Sequence";

    fn args() -> Value {
        json!({"kind":"retime", "sequence":1, "clip":4, "curve":"pulse", "strength":75})
    }

    fn fixture(linked: bool) -> Value {
        let mut picture = json!({"id":4, "item":2, "label":"Iris", "start":FRAME * 4,
            "duration":FRAME * 12, "source_in":FRAME * 3, "speed":1.0, "enabled":true,
            "effects":[{"effect":"motion","params":{"scale":{"keyframes":[{"time":FRAME * 7}]}}}],
            "markers":[{"id":7}], "scale_to_frame":true, "time_interpolation":"frameBlending"});
        let mut sound = json!([]);
        if linked {
            picture["link"] = json!(6);
            sound = json!([{"id":5, "link":6, "item":2, "label":"Iris", "start":FRAME * 4,
                "duration":FRAME * 12, "source_in":FRAME * 3, "speed":1.0, "enabled":true,
                "audio_stream":1, "source_channels":[1,0], "gain_db":-3.0, "effects":[]}]);
        }
        json!({"view":{"active_sequence":1},"project":{
            "root":{"children":[{"Item":1},{"Item":2}]},"next_id":8,
            "items":{
                "1":{"kind":{"Sequence":{
                    "settings":{"width":1280,"height":720,"frame_rate":{"num":30000,"den":1001}},
                    "video_tracks":[{"kind":"Video","locked":false,"enabled":true,"transitions":[],"items":[picture]}],
                    "audio_tracks":[{"kind":"Audio","locked":false,"enabled":true,"transitions":[],"items":sound}]
                }}},
                "2":{"kind":{"Media":{"offline":false,"info":{"kind":"Movie","duration":FRAME * 15,
                    "audio_streams":[{"channels":1},{"channels":2}],"video":{"width":1920,"height":1080,"par":[4,3]}}}}}
            }
        }})
    }

    #[test]
    fn linked_pair_uses_identical_integrated_source_windows_and_retains_outer_edits() {
        let mut project = fixture(true);
        let before = project.clone();
        apply(&mut project, &args()).unwrap();
        let outer = project.pointer(SEQ).unwrap();
        let mut expected = before.pointer(SEQ).unwrap()["video_tracks"][0]["items"][0].clone();
        expected["item"] = json!(8);
        assert_eq!(outer["video_tracks"][0]["items"][0], expected);
        let sound = &outer["audio_tracks"][0]["items"][0];
        assert_eq!(sound["item"], 8);
        assert_eq!(sound["gain_db"], -3.0);
        assert!(sound.get("source_channels").is_none());
        assert_eq!(project["project"]["next_id"], 35);
        assert_eq!(project["project"]["root"]["children"][2], json!({"Item":8}));
        let nest = project.pointer(CHILD).unwrap();
        assert_eq!(nest["settings"]["width"], 1920);
        assert_eq!(nest["settings"]["par"], json!([4, 3]));
        let track = &nest["video_tracks"][0];
        let audio = &nest["audio_tracks"][0];
        assert_eq!(track["id"], 9);
        assert_eq!(audio["id"], 22);
        let curve = Curve::new("pulse", 0.75).unwrap();
        let mut source = 3 * FRAME;
        for i in 0..12 {
            let v = &track["items"][i];
            let a = &audio["items"][i];
            for field in ["start", "duration", "speed", "source_in", "item"] {
                assert_eq!(v[field], a[field]);
            }
            assert_eq!(v["id"], i + 10);
            assert_eq!(a["id"], i + 23);
            assert_eq!(a["source_channels"], json!([1, 0]));
            assert_eq!(v["time_interpolation"], "frameBlending");
            assert_eq!(v["start"], (3 + i as i64) * FRAME);
            assert_eq!(v["duration"], FRAME);
            assert_eq!(v["source_in"], source);
            source += (FRAME as f64 * v["speed"].as_f64().unwrap()).round() as i64;
            assert_eq!(
                source,
                3 * FRAME + curve.source_offset((i as i64 + 1) * FRAME, 12 * FRAME)
            );
        }
        assert_eq!(source, 15 * FRAME);
    }

    #[test]
    fn unlinked_ramp_handles_partial_frames_and_rounded_up_imports() {
        for (len, available) in [
            (12 * FRAME, 12 * FRAME - FRAME / 3),
            (12 * FRAME - FRAME / 2, 12 * FRAME),
        ] {
            let mut project = fixture(false);
            project.pointer_mut(SEQ).unwrap()["video_tracks"][0]["items"][0]["duration"] =
                json!(len);
            project["project"]["items"]["2"]["kind"]["Media"]["info"]["duration"] =
                json!(available + 3 * FRAME);
            apply(&mut project, &args()).unwrap();
            let nest = project.pointer(CHILD).unwrap();
            assert_eq!(nest["audio_tracks"], json!([]));
            let last = &nest["video_tracks"][0]["items"][11];
            let span = last["duration"].as_i64().unwrap();
            assert_eq!(last["start"].as_i64().unwrap() + span, 3 * FRAME + len);
            let last_out = last["source_in"].as_i64().unwrap()
                + (last["speed"].as_f64().unwrap() * span as f64).round() as i64;
            assert_eq!(last_out, 3 * FRAME + len.min(available));
        }
    }

    #[test]
    fn stale_or_malformed_requests_and_duplicate_applications_leave_edits_untouched() {
        for (key, value) in [
            ("curve", json!("flat")),
            ("clip", json!(5)),
            ("sequence", json!(2)),
            ("strength", json!(0)),
            ("strength", json!(96)),
            ("strength", json!(0.75)),
            ("extra", json!(true)),
        ] {
            let mut request = args();
            request[key] = value;
            let mut doc = fixture(true);
            assert!(apply(&mut doc, &request).is_err());
            assert_eq!(doc, fixture(true));
        }
        for id in [1, 4, 5, u64::MAX] {
            let mut doc = fixture(true);
            doc["project"]["next_id"] = json!(id);
            assert!(apply(&mut doc, &args()).is_err());
        }
        let mut doc = fixture(true);
        apply(&mut doc, &args()).unwrap();
        let saved = doc.clone();
        assert!(apply(&mut doc, &args()).is_err());
        assert_eq!(doc, saved);
    }

    #[test]
    fn refuses_an_unsafe_ramp_without_changing_the_document() {
        for (path, value) in [
            ("/audio_tracks/0/locked", json!(true)),
            ("/audio_tracks/0/items/0/audio_stream", json!(2)),
            ("/audio_tracks/0/items/0/id", json!(4)),
            ("/audio_tracks/0/items/0/source_in", json!(0)),
            ("/audio_tracks/0/items/0/maintain_pitch", json!(true)),
            ("/video_tracks/0/items/0/frame_hold", json!(0)),
            ("/video_tracks/0/items/0/speed", json!(2.0)),
            ("/video_tracks/0/items/0/start", json!(1)),
            ("/video_tracks/0/transitions", json!([{"from":4}])),
            ("/settings/frame_rate/num", json!(0)),
        ] {
            let mut doc = fixture(true);
            let (parent, key) = path.rsplit_once('/').unwrap();
            doc.pointer_mut(&format!("{SEQ}{parent}")).unwrap()[key] = value;
            let before = doc.clone();
            assert!(apply(&mut doc, &args()).is_err(), "{path}");
            assert_eq!(doc, before);
        }
        for len in [2 * FRAME, 3601 * FRAME, i64::MAX] {
            let mut doc = fixture(false);
            doc.pointer_mut(SEQ).unwrap()["video_tracks"][0]["items"][0]["duration"] = json!(len);
            assert!(apply(&mut doc, &args()).is_err());
        }
    }
}

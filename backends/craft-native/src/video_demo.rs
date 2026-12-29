//! BRAG product demo. Only staged media can be inspected. A model never supplies paths.
use super::*;
use filmcraft_engine::Result as FilmResult;
use filmcraft_media::MediaKind;
use serde::Deserialize;

const COL: usize = 256;
const MAX: usize = 8;

#[derive(uniffi::Record)]
pub struct DemoSources {
    pub sheet: Vec<u8>,
    pub movies: Vec<bool>,
    pub revision: u64,
    pub sequence: u64,
    pub frame: i64,
}

fn invalid(message: &str) -> EngineError {
    EngineError::Other(message.into())
}

fn items(s: &Session) -> Vec<ItemId> {
    let mut ids: Vec<_> = s
        .project
        .items
        .values()
        .filter(|p| matches!(&p.kind, ItemKind::Media(m) if m.info.video.is_some()))
        .map(|p| p.id)
        .collect();
    ids.sort_by_key(|i| i.0);
    ids
}

fn source(s: &Session, id: ItemId) -> FilmResult<(bool, i64, u32, u32)> {
    let Some(ItemKind::Media(m)) = s.project.item(id).map(|p| &p.kind) else {
        return Err(invalid("Missing demo source"));
    };
    let v = m
        .info
        .video
        .as_ref()
        .ok_or_else(|| invalid("Choose product images or screen recordings."))?;
    let still = match m.info.kind {
        MediaKind::Still => true,
        MediaKind::Movie => false,
        _ => return Err(invalid("Choose still images or movie files.")),
    };
    if v.width == 0 || v.height == 0 || u64::from(v.width) * u64::from(v.height) > 64 * 1024 * 1024
    {
        return Err(invalid("Unsupported product image dimensions."));
    }
    let frames = m.info.duration.0 / s.sequence_rate().frame_duration().0;
    if !still && frames < 1 {
        return Err(invalid("A recording contains no complete frames."));
    }
    Ok((still, frames, v.width, v.height))
}

// One row per asset, in picker order. A small still and the beginning, middle and end of
// a recording are all the director can see. Never send the original, its URI or metadata.
pub(super) fn inspect(
    owner: &VideoSession,
    paths: Vec<String>,
    soundtrack: Option<String>,
    vertical: bool,
    token: &VideoPreviewCancel,
) -> Result<DemoSources> {
    token.check()?;
    if !(1..=MAX).contains(&paths.len()) {
        return Err(error("Choose 1–8 sources."));
    }
    let mut state = lock(&owner.state);
    if !state.project.items.is_empty() || owner.root.join("project.fcproj").exists() {
        return Err(error("Start a new demo project."));
    }
    let mut s = Session::default();
    s.execute("file.newProject", json!({"name":"Product demo"}))
        .map_err(error)?;
    let (width, height) = if vertical { (720, 1280) } else { (1280, 720) };
    s.execute(
        "file.newSequence",
        json!({"name":"Demo","width":width,"height":height,"fps":30}),
    )
    .map_err(error)?;
    let mut ids = Vec::new();
    let count = paths.len();
    for (index, path) in paths.into_iter().chain(soundtrack).enumerate() {
        token.check()?;
        let file = contained(&owner.root, &path)?;
        if !file.is_file() || file.parent() != Some(owner.root.join("assets").as_path()) {
            return Err(error("Use a staged demo asset."));
        }
        let import = s
            .execute("file.import", json!({"paths":[file.to_string_lossy()]}))
            .map_err(error)?;
        let id = import["items"][0]
            .as_u64()
            .ok_or_else(|| error("FilmCraft could not import a demo source."))?;
        if index == count {
            if !matches!(s.project.item(ItemId(id)).map(|p|&p.kind),Some(ItemKind::Media(m)) if m.info.video.is_none() && m.info.audio().is_some())
            {
                return Err(error("Choose an audio file for the soundtrack."));
            }
        } else {
            ids.push(ItemId(id));
        }
    }
    if ids != items(&s) {
        return Err(error("The source order could not be verified."));
    }
    let mut proof = fork(&s);
    proof
        .execute(
            "file.newSequence",
            json!({"width":COL,"height":COL,"fps":30}),
        )
        .map_err(error)?;
    let frame = s.sequence_rate().frame_duration().0;
    let mut rgba = vec![0; COL * COL * 3 * 4 * ids.len()];
    let mut movies = vec![];
    for (row, id) in ids.iter().enumerate() {
        let (still, frames, _, _) = source(&s, *id).map_err(error)?;
        movies.push(!still);
        let mut sample = None;
        for col in 0..3 {
            token.check()?;
            if !still || col == 0 {
                let time = if still {
                    0
                } else {
                    (frames - 1) * [1, 5, 9][col] / 10 * frame
                };
                let at = ((row * 3 + col) as i64) * frame;
                let placed=proof.execute("timeline.place",json!({"track":"V1","time":at,"item":id.0,"duration":frame,"sourceIn":time,"audio":false})).map_err(error)?;
                let (clip, _) =
                    first_video_clip(&proof, &placed).ok_or_else(|| error("Missing demo frame"))?;
                fit(&mut proof, clip).map_err(error)?;
                let pic = cancellable_frame(&proof, at, COL as u32, token)?;
                if pic.width as usize != COL || pic.height as usize != COL {
                    return Err(error("Unexpected demo preview dimensions."));
                }
                sample = Some(pic.bytes);
            }
            let pixels = sample.as_ref().ok_or_else(|| error("No demo frame"))?;
            for (y, scan) in pixels.chunks_exact(COL * 4).enumerate() {
                let offset = ((row * COL + y) * COL * 3 + col * COL) * 4;
                rgba[offset..offset + scan.len()].copy_from_slice(scan);
            }
        }
    }
    let image = photocraft_codecs::Image::from_u8(
        (COL * 3) as u32,
        (COL * ids.len()) as u32,
        photocraft_codecs::ChannelLayout::Rgba,
        rgba,
    )
    .map_err(error)?;
    let sheet =
        photocraft_codecs::encode(&image, photocraft_codecs::Format::Png, &Default::default())
            .map_err(error)?;
    token.check()?;
    let sequence = s
        .state
        .active_sequence
        .ok_or_else(|| error("Missing sequence."))?
        .0;
    let revision = s.revision;
    *state = s;
    Ok(DemoSources {
        sheet,
        movies,
        sequence,
        revision,
        frame,
    })
}

fn fit(s: &mut Session, clip: u64) -> FilmResult<()> {
    s.execute("timeline.select", json!({"clips":[clip],"linked":false}))?;
    s.execute("clip.scaleToFrameSize", json!({}))?;
    Ok(())
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
pub(super) struct Direction {
    pub sources: [usize; 5],
    pub moments: [usize; 5],
    pub sound: bool,
    pub accent: String,
    pub tap: Option<[u16; 2]>,
}

pub(super) fn cuts(s: &Session, plan: &Direction, style: &str) -> FilmResult<[i64; 6]> {
    let seq = s.active_sequence().ok_or(EngineError::NoSequence)?;
    let frame = s.sequence_rate().frame_duration().0;
    let media = items(s);
    if frame != 8_467_200_000
        || !(1..=MAX).contains(&media.len())
        || seq
            .all_tracks()
            .any(|t| !t.items.is_empty() || !t.transitions.is_empty() || t.locked || !t.enabled)
        || seq.caption_tracks.iter().any(|t| !t.captions.is_empty())
        || plan.moments.iter().any(|&i| i > 2)
        || plan.tap.is_some_and(|p| p.iter().any(|&x| x > 1000))
        || plan.accent.len() != 7
        || !plan.accent.starts_with('#')
        || !plan.accent.as_bytes()[1..]
            .iter()
            .all(u8::is_ascii_hexdigit)
    {
        return Err(invalid("Review this direction in a new demo project."));
    }
    let pace = match style {
        "cinematic" => [87, 100, 165, 126, 90],
        "app-store" => [65, 70, 114, 88, 70],
        _ => [72, 90, 144, 108, 90],
    };
    let mut bounds = [0; 6];
    for (i, &index) in plan.sources.iter().enumerate() {
        if !(1..=media.len()).contains(&index) {
            return Err(invalid("Choose an available source for each scene."));
        }
        let (still, frames, _, _) = source(s, media[index - 1])?;
        let length = if still { pace[i] } else { frames.min(pace[i]) };
        if length < 48 {
            return Err(invalid(
                "Each selected recording needs at least 1.6 seconds. Choose a longer one.",
            ));
        }
        bounds[i + 1] = bounds[i] + length * frame;
    }
    Ok(bounds)
}

// FilmCraft's shape API takes seconds. Check its frame-snapped output before accepting the layer.
fn shape(
    s: &mut Session,
    track: usize,
    range: [i64; 2],
    kind: &str,
    center: [f64; 2],
    size: [f64; 2],
    props: Value,
) -> FilmResult<u64> {
    let [start, end] = range;
    let created=s.execute("graphics.newShape",json!({"shape":kind,"time":start,"track":track,"seconds":(end-start) as f64/254_016_000_000.0,"position":center,"size":size}))?;
    let clip = created["clip"]
        .as_u64()
        .ok_or_else(|| invalid("Missing graphic"))?;
    if !s
        .active_sequence()
        .and_then(|seq| seq.video_tracks.get(track))
        .is_some_and(|t| {
            t.items
                .iter()
                .any(|c| c.id.0 == clip && c.start.0 == start && c.end().0 == end)
        })
    {
        return Err(invalid("Graphic duration changed."));
    }
    s.execute("graphics.set", json!({"clip":clip,"layer":0,"props":props}))?;
    Ok(clip)
}
fn key(s: &mut Session, id: u64, param: &str, tick: i64, value: Value) -> FilmResult<()> {
    let fx = if param == "opacity" {
        "opacity"
    } else {
        "motion"
    };
    s.execute(
        "effects.setParam",
        json!({"clip":id,"effect":fx,"param":param,"time":tick,"value":value,"keyframe":true}),
    )?;
    Ok(())
}

pub(super) fn compose(s: &mut Session, d: &Direction, b: [i64; 6], ink: &str) -> FilmResult<()> {
    let media = items(s);
    let seq = s.active_sequence().ok_or(EngineError::NoSequence)?;
    let (w, h) = (seq.settings.width as f64, seq.settings.height as f64);
    let frame = seq.settings.frame_rate.frame_duration().0;
    let add = 5usize.saturating_sub(seq.video_tracks.len());
    if add > 0 {
        s.execute("sequence.addTracks", json!({"video":add,"audio":0}))?;
    }
    let accent = &d.accent;
    shape(
        s,
        0,
        [0, b[5]],
        "rectangle",
        [w / 2., h / 2.],
        [w, h],
        json!({"fill_color":ink,"stroke":false}),
    )?;
    // Keep the editorial headline and progress rail legible during a close-up.
    let matte = shape(
        s,
        3,
        [0, b[5]],
        "rectangle",
        [w / 2., h * 0.09],
        [w, h * 0.18],
        json!({"fill_color":ink,"stroke":false}),
    )?;
    for (x, y, width, height, color) in std::iter::once((w * 0.5, h * 0.98, w, h * 0.04, ink))
        .chain((0..5).map(|n| {
            (
                w * 0.5 + (n as f64 - 2.) * w * 0.14,
                h * 0.974,
                w * 0.1288,
                h * 0.006,
                "#454859",
            )
        }))
    {
        let added = s.execute(
            "graphics.newShape",
            json!({"shape":"rectangle","clip":matte,"position":[x,y],"size":[width,height]}),
        )?;
        s.execute("graphics.set",json!({"clip":matte,"layer":added["layer"],"props":{"fill_color":color,"stroke":false}}))?;
    }
    for i in 0..5 {
        let id = media[d.sources[i] - 1];
        let (still, frames, sw, sh) = source(s, id)?;
        let start = b[i];
        let end = b[i + 1];
        let length = end - start;
        // Match the selected sample, keeping the whole window inside the recording.
        let from = if still {
            0
        } else {
            ((frames - 1) * [1, 5, 9][d.moments[i]] / 10 - length / frame / 2)
                .clamp(0, frames - length / frame)
                * frame
        };
        let placed = s.execute(
            "timeline.place",
            json!({"track":"V2","audioTrack":"A1","item":id.0,
            "time":start,"duration":length,"sourceIn":from,"audio":d.sound && !still}),
        )?;
        let (clip, actual) =
            first_video_clip(s, &placed).ok_or_else(|| invalid("Missing product shot"))?;
        if actual.0 != end {
            return Err(invalid("The selected clip cannot fill this scene."));
        }
        fit(s, clip)?;
        let center = [w * 0.5, h * 0.565];
        let scale = if i == 2 || i == 3 { 76. } else { 70. };
        let settle = start + frame * 10;
        key(
            s,
            clip,
            "position",
            start,
            json!([center[0], center[1] + h * 0.028]),
        )?;
        key(s, clip, "position", settle, json!(center))?;
        key(
            s,
            clip,
            "scale",
            start,
            json!(if i == 0 { 95.0 } else { scale - 4. }),
        )?;
        key(s, clip, "scale", settle, json!(scale))?;
        if i == 4 {
            key(s, clip, "opacity", settle, json!(100))?;
            key(s, clip, "opacity", start + 20 * frame, json!(0))?;
            key(s, clip, "scale", start + 20 * frame, json!(54))?;
        } else if still && i != 2 {
            key(s, clip, "scale", end - frame, json!(scale + 3.))?;
        }
        if let Some([x, y]) = d.tap.filter(|_| i == 2) {
            let factor = (w / sw as f64).min(h / sh as f64) * scale / 100.;
            let pos = [
                center[0] + (x as f64 / 1000. - 0.5) * sw as f64 * factor,
                center[1] + (y as f64 / 1000. - 0.5) * sh as f64 * factor,
            ];
            // Push toward the actual control. Keep its marked position synchronized
            // with the camera, avoiding a fabricated click on a screen recording.
            let mid = start + (length / frame / 2) * frame;
            let zoom = 1.32;
            let pan = [(center[0] - pos[0]) * 0.32, (center[1] - pos[1]) * 0.32];
            let target = [center[0] + pan[0], center[1] + pan[1]];
            for (t, amount, point) in [
                (mid - 13 * frame, scale, center),
                (mid - 5 * frame, scale * zoom, target),
                (mid + 8 * frame, scale * zoom, target),
                (mid + 16 * frame, scale, center),
            ] {
                key(s, clip, "scale", t, json!(amount))?;
                key(s, clip, "position", t, json!(point))?;
            }
            let pos = [
                target[0] + (pos[0] - center[0]) * zoom,
                target[1] + (pos[1] - center[1]) * zoom,
            ];
            let at = mid - 5 * frame;
            if still {
                let radius = w.min(h) * 0.063;
                let ring = shape(
                    s,
                    2,
                    [at, at + 13 * frame],
                    "ellipse",
                    pos,
                    [radius, radius],
                    json!({"fill":false,"stroke":true,"stroke_width":4,"stroke_color":accent}),
                )?;
                key(s, ring, "scale", at, json!(45))?;
                key(s, ring, "scale", at + 12 * frame, json!(165))?;
                key(s, ring, "opacity", at + 6 * frame, json!(100))?;
                key(s, ring, "opacity", at + 12 * frame, json!(0))?;
            }
        }
        // A segmented rail follows the actual five cut points.
        let step = w * 0.14;
        shape(
            s,
            4,
            [start, end],
            "rectangle",
            [w * 0.5 + (i as f64 - 2.) * step, h * 0.974],
            [step * 0.92, h * 0.006],
            json!({"fill_color":accent,"stroke":false}),
        )?;
    }
    let music = s.project.items.values().find_map(|p| match &p.kind {
        ItemKind::Media(m) if m.info.video.is_none() && m.info.audio().is_some() => {
            Some((p.id.0, m.info.duration.0))
        }
        _ => None,
    });
    if let Some((id, duration)) = music {
        let frames = duration.min(b[5]) / frame;
        if frames < 15 {
            return Err(invalid("Choose at least half a second of soundtrack."));
        }
        if s.active_sequence()
            .ok_or(EngineError::NoSequence)?
            .audio_tracks
            .len()
            < 2
        {
            s.execute("sequence.addTracks", json!({"video":0,"audio":1}))?;
        }
        let placed = s.execute(
            "timeline.place",
            json!({"track":"A2","time":0,"item":id,"duration":frames*frame,"video":false}),
        )?;
        let clip = placed["clips"][0]
            .as_u64()
            .ok_or_else(|| invalid("Missing soundtrack."))?;
        let has_voice = s
            .active_sequence()
            .and_then(|seq| seq.audio_tracks.first())
            .is_some_and(|t| !t.items.is_empty());
        s.execute(
            "clip.audioGain",
            json!({"clips":[clip],"mode":"set","db":if has_voice {-14} else {-5}}),
        )?;
        for (edge, fade) in [("in", 6), ("out", 22)] {
            s.execute("sequence.applyAudioTransition",json!({"clip":clip,"edge":edge,"effect":"constant_power","frames":fade.min(frames/3)}))?;
        }
    }
    s.execute("playhead.set", json!({"time":0}))?;
    Ok(())
}

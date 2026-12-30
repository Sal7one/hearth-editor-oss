//! Isolated FilmCraft audio-draft audition. No command here mutates the live project.
use super::*;

/// Bounded stereo interleaved little-endian f32 samples at the sequence's actual rate.
#[derive(uniffi::Record)]
pub struct NativeAudioPreview {
    pub sample_rate: u32,
    pub channels: u32,
    pub frames: u32,
    pub encoding: String,
    pub bytes: Vec<u8>,
}

pub(super) fn one_gain_edit(raw: &str) -> Result<(u64, Value)> {
    let entries = video_draft_edits(raw)?;
    if entries.len() != 1 || entries[0].id != "clip.audioGain" {
        return Err(error("Audio audition currently supports one clip gain edit"));
    }
    let p = &entries[0].params;
    let object = p.as_object().ok_or_else(|| error("Gain parameters must be an object"))?;
    if object.len() != 3 || !["clips", "mode", "db"].iter().all(|k| object.contains_key(*k)) ||
        p["mode"].as_str() != Some("set") {
        return Err(error("Audio audition requires an explicit absolute gain"));
    }
    let clips = p["clips"].as_array().ok_or_else(|| error("Select one audio clip"))?;
    let id = (if clips.len() == 1 { clips[0].as_u64() } else { None })
        .filter(|id| *id > 0).ok_or_else(|| error("Select one audio clip"))?;
    let db = p["db"].as_f64().filter(|v| v.is_finite() && (-96.0..=96.0).contains(v))
        .ok_or_else(|| error("Gain must be between -96 and 96 dB"))?;
    Ok((id, json!({"clips":[id],"mode":"set","db":db})))
}

/// Only narrowly scoped commands with an explicit target may enter the audio audition.
pub(super) enum AudioAuditionEdit {
    Gain { clip: u64, params: Value },
    Track { track: u64, setting: TrackSetting },
    Fade { clip: u64, edge: String, frames: i64, effect: String },
}

pub(super) enum TrackSetting {
    Mute(bool),
    Solo(bool),
}

pub(super) fn one_audio_edit(raw: &str) -> Result<AudioAuditionEdit> {
    let entries = video_draft_edits(raw)?;
    if entries.len() != 1 { return Err(error("Audio audition requires one edit")); }
    match entries[0].id.as_str() {
        "clip.audioGain" => {
            let (clip, params) = one_gain_edit(raw)?;
            Ok(AudioAuditionEdit::Gain { clip, params })
        }
        "timeline.setTrack" => {
            let object = entries[0].params.as_object().ok_or_else(|| error("Track parameters must be an object"))?;
            if object.len() != 2 || !object.contains_key("track") {
                return Err(error("Audio audition requires a track and one setting"));
            }
            let track = object["track"].as_u64().filter(|id| *id > 0)
                .ok_or_else(|| error("Select a valid audio track"))?;
            let setting = match (object.get("muted"), object.get("solo")) {
                (Some(Value::Bool(muted)), None) => TrackSetting::Mute(*muted),
                (None, Some(Value::Bool(solo))) => TrackSetting::Solo(*solo),
                _ => return Err(error("Specify either mute or solo as a boolean")),
            };
            Ok(AudioAuditionEdit::Track { track, setting })
        }
        "sequence.applyAudioTransition" => {
            let object = entries[0].params.as_object().ok_or_else(|| error("Fade parameters must be an object"))?;
            if object.len() != 4 || !["clip", "edge", "effect", "frames"].iter().all(|k| object.contains_key(*k)) {
                return Err(error("Audio audition requires one explicit fade"));
            }
            let effect = object["effect"].as_str()
                .filter(|name| matches!(*name, "constant_power" | "constant_gain" | "exponential_fade"))
                .ok_or_else(|| error("Choose a supported audio fade curve"))?.to_owned();
            let clip = object["clip"].as_u64().filter(|id| *id > 0).ok_or_else(|| error("Select one audio clip"))?;
            let edge = object["edge"].as_str().filter(|edge| matches!(*edge, "in" | "out"))
                .ok_or_else(|| error("Select a fade edge"))?.to_string();
            let frames = object["frames"].as_i64().filter(|frames| (1..=120).contains(frames))
                .ok_or_else(|| error("Fade must be 1–120 frames"))?;
            Ok(AudioAuditionEdit::Fade { clip, edge, frames, effect })
        }
        _ => Err(error("This audio edit cannot be auditioned")),
    }
}

pub(super) fn validate_audio_edit(s: &Session, edit: &AudioAuditionEdit) -> Result<u32> {
    match edit {
        AudioAuditionEdit::Gain { clip, .. } => validate_target(s, *clip),
        AudioAuditionEdit::Fade { clip, edge, frames, .. } => {
            let sample_rate = validate_target(s, *clip)?;
            if !s.state.transition_selection.is_empty() || s.state.gap_selection.is_some() {
                return Err(error("Select only one audio clip"));
            }
            let seq = s.active_sequence().ok_or_else(|| error("Open a sequence first"))?;
            let track = seq.audio_tracks.iter().find(|track| track.items.iter().any(|item| item.id.0 == *clip))
                .ok_or_else(|| error("The audio track is unavailable"))?;
            if track.muted { return Err(error("Unmute the audio track before reviewing a fade")); }
            let index = track.items.iter().position(|item| item.id.0 == *clip).ok_or_else(|| error("The audio clip is unavailable"))?;
            let item = &track.items[index];
            let start = item.start.0;
            let end = start.checked_add(item.duration.0).filter(|end| start >= 0 && item.duration.0 > 0 && *end <= i64::MAX / 4)
                .ok_or_else(|| error("Invalid clip range"))?;
            let rate = seq.settings.frame_rate;
            if rate.num < 1 || rate.den < 1 || rate.num > 2_400_000 || rate.den > 10_000 || rate.num < rate.den || rate.num > 240 * rate.den {
                return Err(error("Unsupported frame rate"));
            }
            let numerator = 254_016_000_000_i64 * rate.den;
            if numerator % rate.num != 0 { return Err(error("This frame rate needs native fade planning")); }
            let per_frame = numerator / rate.num;
            let duration = per_frame.checked_mul(*frames).filter(|d| *d > 0 && *d <= item.duration.0 && *d <= 10 * 254_016_000_000_i64)
                .ok_or_else(|| error("Fade exceeds the clip"))?;
            let (fade_start, fade_end) = if edge == "in" {
                if index > 0 {
                    let previous = &track.items[index - 1];
                    let previous_end = previous.start.0.checked_add(previous.duration.0)
                        .filter(|end| previous.start.0 >= 0 && previous.duration.0 > 0 && *end <= i64::MAX / 4)
                        .ok_or_else(|| error("Invalid neighboring clip range"))?;
                    if previous_end >= start { return Err(error("Adjacent or overlapping clips require a separate crossfade")); }
                }
                (start, start + duration)
            } else {
                if index + 1 < track.items.len() {
                    let next = &track.items[index + 1];
                    next.start.0.checked_add(next.duration.0)
                        .filter(|next_end| next.start.0 >= 0 && next.duration.0 > 0 && *next_end <= i64::MAX / 4)
                        .ok_or_else(|| error("Invalid neighboring clip range"))?;
                    if next.start.0 <= end { return Err(error("Adjacent or overlapping clips require a separate crossfade")); }
                }
                (end - duration, end)
            };
            if fade_start % per_frame != 0 { return Err(error("The clip edge is not frame-aligned")); }
            for transition in &track.transitions {
                let t0 = transition.start.0;
                let t1 = t0.checked_add(transition.duration.0).filter(|t| t0 >= 0 && transition.duration.0 > 0 && *t <= i64::MAX / 4)
                    .ok_or_else(|| error("Invalid existing transition"))?;
                if t0 < fade_end && fade_start < t1 { return Err(error("Another transition overlaps this fade")); }
            }
            Ok(sample_rate)
        }
        AudioAuditionEdit::Track { track, setting } => {
            let seq = s.active_sequence().ok_or_else(|| error("Open a sequence first"))?;
            if s.state.selection.len() != 1 || !s.state.transition_selection.is_empty() || s.state.gap_selection.is_some() {
                return Err(error("Select one audio clip on the track to review"));
            }
            let mut matches = seq.audio_tracks.iter().filter(|candidate| candidate.id.0 == *track);
            let target = matches.next().ok_or_else(|| error("The audio track is unavailable"))?;
            let valid_change = match setting {
                TrackSetting::Mute(muted) => target.muted != *muted,
                TrackSetting::Solo(solo) => !target.muted && target.solo != *solo,
            };
            if matches.next().is_some() || target.locked || !target.enabled || !valid_change {
                return Err(error("The audio track or mixer state changed. Review again."));
            }
            let selected = s.state.selection[0];
            if !target.items.iter().any(|clip| clip.id == selected && clip.enabled) {
                return Err(error("The selected audio clip changed. Review again."));
            }
            let rate = seq.settings.sample_rate;
            if !(8_000..=192_000).contains(&rate) { return Err(error("Unsupported audio sample rate")); }
            Ok(rate)
        }
    }
}

pub(super) fn apply_audio_edit(s: &mut Session, edit: AudioAuditionEdit) -> Result<()> {
    match edit {
        AudioAuditionEdit::Gain { params, .. } => {
            let applied = s.execute("clip.audioGain", params).map_err(error)?;
            if applied["clips"].as_u64() != Some(1) { return Err(error("The gain target did not apply")); }
        }
        AudioAuditionEdit::Track { track, setting } => {
            let params = match setting {
                TrackSetting::Mute(muted) => json!({"track":track,"muted":muted}),
                TrackSetting::Solo(solo) => json!({"track":track,"solo":solo}),
            };
            s.execute("timeline.setTrack", params).map_err(error)?;
            let changed = s.active_sequence().and_then(|seq| seq.audio_tracks.iter().find(|candidate| candidate.id.0 == track))
                .is_some_and(|candidate| match setting {
                    TrackSetting::Mute(muted) => candidate.muted == muted,
                    TrackSetting::Solo(solo) => candidate.solo == solo,
                });
            if !changed { return Err(error("The audio track setting did not apply")); }
        }
        AudioAuditionEdit::Fade { clip, edge, frames, effect } => {
            let result = s.execute("sequence.applyAudioTransition", json!({"clip":clip,"edge":edge,"effect":effect,"frames":frames})).map_err(error)?;
            if result["transition"].as_u64().filter(|id| *id > 0).is_none() {
                return Err(error("The audio fade did not apply"));
            }
        }
    }
    Ok(())
}

pub(super) fn validate_target(s: &Session, id: u64) -> Result<u32> {
    let seq = s.active_sequence().ok_or_else(|| error("Open a sequence first"))?;
    if s.state.selection.len() != 1 || s.state.selection[0].0 != id {
        return Err(error("The selected clip changed. Review again."));
    }
    let mut found = seq.audio_tracks.iter().flat_map(|track| {
        track.items.iter().filter(move |clip| clip.id.0 == id).map(move |clip| (track, clip))
    });
    let (track, clip) = found.next().ok_or_else(|| error("Select an audio clip"))?;
    if found.next().is_some() || track.locked || !track.enabled || !clip.enabled {
        return Err(error("The audio clip or track is unavailable"));
    }
    if let Some(link) = clip.link {
        let matching = seq.audio_tracks.iter().flat_map(|track| &track.items)
            .filter(|other| other.link == Some(link)).count();
        if matching != 1 { return Err(error("Linked audio clips need a dedicated grouped preview")); }
    }
    let rate = seq.settings.sample_rate;
    if !(8_000..=192_000).contains(&rate) { return Err(error("Unsupported audio sample rate")); }
    Ok(rate)
}

fn reject_unavailable_media(s: &mut Session) -> Result<()> {
    let statuses = s.execute("media.status", json!({})).map_err(error)?;
    let rows = statuses.as_array().ok_or_else(|| error("Media status is unavailable"))?;
    if rows.iter().any(|row| !matches!(row["status"].as_str(), Some("online" | "generated"))) {
        return Err(error("Media is missing or unreadable; relink it before audition"));
    }
    Ok(())
}

/// `start_sample` is a sequence-rate sample index, not a FilmCraft tick or wall-clock time.
pub(super) fn preview_gain_audio(
    session: &VideoSession,
    commands: &str,
    revision: u64,
    start_sample: i64,
    frames: u32,
) -> Result<NativeAudioPreview> {
    let edit = one_audio_edit(commands)?;
    if start_sample < 0 || start_sample.checked_add(frames as i64).is_none() {
        return Err(error("Invalid audio sample range"));
    }
    let base = lock(&session.state);
    if base.revision != revision { return Err(error("The timeline changed. Review again.")); }
    let rate = validate_audio_edit(&base, &edit)?;
    if frames == 0 || frames > rate.min(48_000) {
        return Err(error("Audition blocks must be at most one second and 48000 frames"));
    }
    let selection = base.state.selection.clone();
    let linked_selection = base.state.linked_selection;
    let sequence = base.state.active_sequence;
    let mut draft = fork(&base);
    drop(base);
    // Never use cached committed previews or shared live mixer controls for a draft.
    draft.previews = Arc::new(filmcraft_engine::previews::PreviewStore::default());
    reject_unavailable_media(&mut draft)?;
    apply_audio_edit(&mut draft, edit)?;
    let project = draft.project.clone();
    let id = draft.state.active_sequence.ok_or_else(|| error("Open a sequence first"))?;
    let provider = draft.media.provider(project.clone(), draft.services.clone());
    let audio = draft.previews.mix(&project, id, start_sample, frames as usize, &provider);
    reject_unavailable_media(&mut draft)?;
    let mut bytes = Vec::with_capacity(frames as usize * 8);
    for index in 0..frames as usize {
        for channel in 0..2 {
            let sample = *audio.channels.get(channel)
                .and_then(|data| data.get(index))
                .ok_or_else(|| error("The mixer returned incomplete audio"))?;
            if !sample.is_finite() { return Err(error("The mixer returned invalid audio")); }
            bytes.extend_from_slice(&sample.to_le_bytes());
        }
    }
    let now = lock(&session.state);
    if now.revision != revision || now.state.selection != selection ||
        now.state.linked_selection != linked_selection || now.state.active_sequence != sequence {
        return Err(error("The timeline or selected target changed. Review again."));
    }
    Ok(NativeAudioPreview { sample_rate: rate, channels: 2, frames, encoding: "f32le".into(), bytes })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn audio_fade_audition_preserves_the_requested_curve() {
        let edit = |curve: &str| one_audio_edit(&json!([{"id":"sequence.applyAudioTransition",
            "params":{"clip":7,"edge":"out","frames":12,"effect":curve}}]).to_string());
        for name in ["constant_power", "constant_gain", "exponential_fade"] {
            assert!(matches!(edit(name),
                Ok(AudioAuditionEdit::Fade { clip:7, frames:12, effect, .. }) if effect == name));
        }
        for name in ["cross_dissolve", "unknown", ""] { assert!(edit(name).is_err()); }
    }

    #[test]
    fn track_audition_requires_one_explicit_mixer_change() {
        let edit = |params: Value| one_audio_edit(&json!([{"id":"timeline.setTrack","params":params}]).to_string());
        assert!(matches!(edit(json!({"track":7,"solo":false})),
            Ok(AudioAuditionEdit::Track { track:7, setting:TrackSetting::Solo(false) })));
        assert!(matches!(edit(json!({"track":7,"muted":true})),
            Ok(AudioAuditionEdit::Track { track:7, setting:TrackSetting::Mute(true) })));
        for params in [
            json!({"track":7,"solo":true,"muted":false}), json!({"track":7,"solo":"true"}),
            json!({"track":"A1","solo":true}), json!({"track":0,"solo":true}),
            json!({"track":7,"pan":0}), json!({"solo":true}), json!({"track":7}),
        ] { assert!(edit(params).is_err()); }
    }

    #[test]
    fn only_one_scoped_absolute_gain_command_is_accepted() {
        assert!(one_gain_edit(r#"[{"id":"clip.audioGain","params":{"clips":[7],"mode":"set","db":-6}}]"#).is_ok());
        for input in [
            r#"[{"id":"clip.audioGain","params":{"mode":"set","db":0}}]"#,
            r#"[{"id":"clip.audioGain","params":{"clips":[7,8],"mode":"set","db":0}}]"#,
            r#"[{"id":"clip.audioGain","params":{"clips":[7],"mode":"adjust","db":1}}]"#,
            r#"[{"id":"clip.audioGain","params":{"clips":[7],"mode":"set","db":97}}]"#,
            r#"[{"id":"file.save","params":{}}]"#,
        ] { assert!(one_gain_edit(input).is_err(), "accepted {input}"); }
    }
}

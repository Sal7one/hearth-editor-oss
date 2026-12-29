use super::*;
use filmcraft_engine::Session;
use filmcraft_time::Tick;
use filmcraft_engine::{EngineError, project::{ClipId, ItemId, ItemKind, Track}};
use std::sync::atomic::{AtomicBool, Ordering};

#[cfg(test)]
#[path = "video_safety_tests.rs"]
mod safety_tests;

#[path = "video_audio_preview.rs"]
mod audio_preview;
#[path = "video_timeline.rs"]
mod timeline;
#[path = "video_brag.rs"]
mod brag;
#[path = "video_demo.rs"]
mod demo;
pub use demo::DemoSources;
#[path = "video_gain_audition.rs"]
mod gain_audition;
pub use audio_preview::NativeAudioPreview;
pub use gain_audition::NativeGainAudition;

/// Cooperative FilmCraft frame cancellation. A token belongs to one request and is never reset.
#[derive(uniffi::Object)]
pub struct VideoPreviewCancel { flag: Arc<AtomicBool> }

#[uniffi::export]
impl VideoPreviewCancel {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> { Arc::new(Self { flag: Arc::new(AtomicBool::new(false)) }) }
    pub fn cancel(&self) { self.flag.store(true, Ordering::Release); }
    pub fn is_cancelled(&self) -> bool { self.flag.load(Ordering::Acquire) }
}

impl VideoPreviewCancel {
    fn check(&self) -> Result<()> {
        if self.is_cancelled() { Err(error("Video preview cancelled")) } else { Ok(()) }
    }
}

#[derive(uniffi::Object)]
pub struct VideoSession {
    root: PathBuf,
    state: Arc<Mutex<Session>>,
    audition_active: Arc<std::sync::atomic::AtomicBool>,
}

fn fork(base: &Session) -> Session {
    let mut draft = Session::new(base.services.clone());
    draft.project = base.project.clone(); draft.state = base.state.clone();
    draft.media = base.media.clone(); draft.prefs = base.prefs.clone();
    draft.previews = base.previews.clone();
    draft.revision = base.revision;
    draft
}
/// The trim handles can represent one source-aligned A/V pair. FilmCraft decides
/// which clips follow the trim, including the session's Linked Selection switch.
fn trim_audio_partner(s: &Session, clip: ClipId) -> Option<ClipId> {
    let seq = s.active_sequence()?;
    let targets = filmcraft_engine::commands::with_links(s, &[clip]);
    if targets.len() != 2 { return None; }
    let other = *targets.iter().find(|id| **id != clip)?;
    let (vt, video) = seq.find_item(clip)?;
    let (at, audio) = seq.find_item(other)?;
    let v = seq.video_tracks.iter().find(|t| t.id == vt)?;
    let a = seq.audio_tracks.iter().find(|t| t.id == at)?;
    if [v, a].iter().any(|t| t.locked || !t.enabled || !t.transitions.is_empty())
        || [video, audio].iter().any(|i| !i.enabled || i.speed != 1.0 || i.reverse
            || i.frame_hold.is_some() || i.group.is_some() || i.multicam.is_some())
        || video.item != audio.item || video.source_in != audio.source_in
        || video.start != audio.start || video.duration != audio.duration
    {
        return None;
    }
    Some(other)
}

fn snapshot(s: &Session) -> String {
    let mut view = filmcraft_engine::commands::inspect_project(s);
    view["canUndo"] = json!(s.history.can_undo()); view["canRedo"] = json!(s.history.can_redo());
    if let Some(id) = s.state.active_sequence {
        if let Some(seq) = s.project.sequence(id) {
            let mut inspected = filmcraft_engine::commands::inspect_sequence(s,id,seq);
            // Upstream inspect omits frame-hold state. Expose it read-only so Hearth's slip
            // inspector can refuse holds rather than present a misleading moving-frame preview.
            if let Some(tracks) = inspected["video"].as_array_mut() {
                for (track, native_track) in tracks.iter_mut().zip(seq.video_tracks.iter()) {
                    if let Some(items) = track["items"].as_array_mut() {
                        for (item, native_item) in items.iter_mut().zip(native_track.items.iter()) {
                            item["frameHold"] = json!(native_item.frame_hold.is_some());
                            // This toggle is not part of FilmCraft's upstream inspection JSON.
                            // Publish it only for the exact matched item; the editor refuses an
                            // unknown value instead of guessing a toggle's current direction.
                            if item["clip"].as_u64() == Some(native_item.id.0) {
                                item["scaleToFrame"] = json!(native_item.scale_to_frame);
                            }
                        }
                    }
                    // The upstream transition snapshot includes values but not animation. Only
                    // expose counts; editors must refuse static parameter writes when animated.
                    if let Some(transitions) = track["transitions"].as_array_mut() {
                        for (transition, native_transition) in transitions.iter_mut().zip(native_track.transitions.iter()) {
                            if transition["id"].as_u64() != Some(native_transition.id.0) { continue; }
                            let counts: serde_json::Map<String, serde_json::Value> = native_transition.effect.params.iter()
                                .map(|(name, parameter)| (name.clone(), json!(parameter.keyframes.len())))
                                .collect();
                            transition["hearthParamKeyframes"] = json!(counts);
                        }
                    }
                }
            }
            if let Some([selected]) = inspected["selection"].as_array().map(Vec::as_slice) {
                if let Some(id) = selected.as_u64() {
                    if let Some(audio) = trim_audio_partner(s, ClipId(id)) {
                        inspected["hearthTrimPair"] = json!({"video":id, "audio":audio.0});
                    }
                }
            }
            view["sequence"] = inspected;
        }
    }
    view.to_string()
}
fn persist(s: &mut Session, root: &Path) -> Result<()> {
    s.execute("file.save", json!({"path":root.join("project.fcproj").to_string_lossy()})).map_err(error)?; Ok(())
}
fn frame(s: &Session, tick: i64, max_side: u32) -> Result<NativeImage> {
    let seq = s.active_sequence().ok_or_else(|| error("Open a video sequence first"))?;
    let longest = seq.settings.width.max(seq.settings.height).max(1);
    let scale = (max_side.clamp(64,2048) as f32 / longest as f32).min(1.0);
    let (image, offline) = s.try_render_program_with_offline_at(scale, Tick(tick.max(0))).map_err(error)?;
    if !offline.is_empty() {
        let names = offline.iter().take(4).map(|item|format!("{} ({})",item.name,item.status)).collect::<Vec<_>>().join(", ");
        return Err(error(format!("Some media is missing or unsupported: {names}. Relink it before preview or export.")));
    }
    Ok(NativeImage { width:image.w as u32, height:image.h as u32, encoding:"rgba8".into(), bytes:image.over_black_rgba8() })
}

/// A decoder may return a partial frame or an offline-media error after cancellation. Discard
/// either result when the request is no longer wanted; cancellation remains cooperative.
fn cancellable_frame(s: &Session, tick: i64, max_side: u32, token: &VideoPreviewCancel) -> Result<NativeImage> {
    token.check()?;
    let result = filmcraft_media::cancel::with_cancel(&token.flag, || frame(s, tick, max_side));
    token.check()?;
    result
}

/// Until Android supplies scoped file, network and multi-file adapters, never expose an
/// ambient-filesystem command through the generic catalog or execute/preview entrypoints.
/// Mask `path` values are geometric vertices, not filenames; other file-like parameters are
/// conservatively refused even when optional.
fn video_command_allowed(id: &str) -> bool {
    if !direct_command_allowed(id) { return false; }
    if id.starts_with("export.") || id.starts_with("mediaBrowser.") || id.starts_with("audio.voiceover.")
        || id.starts_with("sequence.deleteRenderFiles") || id.starts_with("sequence.render") && id != "sequence.renderBar"
        || matches!(id, "sequence.transcribe" | "transcript.downloadModel" | "transcript.generate" |
            "mediaCache.clean" | "media.makeOffline" | "media.autoRelink" | "media.search" | "edit.pasteMedia") {
        return false;
    }
    let Some(spec) = filmcraft_engine::command_specs().iter().find(|s| s.id == id) else { return false; };
    // A read-only list of the engine's effects. Its "folder" is an effects category such as
    // "Video Transitions/Wipe", not a path on disk.
    if id == "effects.list" { return true; }
    let params = spec.params.to_ascii_lowercase();
    let path_is_geometry = id.starts_with("masks.");
    let names = ["\"paths\"", "\"folder\"", "\"dir\"", "\"destination\"", "\"url\"", "\"uri\"", "\"deletefiles\""];
    if names.iter().any(|name| params.contains(name)) { return false; }
    path_is_geometry || !params.contains("\"path\"")
}

fn video_draft_edits(raw: &str) -> Result<Vec<Edit>> {
    let entries = draft_edits(raw)?;
    if entries.iter().any(|entry| entry.id == "timeline.roll") && entries.len() != 1 {
        return Err(error("Review a rolling edit on its own"));
    }
    if entries.iter().any(|entry| entry.id == brag::COMMAND) {
        if entries.len() != 1 { return Err(error("Review a launch storyboard on its own")); }
        return Ok(entries);
    }
    if entries.iter().any(|entry| entry.id != STYLED_TITLE_DRAFT && !video_command_allowed(&entry.id)) {
        return Err(error("This tool needs a dedicated file or network adapter"));
    }
    if entries.iter().any(|entry| entry.id == STYLED_TITLE_DRAFT) {
        if entries.len() != 1 { return Err(error("A styled title must be reviewed on its own")); }
        validate_styled_title(&entries[0].params).map_err(error)?;
    }
    Ok(entries)
}

// Adapter-only operation: create a new graphic and style the exact returned clip/layer inside
// the same preview or undo group. The public execute path does not permit this synthetic ID.
const STYLED_TITLE_DRAFT: &str = "hearth.video.styledTitle";

fn validate_styled_title(value: &Value) -> filmcraft_engine::Result<()> {
    let bad = || EngineError::Other("Invalid styled title draft".into());
    let root = value.as_object().ok_or_else(bad)?;
    if root.len() != 3 || !["create", "fill", "background"].iter().all(|k| root.contains_key(*k)) { return Err(bad()); }
    let fill = root["fill"].as_str().ok_or_else(bad)?;
    if !["#FFFFFF", "#000000", "#FF5050", "#FFC44D", "#55A9FF"].contains(&fill) || root["background"].as_bool().is_none() { return Err(bad()); }
    let create = root["create"].as_object().ok_or_else(bad)?;
    let required = ["text", "newClip", "time", "seconds", "track", "size", "font", "fontStyle", "position"];
    if !required.iter().all(|k| create.contains_key(*k)) ||
        create.keys().any(|k| !required.contains(&k.as_str()) && k != "box" && k != "vertical") { return Err(bad()); }
    let text = create["text"].as_str().ok_or_else(bad)?;
    if text.trim().is_empty() || text.len() > 2048 || text.chars().filter(|c| *c == '\n').count() >= 8 ||
        text.chars().any(|c| c == '\u{7f}' || (c < ' ' && c != '\n' && c != '\t')) { return Err(bad()); }
    if create["newClip"].as_bool() != Some(true) || create["font"].as_str() != Some("Inter") ||
        !["Regular", "Medium", "SemiBold", "Bold", "Italic"].contains(&create["fontStyle"].as_str().unwrap_or("")) ||
        !create["time"].as_i64().is_some_and(|t| (0..=i64::MAX / 4).contains(&t)) ||
        !create["track"].as_u64().is_some_and(|t| t <= 100) ||
        !create["size"].as_u64().is_some_and(|n| (8..=256).contains(&n)) ||
        !create["seconds"].as_f64().is_some_and(|n| n.is_finite() && (0.01..=300.0).contains(&n)) { return Err(bad()); }
    let pair = |value: &Value, min: i64| value.as_array().is_some_and(|a| a.len() == 2 && a.iter().all(|v| v.as_i64().is_some_and(|n| (min..=32768).contains(&n))));
    if !pair(&create["position"], 0) || create.get("box").is_some_and(|v| !pair(v, 1)) ||
        create.get("vertical").is_some_and(|v| v.as_bool() != Some(true)) ||
        (create.contains_key("box") && create.get("vertical").is_some()) { return Err(bad()); }
    Ok(())
}

/// Apply FilmCraft Android's two-frame split margin to every clip Razor will actually cut.
/// Raw track-wide commands and linked selections share the same rule as reviewed drafts.
fn validate_razor(s: &Session, params: &Value) -> filmcraft_engine::Result<()> {
    let invalid = || EngineError::Other("Move the playhead at least two frames inside every affected clip to split it.".into());
    let object = params.as_object().ok_or_else(invalid)?;
    // The UI submits a settled tick. Do not guess how to resolve alternative time formats.
    if ["frame", "seconds", "timecode"].iter().any(|key| object.contains_key(*key)) { return Err(invalid()); }
    let time = match object.get("time") {
        Some(value) => value.as_i64().filter(|time| *time >= 0).ok_or_else(invalid)?,
        None => s.playhead().0,
    };
    let sequence = s.active_sequence().ok_or_else(invalid)?;
    let rate = sequence.settings.frame_rate;
    if rate.num <= 0 || rate.den <= 0 || time < 0 || rate.snap(Tick(time)).0 != time { return Err(invalid()); }
    let margin = rate.frame_duration().0.checked_mul(2).filter(|value| *value > 0).ok_or_else(invalid)?;
    let selected = match object.get("clip") {
        None | Some(Value::Null) => None,
        Some(value) => Some(ClipId(value.as_u64().ok_or_else(invalid)?)),
    };
    let track_id = match object.get("track") {
        None | Some(Value::Null) => None,
        Some(value) => {
            let track = if let Some(id) = value.as_u64() {
                sequence.all_tracks().find(|track| track.id.0 == id)
            } else if let Some(name) = value.as_str() {
                let mut chars = name.chars();
                let tracks = match chars.next() {
                    Some('v' | 'V') => &sequence.video_tracks,
                    Some('a' | 'A') => &sequence.audio_tracks,
                    _ => return Err(invalid()),
                };
                chars.as_str().parse::<usize>().ok().and_then(|index| index.checked_sub(1)).and_then(|index| tracks.get(index))
            } else { None };
            Some(track.ok_or_else(invalid)?.id)
        }
    };
    let targets = selected.map(|clip| filmcraft_engine::commands::with_links(s, &[clip]));
    if let Some(clip) = selected {
        let (track, item) = sequence.find_item(clip).ok_or_else(invalid)?;
        if sequence.track(track).is_none_or(|track| track.locked || track.item_at(Tick(time)).is_none_or(|at| at.id != clip)) ||
            item.start.0 >= time || item.end().0 <= time {
            return Err(invalid());
        }
    }
    let mut cuts = 0;
    for track in sequence.all_tracks() {
        if track.locked || (selected.is_none() && track_id.is_some_and(|id| id != track.id)) { continue; }
        let Some(item) = track.item_at(Tick(time)) else { continue; };
        if targets.as_ref().is_some_and(|ids| !ids.contains(&item.id)) { continue; }
        let start = item.start.0;
        let end = start.checked_add(item.duration.0).ok_or_else(invalid)?;
        if start >= time || time >= end { continue; }
        if time.checked_sub(start).is_none_or(|left| left < margin) || end.checked_sub(time).is_none_or(|right| right < margin) {
            return Err(invalid());
        }
        cuts += 1;
    }
    if cuts == 0 { return Err(invalid()); }
    Ok(())
}

/// Validate a narrowly scoped rolling edit and return the exact required delta in ticks.
/// This intentionally excludes transitions, linked clips and non-Movie sources.
fn validate_roll(s: &Session, p: &Value) -> filmcraft_engine::Result<i64> {
    let bad_roll = || EngineError::Other("The selected cut or its source handles changed. Review the roll again.".into());
    let object = p.as_object().ok_or_else(bad_roll)?;
    if object.len() != 4 || !["left", "right", "deltaFrames", "followLinks"].iter().all(|k| object.contains_key(*k)) ||
        object["followLinks"].as_bool() != Some(false) { return Err(bad_roll()); }
    let left = object["left"].as_u64().filter(|id| *id > 0).ok_or_else(bad_roll)?;
    let right = object["right"].as_u64().filter(|id| *id > 0 && *id != left).ok_or_else(bad_roll)?;
    let frames = object["deltaFrames"].as_i64().filter(|n| (-300..=300).contains(n) && *n != 0).ok_or_else(bad_roll)?;
    if s.state.selection.len() != 1 || s.state.selection[0].0 != left ||
        !s.state.transition_selection.is_empty() || s.state.gap_selection.is_some() { return Err(bad_roll()); }
    let seq = s.active_sequence().ok_or_else(bad_roll)?;
    let mut tracks = seq.video_tracks.iter().filter(|track| track.items.iter().any(|item| item.id.0 == left));
    let track = tracks.next().ok_or_else(bad_roll)?;
    if tracks.next().is_some() || track.locked || !track.enabled || !track.transitions.is_empty() { return Err(bad_roll()); }
    let pos = track.items.iter().position(|item| item.id.0 == left).ok_or_else(bad_roll)?;
    let l = &track.items[pos];
    let r = track.items.get(pos + 1).filter(|item| item.id.0 == right).ok_or_else(bad_roll)?;
    if seq.audio_tracks.iter().chain(seq.video_tracks.iter()).flat_map(|track| &track.items)
        .filter(|item| item.id.0 == left || item.id.0 == right).count() != 2 ||
        !l.enabled || !r.enabled || l.link.is_some() || r.link.is_some() || l.reverse || r.reverse ||
        l.speed != 1.0 || r.speed != 1.0 || l.frame_hold.is_some() || r.frame_hold.is_some() { return Err(bad_roll()); }
    let rate = seq.settings.frame_rate;
    if rate.num < 1 || rate.den < 1 || rate.num > 2_400_000 || rate.den > 10_000 ||
        rate.num < rate.den || rate.num > 240 * rate.den { return Err(bad_roll()); }
    let numerator = 254_016_000_000_i64 * rate.den;
    if numerator % rate.num != 0 { return Err(bad_roll()); }
    let frame = numerator / rate.num;
    let delta = frame.checked_mul(frames).ok_or_else(bad_roll)?;
    let end = l.start.0.checked_add(l.duration.0).filter(|end| l.start.0 >= 0 && l.duration.0 > 0 && *end <= i64::MAX / 4).ok_or_else(bad_roll)?;
    r.start.0.checked_add(r.duration.0).filter(|end| r.start.0 >= 0 && r.duration.0 > 0 && *end <= i64::MAX / 4).ok_or_else(bad_roll)?;
    if r.start.0 != end || l.start.0 % frame != 0 || l.duration.0 % frame != 0 || r.duration.0 % frame != 0 ||
        l.source_in.0 < 0 || r.source_in.0 < 0 || l.source_in.0 % frame != 0 || r.source_in.0 % frame != 0 ||
        s.playhead().0 < l.start.0 || s.playhead().0 >= end { return Err(bad_roll()); }
    let left_source = s.project.item(l.item).filter(|item| item.type_label() == "Movie").ok_or_else(bad_roll)?;
    let right_source = s.project.item(r.item).filter(|item| item.type_label() == "Movie").ok_or_else(bad_roll)?;
    let left_out = l.source_in.0.checked_add(l.duration.0).ok_or_else(bad_roll)?;
    let right_out = r.source_in.0.checked_add(r.duration.0).ok_or_else(bad_roll)?;
    let left_length = left_source.duration().0;
    let right_length = right_source.duration().0;
    if left_out > left_length || right_out > right_length { return Err(bad_roll()); }
    if delta < 0 {
        let shift = delta.checked_neg().ok_or_else(bad_roll)?;
        if shift > l.duration.0 - frame || shift > r.source_in.0 { return Err(bad_roll()); }
    } else if delta > r.duration.0 - frame || delta > left_length - left_out { return Err(bad_roll()); }
    Ok(delta)
}

fn execute_video_draft(s: &mut Session, edit: Edit) -> filmcraft_engine::Result<()> {
    if edit.id == brag::COMMAND { return brag::execute(s, &edit.params); }
    if edit.id == "timeline.razor" { validate_razor(s, &edit.params)?; }
    if edit.id == "timeline.trim" && edit.params["linked"] == true && edit.params["mode"] == "regular" {
        let invalid = || EngineError::Other("Review the linked video and audio trim again.".into());
        let clip = ClipId(edit.params["clip"].as_u64().ok_or_else(invalid)?);
        let partner = trim_audio_partner(s, clip).ok_or_else(invalid)?;
        s.execute(&edit.id, edit.params)?;
        if trim_audio_partner(s, clip) != Some(partner) { return Err(invalid()); }
        return Ok(());
    }
    if edit.id == "timeline.roll" {
        let expected = validate_roll(s, &edit.params)?;
        let left = ClipId(edit.params["left"].as_u64().ok_or_else(|| EngineError::Other("Missing roll target".into()))?);
        let right = ClipId(edit.params["right"].as_u64().ok_or_else(|| EngineError::Other("Missing roll target".into()))?);
        let seq = s.active_sequence().ok_or(EngineError::NoSequence)?;
        let (_, l) = seq.find_item(left).ok_or_else(|| EngineError::Other("Missing roll target".into()))?;
        let (_, r) = seq.find_item(right).ok_or_else(|| EngineError::Other("Missing roll target".into()))?;
        let before = (l.start.0, l.duration.0, l.source_in.0, r.start.0, r.duration.0, r.source_in.0);
        let result = s.execute(&edit.id, edit.params)?;
        if result["delta"].as_i64() != Some(expected) || result["pairs"].as_u64() != Some(1) || result["linked"].as_bool() != Some(false) {
            return Err(EngineError::Other("FilmCraft could not apply the exact reviewed roll.".into()));
        }
        let seq = s.active_sequence().ok_or(EngineError::NoSequence)?;
        let (_, l) = seq.find_item(left).ok_or_else(|| EngineError::Other("The rolled clip disappeared".into()))?;
        let (_, r) = seq.find_item(right).ok_or_else(|| EngineError::Other("The rolled clip disappeared".into()))?;
        if l.start.0 != before.0 || Some(l.duration.0) != before.1.checked_add(expected) || l.source_in.0 != before.2 ||
            Some(r.start.0) != before.3.checked_add(expected) || Some(r.duration.0) != before.4.checked_sub(expected) ||
            Some(r.source_in.0) != before.5.checked_add(expected) {
            return Err(EngineError::Other("FilmCraft's rolled cut differs from the reviewed edit.".into()));
        }
        return Ok(());
    }
    if edit.id != STYLED_TITLE_DRAFT { s.execute(&edit.id, edit.params)?; return Ok(()); }
    validate_styled_title(&edit.params)?;
    let created = s.execute("graphics.newText", edit.params["create"].clone())?;
    let clip = created["clip"].as_u64().filter(|id| *id > 0).ok_or_else(|| EngineError::Other("FilmCraft did not return the new title clip".into()))?;
    if created["layer"].as_u64() != Some(0) { return Err(EngineError::Other("FilmCraft did not return the new title layer".into())); }
    s.execute("graphics.set", json!({"clip":clip,"layer":0,"props":{
        "fill_color":edit.params["fill"], "background":edit.params["background"]
    }}))?;
    Ok(())
}

// `outputExtension` is a bridge-only choice: AAC can be an M4A container or an
// ADTS stream. All other extensions must match the resolved FilmCraft settings.
fn export_options(raw: &str) -> Result<(Value, Option<String>)> {
    if raw.len() > 65_536 { return Err(error("Export settings are too large")); }
    let mut params: Value = serde_json::from_str(raw).map_err(error)?;
    let object = params.as_object_mut().ok_or_else(|| error("Export settings must be an object"))?;
    let extension = match object.remove("outputExtension") {
        None => None,
        Some(Value::String(value)) => Some(value.to_ascii_lowercase()),
        Some(_) => return Err(error("Export outputExtension must be a string")),
    };
    Ok((params, extension))
}

fn export_extension(settings: &filmcraft_engine::export::ExportSettings, requested: Option<&str>) -> Result<&'static str> {
    let default = settings.extension();
    match requested {
        None => Ok(default),
        Some(value) if value == default => Ok(default),
        Some("aac") if settings.format.id() == "aac" => Ok("aac"),
        Some(_) => Err(error("The output extension does not match the export format")),
    }
}

// Adapted from FilmCraft Android's edits.rs at the pinned source revision. The engine remains
// responsible for import, placement, timeline editing, history, and native document persistence.
fn insert_point(s: &Session) -> filmcraft_engine::Result<Tick> {
    let seq = s.active_sequence().ok_or(EngineError::NoSequence)?;
    let playhead = s.playhead();
    let clips = seq.video_tracks.first().map(|t|t.items.as_slice()).unwrap_or_default();
    for clip in clips {
        if playhead == clip.start { return Ok(clip.start); }
        if playhead > clip.start && playhead < clip.end() { return Ok(clip.end()); }
    }
    Ok(clips.last().map(|clip|clip.end()).unwrap_or(Tick::ZERO))
}

fn free_audio_lane(s: &mut Session, start: Tick, end: Tick) -> filmcraft_engine::Result<String> {
    let tracks = &s.active_sequence().ok_or(EngineError::NoSequence)?.audio_tracks;
    if let Some((index, _)) = tracks.iter().enumerate().skip(1).find(|(_,track)|
        track.items.iter().all(|clip|clip.end() <= start || clip.start >= end)) {
        return Ok(format!("A{}",index+1));
    }
    let count=tracks.len();
    s.execute("sequence.addTracks",json!({"video":0,"audio":1usize.saturating_sub(count)+1}))?;
    Ok(format!("A{}",count.max(1)+1))
}

fn free_video_overlay_lane(s: &mut Session, start: Tick, end: Tick) -> filmcraft_engine::Result<String> {
    let tracks = &s.active_sequence().ok_or(EngineError::NoSequence)?.video_tracks;
    if let Some((index, _)) = tracks.iter().enumerate().skip(1).find(|(_, track)|
        track.items.iter().all(|clip| clip.end() <= start || clip.start >= end)) {
        return Ok(format!("V{}", index + 1));
    }
    let count = tracks.len();
    s.execute("sequence.addTracks", json!({"video": 1usize.saturating_sub(count) + 1, "audio": 0}))?;
    Ok(format!("V{}", count.max(1) + 1))
}

fn shift_lane(track:&mut Track, at:Tick, delta:Tick) {
    track.sort();
    let mut previous=Tick::ZERO;
    let mut moved=Vec::new();
    for item in &mut track.items {
        if item.start >= at {
            let next=(item.start+delta).max(previous);
            moved.push((item.id,next-item.start));item.start=next;
        }
        previous=previous.max(item.end());
    }
    for transition in &mut track.transitions {
        if let Some((_,by))=moved.iter().find(|(id,_)|transition.from==Some(*id)||transition.to==Some(*id)) {
            transition.start+=*by;
        }
    }
    track.sort();
}

fn insert_main(s:&mut Session,item:u64,at:Tick)->filmcraft_engine::Result<Value> {
    let before=s.active_sequence().ok_or(EngineError::NoSequence)?.video_tracks.first().map(|t|t.end()).unwrap_or(Tick::ZERO);
    let (lanes,captions)=s.edit_sequence("Ripple",|q,_,_| {
        let mut lanes=Vec::new();
        for track in q.video_tracks.iter_mut().skip(1).chain(q.audio_tracks.iter_mut().skip(1)).filter(|t|t.sync_lock) {
            track.sync_lock=false;lanes.push(track.id);
        }
        let mut captions=Vec::new();
        for track in q.caption_tracks.iter_mut().filter(|t|t.sync_lock){track.sync_lock=false;captions.push(track.id);}
        Ok((lanes,captions))
    })?;
    let result=s.execute("timeline.place",json!({"item":item,"time":at.0,"track":"V1","audioTrack":"A1","insert":true}))?;
    let after=s.active_sequence().ok_or(EngineError::NoSequence)?.video_tracks.first().map(|t|t.end()).unwrap_or(Tick::ZERO);
    let delta=after-before;
    s.edit_sequence("Ripple",|q,_,_| {
        for track in q.video_tracks.iter_mut().chain(q.audio_tracks.iter_mut()).filter(|t|lanes.contains(&t.id)) {
            track.sync_lock=true;if delta!=Tick::ZERO {shift_lane(track,at,delta);}
        }
        for track in q.caption_tracks.iter_mut().filter(|t|captions.contains(&t.id)){track.sync_lock=true;}
        Ok(())
    })?;
    Ok(result)
}

fn first_video_clip(s:&Session, result:&Value)->Option<(u64,Tick)> {
    let sequence=s.active_sequence()?;
    for id in result.get("clips")?.as_array()?.iter().filter_map(Value::as_u64) {
        for track in &sequence.video_tracks {
            if let Some(clip)=track.items.iter().find(|clip|clip.id.0==id) {return Some((id,clip.end()));}
        }
    }
    None
}

impl VideoSession {
    fn preview_inner(&self, commands:String, revision:u64, tick:i64, max_side:u32) -> Result<NativeImage> {
        let base=lock(&self.state);
        if base.revision!=revision { return Err(error("The timeline changed. Review again.")); }
        let mut draft=fork(&base);
        drop(base);
        for edit in video_draft_edits(&commands)? { execute_video_draft(&mut draft, edit).map_err(error)?; }
        frame(&draft,tick,max_side)
    }
    /// Render a revision-bound draft with cooperative cancellation and no partial result.
    fn preview_cancellable_inner(&self, commands:String, revision:u64, tick:i64, max_side:u32, token:Arc<VideoPreviewCancel>) -> Result<NativeImage> {
        token.check()?;
        let base=lock(&self.state);
        if base.revision!=revision { return Err(error("The timeline changed. Review again.")); }
        let mut draft=fork(&base);
        drop(base);
        token.check()?;
        for edit in video_draft_edits(&commands)? {
            token.check()?;
            let result=execute_video_draft(&mut draft, edit);
            token.check()?;
            result.map_err(error)?;
        }
        cancellable_frame(&draft,tick,max_side,&token)
    }
    fn apply_inner(&self, commands:String, revision:u64) -> Result<String> {
        let commands=video_draft_edits(&commands)?;
        if commands.is_empty() { return Err(error("There are no changes to apply")); }
        let mut s=lock(&self.state);
        if s.revision!=revision { return Err(error("The timeline changed. Review again.")); }
        let before_project=s.project.clone();let before_state=s.state.clone();
        let before_history=s.history.clone();let before_revision=s.revision;
        if let Err(e)=s.edit_group("Apply edits",|s| {for edit in commands {execute_video_draft(s, edit)?;}Ok(())}){
            s.project=before_project;s.state=before_state;s.history=before_history;s.revision=before_revision;
            return Err(error(e));
        }
        if let Err(e)=persist(&mut s,&self.root){
            s.project=before_project;s.state=before_state;s.history=before_history;s.revision=before_revision;
            return Err(e);
        }
        Ok(snapshot(&s))
    }
    fn execute_inner(&self,id:String,parameters:String) -> Result<String> {
        if !video_command_allowed(&id){return Err(error("This tool needs a dedicated file or network adapter"));}
        if id == "timeline.roll" { return Err(error("Review the rolling edit before applying it")); }
        let params:Value=serde_json::from_str(&parameters).map_err(error)?;
        let mut s=lock(&self.state);
        if id == "timeline.razor" { validate_razor(&s, &params).map_err(error)?; }
        let (project,state,history,revision)=(s.project.clone(),s.state.clone(),s.history.clone(),s.revision);
        let result=s.execute(&id,params).map_err(error)?;
        if s.is_dirty() {if let Err(e)=persist(&mut s,&self.root){s.project=project;s.state=state;s.history=history;s.revision=revision;return Err(e)}}Ok(result.to_string())
    }
}

#[uniffi::export]
impl VideoSession {
    #[uniffi::constructor]
    pub fn new(directory: String) -> Result<Arc<Self>> {
        let root = root(directory)?;
        let mut state = Session::default();
        let path = root.join("project.fcproj");
        if path.exists() {
            state.execute("file.open",json!({"path":path.to_string_lossy()})).map_err(error)?;
            if state.state.active_sequence.is_none() {
                let id = state.project.items.values().find_map(|i| matches!(i.kind,filmcraft_engine::project::ItemKind::Sequence(_)).then_some(i.id.0));
                if let Some(id)=id { state.execute("sequence.open",json!({"item":id})).map_err(error)?; }
            }
        }
        Ok(Arc::new(Self { root, state: Arc::new(Mutex::new(state)),
            audition_active: Arc::new(std::sync::atomic::AtomicBool::new(false)) }))
    }
    pub fn open(&self, path: String) -> Result<String> {
        let path=contained(&self.root,&path)?;
        let mut next=Session::default();
        next.execute("file.newProject",json!({"name":path.file_stem().unwrap_or_default().to_string_lossy()})).map_err(error)?;
        let imported=next.execute("file.import",json!({"paths":[path.to_string_lossy()]})).map_err(error)?;
        let items=imported.get("items").cloned().unwrap_or(imported);
        next.execute("file.newSequenceFromClip",json!({"items":items})).map_err(error)?;
        persist(&mut next,&self.root)?;
        let view=snapshot(&next);*lock(&self.state)=next;Ok(view)
    }
    pub fn create(&self, parameters: String) -> Result<String> {
        let params:Value=serde_json::from_str(&parameters).map_err(error)?;
        let mut next=Session::default();
        next.execute("file.newProject",json!({"name":"Untitled"})).map_err(error)?;
        next.execute("file.newSequence",params).map_err(error)?;
        persist(&mut next,&self.root)?;let view=snapshot(&next);*lock(&self.state)=next;Ok(view)
    }
    pub fn inspect(&self) -> String { snapshot(&lock(&self.state)) }

    /// Open the selected files only in an unsaved, empty project. The ordinary
    /// revision-bound BRAG preview and apply calls build the entire composition.
    pub fn inspect_demo(&self, paths:Vec<String>, soundtrack:Option<String>, vertical:bool, token:Arc<VideoPreviewCancel>) -> Result<DemoSources> {
        demo::inspect(self, paths, soundtrack, vertical, &token)
    }

    pub fn brag_storyboard(&self, params: String, revision: u64) -> Result<String> {
        if params.len() > 4096 { return Err(error("Launch brief too long")); }
        let params = serde_json::from_str(&params).map_err(error)?;
        let s = lock(&self.state);
        if s.revision != revision { return Err(error("The timeline changed. Review again.")); }
        brag::storyboard(&s, &params).map_err(error)
    }
    pub fn add_media(&self,path:String) -> Result<String> {
        self.add_media_many(vec![path])
    }
    /// Import all items and place them as one native history step, or leave the project untouched.
    pub fn add_media_many(&self,paths:Vec<String>) -> Result<String> {
        if paths.is_empty() || paths.len()>64 {return Err(error("Choose between 1 and 64 media files"));}
        let paths=paths.iter().map(|path|contained(&self.root,path)).collect::<Result<Vec<_>>>()?;
        let mut s=lock(&self.state);
        let before_project=s.project.clone();let before_state=s.state.clone();
        let before_history=s.history.clone();let before_revision=s.revision;
        let grouped=s.edit_group("Add media",|s| {
            let result=s.execute("file.import",json!({"paths":paths.iter().map(|p|p.to_string_lossy()).collect::<Vec<_>>()}))?;
            let items=result["items"].as_array().map(|xs|xs.iter().filter_map(Value::as_u64).collect::<Vec<_>>()).unwrap_or_default();
            if items.len()!=paths.len() || result["errors"].as_array().is_some_and(|errors|!errors.is_empty()) {
                return Err(EngineError::Other(format!("Media import was incomplete: {result}")));
            }
            let mut at=insert_point(s)?;let mut first=None;
            for item in items {
                let (is_audio,duration)=match s.project.item(ItemId(item)).map(|entry|&entry.kind) {
                    Some(ItemKind::Media(m))=>(m.info.video.is_none()&&m.info.audio().is_some(),m.info.duration),
                    _=>return Err(EngineError::Other("Imported item is not media".into())),
                };
                if is_audio {
                    let ph=s.playhead();
                    let end=Tick(ph.0.saturating_add(duration.0.max(1)));
                    let lane=free_audio_lane(s,ph,end)?;
                    let placed=s.execute("timeline.place",json!({"item":item,"time":ph.0,"track":lane,"video":false}))?;
                    if first.is_none(){first=placed["clips"].as_array().and_then(|clips|clips.first()).and_then(Value::as_u64);}
                } else {
                    let placed=insert_main(s,item,at)?;
                    let (clip,end)=first_video_clip(s,&placed).ok_or_else(||EngineError::Other("The imported picture could not be placed".into()))?;
                    if first.is_none(){first=Some(clip);}at=end;
                }
            }
            if let Some(first)=first {s.execute("timeline.select",json!({"clips":[first]}))?;}
            Ok(())
        });
        if let Err(e)=grouped {s.project=before_project;s.state=before_state;s.history=before_history;s.revision=before_revision;return Err(error(e));}
        if let Err(e)=persist(&mut s,&self.root){s.project=before_project;s.state=before_state;s.history=before_history;s.revision=before_revision;return Err(e)}
        Ok(snapshot(&s))
    }
    pub fn commands(&self) -> String {
        let s=lock(&self.state);
        json!(filmcraft_engine::command_specs().iter().map(|c| {
            let reason=(c.enabled)(&s).err();
            let permitted=video_command_allowed(c.id);
            json!({"id":c.id,"label":c.label,"menu":c.menu,"params":c.params,"journal":c.journal,"previewable":c.journal&&previewable(c.id)&&permitted,"enabled":reason.is_none()&&permitted,"disabledReason":if permitted {reason} else {Some("This tool needs a dedicated file or network adapter".into())}})
        }).collect::<Vec<_>>()).to_string()
    }
    pub fn frame(&self, tick:i64, max_side:u32) -> Result<NativeImage> {
        let snapshot=fork(&lock(&self.state));
        frame(&snapshot,tick,max_side)
    }
    /// A read-only clip strip, separate from the composite program monitor and the live mixer.
    pub fn timeline_strip(&self, sequence: u64, revision: u64, clip: u64, token: Arc<VideoPreviewCancel>) -> Result<NativeImage> {
        token.check()?;
        let s = fork(&lock(&self.state));
        if s.revision != revision || s.state.active_sequence != Some(ItemId(sequence)) {
            return Err(error("Timeline changed"));
        }
        let result = filmcraft_media::cancel::with_cancel(&token.flag, ||
            timeline::strip(&s, ItemId(sequence), ClipId(clip), &token));
        token.check()?;
        result
    }
    /// Render the active video frame at `tick` and pad to 2048×2048 gray canvas for Unlimited-SVG.
    pub fn prepare_frame_for_svg(&self, tick: i64) -> Result<PreparedSvgInput> {
        let img = {
            let snapshot = fork(&lock(&self.state));
            frame(&snapshot, tick, 2048)?
        };
        photo_svg::pad_rgba_for_model(
            &img.bytes,
            img.width,
            img.height,
            4,
            0.0,
            0.0,
            img.width as f64,
            img.height as f64,
            img.width as f64,
            img.height as f64,
        )
    }
    /// Import a transparent still (such as a rasterized SVG overlay) onto an upper video track (`V2+`)
    /// at the given playhead tick as one undoable edit.
    pub fn add_overlay_media(&self, path: String, tick: i64) -> Result<String> {
        let path = contained(&self.root, &path)?;
        let mut s = lock(&self.state);
        let before_project = s.project.clone();
        let before_state = s.state.clone();
        let before_history = s.history.clone();
        let before_revision = s.revision;
        let grouped = s.edit_group("Add vector overlay", |s| {
            let result = s.execute("file.import", json!({"paths": [path.to_string_lossy()]}))?;
            let item = result["items"]
                .as_array()
                .and_then(|xs| xs.first())
                .and_then(Value::as_u64)
                .ok_or_else(|| EngineError::Other("Overlay image could not be imported".into()))?;
            let duration = match s.project.item(ItemId(item)).map(|entry| &entry.kind) {
                Some(ItemKind::Media(m)) => m.info.duration,
                _ => return Err(EngineError::Other("Imported overlay is not media".into())),
            };
            let at = Tick(tick.max(0));
            let end = Tick(at.0.saturating_add(duration.0.max(1)));
            let lane = free_video_overlay_lane(s, at, end)?;
            let placed = s.execute("timeline.place", json!({"item": item, "time": at.0, "track": lane, "audio": false}))?;
            if let Some(clip) = placed["clips"].as_array().and_then(|clips| clips.first()).and_then(Value::as_u64) {
                s.execute("timeline.select", json!({"clips": [clip]}))?;
            }
            Ok(())
        });
        if let Err(e) = grouped {
            s.project = before_project;
            s.state = before_state;
            s.history = before_history;
            s.revision = before_revision;
            return Err(error(e));
        }
        if let Err(e) = persist(&mut s, &self.root) {
            s.project = before_project;
            s.state = before_state;
            s.history = before_history;
            s.revision = before_revision;
            return Err(e);
        }
        Ok(snapshot(&s))
    }
    /// Render one committed frame, cooperating with FilmCraft decoders that poll cancellation.
    pub fn frame_cancellable(&self, tick:i64, max_side:u32, token:Arc<VideoPreviewCancel>) -> Result<NativeImage> {
        token.check()?;
        let snapshot=fork(&lock(&self.state));
        token.check()?;
        cancellable_frame(&snapshot,tick,max_side,&token)
    }
    /// Native stereo mix, interleaved float32 little-endian for Android AudioTrack.
    pub fn mix(&self,start:i64,frames:u32) -> Result<Vec<u8>> {
        let s=lock(&self.state);let id=s.state.active_sequence.ok_or_else(||error("Open a sequence first"))?;
        let frames=frames.clamp(1,48000) as usize;
        let project=s.project.clone();let previews=s.previews.clone();
        let provider=s.media.provider(project.clone(),s.services.clone());
        drop(s);
        let audio=previews.mix(&project,id,start.max(0),frames,&provider);
        let left=audio.channels.first();let right=audio.channels.get(1).or(left);
        let mut bytes=Vec::with_capacity(frames*8);
        for i in 0..frames {for channel in [left,right] {bytes.extend_from_slice(&channel.and_then(|c|c.get(i)).copied().unwrap_or(0.0).to_le_bytes());}}
        Ok(bytes)
    }
    /// Preview one scoped audio-gain draft without mutating the committed timeline.
    pub fn preview_gain_audio(&self,commands:String,revision:u64,start_sample:i64,frames:u32) -> Result<NativeAudioPreview> {
        audio_preview::preview_gain_audio(self,&commands,revision,start_sample,frames)
    }
    /// Create one isolated, bounded gain audition. The caller must close it after use.
    pub fn gain_audition(&self, commands:String, revision:u64, start_sample:i64, end_sample:i64) -> Result<Arc<NativeGainAudition>> {
        gain_audition::create(self, &commands, revision, start_sample, end_sample)
    }
    pub fn preview(&self, commands:String, revision:u64, tick:i64, max_side:u32) -> Result<NativeImage> {
        ledger::logged("video", "preview", ledger::ids(&commands), || Some(lock(&self.state).revision),
            || self.preview_inner(commands, revision, tick, max_side))
    }
    /// Render a revision-bound draft with cooperative cancellation and no partial result.
    pub fn preview_cancellable(&self, commands:String, revision:u64, tick:i64, max_side:u32, token:Arc<VideoPreviewCancel>) -> Result<NativeImage> {
        ledger::logged("video", "preview", ledger::ids(&commands), || Some(lock(&self.state).revision),
            || self.preview_cancellable_inner(commands, revision, tick, max_side, token))
    }
    pub fn apply(&self, commands:String, revision:u64) -> Result<String> {
        ledger::logged("video", "apply", ledger::ids(&commands), || Some(lock(&self.state).revision),
            || self.apply_inner(commands, revision))
    }
    pub fn execute(&self,id:String,parameters:String) -> Result<String> {
        ledger::logged("video", "execute", vec![id.clone()], || Some(lock(&self.state).revision),
            || self.execute_inner(id, parameters))
    }
    /// Resolve FilmCraft's actual single-file output type without creating a file or starting a job.
    /// The caller stages a fresh file with this extension and passes the same options to `export`.
    pub fn resolve_export(&self,options:String) -> Result<String> {
        let (mut params,requested)=export_options(&options)?;
        // Do not resolve arbitrary caller-supplied filesystem paths or leak a default home path.
        params["path"]=json!(self.root.join("__hearth_export_probe__").to_string_lossy());
        let mut session=lock(&self.state);
        let (_,settings)=filmcraft_engine::export_tools::settings_from_params(&session,&params,"export.resolve").map_err(error)?;
        if settings.format.is_image_sequence() || settings.format.id()=="mxf-opatom" || settings.caption_sidecar.is_some() {
            return Err(error("This export produces multiple files and needs a multi-file destination"));
        }
        // Use the engine's own range/sequence/settings resolution, without writing or exporting.
        session.execute("export.resolve",params).map_err(error)?;
        let extension=export_extension(&settings,requested.as_deref())?;
        let mime=match extension {
            "mp4"=>"video/mp4", "mov"=>"video/quicktime", "mxf"=>"application/mxf",
            "gif"=>"image/gif", "wav"=>"audio/wav", "aif"=>"audio/aiff",
            "m4a"=>"audio/mp4", "aac"=>"audio/aac", "flac"=>"audio/flac", _=>"application/octet-stream",
        };
        Ok(json!({"format":settings.format.id(),"extension":extension,"mimeType":mime}).to_string())
    }
    pub fn export(&self,path:String,options:String) -> Result<String> {
        let candidate=PathBuf::from(&path);
        let candidate=if candidate.is_absolute(){candidate}else{self.root.join(candidate)};
        if std::fs::symlink_metadata(&candidate).is_ok_and(|metadata| metadata.file_type().is_symlink()) {
            return Err(error("Export requires a new file, not a symbolic link"));
        }
        let target=contained(&self.root,&path)?;
        let (mut params,requested)=export_options(&options)?;
        params["path"]=json!(target.to_string_lossy());
        let exports = self.root.join("exports").canonicalize().map_err(error)?;
        if !target.starts_with(&exports) || target.exists() {return Err(error("Export requires a new file inside the project's export staging folder"));}
        let mut session=lock(&self.state);
        // Resolve native defaults, presets, nested settings and flat overrides before deciding
        // whether one output file is sufficient. The Android publisher currently delivers one.
        let (_,settings)=filmcraft_engine::export_tools::settings_from_params(&session,&params,"file.exportMedia").map_err(error)?;
        if settings.format.is_image_sequence() || settings.format.id()=="mxf-opatom" || settings.caption_sidecar.is_some() {
            return Err(error("This export produces multiple files and needs a multi-file destination"));
        }
        let extension=export_extension(&settings,requested.as_deref())?;
        if !target.extension().and_then(|value|value.to_str()).is_some_and(|value|value.eq_ignore_ascii_case(extension)) {
            return Err(error(format!("The staged export filename must end in .{extension}")));
        }
        session.execute("file.exportMedia",params).map(|v|v.to_string()).map_err(error)
    }

    /// Asynchronous export with a typed start outcome. FFI errors, panics and malformed successful
    /// results remain unknown because a writer might already exist. This deliberately calls the
    /// pinned engine's export implementation directly: Session::execute catches command panics and
    /// converts them into ordinary errors, losing the distinction needed for safe teardown.
    pub fn start_export(&self,path:String,options:String) -> String {
        let result=std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| -> Result<Value> {
            let candidate=PathBuf::from(&path);
            let candidate=if candidate.is_absolute(){candidate}else{self.root.join(candidate)};
            if std::fs::symlink_metadata(&candidate).is_ok_and(|metadata| metadata.file_type().is_symlink()) {
                return Err(error("Export requires a new file, not a symbolic link"));
            }
            let target=contained(&self.root,&path)?;
            let (mut params,requested)=export_options(&options)?;
            params["path"]=json!(target.to_string_lossy());
            // wait=false is essential: in the pinned native engine an ordinary error from the
            // asynchronous export_media path occurs before a worker has successfully started.
            params["wait"]=json!(false);
            let exports=self.root.join("exports").canonicalize().map_err(error)?;
            if !target.starts_with(&exports) || target.exists() {
                return Err(error("Export requires a new file inside the project's export staging folder"));
            }
            let mut session=lock(&self.state);
            let (_,settings)=filmcraft_engine::export_tools::settings_from_params(&session,&params,"file.exportMedia").map_err(error)?;
            if settings.format.is_image_sequence() || settings.format.id()=="mxf-opatom" || settings.caption_sidecar.is_some() {
                return Err(error("This export produces multiple files and needs a multi-file destination"));
            }
            let extension=export_extension(&settings,requested.as_deref())?;
            if !target.extension().and_then(|value|value.to_str()).is_some_and(|value|value.eq_ignore_ascii_case(extension)) {
                return Err(error(format!("The staged export filename must end in .{extension}")));
            }
            filmcraft_engine::export_tools::export_media(&mut session,&params).map_err(error)
        }));
        match result {
            Ok(Ok(value)) => match value.get("job").and_then(Value::as_u64).filter(|job|*job>0) {
                Some(job) => json!({"version":1,"state":"started","job":job}).to_string(),
                None => json!({"version":1,"state":"unknown","message":"Native export returned no valid job ID"}).to_string(),
            },
            Ok(Err(failure)) => json!({"version":1,"state":"rejected","message":failure.to_string()}).to_string(),
            Err(_) => json!({"version":1,"state":"unknown","message":"Native export start panicked"}).to_string(),
        }
    }
}

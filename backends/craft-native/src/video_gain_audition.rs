//! A bounded, isolated FilmCraft gain, fade, track mute or solo draft.
use super::*;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Weak;
use filmcraft_engine::project::{ClipId, Project};

/// The slot is shared with the owning video session and released even if setup fails.
struct Permit(Arc<AtomicBool>);
impl Drop for Permit {
    fn drop(&mut self) { self.0.store(false, Ordering::Release); }
}

struct Draft {
    session: Session,
    committed_project: Arc<Project>,
    revision: u64,
    selection: Vec<ClipId>,
    linked_selection: bool,
    sequence: ItemId,
    rate: u32,
    cursor: i64,
    end: i64,
}

/// Holds one draft for up to ten seconds of sequential stereo PCM. It does not retain the
/// live session: closing the VideoSession invalidates the weak reference. An explicit stop
/// releases its native resources promptly; dropping the object does the same.
#[derive(uniffi::Object)]
pub struct NativeGainAudition {
    live: Weak<Mutex<Session>>,
    draft: Mutex<Option<Draft>>,
    permit: Mutex<Option<Permit>>,
}

pub(super) fn create(
    video: &VideoSession, commands: &str, revision: u64, start: i64, end: i64,
) -> Result<Arc<NativeGainAudition>> {
    let edit = audio_preview::one_audio_edit(commands)?;
    if video.audition_active.compare_exchange(false, true, Ordering::AcqRel, Ordering::Acquire).is_err() {
        return Err(error("Close the previous audio audition first"));
    }
    let permit = Permit(video.audition_active.clone());
    let base = lock(&video.state);
    if base.revision != revision { return Err(error("The timeline changed. Review again.")); }
    let rate = audio_preview::validate_audio_edit(&base, &edit)?;
    let duration = end.checked_sub(start).ok_or_else(|| error("Invalid audition range"))?;
    let maximum_sample = Tick(i64::MAX).to_units_floor(rate as i64);
    if start < 0 || duration <= 0 || duration > i64::from(rate) * 10 || end > maximum_sample {
        return Err(error("Choose an audition range of at most ten seconds"));
    }
    let committed_project = base.project.clone();
    let sequence = base.state.active_sequence.ok_or_else(|| error("Open a sequence first"))?;
    let selection = base.state.selection.clone();
    let linked_selection = base.state.linked_selection;
    let mut draft = fork(&base);
    drop(base);
    draft.previews = Arc::new(filmcraft_engine::previews::PreviewStore::default());
    audio_preview::apply_audio_edit(&mut draft, edit)?;
    let audition = Arc::new(NativeGainAudition {
        live: Arc::downgrade(&video.state),
        draft: Mutex::new(Some(Draft {
            session: draft, committed_project, revision, selection, linked_selection, sequence,
            rate, cursor: start, end,
        })),
        permit: Mutex::new(Some(permit)),
    });
    // The committed project may have changed while the draft was being prepared.
    {
        let guard = lock(&audition.draft);
        audition.require_current(guard.as_ref().unwrap())?;
    }
    Ok(audition)
}

impl NativeGainAudition {
    fn require_current(&self, draft: &Draft) -> Result<()> {
        let live = self.live.upgrade().ok_or_else(|| error("The video session was closed"))?;
        let now = lock(&live);
        if now.revision != draft.revision || !Arc::ptr_eq(&now.project, &draft.committed_project) ||
            now.state.selection != draft.selection || now.state.linked_selection != draft.linked_selection ||
            now.state.active_sequence != Some(draft.sequence) {
            return Err(error("The timeline or selected target changed. Review again."));
        }
        Ok(())
    }
}

#[uniffi::export]
impl NativeGainAudition {
    /// Mix the next block in sequence-rate samples. Stale or missing media fails closed.
    pub fn mix_next(&self, frames: u32) -> Result<NativeAudioPreview> {
        let mut guard = lock(&self.draft);
        let draft = guard.as_mut().ok_or_else(|| error("The audio audition is closed"))?;
        if frames == 0 || frames > draft.rate.min(48_000) ||
            draft.cursor.checked_add(i64::from(frames)).is_none_or(|end| end > draft.end) {
            return Err(error("Invalid audition block"));
        }
        self.require_current(draft)?;
        let project = draft.session.project.clone();
        let provider = draft.session.media.provider(project.clone(), draft.session.services.clone()).recording();
        let audio = draft.session.previews.mix(&project, draft.sequence, draft.cursor, frames as usize, &provider);
        if !provider.offline_used().is_empty() {
            return Err(error("Audition media is missing or unreadable; relink it first"));
        }
        if audio.sample_rate != draft.rate { return Err(error("The audio sample rate changed")); }
        let mut bytes = Vec::with_capacity(frames as usize * 8);
        for index in 0..frames as usize {
            for channel in 0..2 {
                let sample = *audio.channels.get(channel).and_then(|data| data.get(index))
                    .ok_or_else(|| error("The mixer returned incomplete audio"))?;
                if !sample.is_finite() { return Err(error("The mixer returned invalid audio")); }
                bytes.extend_from_slice(&sample.to_le_bytes());
            }
        }
        self.require_current(draft)?;
        draft.cursor += i64::from(frames);
        Ok(NativeAudioPreview { sample_rate: draft.rate, channels: 2, frames, encoding: "f32le".into(), bytes })
    }

    pub fn stop(&self) {
        *lock(&self.draft) = None;
        *lock(&self.permit) = None;
    }
}

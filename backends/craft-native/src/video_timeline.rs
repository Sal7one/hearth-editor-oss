use super::*;
use filmcraft_engine::render;

const COLUMNS: usize = 96;
const HEIGHT: usize = 48;
const MAX_WINDOW: i64 = 2048;

pub(super) fn strip(
    s: &Session,
    sequence: ItemId,
    clip: ClipId,
    token: &VideoPreviewCancel,
) -> Result<NativeImage> {
    let seq = s
        .active_sequence()
        .ok_or_else(|| error("Missing timeline"))?;
    let (track, item) = seq.find_item(clip).ok_or_else(|| error("Missing clip"))?;
    if item.start.0 < 0
        || item.duration.0 <= 0
        || item.start.0.checked_add(item.duration.0).is_none()
    {
        return Err(error("Invalid clip span"));
    }
    // Don't seek playback's decoder away from the playhead.
    let sources = s
        .media
        .full_res_provider(s.project.clone(), s.services.clone())
        .own_sources()
        .recording();
    let image = if seq.audio_tracks.iter().any(|t| t.id == track) {
        let rate = seq.settings.sample_rate;
        if !(8_000..=192_000).contains(&rate) {
            return Err(error("Invalid audio rate"));
        }
        let start = item.start.to_units_floor(rate as i64);
        let end = item.end().to_units_floor(rate as i64);
        if end <= start {
            return Err(error("Empty audio clip"));
        }
        // Continuous coverage for short clips. Limit decoder work on long media by sampling
        // the centre of each time bucket. The signal is after clip gain, before track mute.
        let boundary =
            |i: usize| start + (((end - start) as i128 * i as i128) / COLUMNS as i128) as i64;
        let mut bytes = vec![0; COLUMNS * HEIGHT * 4];
        for x in 0..COLUMNS {
            token.check()?;
            let a = boundary(x);
            let span = (boundary(x + 1) - a).max(1);
            let len = span.min(MAX_WINDOW);
            let signal = render::audio::clip_signal(
                item,
                a + (span - len) / 2,
                len as usize,
                rate,
                &sources,
            )
            .ok_or_else(|| error("Clip has no audio signal"))?;
            let peak = signal.iter().flatten().fold(0f32, |p, v| p.max(v.abs()));
            let height = (peak.min(1.0).sqrt() * (HEIGHT / 2) as f32).round() as usize;
            for y in HEIGHT / 2 - height..HEIGHT / 2 + height {
                let offset = (y * COLUMNS + x) * 4;
                bytes[offset..offset + 4].copy_from_slice(&[97, 221, 200, 255]);
            }
        }
        NativeImage {
            width: COLUMNS as u32,
            height: HEIGHT as u32,
            encoding: "rgba8".into(),
            bytes,
        }
    } else if seq.video_tracks.iter().any(|t| t.id == track) {
        let longest = seq.settings.width.max(seq.settings.height).max(1);
        let opts = render::RenderOptions {
            scale: (112.0 / longest as f32).min(1.0),
            ..Default::default()
        };
        let (w, h) = render::output_size(seq, opts.scale);
        let mut bytes = vec![0; 3 * w * h * 4];
        let step = seq.settings.frame_rate.frame_duration().0.max(1);
        let last = (item.duration.0 - 1) / step;
        for (index, frame) in [0, last / 2, last].into_iter().enumerate() {
            token.check()?;
            let tick = Tick(item.start.0 + frame * step);
            let picture = render::render_clip(&s.project, sequence, clip, tick, opts, &sources)
                .ok_or_else(|| error("Clip frame unavailable"))?;
            if (picture.w, picture.h) != (w, h) {
                return Err(error("Unexpected clip size"));
            }
            for (row, pixels) in picture.over_black_rgba8().chunks_exact(w * 4).enumerate() {
                let offset = (3 * row + index) * w * 4;
                bytes[offset..offset + w * 4].copy_from_slice(pixels);
            }
        }
        NativeImage {
            width: (w * 3) as u32,
            height: h as u32,
            encoding: "rgba8".into(),
            bytes,
        }
    } else {
        return Err(error("Unsupported track"));
    };
    if !sources.offline_used().is_empty() {
        return Err(error("Timeline media offline"));
    }
    Ok(image)
}

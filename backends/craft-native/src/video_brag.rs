//! Hearth's native adaptation of BRAG's launch storyboard. See docs/backends/BRAG.md.
use super::*;
use filmcraft_engine::Result as FilmResult;
use serde::Deserialize;

pub(super) const COMMAND: &str = "hearth.video.brag";
const SECOND: i64 = 254_016_000_000;

#[derive(Deserialize)]
#[serde(rename_all = "kebab-case")]
enum Style {
    Polished,
    Cinematic,
    AppStore,
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct Brief {
    sequence: u64,
    style: Style,
    beats: [String; 5],
    demo: Option<demo::Direction>,
}

struct Layout {
    bounds: [i64; 6],
    frame: i64,
    track: usize,
    width: u32,
    height: u32,
}

fn invalid(msg: &str) -> EngineError {
    EngineError::Other(msg.into())
}

fn layout(s: &Session, b: &Brief) -> FilmResult<Layout> {
    if s.state.active_sequence != Some(ItemId(b.sequence)) {
        return Err(invalid("The launch sequence changed. Review again."));
    }
    let seq = s.active_sequence().ok_or(EngineError::NoSequence)?;
    let v1 = seq
        .video_tracks
        .first()
        .filter(|v| v.enabled)
        .ok_or_else(|| invalid("Enable V1 for the launch video."))?;
    let frame = seq.settings.frame_rate.frame_duration().0;
    let (width, height) = (seq.settings.width, seq.settings.height);
    if frame <= 0
        || frame > SECOND / 5
        || width < 64
        || height < 48
        || seq.video_tracks.len() >= 100
    {
        return Err(invalid(
            "Unsupported launch sequence dimensions, tracks or frame rate.",
        ));
    }
    let bounds = if let Some(d) = &b.demo {
        demo::cuts(
            s,
            d,
            match b.style {
                Style::Polished => "polished",
                Style::Cinematic => "cinematic",
                Style::AppStore => "app-store",
            },
        )?
    } else {
        // Work in whole frames. Stop at the first gap or disabled clip. Leave the tail untouched.
        let mut end = 0;
        let mut cuts = Vec::new();
        for clip in &v1.items {
            if !clip.enabled || clip.start.0 != end || clip.duration.0 <= 0 {
                break;
            }
            end = end
                .checked_add(clip.duration.0)
                .ok_or_else(|| invalid("Invalid source span"))?;
            if end >= 20 * SECOND {
                break;
            }
            if end % frame == 0 {
                cuts.push(end / frame);
            }
        }
        let total = end.min(20 * SECOND) / frame;
        let minimum = (6 * SECOND / 5 + frame - 1) / frame;
        if total < minimum * 5 || total * frame < 7 * SECOND {
            return Err(invalid(
                "Start V1 with at least seven seconds of continuous footage.",
            ));
        }
        let rhythm = match b.style {
            Style::Polished => [15, 34, 56, 79],
            Style::Cinematic => [18, 40, 60, 80],
            Style::AppStore => [14, 30, 55, 80],
        };
        let mut bounds = [0i64; 6];
        bounds[5] = total * frame;
        for (i, percent) in rhythm.into_iter().enumerate() {
            let low = bounds[i] / frame + minimum;
            let high = total - minimum * (4 - i as i64);
            let target = (total * percent / 100).clamp(low, high);
            let split = cuts
                .iter()
                .copied()
                .filter(|cut| {
                    (low..=high).contains(cut) && (cut - target).abs() <= SECOND / 2 / frame
                })
                .min_by_key(|cut| (cut - target).abs())
                .unwrap_or(target);
            bounds[i + 1] = split * frame;
        }
        bounds
    };
    for (i, line) in b.beats.iter().enumerate() {
        let words = line.split_whitespace().count();
        if words == 0
            || line.chars().count() > 48
            || line.trim() != line
            || line
                .chars()
                .any(|c| c.is_control() || matches!(c, '|' | '\u{2028}' | '\u{2029}'))
        {
            return Err(invalid("Use one short line per launch scene."));
        }
        if words as i64 * 3 * SECOND / 10 > bounds[i + 1] - bounds[i] {
            return Err(invalid(&format!(
                "Shorten scene {} or add more footage for reading time.",
                i + 1
            )));
        }
    }
    Ok(Layout {
        bounds,
        frame,
        track: if b.demo.is_some() {
            seq.video_tracks.len().max(5)
        } else {
            seq.video_tracks.len()
        },
        width,
        height,
    })
}

fn parse(params: &Value) -> FilmResult<Brief> {
    serde_json::from_value(params.clone()).map_err(|_| invalid("Invalid BRAG storyboard"))
}

pub(super) fn storyboard(s: &Session, params: &Value) -> FilmResult<String> {
    let l = layout(s, &parse(params)?)?;
    let cues: Vec<_> = l
        .bounds
        .windows(2)
        .map(|p| {
            let middle = p[0] + ((p[1] - p[0]) / l.frame / 2) * l.frame;
            json!({"start":p[0], "end":p[1], "review":middle})
        })
        .collect();
    Ok(json!(cues).to_string())
}

pub(super) fn execute(s: &mut Session, params: &Value) -> FilmResult<()> {
    let brief = parse(params)?;
    let l = layout(s, &brief)?;
    let (w, h) = (l.width as f64, l.height as f64);
    let (ink, accent, scale, y, weight) = match brief.style {
        Style::Polished => ("#101422", "#99F6E4", 96, 0.64, "SemiBold"),
        Style::Cinematic => ("#110F0E", "#FFD997", 104, 0.68, "Medium"),
        Style::AppStore => ("#091F47", "#FFE46A", 89, 0.12, "Bold"),
    };
    let is_demo = brief.demo.is_some();
    let accent = if let Some(d) = &brief.demo {
        demo::compose(s, d, l.bounds, ink)?;
        d.accent.as_str()
    } else {
        accent
    };
    s.execute("sequence.addTracks", json!({"video":1,"audio":0}))?;
    for (i, line) in brief.beats.iter().enumerate() {
        let start = l.bounds[i];
        let end = l.bounds[i + 1];
        let span = end - start;
        let hero = if is_demo {
            i == 0 || i == 4
        } else {
            i == 1 || i == 4
        };
        let font = (h * if hero { 0.125 } else { 0.083 })
            .min(w * 0.112)
            .min(1800.0);
        let top = if is_demo {
            0.10
        } else if hero {
            0.50
        } else {
            y
        };
        // newText requires seconds at its public API. Never take the resulting span on trust.
        // Compare its actual start and end against the integer-frame contract before styling.
        let result = s.execute(
            "graphics.newText",
            json!({
                "text":line,"newClip":true,"time":start,"seconds":span as f64/SECOND as f64,
                "track":l.track,"font":"Inter","fontStyle":if hero {"Bold"} else {weight},
                "size":font,"position":[w*0.50,h*top]
            }),
        )?;
        let id = result["clip"]
            .as_u64()
            .ok_or_else(|| invalid("Missing launch title"))?;
        let seq = s.active_sequence().ok_or(EngineError::NoSequence)?;
        let valid = seq.video_tracks.get(l.track).is_some_and(|t| {
            t.enabled
                && !t.locked
                && t.items
                    .iter()
                    .any(|c| c.id == ClipId(id) && c.start.0 == start && c.end().0 == end)
        });
        if !valid || result["layer"].as_u64() != Some(0) {
            return Err(invalid("The title did not fit the reviewed frame range."));
        }
        // Point text keeps the plate tight. Fit against FilmCraft's actual shaped glyphs,
        // including fallback fonts, before recording any animation.
        s.execute(
            "graphics.set",
            json!({"clip":id,"layer":0,"props":{"align":"center"}}),
        )?;
        let mut size = font;
        let mut wrapped = false;
        let mut center = None;
        for _ in 0..4 {
            let list = s.execute("graphics.list", json!({"clip":id}))?;
            let bounds: [f64; 4] = serde_json::from_value(list["layers"][0]["localBounds"].clone())
                .map_err(|_| invalid("Missing launch text bounds"))?;
            let [x0, y0, x1, y1] = bounds;
            let (tw, th) = (x1 - x0, y1 - y0);
            if tw <= 0.0 || th <= 0.0 {
                return Err(invalid("The launch title has no visible text."));
            }
            let fit = (w * 0.80 / tw).min(h * if is_demo { 0.084 } else { 0.24 } / th);
            if fit >= 1.0 {
                let cy = if is_demo {
                    h * top
                } else {
                    (h * top).clamp(th / 2.0 + h * 0.08, h * 0.92 - th / 2.0)
                };
                center = Some([w * 0.50 - (x0 + x1) / 2.0, cy - (y0 + y1) / 2.0]);
                break;
            }
            if !wrapped && tw > w * if is_demo { 1.65 } else { 0.87 } {
                wrapped = true;
                if let Some((at, _)) = line
                    .match_indices(' ')
                    .min_by_key(|(i, _)| i.abs_diff(line.len() / 2))
                {
                    let text = format!("{}\n{}", line[..at].trim_end(), line[at..].trim_start());
                    s.execute(
                        "graphics.set",
                        json!({"clip":id,"layer":0,"props":{"text":text}}),
                    )?;
                    continue;
                }
            }
            size *= fit * 0.97;
            if size < 1.0 {
                break;
            }
            s.execute(
                "graphics.set",
                json!({"clip":id,"layer":0,"props":{"size":size}}),
            )?;
        }
        let position = center.ok_or_else(|| invalid("Shorten the title to fit this sequence."))?;
        let invert = !is_demo && hero && matches!(brief.style, Style::AppStore);
        s.execute(
            "graphics.set",
            json!({"clip":id,"layer":0,"props":{
                "position":position,
                "fill_color":if invert {ink} else if hero {accent} else {"#FFFFFF"},"background":!is_demo,
                "background_color":if invert {accent} else {ink},"background_opacity":98,
                "background_size":size*0.23,"background_radius":size*0.19
            }}),
        )?;
        if is_demo && i == 4 {
            // Let the final product name come forward as the interface recedes.
            for (at, y) in [
                (start + 10 * l.frame, h * 0.5),
                (start + 24 * l.frame, h * 0.90),
            ] {
                s.execute("effects.setParam",json!({"clip":id,"effect":"motion","param":"position","time":at,"value":[w*0.5,y],"keyframe":true}))?;
            }
        }
        let ease = ((SECOND / 4 / l.frame).max(1)).min(span / l.frame / 3) * l.frame;
        for (effect, param, tick, value) in [
            ("motion", "scale", start, scale),
            ("motion", "scale", start + ease, 100),
            ("opacity", "opacity", start, 18),
            ("opacity", "opacity", start + ease, 100),
            ("opacity", "opacity", end - ease - l.frame, 100),
            (
                "opacity",
                "opacity",
                end - l.frame,
                if is_demo && i == 4 { 100 } else { 15 },
            ),
        ] {
            s.execute(
                "effects.setParam",
                json!({"clip":id,"effect":effect,"param":param,
                "time":tick,"value":value,"keyframe":true}),
            )?;
        }
    }
    Ok(())
}

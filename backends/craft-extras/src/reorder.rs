//! Move FilmCraft effect instances without rebuilding them from the lossy inspector view.
//! Indices include intrinsic effects and name the source and final position in the native stack.

use serde_json::Value;

// Keep in sync with craftRemovableVideoEffects. Never move a graphic layer, intrinsic,
// audio effect or an unknown future FilmCraft entry, even as an intervening effect.
const MOVABLE: &[&str] = &[
    "alpha_adjust",
    "alpha_glow",
    "asc_cdl",
    "auto_align",
    "auto_reframe",
    "basic_3d",
    "bevel_alpha",
    "black_white",
    "block_dissolve",
    "bokeh_blur",
    "brightness_contrast",
    "brush_strokes",
    "camera_blur",
    "camera_shake",
    "cell_pattern",
    "change_to_color",
    "channel_blur",
    "channel_mix",
    "checkerboard",
    "cineon_converter",
    "circle",
    "clip_name",
    "clone",
    "color_balance",
    "color_emboss",
    "color_key",
    "color_pass",
    "color_replace",
    "compound_blur",
    "corner_pin",
    "crop",
    "directional_blur",
    "directional_blur_legacy",
    "drop_shadow",
    "echo",
    "echo_glow",
    "edge_feather",
    "edge_glow",
    "ellipse",
    "emboss",
    "extract",
    "find_edges",
    "focus_blur",
    "four_color_gradient",
    "gamma_correction",
    "gaussian_blur",
    "gaussian_blur_legacy",
    "glint",
    "gradient",
    "gradient_wipe_legacy",
    "grid",
    "grow",
    "horizontal_flip",
    "invert",
    "leave_color",
    "lens_distortion",
    "lens_flare",
    "levels",
    "light_leaks",
    "lighting_effects",
    "lightning",
    "linear_wipe_legacy",
    "logo_cutout",
    "long_shadow",
    "luma_key",
    "lumetri",
    "magnify",
    "magnify_legacy",
    "median",
    "metadata_burnin",
    "mirror",
    "mosaic",
    "mosaic_legacy",
    "move",
    "noise",
    "noise_legacy",
    "offset",
    "paint_bucket",
    "posterize",
    "posterize_time",
    "proc_amp",
    "ramp",
    "reduce_interlace_flicker",
    "replicate",
    "rgb_split",
    "rotate_3d",
    "roughen_edges",
    "rounded_crop",
    "sharpen",
    "shrink",
    "simple_text",
    "spacer",
    "spherize",
    "spin",
    "strobe",
    "stroke",
    "three_way_color",
    "timecode",
    "tint",
    "track_matte",
    "transform",
    "turbulent_displace",
    "twirl",
    "twirl_legacy",
    "ultra_key",
    "unsharp_mask",
    "vertical_flip",
    "video_limiter",
    "vignette",
    "volumetric_rays",
    "vr_blur",
    "vr_chromatic_aberrations",
    "vr_color_gradients",
    "vr_denoise",
    "vr_digital_glitch",
    "vr_fractal_noise",
    "vr_glow",
    "vr_plane_to_sphere",
    "vr_projection",
    "vr_rotate_sphere",
    "vr_sharpen",
    "warp_stabilizer",
    "wave_warp",
    "wiggle",
    "wonder_glow",
    "write_on",
];
const MAX_EFFECTS: usize = 256;
const STALE: &str = "The effect stack changed. Refresh the clip and try again.";

pub(crate) fn apply(project: &mut Value, args: &Value) -> Result<(), String> {
    if args["kind"] != "reorder"
        || args.as_object().map(|a| a.len()) != Some(7)
        || args["sequence"].as_i64().is_none_or(|id| id <= 0)
    {
        return Err("Invalid effect reorder request".into());
    }
    let clip = args["clip"]
        .as_i64()
        .filter(|id| *id > 0)
        .ok_or("Choose a video clip")?;
    let index = |key: &str| {
        args[key]
            .as_u64()
            .filter(|i| *i < MAX_EFFECTS as u64)
            .map(|i| i as usize)
            .ok_or("Choose an effect index from 0 to 255")
    };
    let from = index("from")?;
    let to = index("to")?;
    if from == to {
        return Err("Choose a different effect position".into());
    }

    let sequence = crate::sequence_mut(project, args)?;
    let effects = video_effects(sequence, clip)?;
    if effects.len() > MAX_EFFECTS
        || from.max(to) >= effects.len()
        || args["fromEffect"].as_str().is_none()
        || args["toEffect"].as_str().is_none()
        || effects[from]["effect"] != args["fromEffect"]
        || effects[to]["effect"] != args["toEffect"]
    {
        return Err(STALE.into());
    }

    let span = &mut effects[from.min(to)..=from.max(to)];
    for effect in span.iter() {
        if !effect["effect"]
            .as_str()
            .is_some_and(|id| MOVABLE.contains(&id))
            || !effect["layer"].is_null()
            || !effect["enabled"].is_boolean()
            || !effect["params"].is_object()
        {
            return Err("Move only supported video effects within the same group".into());
        }
    }

    // Rotate intact instances, including their keyframes, masks and any extension fields.
    // This is the only mutation. All validation failures leave the project untouched.
    if from < to {
        span.rotate_left(1);
    } else {
        span.rotate_right(1);
    }
    Ok(())
}

fn video_effects(sequence: &mut Value, clip: i64) -> Result<&mut Vec<Value>, String> {
    let mut found = None;
    for track in sequence["audio_tracks"]
        .as_array()
        .ok_or("Missing audio tracks")?
    {
        for item in track["items"].as_array().ok_or("Invalid audio track")? {
            if item["id"].as_i64() == Some(clip) {
                return Err("Choose a unique video clip".into());
            }
        }
    }
    for track in sequence
        .get_mut("video_tracks")
        .and_then(Value::as_array_mut)
        .ok_or("Missing video tracks")?
    {
        let editable =
            track["kind"] == "Video" && track["locked"] == false && track["enabled"] == true;
        let items = track
            .get_mut("items")
            .and_then(Value::as_array_mut)
            .ok_or("Invalid video track")?;
        for item in items {
            if item["id"].as_i64() != Some(clip) {
                continue;
            }
            if found.is_some() {
                return Err("Choose a unique video clip".into());
            }
            if !editable || item["enabled"] != true {
                return Err("Enable the clip and track, then unlock the track".into());
            }
            let range = item["start"].as_i64().zip(item["duration"].as_i64());
            if !matches!(range, Some((start, duration)) if start >= 0 && duration > 0 && start.checked_add(duration).is_some())
            {
                return Err("Invalid video clip range".into());
            }
            found = Some(
                item.get_mut("effects")
                    .and_then(Value::as_array_mut)
                    .ok_or(STALE)?,
            );
        }
    }
    found.ok_or_else(|| "Video clip not found in this sequence".into())
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    const SEQUENCE: &str = "/project/items/10/kind/Sequence";
    const STACK: &str = "/project/items/10/kind/Sequence/video_tracks/0/items/0/effects";

    fn project() -> Value {
        let mut effects = [
            "motion",
            "opacity",
            "time_remap",
            "invert",
            "lumetri",
            "gaussian_blur",
        ]
        .map(|id| json!({"effect":id, "enabled":true, "params":{}}));
        effects[3]["enabled"] = json!(false);
        effects[3]["masks"] = json!([{"opacity":0.325,"points":[[1.5, 2.0]]}]);
        effects[3]["params"] = json!({"amount":{"keyframes":[{"t":254016000000_i64, "value":10}]}});
        effects[3]["extension"] = json!({"preserve":true});
        let sequence = json!({
            "video_tracks":[{"id":21, "kind":"Video", "enabled":true, "locked":false,
                "items":[{"id":42, "enabled":true, "start":0, "duration":508032000000_i64, "effects":effects}]}],
            "audio_tracks":[{"id":22, "kind":"Audio", "items":[{"id":43}]}]
        });
        json!({
            "format":"filmcraft.project", "schema_version":18, "view":{"active_sequence":10},
            "project":{"items":{"10":{"id":10,"kind":{"Sequence":sequence}}}}
        })
    }

    fn request(from: usize, to: usize, src: &str, dest: &str) -> Value {
        json!({"kind":"reorder","sequence":10,"clip":42,"from":from,"to":to,"fromEffect":src,"toEffect":dest})
    }

    fn reject(mut project: Value, args: &Value) {
        let original = project.clone();
        assert!(
            apply(&mut project, args).is_err(),
            "Unexpected success: {args}"
        );
        assert_eq!(project, original);
    }

    #[test]
    fn moving_both_ways_preserves_the_project_and_intervening_order() {
        let original = project();
        let mut edited = original.clone();
        let move_down = request(3, 5, "invert", "gaussian_blur");
        apply(&mut edited, &move_down).unwrap();
        let old = original.pointer(STACK).unwrap();
        let new = edited.pointer(STACK).unwrap();
        for (position, source) in [0_usize, 1, 2, 4, 5, 3].into_iter().enumerate() {
            assert_eq!(new[position], old[source]);
        }
        reject(edited.clone(), &move_down);
        apply(&mut edited, &request(5, 3, "invert", "lumetri")).unwrap();
        assert_eq!(edited, original);
    }

    #[test]
    fn expanded_effect_families_can_move_but_fixed_and_graphic_entries_cannot() {
        for effect in [
            "ultra_key",
            "vr_blur",
            "posterize_time",
            "auto_reframe",
            "twirl_legacy",
        ] {
            let mut p = project();
            p.pointer_mut(STACK).unwrap()[3]["effect"] = json!(effect);
            apply(&mut p, &request(3, 5, effect, "gaussian_blur")).unwrap();
            assert_eq!(p.pointer(STACK).unwrap()[5]["effect"], effect);
        }
        for effect in [
            "motion",
            "opacity",
            "time_remap",
            "graphic_text",
            "graphic_shape",
            "volume",
        ] {
            let mut p = project();
            p.pointer_mut(STACK).unwrap()[3]["effect"] = json!(effect);
            reject(p, &request(3, 5, effect, "gaussian_blur"));
        }
    }

    #[test]
    fn duplicate_effects_are_addressed_by_native_index() {
        let mut p = project();
        p.pointer_mut(STACK).unwrap()[4]["effect"] = json!("invert");
        let mut expected = p.clone();
        expected
            .pointer_mut(STACK)
            .unwrap()
            .as_array_mut()
            .unwrap()
            .swap(3, 4);
        apply(&mut p, &request(4, 3, "invert", "invert")).unwrap();
        assert_eq!(p, expected);
    }

    #[test]
    fn refuses_bad_targets_and_stale_stack_data_before_changing_anything() {
        let valid = request(3, 5, "invert", "gaussian_blur");
        for (key, value) in [
            ("kind", json!("other")),
            ("sequence", json!(11)),
            ("sequence", json!(0)),
            ("clip", json!(43)),
            ("clip", json!(0)),
            ("clip", json!("42")),
            ("clip", json!(71)),
            ("from", json!(5)),
            ("from", json!(-1)),
            ("from", json!(3.0)),
            ("to", json!(6)),
            ("to", json!(256)),
            ("to", json!(u64::MAX)),
            ("fromEffect", json!("lumetri")),
            ("toEffect", json!("invert")),
            ("extra", json!(1)),
        ] {
            let mut args = valid.clone();
            args[key] = value;
            reject(project(), &args);
        }
        reject(project(), &request(2, 3, "time_remap", "invert"));
        for (path, value) in [
            ("/audio_tracks/0/items/0/id", json!(42)),
            ("/video_tracks/0/locked", json!(true)),
            ("/video_tracks/0/enabled", json!(false)),
            ("/video_tracks/0/items/0/enabled", json!(false)),
            ("/video_tracks/0/items/0/start", json!(i64::MAX)),
            ("/video_tracks/0/items/0/duration", json!(0)),
            ("/video_tracks/0/items/0/effects/4/effect", json!("motion")),
            ("/video_tracks/0/items/0/effects/4/effect", json!("unknown")),
            ("/video_tracks/0/items/0/effects/4/layer", json!({"uid":4})),
        ] {
            let mut p = project();
            let seq = p.pointer_mut(SEQUENCE).unwrap();
            let (parent, key) = path.rsplit_once('/').unwrap();
            seq.pointer_mut(parent).unwrap()[key] = value;
            reject(p, &valid);
        }
        let mut p = project();
        let tracks = p.pointer_mut(SEQUENCE).unwrap()["video_tracks"]
            .as_array_mut()
            .unwrap();
        tracks.push(tracks[0].clone());
        reject(p, &valid);
    }
}

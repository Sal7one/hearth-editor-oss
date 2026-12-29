//! PhotoCraft intensity as a single isolated draft operation. This module is
//! intended to be included by `photo.rs`; it owns no image-processing code.
use super::*;
use photocraft_engine::doc::{LayerContent, LayerId, SmartFilter};
use photocraft_engine::edit_menu_cmds::FadeTarget;

fn smart_stack(engine: &Headless, layer: Option<LayerId>) -> Option<Vec<SmartFilter>> {
    let layer = engine.session.active()?.doc.layer(layer?)?;
    match &layer.content {
        LayerContent::Smart(smart) => Some(smart.smart_filters.clone()),
        _ => None,
    }
}

/// Execute inside the existing isolated draft. An error must discard that draft.
/// Body: {"id": native effect ID, "params": object, "opacity": integer 0..100}.
pub(super) fn run(engine: &mut Headless, body: &Value) -> Result<()> {
    let body = body.as_object().ok_or_else(|| error("Intensity requires an object"))?;
    if body.keys().any(|key| !matches!(key.as_str(), "id" | "params" | "opacity")) {
        return Err(error("Unknown intensity parameter"));
    }
    let id = body.get("id").and_then(Value::as_str).ok_or_else(|| error("Missing effect"))?;
    if id.len() > 256 || !(id.starts_with("filter.") || matches!(id,
        "image.adjustments.invert" | "image.adjustments.blackWhite" | "image.adjustments.desaturate" |
        "image.adjustments.colorLookup" | "image.adjustments.posterize" | "image.adjustments.threshold" | "image.adjustments.gradientMap")) {
        return Err(error("This effect does not support intensity"));
    }
    let params = body.get("params").filter(|value| value.is_object())
        .ok_or_else(|| error("Effect parameters must be an object"))?.clone();
    let opacity = body.get("opacity").and_then(Value::as_u64).filter(|n| *n <= 100)
        .ok_or_else(|| error("Intensity must be a whole number from 0 to 100"))?;
    if opacity == 0 { return Ok(()); }

    let state = engine.session.active().ok_or_else(|| error("Open a photo first"))?;
    let active_layer = state.active_layer;
    // Filter commands honor `layer`; image adjustments use the active layer.
    let target = if id.starts_with("filter.") && params.get("layer").is_some() {
        Some(LayerId(params["layer"].as_u64().ok_or_else(|| error("Invalid effect layer"))?))
    } else { active_layer };
    let before_revision = state.revision;
    let before_stack = smart_stack(engine, target);
    engine.command_run(id, params).map_err(error)?;
    if opacity == 100 { return Ok(()); }

    let after_stack = smart_stack(engine, target);
    if let (Some(before), Some(after)) = (&before_stack, &after_stack) {
        if after.len() == before.len() + 1 && after[..before.len()] == before[..]
            && after.last().is_some_and(|filter| filter.command == id) {
            let layer = target.ok_or_else(|| error("Missing smart object"))?;
            engine.command_run("layer.smartFilter.blendingOptions", json!({
                "layer": layer.0, "index": before.len(), "opacity": opacity as f64 / 100.0
            })).map_err(error)?;
            return Ok(());
        }
        if after != before { return Err(error("The smart-filter target changed; review again")); }
    } else if before_stack.is_some() != after_stack.is_some() {
        return Err(error("The effect changed layer type; partial intensity is unavailable"));
    }

    let state = engine.session.active().ok_or_else(|| error("Open a photo first"))?;
    // A no-op must never fade an earlier, unrelated operation.
    if state.revision == before_revision { return Ok(()); }
    let fade = engine.session.edit_state.fade.as_ref().ok_or_else(|| error("Partial intensity is unavailable for this target"))?;
    if fade.doc != state.doc.id || fade.revision != state.revision {
        return Err(error("Partial intensity is unavailable for this target"));
    }
    match fade.target {
        FadeTarget::Pixels(layer) => {
            if Some(layer) != target || !matches!(state.doc.layer(layer).map(|l| &l.content), Some(LayerContent::Raster(_))) {
                return Err(error("Partial intensity is unavailable for this layer"));
            }
        }
        FadeTarget::Mask(layer) if Some(layer) != target => return Err(error("The mask target changed; review again")),
        FadeTarget::Mask(_) | FadeTarget::Channel(_) | FadeTarget::QuickMask => {}
    }
    engine.command_run("edit.fade", json!({"opacity": opacity, "mode": "normal"})).map_err(error)?;
    Ok(())
}

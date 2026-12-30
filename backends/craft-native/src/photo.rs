use super::*;
use photocraft_automation::{AuthorizedWorkspace, Headless};
use photocraft_engine::DocState;
use photocraft_engine::jobs::JobCtx;
use photocraft_io::ExportOptions;
use photocraft_ops::LayerTarget;

#[path = "photo_export_options.rs"]
mod photo_export_options;

struct State { engine: Headless }
#[derive(uniffi::Object)]
pub struct PhotoSession { root: PathBuf, state: Mutex<State> }

/// Cancellation shared with the native inline job, including interruptible filter loops.
#[derive(uniffi::Object)]
pub struct PreviewCancel { ctx: JobCtx }

#[uniffi::export]
impl PreviewCancel {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> { Arc::new(Self { ctx: JobCtx::new() }) }
    pub fn cancel(&self) { self.ctx.cancel(); }
    pub fn is_cancelled(&self) -> bool { self.ctx.cancelled() }
}

fn headless(root: &Path) -> Result<Headless> {
    Ok(Headless::with_workspace(AuthorizedWorkspace::new(Some(root), Some(root)).map_err(error)?))
}

// Never truncate or silently discard PhotoCraft import warnings. If the upstream report cannot
// be represented within this boundary, refuse the probe before any document is persisted.
fn import_probe_report(opened: &Value) -> Result<Value> {
    let width = opened.get("width").and_then(Value::as_u64).ok_or_else(|| error("Photo import did not report dimensions"))?;
    let height = opened.get("height").and_then(Value::as_u64).ok_or_else(|| error("Photo import did not report dimensions"))?;
    let layers = opened.get("layers").and_then(Value::as_u64).ok_or_else(|| error("Photo import did not report layers"))?;
    if width == 0 || height == 0 || width > 32768 || height > 32768 || width.saturating_mul(height) > 64 * 1024 * 1024 || layers > 4096 {
        return Err(error("Photo import exceeds the probe limits"));
    }
    let warnings = opened.get("warnings").and_then(Value::as_array).ok_or_else(|| error("Photo import did not report warnings"))?;
    if warnings.len() > 128 || warnings.iter().any(|value| !value.as_str().is_some_and(|text| text.len() <= 2048)) ||
        warnings.iter().filter_map(Value::as_str).map(str::len).sum::<usize>() > 32768 {
        return Err(error("Photo import warnings exceed the probe limits"));
    }
    Ok(json!({"version":1,"width":width,"height":height,"layers":layers,"warnings":warnings}))
}

// Codec-only observation: not an editable document and not the complete import-warning report.
// PhotoCraft's decoder budget is not a bound on total process memory or a sandbox.
fn probe_format(bytes: &[u8]) -> Result<photocraft_codecs::Format> {
    use photocraft_codecs::Format;
    if bytes.is_empty() || bytes.len() > 16 * 1024 * 1024 {
        return Err(error("Photo import bytes exceed the probe limit"));
    }
    let format = photocraft_codecs::detect(bytes).ok_or_else(|| error("Unsupported photo probe format"))?;
    match format {
        Format::Png | Format::Jpeg => Ok(format),
        _ => Err(error("Photo probe currently accepts PNG or JPEG only")),
    }
}

fn probe_decode_options() -> photocraft_codecs::DecodeOptions {
    use photocraft_codecs::{DecodeOptions, Limits};
    DecodeOptions {
        limits: Limits { max_width: 8192, max_height: 8192, max_pixels: 12_000_000, max_alloc: 64 * 1024 * 1024 },
        ..Default::default()
    }
}

#[cfg(test)]
fn preflight_import_bytes(bytes: &[u8]) -> Result<Value> {
    let format = probe_format(bytes)?;
    let image = photocraft_codecs::decode_as_with(format, bytes, &probe_decode_options()).map_err(error)?;
    if image.warnings.len() > 128 { return Err(error("Photo codec warnings exceed the probe limits")); }
    let mut warnings = Vec::new();
    let mut warning_bytes = 0usize;
    for warning in &image.warnings {
        let text = warning.to_string();
        warning_bytes = warning_bytes.saturating_add(text.len());
        if text.len() > 2048 || warning_bytes > 32768 {
            return Err(error("Photo codec warnings exceed the probe limits"));
        }
        warnings.push(text);
    }
    Ok(json!({"version": 1, "kind": "codec_preflight", "width": image.width(),
        "height": image.height(), "codecWarnings": warnings, "completeImportReport": false}))
}

// Private source-only probe. The upstream additive flat-import API uses one bounded decode and the
// existing document construction path. Its limits are not an overall memory bound or a sandbox;
// this remains unregistered and cannot be used for migration until ownership/parity are validated.
fn inspect_import_bytes(bytes: &[u8]) -> Result<String> {
    let format = probe_format(bytes)?;
    let name = if format == photocraft_codecs::Format::Png { "probe.png" } else { "probe.jpg" };
    let opened = photocraft_io::import_png_jpeg_with_options(name, bytes, &probe_decode_options()).map_err(error)?;
    let mut warnings = opened.warnings;
    warnings.extend(photocraft_engine::type_extra_cmds::missing_font_warnings(&opened.document));
    import_probe_report(&json!({
        "width": opened.document.size.width,
        "height": opened.document.size.height,
        "layers": opened.document.layer_count(),
        "warnings": warnings,
    })).map(|report| report.to_string())
}

// The path must name an exclusively owned app-private staging file. The bounded read produces the
// snapshot above but does not prove that a concurrent writer did not change bytes during the read.
#[allow(dead_code)]
fn inspect_import_in_isolated_workspace(root: &Path, path: &str) -> Result<String> {
    use std::io::Read;
    let path = contained(root, path)?;
    let file = std::fs::File::open(&path).map_err(error)?;
    let metadata = file.metadata().map_err(error)?;
    if !metadata.is_file() || metadata.len() > 16 * 1024 * 1024 {
        return Err(error("Photo import is not a bounded regular file"));
    }
    let mut bytes = Vec::new();
    file.take(16 * 1024 * 1024 + 1).read_to_end(&mut bytes).map_err(error)?;
    inspect_import_bytes(&bytes)
}
fn fork(engine: &Headless, root: &Path) -> Result<Headless> {
    fork_with_write(engine, root, false)
}
fn fork_with_write(engine: &Headless, root: &Path, write: bool) -> Result<Headless> {
    let mut draft = Headless::with_workspace(AuthorizedWorkspace::new(Some(root),write.then_some(root)).map_err(error)?);
    draft.session.tools = engine.session.tools.clone();
    // The document alone is not a complete editing session: Paste, brushes, color
    // conversions and presets also read session context. Clone values only; retain
    // the draft's independently-created filesystem authority and command gate.
    draft.session.clipboard = engine.session.clipboard.clone();
    draft.session.style_clipboard = engine.session.style_clipboard.clone();
    draft.session.path_fill_clipboard = engine.session.path_fill_clipboard.clone();
    draft.session.path_stroke_clipboard = engine.session.path_stroke_clipboard.clone();
    draft.session.smart_links = engine.session.smart_links.clone();
    draft.session.quick_mask_options = engine.session.quick_mask_options;
    draft.session.prefs = engine.session.prefs.clone();
    draft.session.edit_state = engine.session.edit_state.clone();
    draft.session.patterns = engine.session.patterns.clone();
    draft.session.analysis = engine.session.analysis.clone();
    use photocraft_engine::actions_cmds::ActionsExt;
    use photocraft_engine::color_cmds::ColorExt;
    use photocraft_engine::presets::PresetsExt;
    **draft.session.presets_mut() = (**engine.session.presets()).clone();
    draft.session.file_menu = engine.session.file_menu.clone();
    *draft.session.actions_mut() = engine.session.actions().clone();
    draft.session.color_mut().settings = engine.session.color().settings.clone();
    draft.session.color_mut().displays = engine.session.color().displays.clone();
    draft.session.color_mut().monitor_detection = engine.session.color().monitor_detection.clone();
    draft.session.color_mut().main_display = engine.session.color().main_display;
    draft.session.color_mut().hdr = engine.session.color().hdr.clone();
    for doc in engine.session.documents() {
        let index = draft.session.add_document((*doc.doc).clone(), doc.path.clone());
        draft.session.set_active(index);
        *draft.session.active_mut().ok_or_else(|| error("Missing draft document"))? = (**doc).clone();
    }
    if let Some(index) = engine.session.active_index() { draft.session.set_active(index); }
    Ok(draft)
}
fn current(engine: &Headless) -> Result<&DocState> { engine.session.active().ok_or_else(|| error("Open a photo first")) }
fn persist(engine: &mut Headless, root: &Path) -> Result<()> {
    engine.save(None, Some(&root.join("document.pcraft")), Some("pcraft"), &ExportOptions::default()).map_err(error)?;
    Ok(())
}
fn render(engine: &mut Headless, max_side: u32) -> Result<NativeImage> {
    let doc = current(engine)?;
    Ok(NativeImage { width: doc.doc.size.width, height: doc.doc.size.height,
        encoding: "image/png".into(), bytes: engine.render_png(None, max_side.clamp(64, 2048)).map_err(error)? })
}
fn snapshot(engine: &Headless) -> Result<String> {
    let mut view = engine.inspect(None).map_err(error)?;
    // The upstream layer view omits inherited locks. Project only the active layer's
    // effective locks for safe UI availability; this never changes the native document.
    fn mark(layers: &mut [Value], id: u64, position_locked: bool, all_locked: bool, mask: &Value) -> bool {
        for layer in layers {
            if layer.get("id").and_then(Value::as_u64) == Some(id) {
                layer["hearthPositionLocked"] = json!(position_locked);
                layer["hearthAllLocked"] = json!(all_locked);
                layer["hearthMaskProperties"] = mask.clone();
                return true;
            }
            if let Some(children) = layer.get_mut("children").and_then(Value::as_array_mut) {
                if mark(children, id, position_locked, all_locked, mask) { return true; }
            }
        }
        false
    }
    if let Some(id) = view.get("activeLayer").and_then(Value::as_u64) {
        let doc = &current(engine)?.doc;
        let layer_id = photocraft_engine::doc::LayerId(id);
        if let Some(layer) = doc.layer(layer_id) {
            let locks = doc.effective_locks(layer_id);
            let mask = layer.mask.as_ref().map(|m| json!({"enabled":m.enabled,"density":m.density,"feather":m.feather})).unwrap_or(Value::Null);
            if let Some(layers) = view.get_mut("layers").and_then(Value::as_array_mut) {
                mark(layers, id, locks.position || locks.all, locks.all, &mask);
            }
        }
    }
    Ok(view.to_string())
}

/// Execute one draft command through PhotoCraft's scoped native APIs. The special
/// placement command is a UI/session adapter, never a serialized document model.
#[path = "photo_intensity.rs"]
mod photo_intensity;
#[cfg(test)]
#[path = "photo_intensity_tests.rs"]
mod photo_intensity_tests;
#[cfg(test)]
#[path = "photo_adjustment_tests.rs"]
mod photo_adjustment_tests;
#[cfg(test)]
#[path = "photo_import_probe_tests.rs"]
mod photo_import_probe_tests;

fn draft_command(engine: &mut Headless, root: &Path, edit: Edit) -> Result<()> {
    if edit.id == "hearth.photo.intensity" {
        return photo_intensity::run(engine, &edit.params);
    }
    if edit.id != "hearth.place" {
        engine.command_run(&edit.id, edit.params).map_err(error)?;
        return Ok(());
    }
    let mut params = edit.params.as_object().cloned().ok_or_else(|| error("Placement parameters must be an object"))?;
    let path = params.remove("path").and_then(|value| value.as_str().map(str::to_owned))
        .ok_or_else(|| error("Choose a staged image to place"))?;
    let path = contained(root, &path)?;
    engine.place(None, &path.to_string_lossy(), &Value::Object(params)).map_err(error)?;
    Ok(())
}

impl PhotoSession {
    fn preview_inner(&self, commands: String, revision: u64, max_side: u32, token: Arc<PreviewCancel>) -> Result<NativeImage> {
        token.ctx.check().map_err(error)?;
        let state = lock(&self.state);
        if current(&state.engine)?.revision != revision { return Err(error("The photo changed. Review again.")); }
        let mut draft = fork(&state.engine, &self.root)?;
        drop(state);
        draft.session.set_inline_job_ctx(Some(token.ctx.clone()));
        for edit in draft_edits(&commands)? { token.ctx.check().map_err(error)?; draft_command(&mut draft, &self.root, edit)?; }
        token.ctx.check().map_err(error)?;
        let image=render(&mut draft, max_side)?;
        token.ctx.check().map_err(error)?;
        Ok(image)
    }
    fn apply_inner(&self, commands: String, revision: u64) -> Result<String> {
        let commands = draft_edits(&commands)?;
        if commands.is_empty() { return Err(error("There are no changes to apply")); }
        let mut state = lock(&self.state);
        let before = current(&state.engine)?.clone();
        if before.revision != revision { return Err(error("The photo changed. Review again.")); }
        let mut draft = fork(&state.engine, &self.root)?;
        for edit in commands { draft_command(&mut draft, &self.root, edit)?; }
        let mut after = current(&draft)?.clone();
        after.history = before.history.clone();
        after.history.set_current_layers(LayerTarget { active: before.active_layer, selected: before.selected_layers.clone() });
        after.history.record("Apply edits", before.doc.clone(), LayerTarget { active: after.active_layer, selected: after.selected_layers.clone() });
        after.revision = before.revision.checked_add(1).ok_or_else(|| error("Revision limit reached"))?;
        after.saved_revision = before.saved_revision;
        after.coalesce = None; after.last_damage = None; after.trim_history();
        *state.engine.session.active_mut().ok_or_else(|| error("Missing document"))? = after;
        if let Err(e) = persist(&mut state.engine, &self.root) {
            *state.engine.session.active_mut().ok_or_else(|| error("Missing document"))? = before;
            return Err(e);
        }
        state.engine.session.tools = draft.session.tools.clone();
        snapshot(&state.engine)
    }
    fn execute_inner(&self, id: String, parameters: String) -> Result<String> {
        if !direct_command_allowed(&id){return Err(error("Use the dedicated import, export or job action"));}
        let params: Value = serde_json::from_str(&parameters).map_err(error)?;
        let mut state = lock(&self.state);
        let before=state.engine.session.active().cloned();
        let result = state.engine.command_run(&id, params).map_err(error)?;
        if state.engine.session.active().is_some_and(|d|d.is_dirty()) {
            if let Err(e)=persist(&mut state.engine, &self.root){if let (Some(before),Some(active))=(before,state.engine.session.active_mut()){*active=before;}return Err(e)}
        }
        Ok(result.to_string())
    }
    fn revision(&self) -> Option<u64> { current(&lock(&self.state).engine).ok().map(|d| d.revision) }
}

#[uniffi::export]
impl PhotoSession {
    #[uniffi::constructor]
    pub fn new(directory: String) -> Result<Arc<Self>> {
        let root = root(directory)?;
        let mut engine = headless(&root)?;
        if root.join("document.pcraft").exists() { engine.open(&root.join("document.pcraft")).map_err(error)?; }
        Ok(Arc::new(Self { root, state: Mutex::new(State { engine }) }))
    }
    pub fn open(&self, path: String) -> Result<String> {
        let path = contained(&self.root, &path)?;
        let mut state = lock(&self.state);
        let mut next = headless(&self.root)?;
        next.open(&path).map_err(error)?;
        persist(&mut next, &self.root)?;
        state.engine = next;
        snapshot(&state.engine)
    }
    pub fn create(&self, parameters: String) -> Result<String> {
        let mut next = headless(&self.root)?;
        let params: Value = serde_json::from_str(&parameters).map_err(error)?;
        next.command_run("file.new", params).map_err(error)?;
        persist(&mut next, &self.root)?;
        let mut state = lock(&self.state); state.engine = next;
        snapshot(&state.engine)
    }
    pub fn inspect(&self) -> Result<String> { snapshot(&lock(&self.state).engine) }
    pub fn add_media(&self, path:String) -> Result<String> {
        let path=contained(&self.root,&path)?;
        let mut state=lock(&self.state);
        let before=current(&state.engine)?.clone();
        state.engine.place(None,&path.to_string_lossy(),&json!({})).map_err(error)?;
        if let Err(e)=persist(&mut state.engine,&self.root){
            *state.engine.session.active_mut().ok_or_else(||error("Missing document"))?=before;
            return Err(e);
        }
        snapshot(&state.engine)
    }
    /// Place a staged project asset as a smart-object layer, using PhotoCraft's own options.
    pub fn place_media(&self,path:String,parameters:String)->Result<String> {
        let path=contained(&self.root,&path)?;let params=object(&parameters)?;
        self.mutate(|engine|engine.place(None,&path.to_string_lossy(),&params).map_err(error))
    }
    /// Replace an existing smart object from an explicitly staged private project asset.
    pub fn replace_smart_object(&self,path:String,parameters:String)->Result<String> {
        let path=contained(&self.root,&path)?;let params=object(&parameters)?;
        self.mutate(|engine|engine.replace_smart_object(None,&path.to_string_lossy(),&params).map_err(error))
    }
    /// Import a staged CSV data set into the native document as one undoable native operation.
    pub fn import_data_sets(&self,path:String,parameters:String)->Result<String> {
        let path=contained(&self.root,&path)?;let params=object(&parameters)?;
        self.mutate(|engine|engine.import_data_sets(None,&path.to_string_lossy(),&params).map_err(error))
    }
    pub fn commands(&self) -> String {
        let state = lock(&self.state);
        let mut list = state.engine.command_list();
        if let Some(items) = list.as_array_mut() {
            for item in items {
                if let Some(spec) = photocraft_engine::command_specs().iter().find(|s| item["id"].as_str() == Some(s.id)) {
                    item["journal"] = json!(spec.journal);
                    item["previewable"] = json!(spec.journal && previewable(spec.id));
                    if !direct_command_allowed(spec.id){item["enabled"]=json!(false);item["disabledReason"]=json!("Use the dedicated import, export or job action");}
                }
            }
        }
        list.to_string()
    }
    pub fn frame(&self, max_side: u32) -> Result<NativeImage> { render(&mut lock(&self.state).engine, max_side) }
    pub fn preview(&self, commands: String, revision: u64, max_side: u32) -> Result<NativeImage> {
        self.preview_cancellable(commands, revision, max_side, PreviewCancel::new())
    }
    /// Cooperative cancellation depends on the underlying native operation; checks also bracket render.
    pub fn preview_cancellable(&self, commands: String, revision: u64, max_side: u32, token: Arc<PreviewCancel>) -> Result<NativeImage> {
        ledger::logged("photo", "preview", ledger::ids(&commands), || self.revision(),
            || self.preview_inner(commands, revision, max_side, token))
    }
    pub fn apply(&self, commands: String, revision: u64) -> Result<String> {
        ledger::logged("photo", "apply", ledger::ids(&commands), || self.revision(), || self.apply_inner(commands, revision))
    }
    /// Explicit command invocation for selection, history, jobs and non-draft operations.
    pub fn execute(&self, id: String, parameters: String) -> Result<String> {
        ledger::logged("photo", "execute", vec![id.clone()], || self.revision(), || self.execute_inner(id, parameters))
    }
    pub fn export(&self, path: String, format: String, options: String) -> Result<String> {
        let target = contained(&self.root, &path)?;
        require_export_target(&self.root,&target)?;
        if format.trim_start_matches('.').eq_ignore_ascii_case("svg") {
            let info = self.inspect_active_svg_layer()?;
            if !info.is_svg_layer || info.svg.is_empty() {
                return Err(error("Select an SVG vector layer first, or use Vectorize to generate one."));
            }
            return self.export_svg_file(path, info.svg);
        }
        let settings=photo_export_options::parse(&format,&options)?;
        let state=lock(&self.state);
        let mut snapshot=fork_with_write(&state.engine,&self.root,true)?;
        drop(state);
        snapshot.save(None, Some(&target), Some(&format), &settings).map(|v| v.to_string()).map_err(error)
    }
    /// Export a fitted document or one isolated PNG. Never toggle visibility or undo on the live session.
    pub fn export_snapshot(&self, path: String, format: String, options: String, revision: u64,
                           layer: Option<u64>, trim: bool) -> Result<String> {
        use photocraft_engine::doc::{LayerContent, LayerId};
        let target = contained(&self.root, &path)?;
        require_export_target(&self.root, &target)?;
        if layer.is_some() && format != "png" { return Err(error("Layer packages require PNG")); }
        let settings = photo_export_options::parse(&format, &options)?;
        let mut draft = {
            let state = lock(&self.state);
            if current(&state.engine)?.revision != revision {
                return Err(error("The photo changed. Start export again."));
            }
            fork_with_write(&state.engine, &self.root, true)?
        };
        if let Some(id) = layer {
            let state = draft.session.active_mut().ok_or_else(|| error("Missing export document"))?;
            let doc = Arc::make_mut(state.doc_mut());
            let path = doc.path_of(LayerId(id)).ok_or_else(|| error("Missing export layer"))?;
            // Preserve enclosing masks and effects. A clipped leaf has no base in an isolated PNG.
            let paths: Vec<_> = doc.walk().into_iter().map(|(p, _, _)| p).collect();
            for p in paths {
                let row = doc.layer_at_mut(&p).ok_or_else(|| error("Missing layer in export tree"))?;
                row.visible = path.starts_with(&p);
                if row.visible { row.clipped = false; }
                if p == path && matches!(row.content, LayerContent::Group(_) | LayerContent::Adjustment(_) | LayerContent::Filter(_)) {
                    return Err(error("Choose a layer with its own artwork"));
                }
            }
        }
        // A visible opaque background leaves no transparent margin to remove.
        // Use the same eligibility test as PhotoCraft, after isolating the layer.
        if trim && !photocraft_engine::image_cmds::trim_transparent_refused(&current(&draft)?.doc) {
            let before_trim = current(&draft)?.revision;
            draft.command_run("image.trim", json!({"basedOn":"transparent"})).map_err(error)?;
            // In 0.25 a completely empty image is the only successful no-op for this
            // call. A full-size, nonempty result still commits a Trim history step.
            if current(&draft)?.revision == before_trim {
                return Err(error("There are no visible pixels to trim"));
            }
        }
        let size = current(&draft)?.doc.size;
        let mut report = draft.save(None, Some(&target), Some(&format), &settings).map_err(error)?;
        report["width"] = json!(size.width);
        report["height"] = json!(size.height);
        Ok(report.to_string())
    }
    /// Prepare a 2048×2048 alpha-flattened, gray-padded PNG + exact unpad geometry for Unlimited-SVG.
    pub fn prepare_svg_input(&self, scope: String) -> Result<PreparedSvgInput> {
        let state = lock(&self.state);
        let doc = &current(&state.engine)?.doc;
        let doc_w = doc.size.width as f64;
        let doc_h = doc.size.height as f64;
        let mut draft = fork(&state.engine, &self.root)?;
        drop(state);

        let mut src_x = 0.0;
        let mut src_y = 0.0;
        let mut src_w = doc_w;
        let mut src_h = doc_h;

        match scope.as_str() {
            "layer" => {
                let _ = draft.command_run("layer.showOnly", json!({}));
            }
            "cutout" => {
                let _ = draft.command_run("layer.removeBackground", json!({}));
            }
            "selection" => {
                if let Ok(info) = draft.inspect(None) {
                    if info.get("hasSelection").and_then(Value::as_bool) == Some(true) {
                        if let Some(arr) = info.get("selectionBounds").and_then(Value::as_array) {
                            if arr.len() == 4 {
                                let x = arr[0].as_f64().unwrap_or(0.0);
                                let y = arr[1].as_f64().unwrap_or(0.0);
                                let w = arr[2].as_f64().unwrap_or(0.0);
                                let h = arr[3].as_f64().unwrap_or(0.0);
                                if w >= 4.0 && h >= 4.0 {
                                    if draft
                                        .command_run(
                                            "image.crop",
                                            json!({"x": x.round() as i64, "y": y.round() as i64, "width": w.round() as i64, "height": h.round() as i64}),
                                        )
                                        .is_ok()
                                    {
                                        src_x = x;
                                        src_y = y;
                                        src_w = w;
                                        src_h = h;
                                    }
                                }
                            }
                        }
                    }
                }
            }
            _ => {}
        }

        let png = draft.render_png(None, 2048).map_err(error)?;
        photo_svg::pad_png_bytes_for_model(&png, src_x, src_y, src_w, src_h, doc_w, doc_h)
    }

    /// Render a live preview of an SVG placed over the current photo (`isolated = false`) or
    /// isolated over a crisp studio-dark alpha checkerboard aligned 1:1 to the document (`isolated = true`).
    pub fn preview_svg_overlay(
        &self,
        svg: String,
        geometry_json: String,
        max_side: u32,
        isolated: bool,
    ) -> Result<NativeImage> {
        let geom = serde_json::from_str::<photo_svg::SvgGeometry>(&geometry_json).ok();
        if isolated {
            let (doc_w, doc_h) = {
                let state = lock(&self.state);
                let size = current(&state.engine)?.doc.size;
                (size.width, size.height)
            };
            return photo_svg::render_isolated_svg_preview_inner(&svg, geom, doc_w, doc_h, max_side);
        }
        let clean = photo_svg::sanitize_svg(&svg)?;
        let state = lock(&self.state);
        let mut draft = fork(&state.engine, &self.root)?;
        drop(state);

        let mut place_opts = serde_json::Map::new();
        place_opts.insert("smartObject".into(), json!(true));
        place_opts.insert("fit".into(), json!(false));
        if let Some(g) = geom {
            place_opts.insert("center".into(), json!(g.center()));
        }
        photocraft_engine::file_cmds::place_bytes(
            &mut draft.session,
            "Vectorized.svg",
            clean.into_bytes(),
            None,
            &Value::Object(place_opts),
        )
        .map_err(error)?;
        render(&mut draft, max_side)
    }

    /// Commit an Unlimited-SVG result as a native Smart Object, Editable Shapes, or Vector Work Path.
    pub fn apply_svg_result(
        &self,
        svg: String,
        geometry_json: String,
        mode: String,
        layer_name: String,
    ) -> Result<String> {
        let clean = photo_svg::sanitize_svg(&svg)?;
        let geom = serde_json::from_str::<photo_svg::SvgGeometry>(&geometry_json).ok();
        let name = if layer_name.trim().is_empty() {
            "Vectorized SVG".to_string()
        } else {
            layer_name.trim().chars().take(64).collect()
        };
        let file_name = format!("{}.svg", name.replace('/', "_"));

        self.mutate(|engine| {
            let center = geom.map(|g| g.center());
            match mode.as_str() {
                "shapes" => apply_svg_editable_shapes(engine, &clean, &file_name, name, geom),
                "paths" => {
                    let bytes = clean.into_bytes();
                    let clip = photocraft_engine::edit_cmds::clip_from_svg(&bytes).map_err(error)?;
                    let prev_clip = engine.session.clipboard.replace(clip);
                    let mut params = serde_json::Map::new();
                    params.insert("as".into(), json!("path"));
                    if let Some(c) = center {
                        params.insert("center".into(), json!(c));
                    }
                    let res = engine.command_run("edit.paste", Value::Object(params));
                    *engine.session.clipboard = prev_clip;
                    res.map_err(error)
                }
                _ => {
                    let bytes = clean.into_bytes();
                    let mut place_opts = serde_json::Map::new();
                    place_opts.insert("smartObject".into(), json!(true));
                    place_opts.insert("fit".into(), json!(false));
                    if let Some(c) = center {
                        place_opts.insert("center".into(), json!(c));
                    }
                    let val = photocraft_engine::file_cmds::place_bytes(
                        &mut engine.session,
                        &file_name,
                        bytes,
                        None,
                        &Value::Object(place_opts),
                    )
                    .map_err(error)?;
                    let _ = engine.command_run("layer.renameLayer", json!({"name": name}));
                    Ok(val)
                }
            }
        })
    }

    /// Inspect the currently selected SVG Smart Object layer (markup, palette, element count).
    pub fn inspect_active_svg_layer(&self) -> Result<ActiveSvgLayerInfo> {
        let state = lock(&self.state);
        let mut draft = fork(&state.engine, &self.root)?;
        drop(state);

        let doc = &current(&draft)?.doc;
        let active_id = current(&draft)?.active_layer;
        let layer_name = active_id
            .and_then(|id| doc.layer(id))
            .map(|l| l.name.clone())
            .unwrap_or_default();
        let layer_id_str = active_id.map(|id| id.0.to_string()).unwrap_or_default();

        match draft.command_run("layer.smartObjects.exportSvg", json!({})) {
            Ok(val) => {
                if val.get("extension").and_then(Value::as_str) == Some("svg") {
                    if let Some(svg) = val.get("svg").and_then(Value::as_str) {
                        let info = photo_svg::analyze_svg(svg, true);
                        return Ok(ActiveSvgLayerInfo {
                            is_svg_layer: true,
                            layer_id: layer_id_str,
                            layer_name,
                            svg: info.svg,
                            palette_json: info.palette_json,
                            element_count: info.element_count,
                            byte_count: info.byte_count,
                        });
                    }
                }
                Ok(ActiveSvgLayerInfo {
                    is_svg_layer: false,
                    layer_id: layer_id_str,
                    layer_name,
                    svg: String::new(),
                    palette_json: "[]".into(),
                    element_count: 0,
                    byte_count: 0,
                })
            }
            Err(_) => Ok(ActiveSvgLayerInfo {
                is_svg_layer: false,
                layer_id: layer_id_str,
                layer_name,
                svg: String::new(),
                palette_json: "[]".into(),
                element_count: 0,
                byte_count: 0,
            }),
        }
    }

    /// Replace the embedded SVG of the currently selected Smart Object layer as one undoable step.
    pub fn update_active_svg_layer(&self, svg: String) -> Result<String> {
        let clean = photo_svg::sanitize_svg(&svg)?;
        self.mutate(|engine| {
            let exported = engine
                .command_run("layer.smartObjects.exportSvg", json!({}))
                .map_err(error)?;
            let doc_id = exported
                .get("document")
                .and_then(Value::as_u64)
                .ok_or_else(|| error("Active layer is not an SVG Smart Object"))?;
            let fp = exported
                .get("fingerprint")
                .and_then(Value::as_str)
                .ok_or_else(|| error("Missing SVG fingerprint"))?;
            let contents_id = exported
                .get("contentsId")
                .and_then(Value::as_u64)
                .ok_or_else(|| error("Missing SVG contentsId"))?;
            let active_id = current(engine)?
                .active_layer
                .ok_or_else(|| error("No active layer selected"))?
                .0;
            engine
                .command_run(
                    "layer.smartObjects.updateSvg",
                    json!({
                        "layer": active_id,
                        "document": doc_id,
                        "fingerprint": fp,
                        "contentsId": contents_id,
                        "svg": clean,
                    }),
                )
                .map_err(error)
        })
    }

    /// Write a standalone sanitized `.svg` file into the project's exports staging folder.
    pub fn export_svg_file(&self, path: String, svg: String) -> Result<String> {
        let target = contained(&self.root, &path)?;
        require_export_target(&self.root, &target)?;
        let clean = photo_svg::sanitize_svg(&svg)?;
        // Model output can stop mid-tag. Check the exact bytes we will publish with
        // PhotoCraft's bounded XML reader before creating or truncating the file.
        if !photocraft_io::svg::is_svg(clean.as_bytes()) {
            return Err(error("The export must contain an SVG document."));
        }
        photocraft_io::svg::check_svg_xml(clean.as_bytes()).map_err(error)?;
        std::fs::write(&target, clean.as_bytes()).map_err(error)?;
        Ok(json!({"format":"svg","bytes":clean.len(),"warnings":[]}).to_string())
    }
    /// Write a standalone transparent RGBA `.png` rasterized from an SVG into the project's exports staging folder.
    pub fn export_svg_png_file(&self, path: String, svg: String, max_side: u32) -> Result<String> {
        let target = contained(&self.root, &path)?;
        require_export_target(&self.root, &target)?;
        let png_bytes = photo_svg::rasterize_svg_png_inner(&svg, max_side)?;
        std::fs::write(&target, &png_bytes).map_err(error)?;
        Ok(json!({
            "path": target.to_string_lossy(),
            "format": "png",
            "bytes": png_bytes.len(),
            "warnings": [],
        })
        .to_string())
    }
    /// Format availability is engine metadata, not evidence of device or per-document compatibility.
    pub fn export_capabilities(&self)->String { photo_export_options::capabilities() }
    /// Stage a native multi-file layer export; the caller must publish the resulting files.
    pub fn export_layers(&self,path:String,parameters:String)->Result<String> {
        let target=contained(&self.root,&path)?;require_export_target(&self.root,&target)?;
        let params=object(&parameters)?;
        let state=lock(&self.state);let mut snapshot=fork_with_write(&state.engine,&self.root,true)?;drop(state);
        snapshot.export_layers(None,&target.to_string_lossy(),&params).map(|v|v.to_string()).map_err(error)
    }
    /// Stage a native multi-file variable-data export; no platform publication is implied.
    pub fn export_data_sets(&self,path:String,parameters:String)->Result<String> {
        let target=contained(&self.root,&path)?;require_export_target(&self.root,&target)?;
        let params=object(&parameters)?;
        let state=lock(&self.state);let mut snapshot=fork_with_write(&state.engine,&self.root,true)?;drop(state);
        snapshot.export_data_sets(None,&target.to_string_lossy(),&params).map(|v|v.to_string()).map_err(error)
    }
}

impl PhotoSession {
    fn mutate(&self, action:impl FnOnce(&mut Headless)->Result<Value>)->Result<String> {
        let mut state=lock(&self.state);let before=current(&state.engine)?.clone();let tools=state.engine.session.tools.clone();
        let result=action(&mut state.engine).and_then(|value|persist(&mut state.engine,&self.root).map(|()|value));
        match result {
            Ok(value)=>Ok(json!({"result":value,"document":serde_json::from_str::<Value>(&snapshot(&state.engine)?).map_err(error)?}).to_string()),
            Err(err)=>{
                *state.engine.session.active_mut().ok_or_else(||error("Missing document"))?=before;
                state.engine.session.tools=tools;
                Err(err)
            }
        }
    }
}

fn object(raw:&str)->Result<Value> {
    if raw.len()>1_048_576{return Err(error("Parameters are too large"));}
    let value:Value=serde_json::from_str(raw).map_err(error)?;
    if !value.is_object(){return Err(error("Parameters must be a JSON object"));}
    Ok(value)
}

fn apply_svg_editable_shapes(
    engine: &mut Headless,
    clean_svg: &str,
    file_name: &str,
    name: String,
    geom: Option<photo_svg::SvgGeometry>,
) -> Result<Value> {
    use photocraft_engine::color_cmds::{ColorExt, convert_document, document_profile};
    use photocraft_engine::doc::{Layer, LayerContent, MAX_GROUP_DEPTH, PixelFormat};

    let (dest, parent_path) = {
        let st = current(engine)?;
        let parent = st
            .active_layer
            .and_then(|id| st.doc.path_of(id))
            .map(|mut p| {
                p.pop();
                p
            })
            .unwrap_or_default();
        (st.doc.clone(), parent)
    };
    if !photocraft_engine::layer_copy_cmds::layered(dest.mode) {
        return Err(error("Editable shapes require a layered RGB, Grayscale, CMYK, or Lab document"));
    }
    let locks = dest.locks_at(&parent_path);
    if locks.all || locks.pixels || locks.position || locks.transparency {
        return Err(error("The destination group is locked"));
    }

    let fitted_svg = match geom {
        Some(g) if g.src_w >= 1.0 && g.src_h >= 1.0 => {
            photo_svg::fit_svg_root_to_size(clean_svg, g.src_w, g.src_h)
        }
        _ => clean_svg.to_string(),
    };

    let mut imported = photocraft_io::svg::import_svg_bounded_images(
        file_name,
        fitted_svg.as_bytes(),
        photo_svg::MAX_SVG_IMPORT_IMAGE_PIXELS,
    )
    .map_err(error)?;
    if imported.document.layers.is_empty() {
        return Err(error("The SVG contains no drawable layers"));
    }
    if imported.document.layers.len() > 1 && imported.document.max_group_depth() >= MAX_GROUP_DEPTH {
        imported = photocraft_io::svg::import_svg_with_group_depth(
            file_name,
            fitted_svg.as_bytes(),
            MAX_GROUP_DEPTH.saturating_sub(1),
        )
        .map_err(error)?;
    }

    let report = photo_svg::summarize_svg_document(&imported.document, &imported.warnings);

    let (dx, dy) = if let Some(g) = geom {
        if g.src_w >= 1.0 && g.src_h >= 1.0 {
            (g.src_x.round() as i32, g.src_y.round() as i32)
        } else {
            let c = g.center();
            (
                (c[0] - f64::from(imported.document.size.width) * 0.5).round() as i32,
                (c[1] - f64::from(imported.document.size.height) * 0.5).round() as i32,
            )
        }
    } else {
        (
            ((f64::from(dest.size.width) - f64::from(imported.document.size.width)) * 0.5).round() as i32,
            ((f64::from(dest.size.height) - f64::from(imported.document.size.height)) * 0.5).round() as i32,
        )
    };

    if imported.document.mode != dest.mode || dest.icc_profile.is_some() {
        let profile = document_profile(&dest);
        let settings = &engine.session.color().settings;
        convert_document(&mut imported.document, &profile, settings.intent(), settings.bpc)
            .map_err(error)?;
    }

    let dest_raster_fmt = PixelFormat::new(dest.mode, dest.depth, true);
    fn prep_layers(layers: &mut [Layer], fmt: PixelFormat) {
        for layer in layers {
            if let Some(mask) = &mut layer.mask {
                let mfmt = mask.surface.format().with_sample(fmt.sample);
                if mask.surface.format() != mfmt {
                    mask.surface = mask.surface.convert(mfmt);
                }
            }
            match &mut layer.content {
                LayerContent::Raster(surf) => {
                    if surf.format() != fmt {
                        *surf = surf.convert(fmt);
                    }
                }
                LayerContent::Shape(sh) => {
                    sh.cache = None;
                }
                LayerContent::Group(g) => prep_layers(&mut g.children, fmt),
                _ => {}
            }
        }
    }
    prep_layers(&mut imported.document.layers, dest_raster_fmt);

    if dx != 0 || dy != 0 {
        for layer in &mut imported.document.layers {
            photocraft_engine::commands::translate_layer(&dest, layer, dx, dy);
            photocraft_engine::vector_cmds::translate_vectors(&dest, layer, f64::from(dx), f64::from(dy));
        }
    }

    fn ensure_shape_caches(layers: &mut [Layer], dest: &photocraft_engine::doc::Document) {
        for layer in layers {
            match &mut layer.content {
                LayerContent::Shape(sh) if sh.cache.is_none() => {
                    photocraft_engine::vector_cmds::refresh_shape(dest, sh);
                }
                LayerContent::Group(g) => ensure_shape_caches(&mut g.children, dest),
                _ => {}
            }
        }
    }
    ensure_shape_caches(&mut imported.document.layers, &dest);

    let mut imported_layers: Vec<Layer> = std::mem::take(&mut *imported.document.layers);
    let target_layer = if imported_layers.len() == 1 {
        let mut sole = imported_layers.pop().ok_or_else(|| error("The SVG contains no drawable layers"))?;
        sole.name = name;
        if let LayerContent::Group(ref mut g) = sole.content {
            g.expanded = true;
        }
        sole
    } else {
        Layer::group(name, imported_layers)
    };

    let id = engine
        .session
        .edit("Place Editable SVG Shapes", |doc, active| {
            let id = photocraft_engine::layer_place::insert_new(
                doc,
                *active,
                target_layer,
                photocraft_engine::layer_place::Place::AutoEditable,
            );
            *active = Some(id);
            Ok(id)
        })
        .map_err(error)?;

    Ok(json!({
        "as": "shapes",
        "layer": id.0,
        "editableShapes": report.editable_shapes,
        "rasterizedLayers": report.rasterized_layers,
        "groupCount": report.group_count,
        "offset": [dx, dy],
        "warnings": report.warnings,
    }))
}

fn require_export_target(root:&Path,target:&Path)->Result<()> {
    let dir=root.join("exports");
    if !dir.is_dir(){return Err(error("Create the project export staging folder first"));}
    if std::fs::symlink_metadata(&dir).map_err(error)?.file_type().is_symlink(){return Err(error("The export staging folder must not be a symbolic link"));}
    let allowed=dir.canonicalize().map_err(error)?;
    if !allowed.starts_with(root)||!target.starts_with(&allowed)||target==allowed {
        return Err(error("Exports must use the project's private exports folder"));
    }
    Ok(())
}

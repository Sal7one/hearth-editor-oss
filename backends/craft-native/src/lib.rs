//! Session, ownership and language bridge only. All editing is executed by the complete Craft engines.
#![forbid(unsafe_code)]
use serde::Deserialize;
use serde_json::{Value, json};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, MutexGuard, PoisonError};

mod ledger;
mod photo;
mod photo_svg;
mod video;
#[cfg(test)] mod tests;
#[cfg(test)] mod photo_adapter_tests;
#[cfg(test)] mod photo_placement_draft_tests;
pub use photo::{PhotoSession, PreviewCancel};
pub use photo_svg::{ActiveSvgLayerInfo, PreparedSvgInput, ProcessedSvg, SvgEditabilityReport};
pub use video::{DemoSources, NativeAudioPreview, NativeGainAudition, VideoPreviewCancel, VideoSession};

uniffi::setup_scaffolding!();

#[derive(Debug, thiserror::Error, uniffi::Error)]
#[uniffi(flat_error)]
pub enum CraftError {
    #[error("{0}")]
    Refused(String),
}
type Result<T> = std::result::Result<T, CraftError>;
fn error(value: impl std::fmt::Display) -> CraftError { CraftError::Refused(value.to_string()) }
fn lock<T>(value: &Mutex<T>) -> MutexGuard<'_, T> { value.lock().unwrap_or_else(PoisonError::into_inner) }

#[derive(Clone, Debug, uniffi::Record)]
pub struct NativeImage {
    pub width: u32,
    pub height: u32,
    /// image/png or rgba8; owned bytes returned across the generated bridge.
    pub encoding: String,
    pub bytes: Vec<u8>,
}

#[derive(Clone, Deserialize)]
struct Edit {
    id: String,
    #[serde(default = "empty_params")]
    params: Value,
}
fn empty_params() -> Value { json!({}) }
fn edits(raw: &str) -> Result<Vec<Edit>> {
    if raw.len() > 1_048_576 { return Err(error("The edit draft is too large")); }
    let entries: Vec<Edit> = serde_json::from_str(raw).map_err(error)?;
    if entries.len() > 128 { return Err(error("A draft may contain at most 128 commands")); }
    if entries.iter().any(|e| e.id.len() > 256 || !e.params.is_object()) {
        return Err(error("Commands require a bounded ID and object parameters"));
    }
    Ok(entries)
}
fn previewable(id: &str) -> bool {
    !["file.", "jobs.", "prefs.", "updates.", "actions.", "tts.", "speech.", "print.", "history.", "edit.undo", "edit.redo"]
        .iter().any(|prefix| id.starts_with(prefix))
}
fn direct_command_allowed(id:&str)->bool {
    if matches!(id,"jobs.list"|"jobs.cancel"|"edit.undo"|"edit.redo"|"history.undo"|"history.redo") {return true;}
    previewable(id)
}
fn draft_edits(raw: &str) -> Result<Vec<Edit>> {
    let entries=edits(raw)?;
    if entries.iter().any(|e|!previewable(&e.id)) {return Err(error("This operation requires its explicit file/job action, not a canvas preview"));}
    Ok(entries)
}
fn root(path: String) -> Result<PathBuf> {
    let path = PathBuf::from(path);
    std::fs::create_dir_all(&path).map_err(error)?;
    path.canonicalize().map_err(error)
}
fn contained(root: &Path, path: &str) -> Result<PathBuf> {
    let candidate = PathBuf::from(path);
    let candidate = if candidate.is_absolute() { candidate } else { root.join(candidate) };
    let resolved = if candidate.exists() { candidate.canonicalize().map_err(error)? } else {
        let parent = candidate.parent().ok_or_else(|| error("Missing output folder"))?.canonicalize().map_err(error)?;
        parent.join(candidate.file_name().ok_or_else(|| error("Missing filename"))?)
    };
    if !resolved.starts_with(root) { return Err(error("Files must be staged inside this project's private folder")); }
    Ok(resolved)
}

#[uniffi::export]
pub fn register_photo_font_dir(dir: String) -> Result<u32> {
    let path = PathBuf::from(&dir);
    if !path.is_dir() {
        return Ok(0);
    }
    photocraft_text::fonts::add_font_dir(path.clone());
    let mut eng = photocraft_text::shared().lock().unwrap_or_else(PoisonError::into_inner);
    let mut count = 0u32;
    if let Ok(entries) = std::fs::read_dir(&path) {
        for entry in entries.flatten() {
            let p = entry.path();
            if p.is_file() {
                let ext = p.extension().and_then(|e| e.to_str()).unwrap_or("").to_ascii_lowercase();
                if matches!(ext.as_str(), "ttf" | "otf" | "ttc" | "woff2") {
                    if let Ok(bytes) = std::fs::read(&p) {
                        if bytes.len() <= 32 * 1024 * 1024 {
                            let added = eng.fonts.register_font_data(bytes);
                            count = count.saturating_add(added.len() as u32);
                        }
                    }
                }
            }
        }
    }
    Ok(count)
}

#[uniffi::export]
pub fn register_photo_font_file(path: String) -> Result<Vec<String>> {
    let p = PathBuf::from(&path);
    let meta = std::fs::metadata(&p).map_err(error)?;
    if !meta.is_file() || meta.len() > 32 * 1024 * 1024 {
        return Err(error("Font file must be a regular file up to 32 MB"));
    }
    let bytes = std::fs::read(&p).map_err(error)?;
    let mut eng = photocraft_text::shared().lock().unwrap_or_else(PoisonError::into_inner);
    let families = eng.fonts.register_font_data(bytes);
    if families.is_empty() {
        return Err(error("No usable TTF/OTF font faces found in this file"));
    }
    Ok(families)
}

#[uniffi::export]
pub fn process_svg_markup(
    raw_text: String,
    geometry_json: String,
    strip_background: bool,
    simplify_decimals: bool,
    min_path_len: u32,
    partial: bool,
) -> Result<ProcessedSvg> {
    photo_svg::process_svg_inner(
        &raw_text,
        &geometry_json,
        strip_background,
        simplify_decimals,
        min_path_len,
        partial,
    )
}

#[uniffi::export]
pub fn recolor_svg_markup(svg: String, from_hex: String, to_hex: String) -> Result<ProcessedSvg> {
    photo_svg::recolor_svg_inner(&svg, &from_hex, &to_hex)
}

#[uniffi::export]
pub fn rasterize_svg_to_png(svg: String, max_side: u32) -> Result<Vec<u8>> {
    photo_svg::rasterize_svg_png_inner(&svg, max_side)
}

#[uniffi::export]
pub fn inspect_svg_editability(svg: String) -> Result<SvgEditabilityReport> {
    photo_svg::inspect_svg_editability_inner(&svg)
}

#[uniffi::export]
pub fn pad_png_for_unlimited_svg(png_bytes: Vec<u8>) -> Result<PreparedSvgInput> {
    let decoded = photocraft_codecs::decode_as_with(
        photocraft_codecs::Format::Png,
        &png_bytes,
        &Default::default(),
    )
    .map_err(error)?;
    let (w, h) = decoded.dimensions();
    photo_svg::pad_png_bytes_for_model(&png_bytes, 0.0, 0.0, w as f64, h as f64, w as f64, h as f64)
}

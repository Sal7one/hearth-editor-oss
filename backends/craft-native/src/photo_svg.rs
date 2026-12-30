//! Rust-native `baidu/Unlimited-SVG` preprocessing, SVG sanitization/unpadding, palette
//! extraction & recoloring, live PhotoCraft SVG preview/placement, and crisp rasterization.
//! Zero Kotlin pixel processing: every image/SVG transform runs here through PhotoCraft crates.
use super::*;
use std::collections::HashMap;

const MODEL_SIDE: u32 = 2048;
const MAX_SVG_BYTES: usize = 8 * 1024 * 1024;
pub(crate) const MAX_SVG_IMPORT_IMAGE_PIXELS: u64 = 24_000_000;
const CHECKER_TILE_PX: u32 = 14;
const CHECKER_DARK: (u8, u8, u8) = (0x2B, 0x2B, 0x2E);
const CHECKER_LIGHT: (u8, u8, u8) = (0x3A, 0x3A, 0x3F);

#[derive(Clone, Debug, uniffi::Record)]
pub struct SvgEditabilityReport {
    pub editable_shapes: u32,
    pub rasterized_layers: u32,
    pub group_count: u32,
    pub warnings: Vec<String>,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct PreparedSvgInput {
    pub png_bytes: Vec<u8>,
    pub geometry_json: String,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct ProcessedSvg {
    pub svg: String,
    pub palette_json: String,
    pub element_count: u32,
    pub byte_count: u32,
    pub complete: bool,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct ActiveSvgLayerInfo {
    pub is_svg_layer: bool,
    pub layer_id: String,
    pub layer_name: String,
    pub svg: String,
    pub palette_json: String,
    pub element_count: u32,
    pub byte_count: u32,
}

#[derive(Clone, Copy, Debug, serde::Deserialize, serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct SvgGeometry {
    pub src_x: f64,
    pub src_y: f64,
    pub src_w: f64,
    pub src_h: f64,
    pub pad_x: f64,
    pub pad_y: f64,
    pub scaled_w: f64,
    pub scaled_h: f64,
    pub doc_w: f64,
    pub doc_h: f64,
}

impl SvgGeometry {
    pub(crate) fn center(&self) -> [f64; 2] {
        [self.src_x + self.src_w * 0.5, self.src_y + self.src_h * 0.5]
    }
}

/// Flatten RGBA/RGB/Gray pixels onto white `(255,255,255)`, bilinearly fit to `2048×2048`,
/// and center on RGB `(127,127,127)` matching `baidu/Unlimited-SVG`'s `ImageOps.pad`.
pub(crate) fn pad_rgba_for_model(
    pixels: &[u8],
    in_w: u32,
    in_h: u32,
    channels: usize,
    src_x: f64,
    src_y: f64,
    src_w: f64,
    src_h: f64,
    doc_w: f64,
    doc_h: f64,
) -> Result<PreparedSvgInput> {
    if in_w == 0 || in_h == 0 || !matches!(channels, 1 | 2 | 3 | 4) {
        return Err(error("Invalid source image dimensions for SVG vectorization"));
    }
    let expected = (in_w as usize).saturating_mul(in_h as usize).saturating_mul(channels);
    if pixels.len() < expected {
        return Err(error("Incomplete source image buffer for SVG vectorization"));
    }

    // 1. Composite alpha over solid white so transparent areas do not turn black.
    let mut flat_rgb = vec![255u8; (in_w as usize) * (in_h as usize) * 3];
    for i in 0..(in_w as usize * in_h as usize) {
        let s = i * channels;
        let d = i * 3;
        let (r, g, b, a) = match channels {
            1 => (pixels[s], pixels[s], pixels[s], 255u8),
            2 => (pixels[s], pixels[s], pixels[s], pixels[s + 1]),
            3 => (pixels[s], pixels[s + 1], pixels[s + 2], 255u8),
            _ => (pixels[s], pixels[s + 1], pixels[s + 2], pixels[s + 3]),
        };
        if a == 255 {
            flat_rgb[d] = r;
            flat_rgb[d + 1] = g;
            flat_rgb[d + 2] = b;
        } else if a > 0 {
            let af = a as u32;
            let inv = 255 - af;
            flat_rgb[d] = ((r as u32 * af + 255 * inv + 127) / 255) as u8;
            flat_rgb[d + 1] = ((g as u32 * af + 255 * inv + 127) / 255) as u8;
            flat_rgb[d + 2] = ((b as u32 * af + 255 * inv + 127) / 255) as u8;
        }
    }

    // 2. Fit long edge to 2048 preserving aspect ratio, centered on gray (127, 127, 127).
    let scale = (MODEL_SIDE as f64 / in_w as f64).min(MODEL_SIDE as f64 / in_h as f64);
    let scaled_w = ((in_w as f64 * scale).round() as u32).clamp(1, MODEL_SIDE);
    let scaled_h = ((in_h as f64 * scale).round() as u32).clamp(1, MODEL_SIDE);
    let pad_x = (MODEL_SIDE - scaled_w) / 2;
    let pad_y = (MODEL_SIDE - scaled_h) / 2;

    let mut out = vec![127u8; (MODEL_SIDE as usize) * (MODEL_SIDE as usize) * 3];
    let x_ratio = in_w as f64 / scaled_w as f64;
    let y_ratio = in_h as f64 / scaled_h as f64;
    let max_sx = (in_w - 1) as f64;
    let max_sy = (in_h - 1) as f64;

    for dy in 0..scaled_h {
        let sy = (((dy as f64 + 0.5) * y_ratio) - 0.5).clamp(0.0, max_sy);
        let y0 = sy.floor() as usize;
        let y1 = (y0 + 1).min((in_h - 1) as usize);
        let fy = (sy - y0 as f64) as f32;
        let inv_fy = 1.0 - fy;
        let dst_row = ((pad_y + dy) as usize) * (MODEL_SIDE as usize);
        let row0 = y0 * (in_w as usize);
        let row1 = y1 * (in_w as usize);

        for dx in 0..scaled_w {
            let sx = (((dx as f64 + 0.5) * x_ratio) - 0.5).clamp(0.0, max_sx);
            let x0 = sx.floor() as usize;
            let x1 = (x0 + 1).min((in_w - 1) as usize);
            let fx = (sx - x0 as f64) as f32;
            let inv_fx = 1.0 - fx;

            let i00 = (row0 + x0) * 3;
            let i10 = (row0 + x1) * 3;
            let i01 = (row1 + x0) * 3;
            let i11 = (row1 + x1) * 3;
            let dst = (dst_row + (pad_x + dx) as usize) * 3;

            for c in 0..3 {
                let top = flat_rgb[i00 + c] as f32 * inv_fx + flat_rgb[i10 + c] as f32 * fx;
                let bot = flat_rgb[i01 + c] as f32 * inv_fx + flat_rgb[i11 + c] as f32 * fx;
                out[dst + c] = (top * inv_fy + bot * fy).round().clamp(0.0, 255.0) as u8;
            }
        }
    }

    let img = photocraft_codecs::Image::from_u8(
        MODEL_SIDE,
        MODEL_SIDE,
        photocraft_codecs::ChannelLayout::Rgb,
        out,
    )
    .map_err(error)?;
    let png_bytes = photocraft_codecs::encode(
        &img,
        photocraft_codecs::Format::Png,
        &Default::default(),
    )
    .map_err(error)?;

    let geom = SvgGeometry {
        src_x,
        src_y,
        src_w: src_w.max(1.0),
        src_h: src_h.max(1.0),
        pad_x: pad_x as f64,
        pad_y: pad_y as f64,
        scaled_w: scaled_w as f64,
        scaled_h: scaled_h as f64,
        doc_w: doc_w.max(1.0),
        doc_h: doc_h.max(1.0),
    };
    Ok(PreparedSvgInput {
        png_bytes,
        geometry_json: serde_json::to_string(&geom).map_err(error)?,
    })
}

pub(crate) fn pad_png_bytes_for_model(
    png_bytes: &[u8],
    src_x: f64,
    src_y: f64,
    src_w: f64,
    src_h: f64,
    doc_w: f64,
    doc_h: f64,
) -> Result<PreparedSvgInput> {
    let decoded = photocraft_codecs::decode_as_with(
        photocraft_codecs::Format::Png,
        png_bytes,
        &Default::default(),
    )
    .map_err(error)?;
    let (w, h) = decoded.dimensions();
    let pixel_count = (w as usize).saturating_mul(h as usize);
    let channels = match decoded.layout() {
        photocraft_codecs::ChannelLayout::Gray => 1,
        photocraft_codecs::ChannelLayout::Rgb => 3,
        photocraft_codecs::ChannelLayout::Rgba => 4,
        _ => {
            if pixel_count > 0 && decoded.data().len() % pixel_count == 0 {
                let c = decoded.data().len() / pixel_count;
                if matches!(c, 1 | 2 | 3 | 4) {
                    c
                } else {
                    return Err(error("Unsupported channel layout for SVG preprocessing"));
                }
            } else {
                return Err(error("Unsupported channel layout for SVG preprocessing"));
            }
        }
    };
    pad_rgba_for_model(
        decoded.data(),
        w,
        h,
        channels,
        src_x,
        src_y,
        src_w,
        src_h,
        doc_w,
        doc_h,
    )
}

pub(crate) fn extract_and_close_svg(raw: &str, partial: bool) -> Result<(String, bool)> {
    let lower = raw.to_ascii_lowercase();
    let start = lower.find("<svg").ok_or_else(|| error("Waiting for <svg> output…"))?;
    let slice = &raw[start..];
    if let Some(end_idx) = slice.to_ascii_lowercase().find("</svg>") {
        let full = &slice[..end_idx + 6];
        return Ok((full.to_string(), true));
    }
    if !partial {
        return Err(error("Model output ended before closing </svg> tag."));
    }
    // Trim any incomplete trailing tag and cleanly close open container tags for progressive preview.
    let last_close = slice.rfind('>').ok_or_else(|| error("Waiting for first SVG element…"))?;
    let mut trimmed = slice[..=last_close].to_string();
    // Ensure we never end inside an unclosed attribute quote or broken self-tag.
    if trimmed.len() < 8 {
        return Err(error("Waiting for drawable SVG elements…"));
    }
    let open_g = count_open_tags(&trimmed, "g");
    let open_defs = count_open_tags(&trimmed, "defs");
    let open_clip = count_open_tags(&trimmed, "clippath");
    let open_mask = count_open_tags(&trimmed, "mask");
    for _ in 0..open_clip {
        trimmed.push_str("</clipPath>");
    }
    for _ in 0..open_mask {
        trimmed.push_str("</mask>");
    }
    for _ in 0..open_defs {
        trimmed.push_str("</defs>");
    }
    for _ in 0..open_g {
        trimmed.push_str("</g>");
    }
    trimmed.push_str("</svg>");
    Ok((trimmed, false))
}

fn count_open_tags(xml: &str, tag_lower: &str) -> usize {
    let mut depth = 0usize;
    let bytes = xml.as_bytes();
    let mut i = 0usize;
    while i < bytes.len() {
        if bytes[i] == b'<' {
            let start = i;
            if let Some(rel_end) = xml[i..].find('>') {
                let tag_body = &xml[start + 1..start + rel_end];
                let trimmed = tag_body.trim();
                let closing = trimmed.starts_with('/');
                let self_closing = trimmed.ends_with('/');
                let name_slice = if closing { &trimmed[1..] } else { trimmed };
                let name: String = name_slice
                    .chars()
                    .take_while(|c| c.is_ascii_alphanumeric() || *c == ':' || *c == '-' || *c == '_')
                    .collect();
                if name.eq_ignore_ascii_case(tag_lower) {
                    if closing {
                        depth = depth.saturating_sub(1);
                    } else if !self_closing {
                        depth += 1;
                    }
                }
                i = start + rel_end + 1;
                continue;
            }
        }
        i += 1;
    }
    depth
}

/// Remove unsafe active-content tags/handlers/external hrefs before PhotoCraft parses the SVG.
pub(crate) fn sanitize_svg(input: &str) -> Result<String> {
    if input.len() > MAX_SVG_BYTES {
        return Err(error("SVG exceeds maximum supported size (8 MB)"));
    }
    let mut out = strip_paired_tag(input, "script");
    out = strip_paired_tag(&out, "foreignObject");
    out = strip_inline_event_handlers(&out);
    out = strip_external_refs(&out);
    Ok(out)
}

fn strip_paired_tag(input: &str, tag: &str) -> String {
    let open_pat = format!("<{}", tag.to_ascii_lowercase());
    let close_pat = format!("</{}>", tag.to_ascii_lowercase());
    let mut result = String::with_capacity(input.len());
    let mut cursor = 0usize;
    let lower = input.to_ascii_lowercase();
    while cursor < input.len() {
        if let Some(rel_start) = lower[cursor..].find(&open_pat) {
            let abs_start = cursor + rel_start;
            result.push_str(&input[cursor..abs_start]);
            if let Some(rel_close) = lower[abs_start..].find(&close_pat) {
                cursor = abs_start + rel_close + close_pat.len();
            } else if let Some(rel_gt) = input[abs_start..].find('>') {
                cursor = abs_start + rel_gt + 1;
            } else {
                break;
            }
        } else {
            result.push_str(&input[cursor..]);
            break;
        }
    }
    result
}

fn strip_inline_event_handlers(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    let bytes = input.as_bytes();
    let mut i = 0usize;
    while i < bytes.len() {
        if i + 3 < bytes.len()
            && (i == 0 || bytes[i - 1].is_ascii_whitespace())
            && bytes[i].eq_ignore_ascii_case(&b'o')
            && bytes[i + 1].eq_ignore_ascii_case(&b'n')
            && bytes[i + 2].is_ascii_alphabetic()
        {
            let mut j = i + 2;
            while j < bytes.len() && bytes[j].is_ascii_alphabetic() {
                j += 1;
            }
            while j < bytes.len() && bytes[j].is_ascii_whitespace() {
                j += 1;
            }
            if j < bytes.len() && bytes[j] == b'=' {
                j += 1;
                while j < bytes.len() && bytes[j].is_ascii_whitespace() {
                    j += 1;
                }
                if j < bytes.len() && (bytes[j] == b'"' || bytes[j] == b'\'') {
                    let quote = bytes[j];
                    j += 1;
                    while j < bytes.len() && bytes[j] != quote {
                        j += 1;
                    }
                    if j < bytes.len() {
                        j += 1;
                    }
                    i = j;
                    continue;
                }
            }
        }
        let ch = input[i..].chars().next().unwrap_or(' ');
        out.push(ch);
        i += ch.len_utf8();
    }
    out
}

fn strip_external_refs(input: &str) -> String {
    let mut out = input.replace("javascript:", "");
    out = out.replace("JAVASCRIPT:", "");
    // Drop external http(s) href/xlink:href attributes while keeping internal #id references.
    for prefix in ["href=\"http://", "href=\"https://", "xlink:href=\"http://", "xlink:href=\"https://"] {
        while let Some(pos) = out.find(prefix) {
            let after = pos + prefix.len();
            if let Some(end_q) = out[after..].find('"') {
                out.replace_range(pos..after + end_q + 1, "");
            } else {
                break;
            }
        }
    }
    out
}

fn find_svg_open_tag(svg: &str) -> Option<(usize, usize)> {
    let lower = svg.to_ascii_lowercase();
    let start = lower.find("<svg")?;
    let rel_gt = svg[start..].find('>')?;
    Some((start, start + rel_gt))
}

fn parse_root_viewbox(svg: &str) -> (f64, f64, f64, f64) {
    let Some((start, gt)) = find_svg_open_tag(svg) else {
        return (0.0, 0.0, MODEL_SIDE as f64, MODEL_SIDE as f64);
    };
    let open_tag = &svg[start..=gt];
    if let Some(vb) = extract_attr(open_tag, "viewBox") {
        let nums: Vec<f64> = vb
            .split(|c: char| c == ',' || c.is_ascii_whitespace())
            .filter(|s| !s.is_empty())
            .filter_map(|s| s.parse::<f64>().ok())
            .collect();
        if nums.len() == 4 && nums[2] > 0.0 && nums[3] > 0.0 {
            return (nums[0], nums[1], nums[2], nums[3]);
        }
    }
    let w = extract_attr(open_tag, "width")
        .and_then(|v| v.trim_end_matches("px").parse::<f64>().ok())
        .filter(|v| *v > 0.0)
        .unwrap_or(MODEL_SIDE as f64);
    let h = extract_attr(open_tag, "height")
        .and_then(|v| v.trim_end_matches("px").parse::<f64>().ok())
        .filter(|v| *v > 0.0)
        .unwrap_or(MODEL_SIDE as f64);
    (0.0, 0.0, w, h)
}

fn extract_attr(tag: &str, name: &str) -> Option<String> {
    let lower_tag = tag.to_ascii_lowercase();
    let needle = format!("{}=", name.to_ascii_lowercase());
    let mut search_from = 0usize;
    while let Some(rel) = lower_tag[search_from..].find(&needle) {
        let pos = search_from + rel;
        let boundary_ok = pos == 0 || !tag.as_bytes()[pos - 1].is_ascii_alphanumeric();
        let after = pos + needle.len();
        if boundary_ok && after < tag.len() {
            let q = tag.as_bytes()[after];
            if q == b'"' || q == b'\'' {
                if let Some(end) = tag[after + 1..].find(q as char) {
                    return Some(tag[after + 1..after + 1 + end].to_string());
                }
            }
        }
        search_from = after;
    }
    None
}

fn set_or_replace_attr(open_tag: &str, name: &str, value: &str) -> String {
    let lower_tag = open_tag.to_ascii_lowercase();
    let needle = format!("{}=", name.to_ascii_lowercase());
    let mut search_from = 0usize;
    while let Some(rel) = lower_tag[search_from..].find(&needle) {
        let pos = search_from + rel;
        let boundary_ok = pos == 0 || !open_tag.as_bytes()[pos - 1].is_ascii_alphanumeric();
        let after = pos + needle.len();
        if boundary_ok && after < open_tag.len() {
            let q = open_tag.as_bytes()[after];
            if q == b'"' || q == b'\'' {
                if let Some(end) = open_tag[after + 1..].find(q as char) {
                    let mut next = String::with_capacity(open_tag.len() + value.len());
                    next.push_str(&open_tag[..pos]);
                    next.push_str(&format!("{name}=\"{value}\""));
                    next.push_str(&open_tag[after + 2 + end..]);
                    return next;
                }
            }
        }
        search_from = after;
    }
    if let Some(end) = open_tag.rfind('>') {
        let mut next = String::with_capacity(open_tag.len() + name.len() + value.len() + 6);
        next.push_str(&open_tag[..end]);
        next.push_str(&format!(" {name}=\"{value}\""));
        next.push_str(&open_tag[end..]);
        next
    } else {
        open_tag.to_string()
    }
}

/// Rewrite `<svg>` root `viewBox`, `width`, and `height` to un-pad the 2048×2048 letterbox
/// back onto the exact source canvas or selection coordinates.
fn apply_unpad_viewbox(svg: &str, geom: &SvgGeometry) -> String {
    let Some((start, gt)) = find_svg_open_tag(svg) else { return svg.to_string() };
    let (vx, vy, vw, vh) = parse_root_viewbox(svg);
    let sx = vw / MODEL_SIDE as f64;
    let sy = vh / MODEL_SIDE as f64;
    let nx = vx + geom.pad_x * sx;
    let ny = vy + geom.pad_y * sy;
    let nw = (geom.scaled_w * sx).max(1.0);
    let nh = (geom.scaled_h * sy).max(1.0);

    let mut open_tag = svg[start..=gt].to_string();
    if !open_tag.contains("xmlns=") {
        open_tag = set_or_replace_attr(&open_tag, "xmlns", "http://www.w3.org/2000/svg");
    }
    open_tag = set_or_replace_attr(
        &open_tag,
        "viewBox",
        &format!("{nx:.2} {ny:.2} {nw:.2} {nh:.2}"),
    );
    open_tag = set_or_replace_attr(&open_tag, "width", &format!("{:.0}", geom.src_w.round().max(1.0)));
    open_tag = set_or_replace_attr(&open_tag, "height", &format!("{:.0}", geom.src_h.round().max(1.0)));

    let mut out = String::with_capacity(start + open_tag.len() + svg.len() - gt);
    out.push_str(&svg[..start]);
    out.push_str(&open_tag);
    out.push_str(&svg[gt + 1..]);
    out
}

/// Rewrite `<svg>` root `width`/`height` (ensuring `viewBox` and `xmlns`) so PhotoCraft imports
/// the vector artwork natively scaled to `target_w × target_h`.
pub(crate) fn fit_svg_root_to_size(svg: &str, target_w: f64, target_h: f64) -> String {
    let Some((start, gt)) = find_svg_open_tag(svg) else { return svg.to_string() };
    let (vx, vy, vw, vh) = parse_root_viewbox(svg);
    let mut open_tag = svg[start..=gt].to_string();
    if extract_attr(&open_tag, "viewBox").is_none() {
        open_tag = set_or_replace_attr(
            &open_tag,
            "viewBox",
            &format!("{vx:.2} {vy:.2} {vw:.2} {vh:.2}"),
        );
    }
    if !open_tag.contains("xmlns=") {
        open_tag = set_or_replace_attr(&open_tag, "xmlns", "http://www.w3.org/2000/svg");
    }
    let w_str = format!("{:.2}", target_w.max(1.0));
    let h_str = format!("{:.2}", target_h.max(1.0));
    open_tag = set_or_replace_attr(&open_tag, "width", &w_str);
    open_tag = set_or_replace_attr(&open_tag, "height", &h_str);

    let mut out = String::with_capacity(start + open_tag.len() + svg.len() - gt);
    out.push_str(&svg[..start]);
    out.push_str(&open_tag);
    out.push_str(&svg[gt + 1..]);
    out
}

/// Remove full-canvas gray padding / white backdrop `<rect>` elements for transparent Logos/Calligraphy/Stickers.
fn strip_backdrop_rects(svg: &str, vw: f64, vh: f64) -> String {
    let mut out = String::with_capacity(svg.len());
    let mut cursor = 0usize;
    let mut stripped = 0usize;
    let lower = svg.to_ascii_lowercase();
    while cursor < svg.len() {
        if stripped < 3 {
            if let Some(rel) = lower[cursor..].find("<rect") {
                let abs = cursor + rel;
                if let Some(rel_end) = svg[abs..].find('>') {
                    let tag = &svg[abs..=abs + rel_end];
                    let after_tag = abs + rel_end + 1;
                    let is_self = tag.trim_end().ends_with("/>");
                    let full_end = if is_self {
                        after_tag
                    } else if let Some(rc) = lower[after_tag..].find("</rect>") {
                        after_tag + rc + 7
                    } else {
                        after_tag
                    };
                    if is_backdrop_rect(tag, vw, vh) {
                        out.push_str(&svg[cursor..abs]);
                        cursor = full_end;
                        stripped += 1;
                        continue;
                    }
                    out.push_str(&svg[cursor..full_end]);
                    cursor = full_end;
                    continue;
                }
            }
        }
        out.push_str(&svg[cursor..]);
        break;
    }
    out
}

fn is_backdrop_rect(tag: &str, vw: f64, vh: f64) -> bool {
    let w_attr = extract_attr(tag, "width").unwrap_or_default();
    let h_attr = extract_attr(tag, "height").unwrap_or_default();
    let covers_w = w_attr == "100%"
        || w_attr.trim_end_matches("px").parse::<f64>().ok().is_some_and(|w| w >= vw * 0.85);
    let covers_h = h_attr == "100%"
        || h_attr.trim_end_matches("px").parse::<f64>().ok().is_some_and(|h| h >= vh * 0.85);
    if !covers_w || !covers_h {
        return false;
    }
    let fill = extract_attr(tag, "fill")
        .or_else(|| extract_style_prop(tag, "fill"))
        .unwrap_or_default();
    let Some(hex) = normalize_color_to_hex(&fill) else { return false };
    let (r, g, b) = parse_hex_rgb(&hex).unwrap_or((0, 0, 0));
    let near_white = r >= 242 && g >= 242 && b >= 242;
    let near_pad_gray = (r as i32 - 127).abs() <= 8
        && (g as i32 - 127).abs() <= 8
        && (b as i32 - 127).abs() <= 8;
    near_white || near_pad_gray
}

fn extract_style_prop(tag: &str, prop: &str) -> Option<String> {
    let style = extract_attr(tag, "style")?;
    for part in style.split(';') {
        if let Some((k, v)) = part.split_once(':') {
            if k.trim().eq_ignore_ascii_case(prop) {
                return Some(v.trim().to_string());
            }
        }
    }
    None
}

/// Prune tiny dust `<path>` elements whose `d` attribute is shorter than `min_path_len`.
fn prune_tiny_paths(svg: &str, min_path_len: usize) -> String {
    if min_path_len == 0 {
        return svg.to_string();
    }
    let mut out = String::with_capacity(svg.len());
    let mut cursor = 0usize;
    let lower = svg.to_ascii_lowercase();
    while cursor < svg.len() {
        if let Some(rel) = lower[cursor..].find("<path") {
            let abs = cursor + rel;
            if let Some(rel_end) = svg[abs..].find('>') {
                let tag = &svg[abs..=abs + rel_end];
                let after = abs + rel_end + 1;
                let is_self = tag.trim_end().ends_with("/>");
                let full_end = if is_self {
                    after
                } else if let Some(rc) = lower[after..].find("</path>") {
                    after + rc + 7
                } else {
                    after
                };
                let d_len = extract_attr(tag, "d").map(|d| d.trim().len()).unwrap_or(usize::MAX);
                if d_len < min_path_len {
                    out.push_str(&svg[cursor..abs]);
                    cursor = full_end;
                    continue;
                }
                out.push_str(&svg[cursor..full_end]);
                cursor = full_end;
                continue;
            }
        }
        out.push_str(&svg[cursor..]);
        break;
    }
    out
}

/// Round overly verbose floating-point numbers (e.g. `123.4567` → `123.5`) to compact SVG size.
fn simplify_svg_decimals(svg: &str) -> String {
    let mut out = String::with_capacity(svg.len());
    let bytes = svg.as_bytes();
    let mut i = 0usize;
    while i < bytes.len() {
        if bytes[i].is_ascii_digit() {
            let start = i;
            while i < bytes.len() && bytes[i].is_ascii_digit() {
                i += 1;
            }
            if i < bytes.len() && bytes[i] == b'.' {
                let dot = i;
                i += 1;
                while i < bytes.len() && bytes[i].is_ascii_digit() {
                    i += 1;
                }
                let frac_len = i - dot - 1;
                if frac_len >= 2 {
                    if let Ok(val) = svg[start..i].parse::<f64>() {
                        let rounded = (val * 10.0).round() / 10.0;
                        if (rounded - rounded.round()).abs() < 1e-6 {
                            out.push_str(&format!("{}", rounded.round() as i64));
                        } else {
                            out.push_str(&format!("{rounded:.1}"));
                        }
                        continue;
                    }
                }
            }
            out.push_str(&svg[start..i]);
        } else {
            let ch = svg[i..].chars().next().unwrap_or(' ');
            out.push(ch);
            i += ch.len_utf8();
        }
    }
    out
}

fn normalize_color_to_hex(raw: &str) -> Option<String> {
    let t = raw.trim().to_ascii_lowercase();
    if t.is_empty() || t == "none" || t == "transparent" || t.starts_with("url(") {
        return None;
    }
    match t.as_str() {
        "white" => return Some("#ffffff".into()),
        "black" => return Some("#000000".into()),
        "red" => return Some("#ff0000".into()),
        "green" => return Some("#008000".into()),
        "blue" => return Some("#0000ff".into()),
        "yellow" => return Some("#ffff00".into()),
        "gray" | "grey" => return Some("#808080".into()),
        _ => {}
    }
    if let Some(hex) = t.strip_prefix('#') {
        if hex.len() == 6 && hex.bytes().all(|b| b.is_ascii_hexdigit()) {
            return Some(format!("#{hex}"));
        }
        if hex.len() == 3 && hex.bytes().all(|b| b.is_ascii_hexdigit()) {
            let b = hex.as_bytes();
            return Some(format!(
                "#{}{}{}{}{}{}",
                b[0] as char, b[0] as char, b[1] as char, b[1] as char, b[2] as char, b[2] as char
            ));
        }
        if hex.len() == 8 && hex.bytes().all(|b| b.is_ascii_hexdigit()) {
            return Some(format!("#{}", &hex[..6]));
        }
    }
    if let Some(inner) = t.strip_prefix("rgb(").and_then(|s| s.strip_suffix(')')) {
        let nums: Vec<u8> = inner
            .split(',')
            .filter_map(|p| p.trim().parse::<f64>().ok())
            .map(|v| v.round().clamp(0.0, 255.0) as u8)
            .collect();
        if nums.len() == 3 {
            return Some(format!("#{:02x}{:02x}{:02x}", nums[0], nums[1], nums[2]));
        }
    }
    None
}

fn parse_hex_rgb(hex: &str) -> Option<(u8, u8, u8)> {
    let h = hex.strip_prefix('#')?;
    if h.len() != 6 {
        return None;
    }
    let r = u8::from_str_radix(&h[0..2], 16).ok()?;
    let g = u8::from_str_radix(&h[2..4], 16).ok()?;
    let b = u8::from_str_radix(&h[4..6], 16).ok()?;
    Some((r, g, b))
}

pub(crate) fn analyze_svg(svg: &str, complete: bool) -> ProcessedSvg {
    let mut counts: HashMap<String, u32> = HashMap::new();
    let mut elem_count = 0u32;
    let lower = svg.to_ascii_lowercase();
    for tag in ["<path", "<rect", "<circle", "<ellipse", "<polygon", "<polyline", "<line", "<text"] {
        elem_count = elem_count.saturating_add(lower.matches(tag).count() as u32);
    }

    // Collect hex colors from fill/stroke/stop-color attributes and inline styles.
    let bytes = svg.as_bytes();
    let mut i = 0usize;
    while i < bytes.len() {
        if bytes[i] == b'#' {
            let mut j = i + 1;
            while j < bytes.len() && bytes[j].is_ascii_hexdigit() && (j - i) <= 9 {
                j += 1;
            }
            let len = j - i - 1;
            if len == 3 || len == 6 {
                // Ignore href="#id" references by checking preceding char isn't '=' after href
                let prev = i.checked_sub(1).map(|p| bytes[p]).unwrap_or(b' ');
                if matches!(prev, b'"' | b'\'' | b':' | b' ') {
                    let context_start = lower.floor_char_boundary(i.saturating_sub(16));
                    let ctx = &lower[context_start..i];
                    if !ctx.contains("href=") && !ctx.contains("url(") {
                        if let Some(hex) = normalize_color_to_hex(&svg[i..j]) {
                            *counts.entry(hex).or_insert(0) += 1;
                        }
                    }
                }
            }
            i = j;
            continue;
        }
        if lower.as_bytes()[i..].starts_with(b"rgb(") {
            if let Some(rel_end) = svg[i..].find(')') {
                if let Some(hex) = normalize_color_to_hex(&svg[i..=i + rel_end]) {
                    *counts.entry(hex).or_insert(0) += 1;
                }
                i += rel_end + 1;
                continue;
            }
        }
        i += 1;
    }

    let mut palette: Vec<(String, u32)> = counts.into_iter().collect();
    palette.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
    palette.truncate(14);
    let palette_val: Vec<Value> = palette
        .into_iter()
        .map(|(hex, count)| json!({"hex": hex, "count": count}))
        .collect();

    ProcessedSvg {
        byte_count: svg.len() as u32,
        element_count: elem_count,
        palette_json: Value::Array(palette_val).to_string(),
        svg: svg.to_string(),
        complete,
    }
}

pub(crate) fn process_svg_inner(
    raw_text: &str,
    geometry_json: &str,
    strip_background: bool,
    simplify_decimals: bool,
    min_path_len: u32,
    partial: bool,
) -> Result<ProcessedSvg> {
    let (extracted, complete) = extract_and_close_svg(raw_text, partial)?;
    let mut svg = sanitize_svg(&extracted)?;
    let (_, _, vw, vh) = parse_root_viewbox(&svg);
    if strip_background {
        svg = strip_backdrop_rects(&svg, vw, vh);
    }
    if min_path_len > 0 {
        svg = prune_tiny_paths(&svg, min_path_len as usize);
    }
    if simplify_decimals {
        svg = simplify_svg_decimals(&svg);
    }
    if !geometry_json.trim().is_empty() {
        if let Ok(geom) = serde_json::from_str::<SvgGeometry>(geometry_json) {
            svg = apply_unpad_viewbox(&svg, &geom);
        }
    }
    Ok(analyze_svg(&svg, complete))
}

pub(crate) fn recolor_svg_inner(svg: &str, from_hex: &str, to_hex: &str) -> Result<ProcessedSvg> {
    let from_norm = normalize_color_to_hex(from_hex).ok_or_else(|| error("Invalid source color hex"))?;
    let to_norm = normalize_color_to_hex(to_hex).ok_or_else(|| error("Invalid target color hex"))?;
    let (fr, fg, fb) = parse_hex_rgb(&from_norm).ok_or_else(|| error("Invalid source color hex"))?;

    let mut out = String::with_capacity(svg.len());
    let bytes = svg.as_bytes();
    let lower = svg.to_ascii_lowercase();
    let mut i = 0usize;
    while i < bytes.len() {
        if bytes[i] == b'#' {
            let mut j = i + 1;
            while j < bytes.len() && bytes[j].is_ascii_hexdigit() && (j - i) <= 9 {
                j += 1;
            }
            let len = j - i - 1;
            if len == 3 || len == 6 {
                let prev = i.checked_sub(1).map(|p| bytes[p]).unwrap_or(b' ');
                let ctx = &lower[lower.floor_char_boundary(i.saturating_sub(16))..i];
                if matches!(prev, b'"' | b'\'' | b':' | b' ')
                    && !ctx.contains("href=")
                    && !ctx.contains("url(")
                    && normalize_color_to_hex(&svg[i..j]).as_deref() == Some(from_norm.as_str())
                {
                    out.push_str(&to_norm);
                    i = j;
                    continue;
                }
            }
            out.push_str(&svg[i..j]);
            i = j;
            continue;
        }
        if lower.as_bytes()[i..].starts_with(b"rgb(") {
            if let Some(rel_end) = svg[i..].find(')') {
                let candidate = &svg[i..=i + rel_end];
                if let Some(norm) = normalize_color_to_hex(candidate) {
                    if let Some((r, g, b)) = parse_hex_rgb(&norm) {
                        if r == fr && g == fg && b == fb {
                            out.push_str(&to_norm);
                            i += rel_end + 1;
                            continue;
                        }
                    }
                }
            }
        }
        let ch = svg[i..].chars().next().unwrap_or(' ');
        out.push(ch);
        i += ch.len_utf8();
    }
    Ok(analyze_svg(&out, true))
}

/// Walk a PhotoCraft imported SVG document tree to count editable shapes, rasterized fallbacks,
/// groups, and deduplicated concise import warnings (capped to 6).
pub(crate) fn summarize_svg_document(
    doc: &photocraft_engine::doc::Document,
    raw_warnings: &[String],
) -> SvgEditabilityReport {
    use photocraft_engine::doc::{Layer, LayerContent};
    let mut editable_shapes = 0u32;
    let mut rasterized_layers = 0u32;
    let mut group_count = 0u32;
    let mut stack: Vec<&Layer> = doc.layers.iter().collect();
    while let Some(layer) = stack.pop() {
        match &layer.content {
            LayerContent::Shape(_) => editable_shapes = editable_shapes.saturating_add(1),
            LayerContent::Raster(_) => rasterized_layers = rasterized_layers.saturating_add(1),
            LayerContent::Group(group) => {
                group_count = group_count.saturating_add(1);
                stack.extend(group.children.iter());
            }
            _ => {}
        }
    }

    let mut warnings: Vec<String> = Vec::new();
    for raw in raw_warnings {
        let trimmed = raw.trim();
        if trimmed.is_empty() {
            continue;
        }
        let concise = if trimmed.chars().count() > 200 {
            let mut s: String = trimmed.chars().take(199).collect();
            s.push('…');
            s
        } else {
            trimmed.to_string()
        };
        if !warnings.contains(&concise) {
            warnings.push(concise);
            if warnings.len() >= 6 {
                break;
            }
        }
    }

    SvgEditabilityReport {
        editable_shapes,
        rasterized_layers,
        group_count,
        warnings,
    }
}

/// Sanitize and import an SVG through PhotoCraft's real `photocraft_io::svg` importer in memory
/// to report exact editable ShapeLayer vs rasterized pixel fallback counts and warnings.
pub(crate) fn inspect_svg_editability_inner(svg: &str) -> Result<SvgEditabilityReport> {
    let clean = sanitize_svg(svg)?;
    let imported = photocraft_io::svg::import_svg_bounded_images(
        "inspect.svg",
        clean.as_bytes(),
        MAX_SVG_IMPORT_IMAGE_PIXELS,
    )
    .map_err(error)?;
    Ok(summarize_svg_document(&imported.document, &imported.warnings))
}

/// Halve a straight-alpha RGBA8 buffer by 2× in premultiplied alpha space for crisp downscaling.
fn halve_rgba_premul(w: u32, h: u32, src: &[u8]) -> (u32, u32, Vec<u8>) {
    let nw = (w / 2).max(1);
    let nh = (h / 2).max(1);
    let mut dst = vec![0u8; (nw as usize) * (nh as usize) * 4];
    for dy in 0..nh {
        let sy0 = (dy * 2) as usize;
        let sy1 = ((dy * 2 + 1).min(h - 1)) as usize;
        let row0 = sy0 * (w as usize);
        let row1 = sy1 * (w as usize);
        let dst_row = (dy as usize) * (nw as usize);
        for dx in 0..nw {
            let sx0 = (dx * 2) as usize;
            let sx1 = ((dx * 2 + 1).min(w - 1)) as usize;
            let idxs = [
                (row0 + sx0) * 4,
                (row0 + sx1) * 4,
                (row1 + sx0) * 4,
                (row1 + sx1) * 4,
            ];
            let mut a_sum = 0.0f32;
            let mut pr = 0.0f32;
            let mut pg = 0.0f32;
            let mut pb = 0.0f32;
            for i in idxs {
                let a = src[i + 3] as f32 / 255.0;
                a_sum += a;
                pr += src[i] as f32 * a;
                pg += src[i + 1] as f32 * a;
                pb += src[i + 2] as f32 * a;
            }
            let d = (dst_row + dx as usize) * 4;
            if a_sum > 1e-5 {
                dst[d] = (pr / a_sum).round().clamp(0.0, 255.0) as u8;
                dst[d + 1] = (pg / a_sum).round().clamp(0.0, 255.0) as u8;
                dst[d + 2] = (pb / a_sum).round().clamp(0.0, 255.0) as u8;
                dst[d + 3] = ((a_sum * 0.25) * 255.0).round().clamp(0.0, 255.0) as u8;
            }
        }
    }
    (nw, nh, dst)
}

/// Downscale straight-alpha RGBA8 cleanly using premultiplied mip-halving + premultiplied bilinear.
fn resize_rgba_premul(w: u32, h: u32, src: Vec<u8>, nw: u32, nh: u32) -> (u32, u32, Vec<u8>) {
    if w == nw && h == nh {
        return (w, h, src);
    }
    let mut cw = w;
    let mut ch = h;
    let mut cur = src;
    while cw >= nw.saturating_mul(2) && ch >= nh.saturating_mul(2) && cw > 1 && ch > 1 {
        let (hw, hh, next) = halve_rgba_premul(cw, ch, &cur);
        cw = hw;
        ch = hh;
        cur = next;
    }
    let mut dst = vec![0u8; (nw as usize) * (nh as usize) * 4];
    let xr = cw as f64 / nw as f64;
    let yr = ch as f64 / nh as f64;
    let max_x = (cw - 1) as f64;
    let max_y = (ch - 1) as f64;
    for y in 0..nh {
        let sy = (((y as f64 + 0.5) * yr) - 0.5).clamp(0.0, max_y);
        let y0 = sy.floor() as usize;
        let y1 = (y0 + 1).min((ch - 1) as usize);
        let fy = (sy - y0 as f64) as f32;
        let inv_fy = 1.0 - fy;
        let row0 = y0 * cw as usize;
        let row1 = y1 * cw as usize;
        let drow = y as usize * nw as usize;
        for x in 0..nw {
            let sx = (((x as f64 + 0.5) * xr) - 0.5).clamp(0.0, max_x);
            let x0 = sx.floor() as usize;
            let x1 = (x0 + 1).min((cw - 1) as usize);
            let fx = (sx - x0 as f64) as f32;
            let inv_fx = 1.0 - fx;

            let i00 = (row0 + x0) * 4;
            let i10 = (row0 + x1) * 4;
            let i01 = (row1 + x0) * 4;
            let i11 = (row1 + x1) * 4;

            let w00 = inv_fx * inv_fy;
            let w10 = fx * inv_fy;
            let w01 = inv_fx * fy;
            let w11 = fx * fy;

            let a00 = cur[i00 + 3] as f32 / 255.0;
            let a10 = cur[i10 + 3] as f32 / 255.0;
            let a01 = cur[i01 + 3] as f32 / 255.0;
            let a11 = cur[i11 + 3] as f32 / 255.0;
            let sa = w00 * a00 + w10 * a10 + w01 * a01 + w11 * a11;
            let d = (drow + x as usize) * 4;
            if sa > 1e-5 {
                let pr = w00 * cur[i00] as f32 * a00
                    + w10 * cur[i10] as f32 * a10
                    + w01 * cur[i01] as f32 * a01
                    + w11 * cur[i11] as f32 * a11;
                let pg = w00 * cur[i00 + 1] as f32 * a00
                    + w10 * cur[i10 + 1] as f32 * a10
                    + w01 * cur[i01 + 1] as f32 * a01
                    + w11 * cur[i11 + 1] as f32 * a11;
                let pb = w00 * cur[i00 + 2] as f32 * a00
                    + w10 * cur[i10 + 2] as f32 * a10
                    + w01 * cur[i01 + 2] as f32 * a01
                    + w11 * cur[i11 + 2] as f32 * a11;
                dst[d] = (pr / sa).round().clamp(0.0, 255.0) as u8;
                dst[d + 1] = (pg / sa).round().clamp(0.0, 255.0) as u8;
                dst[d + 2] = (pb / sa).round().clamp(0.0, 255.0) as u8;
                dst[d + 3] = (sa * 255.0).round().clamp(0.0, 255.0) as u8;
            }
        }
    }
    (nw, nh, dst)
}

/// Render an isolated transparency-grid preview of a sanitized SVG aligned 1:1 to `doc_w × doc_h`
/// at `SvgGeometry` placement over a studio-dark neutral alpha checkerboard (`#2B2B2E` / `#3A3A3F`,
/// 14 px tiles) so Overlay ↔ Transparency Grid toggles and Split-Screen Wipes align pixel-for-pixel.
pub(crate) fn render_isolated_svg_preview_inner(
    svg: &str,
    geom: Option<SvgGeometry>,
    doc_w: u32,
    doc_h: u32,
    max_side: u32,
) -> Result<NativeImage> {
    let clean = sanitize_svg(svg)?;
    let (svg_w, svg_h, svg_rgba) = photocraft_io::svg::rasterize_rgba8(clean.as_bytes()).map_err(error)?;
    if svg_w == 0 || svg_h == 0 {
        return Err(error("SVG produced an empty image"));
    }

    // Match photocraft_compose::thumbnail_size(doc, max_side.clamp(64, 2048)) to the exact pixel.
    let doc_w = doc_w.max(1);
    let doc_h = doc_h.max(1);
    let target_max = max_side.clamp(64, 2048);
    let longest = doc_w.max(doc_h);
    let doc_scale = (target_max as f32 / longest as f32).min(1.0);
    let out_w = ((doc_w as f32 * doc_scale).round() as u32).max(1);
    let out_h = ((doc_h as f32 * doc_scale).round() as u32).max(1);

    // 1. Fill output canvas with studio-dark neutral alpha checkerboard (#2B2B2E / #3A3A3F, 14 px tiles).
    let mut out_rgba = vec![0u8; (out_w as usize) * (out_h as usize) * 4];
    for y in 0..out_h {
        let ty = y / CHECKER_TILE_PX;
        let row = (y as usize) * (out_w as usize);
        for x in 0..out_w {
            let tx = x / CHECKER_TILE_PX;
            let (r, g, b) = if (tx + ty) % 2 == 0 {
                CHECKER_DARK
            } else {
                CHECKER_LIGHT
            };
            let d = (row + x as usize) * 4;
            out_rgba[d] = r;
            out_rgba[d + 1] = g;
            out_rgba[d + 2] = b;
            out_rgba[d + 3] = 255;
        }
    }

    // 2. Map SVG placement into document coordinates, then into output preview pixel coordinates.
    let (place_x, place_y, place_w, place_h) = if let Some(g) = geom {
        if g.src_w >= 1.0 && g.src_h >= 1.0 {
            let fit = (g.src_w / svg_w as f64).min(g.src_h / svg_h as f64);
            let pw = svg_w as f64 * fit;
            let ph = svg_h as f64 * fit;
            let px = g.src_x + (g.src_w - pw) * 0.5;
            let py = g.src_y + (g.src_h - ph) * 0.5;
            (px, py, pw, ph)
        } else {
            let pw = svg_w as f64;
            let ph = svg_h as f64;
            ((doc_w as f64 - pw) * 0.5, (doc_h as f64 - ph) * 0.5, pw, ph)
        }
    } else {
        let pw = svg_w as f64;
        let ph = svg_h as f64;
        ((doc_w as f64 - pw) * 0.5, (doc_h as f64 - ph) * 0.5, pw, ph)
    };

    let sx_doc = out_w as f64 / doc_w as f64;
    let sy_doc = out_h as f64 / doc_h as f64;
    let dst_x0_f = place_x * sx_doc;
    let dst_y0_f = place_y * sy_doc;
    let dst_w_f = (place_w * sx_doc).max(1.0);
    let dst_h_f = (place_h * sy_doc).max(1.0);

    // 3. Mip-halve SVG pixels cleanly when downscaling > 2× to prevent thin-stroke aliasing.
    let mut cw = svg_w;
    let mut ch = svg_h;
    let mut cur = svg_rgba;
    let target_w_u32 = (dst_w_f.round() as u32).max(1);
    let target_h_u32 = (dst_h_f.round() as u32).max(1);
    while cw >= target_w_u32.saturating_mul(2) && ch >= target_h_u32.saturating_mul(2) && cw > 1 && ch > 1 {
        let (hw, hh, next) = halve_rgba_premul(cw, ch, &cur);
        cw = hw;
        ch = hh;
        cur = next;
    }

    // 4. Composite SVG over the opaque checkerboard using premultiplied bilinear filtering.
    let x_start = (dst_x0_f.floor() as i64).clamp(0, out_w as i64) as u32;
    let y_start = (dst_y0_f.floor() as i64).clamp(0, out_h as i64) as u32;
    let x_end = ((dst_x0_f + dst_w_f).ceil() as i64).clamp(0, out_w as i64) as u32;
    let y_end = ((dst_y0_f + dst_h_f).ceil() as i64).clamp(0, out_h as i64) as u32;

    if x_end > x_start && y_end > y_start {
        let xr = cw as f64 / dst_w_f;
        let yr = ch as f64 / dst_h_f;
        let max_sx = (cw - 1) as f64;
        let max_sy = (ch - 1) as f64;

        for dy in y_start..y_end {
            let local_y = (dy as f64 + 0.5) - dst_y0_f;
            if local_y < 0.0 || local_y > dst_h_f {
                continue;
            }
            let sy = (local_y * yr - 0.5).clamp(0.0, max_sy);
            let y0 = sy.floor() as usize;
            let y1 = (y0 + 1).min((ch - 1) as usize);
            let fy = (sy - y0 as f64) as f32;
            let inv_fy = 1.0 - fy;
            let row0 = y0 * cw as usize;
            let row1 = y1 * cw as usize;
            let drow = dy as usize * out_w as usize;

            for dx in x_start..x_end {
                let local_x = (dx as f64 + 0.5) - dst_x0_f;
                if local_x < 0.0 || local_x > dst_w_f {
                    continue;
                }
                let sx = (local_x * xr - 0.5).clamp(0.0, max_sx);
                let x0 = sx.floor() as usize;
                let x1 = (x0 + 1).min((cw - 1) as usize);
                let fx = (sx - x0 as f64) as f32;
                let inv_fx = 1.0 - fx;

                let i00 = (row0 + x0) * 4;
                let i10 = (row0 + x1) * 4;
                let i01 = (row1 + x0) * 4;
                let i11 = (row1 + x1) * 4;

                let w00 = inv_fx * inv_fy;
                let w10 = fx * inv_fy;
                let w01 = inv_fx * fy;
                let w11 = fx * fy;

                let a00 = cur[i00 + 3] as f32 / 255.0;
                let a10 = cur[i10 + 3] as f32 / 255.0;
                let a01 = cur[i01 + 3] as f32 / 255.0;
                let a11 = cur[i11 + 3] as f32 / 255.0;
                let sa = (w00 * a00 + w10 * a10 + w01 * a01 + w11 * a11).clamp(0.0, 1.0);
                if sa > 1e-4 {
                    let pr = w00 * cur[i00] as f32 * a00
                        + w10 * cur[i10] as f32 * a10
                        + w01 * cur[i01] as f32 * a01
                        + w11 * cur[i11] as f32 * a11;
                    let pg = w00 * cur[i00 + 1] as f32 * a00
                        + w10 * cur[i10 + 1] as f32 * a10
                        + w01 * cur[i01 + 1] as f32 * a01
                        + w11 * cur[i11 + 1] as f32 * a11;
                    let pb = w00 * cur[i00 + 2] as f32 * a00
                        + w10 * cur[i10 + 2] as f32 * a10
                        + w01 * cur[i01 + 2] as f32 * a01
                        + w11 * cur[i11 + 2] as f32 * a11;
                    let inv_a = 1.0 - sa;
                    let d = (drow + dx as usize) * 4;
                    out_rgba[d] = (pr + out_rgba[d] as f32 * inv_a).round().clamp(0.0, 255.0) as u8;
                    out_rgba[d + 1] = (pg + out_rgba[d + 1] as f32 * inv_a).round().clamp(0.0, 255.0) as u8;
                    out_rgba[d + 2] = (pb + out_rgba[d + 2] as f32 * inv_a).round().clamp(0.0, 255.0) as u8;
                    out_rgba[d + 3] = 255;
                }
            }
        }
    }

    Ok(NativeImage {
        width: out_w,
        height: out_h,
        encoding: "rgba8".into(),
        bytes: out_rgba,
    })
}

/// Rasterize any sanitized SVG to a crisp transparent RGBA PNG via PhotoCraft's `usvg`/`resvg`
/// pipeline (used for Video Studio overlays, offline previews, and standalone transparent PNG export).
pub(crate) fn rasterize_svg_png_inner(svg: &str, max_side: u32) -> Result<Vec<u8>> {
    let clean = sanitize_svg(svg)?;
    let (w, h, rgba) = photocraft_io::svg::rasterize_rgba8(clean.as_bytes()).map_err(error)?;
    if w == 0 || h == 0 {
        return Err(error("SVG produced an empty image"));
    }
    let target_max = max_side.clamp(64, 2048);
    let (out_w, out_h, out_rgba) = if w.max(h) > target_max {
        let scale = target_max as f64 / w.max(h) as f64;
        let nw = ((w as f64 * scale).round() as u32).max(1);
        let nh = ((h as f64 * scale).round() as u32).max(1);
        resize_rgba_premul(w, h, rgba, nw, nh)
    } else {
        (w, h, rgba)
    };
    let img = photocraft_codecs::Image::from_u8(
        out_w,
        out_h,
        photocraft_codecs::ChannelLayout::Rgba,
        out_rgba,
    )
    .map_err(error)?;
    photocraft_codecs::encode(&img, photocraft_codecs::Format::Png, &Default::default())
        .map_err(error)
}

#[cfg(test)]
mod tests {
    use super::*;
    use tempfile::TempDir;

    const TWO_SHAPE_LOGO_SVG: &str = r##"<svg xmlns="http://www.w3.org/2000/svg" width="120" height="120" viewBox="0 0 120 120">
        <rect id="Badge" x="10" y="10" width="44" height="44" fill="#ff0000"/>
        <circle id="Dot" cx="86" cy="82" r="24" fill="#0000ff"/>
    </svg>"##;

    fn find_layer_by_name<'a>(layers: &'a [Value], name: &str) -> Option<&'a Value> {
        for layer in layers {
            if layer.get("name").and_then(Value::as_str) == Some(name) {
                return Some(layer);
            }
            if let Some(children) = layer.get("children").and_then(Value::as_array) {
                if let Some(found) = find_layer_by_name(children, name) {
                    return Some(found);
                }
            }
        }
        None
    }

    #[test]
    fn svg_export_preserves_utf8_and_reopens_as_editable_artwork() {
        let dir = TempDir::new().unwrap();
        let root = dir.path().to_string_lossy().into_owned();
        let session = PhotoSession::new(root.clone()).unwrap();
        std::fs::create_dir(dir.path().join("exports")).unwrap();
        let path = "exports/logo.svg";
        // Looking back 16 bytes from the fill color lands in a multibyte character.
        let svg = TWO_SHAPE_LOGO_SVG.replace(r#"height="44""#, r#"height="44" data-name="🖊🖊🖊文""#);
        assert_eq!(analyze_svg(&svg, true).element_count, 2);
        let recolored = recolor_svg_inner(&svg, "#ff0000", "#00ff00").unwrap();
        let report: Value = serde_json::from_str(&session.export_svg_file(path.into(), recolored.svg.clone()).unwrap()).unwrap();
        let bytes = std::fs::read(dir.path().join(path)).unwrap();
        assert_eq!(report["format"], "svg");
        assert_eq!(report["bytes"], bytes.len());
        assert_eq!(bytes, recolored.svg.as_bytes());
        assert!(recolored.svg.contains("#00ff00"));
        drop(session);
        let reopened = PhotoSession::new(root).unwrap();
        let doc: Value = serde_json::from_str(&reopened.open(path.into()).unwrap()).unwrap();
        let layers = doc["layers"].as_array().unwrap();
        assert!(find_layer_by_name(layers, "Badge").is_some());
        assert!(find_layer_by_name(layers, "Dot").is_some());
    }

    #[test]
    fn malformed_svg_cannot_replace_a_previous_render() {
        let dir = TempDir::new().unwrap();
        let session = PhotoSession::new(dir.path().to_string_lossy().into_owned()).unwrap();
        std::fs::create_dir(dir.path().join("exports")).unwrap();
        let path = "exports/logo.svg";
        session.export_svg_file(path.into(), TWO_SHAPE_LOGO_SVG.into()).unwrap();
        for bad in ["", "<svg><path", "<svg><g></svg>", "<html></html>"] {
            assert!(session.export_svg_file(path.into(), bad.into()).is_err());
            assert_eq!(std::fs::read_to_string(dir.path().join(path)).unwrap(), TWO_SHAPE_LOGO_SVG);
        }
    }

    #[test]
    fn svg_shapes_edit_reopen_and_export_round_trip() {
        let dir = TempDir::new().unwrap();
        let dir_str = dir.path().to_string_lossy().into_owned();
        let session = PhotoSession::new(dir_str.clone()).unwrap();
        session
            .create(json!({"width": 320, "height": 240, "background": "white"}).to_string())
            .unwrap();

        // b) Inspect editability on a 2-shape logo SVG.
        let report = inspect_svg_editability(TWO_SHAPE_LOGO_SVG.to_string()).unwrap();
        assert!(
            report.editable_shapes >= 2,
            "expected >= 2 editable shapes, got {report:?}"
        );
        assert_eq!(report.rasterized_layers, 0, "unexpected rasterized layers: {report:?}");

        // c) Apply as editable shapes into a named Layer Group "Logo" positioned via SvgGeometry.
        let geom = SvgGeometry {
            src_x: 40.0,
            src_y: 30.0,
            src_w: 120.0,
            src_h: 120.0,
            pad_x: 0.0,
            pad_y: 0.0,
            scaled_w: 2048.0,
            scaled_h: 2048.0,
            doc_w: 320.0,
            doc_h: 240.0,
        };
        let geom_json = serde_json::to_string(&geom).unwrap();
        let applied_raw = session
            .apply_svg_result(
                TWO_SHAPE_LOGO_SVG.to_string(),
                geom_json,
                "shapes".into(),
                "Logo".into(),
            )
            .unwrap();
        let applied: Value = serde_json::from_str(&applied_raw).unwrap();
        let layers = applied["document"]["layers"].as_array().unwrap();
        let logo_group = find_layer_by_name(layers, "Logo").expect("Logo group must exist");
        assert_eq!(logo_group["kind"].as_str(), Some("Group"));
        let children = logo_group["children"].as_array().unwrap();
        assert_eq!(children.len(), 2, "Logo group must contain both ShapeLayers");

        let badge_id = find_layer_by_name(children, "Badge")
            .expect("Badge shape must exist")["id"]
            .as_u64()
            .unwrap();
        let dot_id = find_layer_by_name(children, "Dot")
            .expect("Dot shape must exist")["id"]
            .as_u64()
            .unwrap();
        assert_ne!(badge_id, dot_id);

        // d) Select ONE ShapeLayer ("Badge") and recolor ONLY that shape via `shape.edit`.
        session
            .execute("layer.select".into(), json!({"layer": badge_id}).to_string())
            .unwrap();
        let edited_raw = session
            .execute("shape.edit".into(), json!({"fill": "#00ff00"}).to_string())
            .unwrap();
        let edited: Value = serde_json::from_str(&edited_raw).unwrap();
        assert_eq!(edited["fill"].as_str(), Some("#00ff00"));

        let dot_info_before: Value = serde_json::from_str(
            &session
                .execute("shape.info".into(), json!({"layer": dot_id}).to_string())
                .unwrap(),
        )
        .unwrap();
        assert_eq!(
            dot_info_before["fill"].as_str(),
            Some("#0000ff"),
            "untouched shape must keep original blue fill"
        );

        // e) Drop & reopen a brand-new PhotoSession from the exact same directory (.pcraft round-trip).
        drop(session);
        let reopened = PhotoSession::new(dir_str).unwrap();
        let reopened_doc: Value = serde_json::from_str(&reopened.inspect().unwrap()).unwrap();
        let reopened_layers = reopened_doc["layers"].as_array().unwrap();
        let reopened_group =
            find_layer_by_name(reopened_layers, "Logo").expect("Logo group must survive reopen");
        assert_eq!(reopened_group["kind"].as_str(), Some("Group"));
        let reopened_children = reopened_group["children"].as_array().unwrap();
        assert_eq!(reopened_children.len(), 2);

        let reopened_badge_id = find_layer_by_name(reopened_children, "Badge").unwrap()["id"]
            .as_u64()
            .unwrap();
        let reopened_dot_id = find_layer_by_name(reopened_children, "Dot").unwrap()["id"]
            .as_u64()
            .unwrap();

        // f) Verify edited shape kept #00ff00, untouched shape kept #0000ff, and exports succeed.
        let badge_after: Value = serde_json::from_str(
            &reopened
                .execute("shape.info".into(), json!({"layer": reopened_badge_id}).to_string())
                .unwrap(),
        )
        .unwrap();
        let dot_after: Value = serde_json::from_str(
            &reopened
                .execute("shape.info".into(), json!({"layer": reopened_dot_id}).to_string())
                .unwrap(),
        )
        .unwrap();
        assert_eq!(badge_after["fill"].as_str(), Some("#00ff00"));
        assert_eq!(dot_after["fill"].as_str(), Some("#0000ff"));

        std::fs::create_dir_all(dir.path().join("exports")).unwrap();
        let png_res_raw = reopened
            .export_svg_png_file(
                "exports/logo.png".into(),
                TWO_SHAPE_LOGO_SVG.to_string(),
                512,
            )
            .unwrap();
        let png_res: Value = serde_json::from_str(&png_res_raw).unwrap();
        assert_eq!(png_res["format"].as_str(), Some("png"));
        assert!(png_res["bytes"].as_u64().unwrap_or(0) > 64);
        let png_bytes = std::fs::read(dir.path().join("exports/logo.png")).unwrap();
        assert!(png_bytes.starts_with(b"\x89PNG\r\n\x1a\n"));
        let decoded = photocraft_codecs::decode(&png_bytes).unwrap();
        assert_eq!(decoded.layout(), photocraft_codecs::ChannelLayout::Rgba);
        // Corner pixel (0, 0) outside the shapes must stay transparent.
        assert_eq!(decoded.data()[3], 0);

        let svg_res_raw = reopened
            .export_svg_file("exports/logo.svg".into(), TWO_SHAPE_LOGO_SVG.to_string())
            .unwrap();
        let svg_res: Value = serde_json::from_str(&svg_res_raw).unwrap();
        assert_eq!(svg_res["format"].as_str(), Some("svg"));
        assert!(svg_res["bytes"].as_u64().unwrap_or(0) > 32);
        let svg_written = std::fs::read_to_string(dir.path().join("exports/logo.svg")).unwrap();
        assert!(svg_written.contains("<svg") && svg_written.contains("</svg>"));
    }

    #[test]
    fn svg_shapes_apply_is_single_undoable_step_and_scales_to_geometry() {
        let dir = TempDir::new().unwrap();
        let session = PhotoSession::new(dir.path().to_string_lossy().into_owned()).unwrap();
        session
            .create(json!({"width": 320, "height": 240, "background": "white"}).to_string())
            .unwrap();

        let before: Value = serde_json::from_str(&session.inspect().unwrap()).unwrap();
        let before_layers = before["layers"].as_array().unwrap().len();
        let before_history = before["history"].as_array().unwrap().len();

        // Scale the 120×120 logo up to 240×240 placed at (40, 0).
        let geom = SvgGeometry {
            src_x: 40.0,
            src_y: 0.0,
            src_w: 240.0,
            src_h: 240.0,
            pad_x: 0.0,
            pad_y: 0.0,
            scaled_w: 2048.0,
            scaled_h: 2048.0,
            doc_w: 320.0,
            doc_h: 240.0,
        };
        let applied: Value = serde_json::from_str(
            &session
                .apply_svg_result(
                    TWO_SHAPE_LOGO_SVG.to_string(),
                    serde_json::to_string(&geom).unwrap(),
                    "shapes".into(),
                    "ScaledLogo".into(),
                )
                .unwrap(),
        )
        .unwrap();
        assert_eq!(
            applied["document"]["history"].as_array().unwrap().len(),
            before_history + 1,
            "multi-shape import must record exactly ONE atomic undoable history step"
        );
        let group = find_layer_by_name(applied["document"]["layers"].as_array().unwrap(), "ScaledLogo")
            .expect("ScaledLogo group must exist");
        let badge = find_layer_by_name(group["children"].as_array().unwrap(), "Badge").unwrap();
        // Original rect (10,10,44,44) scaled 2× + offset (40,0) => (60,20,88,88)
        let bounds = badge["bounds"].as_array().unwrap();
        let bx = bounds[0].as_i64().unwrap();
        let by = bounds[1].as_i64().unwrap();
        let bw = bounds[2].as_i64().unwrap();
        let bh = bounds[3].as_i64().unwrap();
        assert!((bx - 60).abs() <= 2 && (by - 20).abs() <= 2, "unexpected scaled origin: {bounds:?}");
        assert!((bw - 88).abs() <= 2 && (bh - 88).abs() <= 2, "unexpected scaled size: {bounds:?}");

        // ONE undo must remove the entire Logo group cleanly.
        session.execute("edit.undo".into(), "{}".into()).unwrap();
        let undone: Value = serde_json::from_str(&session.inspect().unwrap()).unwrap();
        assert_eq!(undone["layers"].as_array().unwrap().len(), before_layers);
        assert!(find_layer_by_name(undone["layers"].as_array().unwrap(), "ScaledLogo").is_none());
    }

    #[test]
    fn svg_editability_reports_rasterized_fallback_and_warnings() {
        let filtered_svg = r##"<svg xmlns="http://www.w3.org/2000/svg" width="100" height="100">
            <defs><filter id="blur"><feGaussianBlur stdDeviation="2"/></filter></defs>
            <g id="Soft" filter="url(#blur)"><rect x="10" y="10" width="40" height="40" fill="#ff0000"/></g>
            <circle cx="75" cy="75" r="15" fill="#0000ff"/>
        </svg>"##;
        let report = inspect_svg_editability(filtered_svg.to_string()).unwrap();
        assert_eq!(report.editable_shapes, 1);
        assert_eq!(report.rasterized_layers, 1);
        assert!(!report.warnings.is_empty());
        assert!(report.warnings.len() <= 6);
    }

    #[test]
    fn svg_isolated_preview_aligns_with_overlay_and_renders_checkerboard() {
        let dir = TempDir::new().unwrap();
        let session = PhotoSession::new(dir.path().to_string_lossy().into_owned()).unwrap();
        session
            .create(json!({"width": 320, "height": 240, "background": "white"}).to_string())
            .unwrap();

        let geom = SvgGeometry {
            src_x: 40.0,
            src_y: 30.0,
            src_w: 120.0,
            src_h: 120.0,
            pad_x: 0.0,
            pad_y: 0.0,
            scaled_w: 2048.0,
            scaled_h: 2048.0,
            doc_w: 320.0,
            doc_h: 240.0,
        };
        let geom_json = serde_json::to_string(&geom).unwrap();

        let overlay = session
            .preview_svg_overlay(TWO_SHAPE_LOGO_SVG.to_string(), geom_json.clone(), 160, false)
            .unwrap();
        let overlay_decoded = photocraft_codecs::decode(&overlay.bytes).unwrap();

        let isolated = session
            .preview_svg_overlay(TWO_SHAPE_LOGO_SVG.to_string(), geom_json, 160, true)
            .unwrap();
        assert_eq!(isolated.encoding, "rgba8");
        assert_eq!(
            (isolated.width, isolated.height),
            overlay_decoded.dimensions(),
            "isolated preview must match overlay preview dimensions pixel-for-pixel"
        );
        assert_eq!(
            isolated.bytes.len(),
            (isolated.width as usize) * (isolated.height as usize) * 4
        );

        // Verify 14px studio-dark checkerboard in transparent top-left corner: (0,0) = #2B2B2E, (14,0) = #3A3A3F.
        assert_eq!(&isolated.bytes[0..4], &[0x2B, 0x2B, 0x2E, 0xFF]);
        let tile2 = 14usize * 4;
        assert_eq!(&isolated.bytes[tile2..tile2 + 4], &[0x3A, 0x3A, 0x3F, 0xFF]);

        // Verify red Badge pixel at doc (60, 50) -> scaled 0.5 => preview (30, 25) is bright red!
        let badge_idx = (25usize * isolated.width as usize + 30usize) * 4;
        assert!(isolated.bytes[badge_idx] > 230 && isolated.bytes[badge_idx + 1] < 25 && isolated.bytes[badge_idx + 2] < 25);
    }
}

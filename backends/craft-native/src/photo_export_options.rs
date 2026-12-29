//! Translation of documented PhotoCraft export options. Unknown fields fail closed.
use super::*;
use photocraft_codecs::{DdsCompression, DpxBits, ExrCompression, JpegFormat, PngCompression, PngStereo, TiffCompression};
use photocraft_io::{ExportOptions, TgaBits, XmpEmbed};

#[derive(Default, Deserialize)]
#[serde(default, rename_all = "camelCase", deny_unknown_fields)]
struct Requested {
    quality: Option<u8>, jpeg_quality: Option<u8>, jpeg_chroma_subsampling: Option<bool>, jpeg_format: Option<String>,
    png_compression: Option<String>, png_interlaced: Option<bool>, png_stereo: Option<String>,
    webp_quality: Option<u8>, webp_lossless: Option<bool>,
    tiff_compression: Option<String>, tiff_big_tiff: Option<bool>, tiff_layers: Option<bool>,
    exr_compression: Option<String>, dpx_bits: Option<u64>, dds_compression: Option<String>, dds_mipmaps: Option<bool>,
    embed_icc: Option<bool>, embed_metadata: Option<bool>, xmp: Option<String>,
    tga_bits: Option<u64>, force_psb: Option<bool>, image_previews: Option<bool>, psd_maximize_compatibility: Option<bool>,
}

fn valid_quality(value: u8, name: &str, minimum: u8) -> Result<u8> {
    if (minimum..=100).contains(&value) { Ok(value) } else { Err(error(format!("{name} must be {minimum}–100"))) }
}
fn wrong_format(option: &str, format: &str) -> CraftError { error(format!("{option} does not apply to {format}")) }

/// Returns explicit settings with PhotoCraft defaults; all validation occurs before output is written.
pub(super) fn parse(format: &str, raw: &str) -> Result<ExportOptions> {
    if raw.len() > 65_536 { return Err(error("Export options are too large")); }
    let settings: Requested=serde_json::from_str(raw).map_err(error)?;
    let ext=format.trim_start_matches('.').to_ascii_lowercase();
    let png=["png","apng"].contains(&ext.as_str());
    let jpeg=["jpg","jpeg","jpe","jfif"].contains(&ext.as_str());
    let webp=ext=="webp";let tiff=["tif","tiff"].contains(&ext.as_str());
    if settings.quality.is_some() && !jpeg && !webp {return Err(wrong_format("quality",&ext));}
    if (settings.jpeg_quality.is_some()||settings.jpeg_chroma_subsampling.is_some()||settings.jpeg_format.is_some())&&!jpeg{return Err(wrong_format("JPEG settings",&ext));}
    if (settings.png_compression.is_some()||settings.png_interlaced.is_some()||settings.png_stereo.is_some())&&!png{return Err(wrong_format("PNG settings",&ext));}
    if (settings.webp_quality.is_some()||settings.webp_lossless.is_some())&&!webp{return Err(wrong_format("WebP settings",&ext));}
    if (settings.tiff_compression.is_some()||settings.tiff_big_tiff.is_some()||settings.tiff_layers.is_some())&&!tiff{return Err(wrong_format("TIFF settings",&ext));}
    if settings.exr_compression.is_some()&&ext!="exr"{return Err(wrong_format("OpenEXR settings",&ext));}
    if settings.dpx_bits.is_some()&&ext!="dpx"{return Err(wrong_format("DPX settings",&ext));}
    if (settings.dds_compression.is_some()||settings.dds_mipmaps.is_some())&&ext!="dds"{return Err(wrong_format("DDS settings",&ext));}
    if settings.tga_bits.is_some()&&!(["tga","icb","vda","vst"].contains(&ext.as_str())){return Err(wrong_format("TGA settings",&ext));}
    if (settings.force_psb.is_some()||settings.image_previews.is_some()||settings.psd_maximize_compatibility.is_some())&&!(["psd","psb"].contains(&ext.as_str())){return Err(wrong_format("PSD settings",&ext));}
    let mut out=ExportOptions::default();
    if jpeg {if let Some(q)=settings.jpeg_quality.or(settings.quality){out.encode.jpeg_quality=valid_quality(q,"JPEG quality",1)?;}}
    if let Some(v)=settings.jpeg_chroma_subsampling {out.encode.jpeg_chroma_subsampling=v;}
    if let Some(v)=settings.jpeg_format {out.encode.jpeg_format=JpegFormat::parse(&v).ok_or_else(||error("jpegFormat must be baseline, optimized or progressive"))?;}
    if let Some(v)=settings.png_compression {out.encode.png_compression=match v.as_str(){"none"=>PngCompression::None,"fast"=>PngCompression::Fast,"default"=>PngCompression::Default,"best"=>PngCompression::Best,_=>return Err(error("pngCompression must be none, fast, default or best"))};}
    if let Some(v)=settings.png_interlaced {out.encode.png_interlaced=v;}
    if let Some(v)=settings.png_stereo {out.encode.png_stereo=match v.as_str(){"none"=>None,"crossFuse"=>Some(PngStereo::CrossFuse),"divergingFuse"=>Some(PngStereo::DivergingFuse),_=>return Err(error("pngStereo must be none, crossFuse or divergingFuse"))};}
    if webp {
        let quality=settings.webp_quality.or(settings.quality);
        if let Some(q)=quality{out.encode.webp_quality=valid_quality(q,"WebP quality",0)?;}
        out.encode.webp_lossless=settings.webp_lossless.unwrap_or(quality.is_none());
        if out.encode.webp_lossless && quality.is_some(){return Err(error("WebP quality applies only to lossy output; omit quality for lossless"));}
    }
    if let Some(v)=settings.tiff_compression {out.encode.tiff_compression=match v.as_str(){"none"=>TiffCompression::None,"lzw"=>TiffCompression::Lzw,"deflate"=>TiffCompression::Deflate,"packBits"=>TiffCompression::PackBits,_=>return Err(error("tiffCompression must be none, lzw, deflate or packBits"))};}
    if let Some(v)=settings.tiff_big_tiff {out.encode.tiff_bigtiff=v;}
    if let Some(v)=settings.tiff_layers {out.tiff_layers=v;}
    if let Some(v)=settings.exr_compression {out.encode.exr_compression=match v.as_str(){"none"=>ExrCompression::None,"rle"=>ExrCompression::Rle,"zip1"=>ExrCompression::Zip1,"zip16"=>ExrCompression::Zip16,"piz"=>ExrCompression::Piz,_=>return Err(error("exrCompression must be none, rle, zip1, zip16 or piz"))};}
    if let Some(v)=settings.dpx_bits {out.encode.dpx_bits=Some(DpxBits::from_bits(v).ok_or_else(||error("dpxBits must be 8, 10, 12 or 16"))?);}
    if let Some(v)=settings.dds_compression {out.encode.dds.compression=DdsCompression::from_name(&v).ok_or_else(||error("ddsCompression must be none, bc1, bc2 or bc3"))?;}
    if let Some(v)=settings.dds_mipmaps {out.encode.dds.mipmaps=v;}
    if let Some(v)=settings.embed_icc {out.encode.embed_icc=v;}
    if let Some(v)=settings.embed_metadata {out.encode.embed_metadata=v;}
    if let Some(v)=settings.xmp {out.xmp=match v.as_str(){"all"=>XmpEmbed::All,"none"=>XmpEmbed::None,_=>return Err(error("xmp must be all or none"))};}
    if let Some(v)=settings.tga_bits {out.tga_bits=Some(TgaBits::from_bits(v).ok_or_else(||error("tgaBits must be 24 or 32"))?);}
    if let Some(v)=settings.force_psb {out.force_psb=v;}
    if let Some(v)=settings.image_previews {out.image_previews=v;}
    if let Some(v)=settings.psd_maximize_compatibility {out.psd_maximize_compatibility=v;}
    // Linked document references are never granted ambient filesystem access by this adapter.
    out.read_linked_files=false;
    Ok(out)
}

pub(super) fn capabilities() -> String {
    let codecs=photocraft_codecs::Format::ALL.into_iter().map(|format|{
        let c=format.caps();json!({"name":format.name(),"extensions":format.extensions(),"mimeType":format.mime_type(),
            "read":c.read,"write":c.write,"alpha":c.alpha,"icc":c.icc,"exif":c.exif,"xmp":c.xmp,"animation":c.animation,"lossy":c.lossy})
    }).collect::<Vec<_>>();
    json!({"codecs":codecs,"documents":[{"name":"PhotoCraft","extensions":["pcraft"],"read":true,"write":true},
        {"name":"Photoshop","extensions":["psd","psb"],"read":true,"write":true},
        {"name":"OpenRaster","extensions":["ora"],"read":true,"write":true},
        {"name":"PDF","extensions":["pdf"],"read":false,"write":true}],
        "scope":"writer availability in this build; per-document compatibility and warnings are determined during export"}).to_string()
}

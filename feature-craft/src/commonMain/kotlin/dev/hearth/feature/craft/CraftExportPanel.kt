package dev.hearth.feature.craft

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlinx.serialization.json.*

private data class ExportChoice(val id: String, val label: String, val detail: String)

// These are writers declared by the pinned PhotoCraft build. Availability and individual
// document compatibility are still decided by the native writer at export time.
private val photoFormats =
    listOf(
        ExportChoice("png", "PNG", "Flattened · lossless"),
        ExportChoice("jpg", "JPEG", "Flattened · smaller files"),
        ExportChoice("webp", "WebP", "Flattened · web"),
        ExportChoice("svg", "SVG", "Scalable vector · active SVG layer"),
        ExportChoice("tiff", "TIFF", "Flattened · print"),
        ExportChoice("pcraft", "PhotoCraft", "Editable document"),
        ExportChoice("psd", "PSD", "Layered interchange"),
        ExportChoice("psb", "PSB", "Large layered interchange"),
        ExportChoice("ora", "OpenRaster", "Layered interchange"),
        ExportChoice("pdf", "PDF", "Document"),
        ExportChoice("gif", "GIF", "Single image"),
        ExportChoice("bmp", "BMP", "Flattened image"),
        ExportChoice("tga", "TGA", "Flattened image"),
        ExportChoice("ico", "ICO", "Icon · up to 256 × 256"),
        ExportChoice("dds", "DDS", "Texture"),
        ExportChoice("exr", "OpenEXR", "High dynamic range"),
        ExportChoice("hdr", "Radiance HDR", "High dynamic range"),
        ExportChoice("dpx", "DPX", "Film frame"),
        ExportChoice("cin", "Cineon", "Film frame"),
        ExportChoice("fits", "FITS", "Scientific image"),
        ExportChoice("jxl", "JPEG XL", "Lossless image"),
        ExportChoice("pnm", "Netpbm", "Image interchange"),
        ExportChoice("qoi", "QOI", "Lossless image"),
        ExportChoice("iff", "IFF", "Image interchange"),
    )
private val videoFormats =
    listOf(
        ExportChoice("h264", "H.264", "MP4 · widely compatible"),
        ExportChoice("hevc", "HEVC", "MP4 · smaller video"),
        ExportChoice("prores", "ProRes", "MOV · editing master"),
        ExportChoice("dnxhr", "DNxHR", "MOV · editing master"),
        ExportChoice("apv", "APV", "MOV · editing master"),
        ExportChoice("mjpeg", "Motion JPEG", "MOV · frame based"),
        ExportChoice("mxf-op1a", "MXF OP1a", "Broadcast container"),
        ExportChoice("gif", "GIF", "Animated image"),
        ExportChoice("wav", "WAV", "Audio only"),
        ExportChoice("aiff", "AIFF", "Audio only"),
        ExportChoice("aac", "AAC", "Audio only"),
        ExportChoice("flac", "FLAC", "Audio only · lossless"),
    )

internal val videoExportFormats = videoFormats.map { it.id }.toSet()

internal fun photoExportSeed(id: String?): String {
    val normalized = if (id == "jpeg") "jpg" else id
    return normalized?.takeIf { value -> photoFormats.any { it.id == value } } ?: "png"
}

private val photoMetadataFormats = setOf("png", "jpg", "jpeg", "webp", "tiff", "tif", "psd", "psb")
private val validPngCompressions = setOf("none", "fast", "default", "best")
private val validJpegFormats = setOf("baseline", "optimized", "progressive")
private val validTiffCompressions = setOf("none", "lzw", "deflate", "packBits")

internal fun buildPhotoExportOptionsJson(
    format: String,
    quality: Int = 92,
    webpLossless: Boolean = false,
    pngCompression: String = "default",
    jpegFormat: String = "baseline",
    psdMaximizeCompatibility: Boolean = true,
    tiffCompression: String = "lzw",
    tiffLayers: Boolean = false,
    stripMetadata: Boolean = false,
    embedIcc: Boolean = true,
): String {
    val ext = format.trim().trimStart('.').lowercase()
    return buildJsonObject {
        when (ext) {
            "png", "apng" -> {
                put("pngCompression", pngCompression.takeIf { it in validPngCompressions } ?: "default")
            }
            "jpg", "jpeg", "jpe", "jfif" -> {
                put("jpegQuality", quality.coerceIn(1, 100))
                put("jpegFormat", jpegFormat.takeIf { it in validJpegFormats } ?: "baseline")
            }
            "webp" -> {
                put("webpLossless", webpLossless)
                if (!webpLossless) {
                    put("webpQuality", quality.coerceIn(0, 100))
                }
            }
            "psd", "psb" -> {
                put("psdMaximizeCompatibility", psdMaximizeCompatibility)
            }
            "tiff", "tif" -> {
                put("tiffCompression", tiffCompression.takeIf { it in validTiffCompressions } ?: "lzw")
                put("tiffLayers", tiffLayers)
            }
        }
        if (ext in photoMetadataFormats) {
            put("embedMetadata", !stripMetadata)
            put("xmp", if (stripMetadata) "none" else "all")
            put("embedIcc", embedIcc)
        }
    }.toString()
}

@Composable
internal fun CraftExportPanel(
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
    onExportLayersZip: ((Boolean) -> Unit)? = null,
) {
    ExportJobStatus(state, onAction)
    val deliveries = remember(state.width, state.height) { videoDeliveries(state.width, state.height) }
    val seed = videoExportSeed(state.videoExportPresetId, deliveries) ?: deliveries.first()
    val initial = if (state.photo) photoExportSeed(state.photoExportFormatId) else seed.format
    val exportKey = listOf(state.projectId, state.activeVideoSequenceId, state.photo, state.videoExportPresetId, initial)
    var format by rememberSaveable(exportKey) { mutableStateOf(initial) }
    var trimToArtwork by rememberSaveable(state.photo) { mutableStateOf(false) }
    var quality by rememberSaveable(state.photo) { mutableFloatStateOf(92f) }
    var webpLossless by rememberSaveable(state.photo) { mutableStateOf(false) }
    var pngCompression by rememberSaveable(state.photo) { mutableStateOf("default") }
    var jpegFormat by rememberSaveable(state.photo) { mutableStateOf("baseline") }
    var psdMaximizeCompatibility by rememberSaveable(state.photo) { mutableStateOf(true) }
    var tiffCompression by rememberSaveable(state.photo) { mutableStateOf("lzw") }
    var tiffLayers by rememberSaveable(state.photo) { mutableStateOf(false) }
    var stripMetadata by rememberSaveable(state.photo) { mutableStateOf(false) }
    var embedIcc by rememberSaveable(state.photo) { mutableStateOf(true) }
    var includeAudio by rememberSaveable(exportKey) { mutableStateOf(true) }
    var captions by rememberSaveable(exportKey) { mutableStateOf(false) }
    var width by rememberSaveable(exportKey) { mutableStateOf(seed.size?.width?.toString().orEmpty()) }
    var height by rememberSaveable(exportKey) { mutableStateOf(seed.size?.height?.toString().orEmpty()) }
    var fps by rememberSaveable(exportKey) { mutableStateOf(seed.size?.fps?.toString().orEmpty()) }
    var advanced by rememberSaveable(exportKey) { mutableStateOf(false) }
    var extra by rememberSaveable(exportKey) { mutableStateOf(if (state.photo) "{}" else seed.options.toString()) }
    val span = remember(state.clips, state.duration) { state.exportSpan() }
    var clipRange by rememberSaveable(exportKey, span) { mutableStateOf(false) }
    val choices = if (state.photo) photoFormats else videoFormats
    val hasSvg = state.svgStudio.activeLayerIsSvg || !state.svgStudio.processedSvg.isNullOrBlank()
    val primaryIds =
        if (state.photo) {
            if (hasSvg) setOf("svg", "png", "jpg", "webp", "psd") else setOf("png", "jpg", "webp", "psd")
        } else {
            setOf("h264", "hevc", "gif")
        }
    val primaryChoices = remember(state.photo, hasSvg) { choices.filter { it.id in primaryIds } }
    val moreChoices = remember(state.photo, hasSvg) { choices.filter { it.id !in primaryIds } }
    var showMoreFormats by rememberSaveable(exportKey) { mutableStateOf(false) }
    val choice = choices.first { it.id == format }
    val extras = remember(extra) { parseCraftParameters(extra) }
    val audioOnly = format in audioExportIds
    val review = remember(state.photo, format, width, height, fps, includeAudio, captions, extras, span, clipRange) {
        if (state.photo) VideoExportReview()
        else reviewVideoExport(format, width, height, fps, includeAudio, captions, extras, span.takeIf { clipRange })
    }
    val valid = state.photo || review.request != null
    fun chooseFormat(next: String) {
        if (!state.photo && next != format && extras != null) {
            extra = JsonObject(extras - setOf("bitrateKbps", "proresProfile", "dnxProfile", "apvProfile")).toString()
        }
        format = next
    }

    val haptic = LocalHapticFeedback.current
    if (state.photo && state.width > 0 && state.height > 0) {
        val hasLockedBg = state.layers.any { it.isBackground } ||
            state.tools.any { it.id == "layer.new.layerFromBackground" && it.enabled }
        val trimSupported = format != "svg"
        Column(
            Modifier.fillMaxWidth()
                .clip(HearthShapes.field)
                .background(HearthColors.surface2)
                .border(1.dp, HearthColors.line.copy(alpha = 0.65f), HearthShapes.field)
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    state.text("Export Bounds", "نطاق التصدير", "导出范围"),
                    style = HearthType.label,
                    color = HearthColors.textPrimary,
                )
                Text(
                    "${state.width} × ${state.height} px",
                    style = HearthType.numeric,
                    color = HearthColors.ember,
                )
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HearthChoiceChip(
                    state.text(
                        "Full Canvas (${state.width}×${state.height})",
                        "كامل اللوحة (${state.width}×${state.height})",
                        "完整画布 (${state.width}×${state.height})",
                    ),
                    !trimToArtwork || !trimSupported,
                    { trimToArtwork = false },
                    enabled = !state.busy,
                )
                HearthChoiceChip(
                    state.text("Fit Artwork (Trim alpha)", "ملاءمة التصميم (قص الشفافية)", "紧贴图像（修剪透明边）"),
                    trimToArtwork && trimSupported,
                    { trimToArtwork = true },
                    enabled = !state.busy && trimSupported,
                )
            }
            Text(
                if (trimToArtwork && trimSupported) {
                    state.text(
                        "Trims empty transparent margins on export so the output file tightly matches your artwork without altering your working canvas.",
                        "يقص الهوامش الشفافة الفارغة عند التصدير ليطابق الملف الناتج التصميم بدقة دون تغيير لوحة العمل.",
                        "导出时自动裁去外围透明边距，使文件紧贴图像内容，同时保持工作画布不变。",
                    )
                } else {
                    state.text(
                        "Exports the exact canvas (${state.width} × ${state.height} px), preserving your layer position, scale, and margins.",
                        "يصدّر اللوحة بالأبعاد الدقيقة (${state.width} × ${state.height} بكسل) مع الحفاظ على موضع الطبقة والهوامش.",
                        "按精确画布尺寸 (${state.width} × ${state.height} 像素) 导出，保留图层位置、缩放与边距。",
                    )
                },
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            if (!hasLockedBg && format in setOf("jpg", "bmp")) {
                Text(
                    state.text(
                        "Warning: ${choice.label} does not support transparency — clear pixels will flatten to an opaque background. Choose PNG or WebP to keep transparency.",
                        "تنبيه: صيغة ${choice.label} لا تدعم الشفافية — ستُدمج المساحات الشفافة كخلفية مصمتة. اختر PNG أو WebP للحفاظ على الشفافية.",
                        "提示：${choice.label} 不支持透明通道，透明区域将被拼合为不透明背景。请选择 PNG 或 WebP 保留透明。",
                    ),
                    style = HearthType.caption,
                    color = HearthColors.ember,
                )
            }
        }
    }
    if (!state.photo) {
        Text(state.text("Quick export", "تصدير سريع", "快速导出"), style = HearthType.label, color = HearthColors.textPrimary)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            deliveries.forEach { target ->
                val selected = target.format == format && target.options == extras &&
                    (audioOnly || width == target.size?.width?.toString().orEmpty() &&
                        height == target.size?.height?.toString().orEmpty() && fps == target.size?.fps?.toString().orEmpty())
                HearthChoiceChip(
                    state.deliveryLabel(target), selected,
                    {
                        format = target.format
                        showMoreFormats = false
                        width = target.size?.width?.toString().orEmpty()
                        height = target.size?.height?.toString().orEmpty()
                        fps = target.size?.fps?.toString().orEmpty()
                        extra = target.options.toString()
                    },
                    Modifier.hearthTag("craft.export.preset.${target.id}"),
                    enabled = !state.busy,
                )
            }
        }
        if (span != null) {
            val cleared = extras?.withoutExportRange()
            fun selectRange(selected: Boolean) {
                if (cleared != null && cleared != extras) extra = cleared.toString()
                clipRange = selected
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HearthChoiceChip(
                    state.text("Full timeline", "المخطط الكامل", "完整时间线"), !clipRange && extras == cleared,
                    { selectRange(false) }, Modifier.hearthTag("craft.export.range.all"), enabled = !state.busy,
                )
                HearthChoiceChip(
                    state.text("Selected time", "الوقت المحدد", "所选时段") +
                        " · ${timelineTime(span.start)} – ${timelineTime(span.end)}",
                    clipRange, { selectRange(true) }, Modifier.hearthTag("craft.export.range.selected"), enabled = !state.busy,
                )
            }
            if (clipRange) Text(
                state.text("Includes all tracks within the selected clip’s time span.",
                    "يشمل جميع المسارات ضمن مدة المقطع المحدد.", "导出所选片段时间范围内的所有轨道。"),
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
        }
    }
    Text(
        state.text("Format", "الصيغة", "格式"),
        style = HearthType.label,
        color = HearthColors.textPrimary,
    )
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        primaryChoices.forEach { option ->
            HearthChoiceChip(
                option.label,
                format == option.id,
                {
                    chooseFormat(option.id)
                    showMoreFormats = false
                },
                enabled = !state.busy,
            )
        }
        if (moreChoices.isNotEmpty()) {
            HearthChoiceChip(
                if (format !in primaryIds) choice.label
                else state.text("More…", "المزيد…", "更多…"),
                showMoreFormats || format !in primaryIds,
                { showMoreFormats = !showMoreFormats },
                enabled = !state.busy,
            )
        }
    }
    AnimatedVisibility(
        visible = showMoreFormats && moreChoices.isNotEmpty(),
        enter = fadeIn(hearthMotionSpec(HearthMotion.standardMillis)) + expandVertically(hearthMotionSpec(HearthMotion.standardMillis)),
        exit = fadeOut(hearthMotionSpec(HearthMotion.quickMillis)) + shrinkVertically(hearthMotionSpec(HearthMotion.quickMillis)),
    ) {
        HearthDropdown(
            state.text("All formats", "كل الصيغ", "所有格式"),
            choices.map { HearthDropdownOption(it.id, "${it.label} · ${it.detail}") },
            format,
            { chooseFormat(it) },
            modifier = Modifier.fillMaxWidth(),
            enabled = !state.busy,
        )
    }
    Text(
        when {
            state.photo && format in setOf("psd", "psb") && state.layers.size > 1 ->
                "${choice.detail} · ${state.layers.size} ${state.text("layers preserved", "طبقات محفوظة", "保留图层")}"
            state.photo && format == "tiff" && tiffLayers && state.layers.size > 1 ->
                "${state.text("Layered · print", "متعدد الطبقات · طباعة", "分层 · 印刷")} · ${state.layers.size} ${state.text("layers preserved", "طبقات محفوظة", "保留图层")}"
            else -> choice.detail
        },
        style = HearthType.caption,
        color = HearthColors.textSecondary,
    )
    if (state.photo) {
        when (format) {
            "webp" -> {
                ExportToggle(
                    state.text("Lossless WebP", "WebP بدون فقدان", "无损 WebP"),
                    webpLossless,
                    !state.busy,
                    detail =
                        if (webpLossless) {
                            state.text(
                                "Exact pixel-perfect output with alpha and zero compression artifacts.",
                                "نتيجة مطابقة تماماً للبكسل مع الشفافية ودون أي فقدان للجودة.",
                                "完全保留原始像素与透明通道，无任何压缩画质损失。",
                            )
                        } else {
                            state.text(
                                "Smaller web files using adjustable lossy compression.",
                                "ملفات ويب أصغر حجماً مع ضغط قابل للضبط.",
                                "采用可调有损压缩以获得更小的网页文件。",
                            )
                        },
                ) {
                    webpLossless = it
                }
                AnimatedVisibility(
                    visible = !webpLossless,
                    enter = fadeIn(hearthMotionSpec(HearthMotion.standardMillis)) + expandVertically(hearthMotionSpec(HearthMotion.standardMillis)),
                    exit = fadeOut(hearthMotionSpec(HearthMotion.quickMillis)) + shrinkVertically(hearthMotionSpec(HearthMotion.quickMillis)),
                ) {
                    HearthRulerSlider(
                        quality,
                        { quality = it },
                        state.text("Quality", "الجودة", "质量"),
                        "${quality.toInt()}%",
                        range = 1f..100f,
                        step = 1f,
                        enabled = !state.busy,
                    )
                }
            }
            "png" -> {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        state.text("Compression", "مستوى الضغط", "压缩级别"),
                        style = HearthType.label,
                        color = HearthColors.textPrimary,
                    )
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(
                            "fast" to state.text("Fast", "سريع", "快速"),
                            "default" to state.text("Default", "افتراضي", "默认"),
                            "best" to state.text("Best", "الأفضل", "最高"),
                        ).forEach { (id, label) ->
                            HearthChoiceChip(
                                label,
                                pngCompression == id,
                                { pngCompression = id },
                                enabled = !state.busy,
                            )
                        }
                    }
                    Text(
                        state.text(
                            "PNG is always lossless; Best creates smaller files while Fast saves quicker.",
                            "صيغة PNG دائماً بدون فقدان؛ الأفضل ينتج ملفاً أصغر بينما السريع يحفظ بسرعة أكبر.",
                            "PNG 始终为无损格式；“最高”可生成更小文件，“快速”保存更快。",
                        ),
                        style = HearthType.caption,
                        color = HearthColors.textSecondary,
                    )
                }
            }
            "jpg" -> {
                HearthRulerSlider(
                    quality,
                    { quality = it },
                    state.text("Quality", "الجودة", "质量"),
                    "${quality.toInt()}%",
                    range = 1f..100f,
                    step = 1f,
                    enabled = !state.busy,
                )
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        state.text("Encoding", "الترميز", "编码方式"),
                        style = HearthType.label,
                        color = HearthColors.textPrimary,
                    )
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(
                            "baseline" to state.text("Baseline", "أساسي", "基线"),
                            "optimized" to state.text("Optimized", "محسّن", "优化"),
                            "progressive" to state.text("Progressive", "تدريجي", "渐进式"),
                        ).forEach { (id, label) ->
                            HearthChoiceChip(
                                label,
                                jpegFormat == id,
                                { jpegFormat = id },
                                enabled = !state.busy,
                            )
                        }
                    }
                }
            }
            "psd", "psb" -> {
                ExportToggle(
                    state.text("Maximize Compatibility", "تعزيز التوافق", "最大兼容性"),
                    psdMaximizeCompatibility,
                    !state.busy,
                    detail =
                        state.text(
                            "Embeds a flattened composite preview for wider app and OS compatibility.",
                            "يدمج معاينة مسطّحة لضمان توافق أوسع مع التطبيقات والأنظمة.",
                            "嵌入拼合预览图像，以提高其他软件与系统的兼容性。",
                        ),
                ) {
                    psdMaximizeCompatibility = it
                }
            }
            "tiff" -> {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        state.text("Compression", "الضغط", "压缩方式"),
                        style = HearthType.label,
                        color = HearthColors.textPrimary,
                    )
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(
                            "none" to state.text("None", "بلا", "无"),
                            "lzw" to "LZW",
                            "deflate" to "Deflate",
                        ).forEach { (id, label) ->
                            HearthChoiceChip(
                                label,
                                tiffCompression == id,
                                { tiffCompression = id },
                                enabled = !state.busy,
                            )
                        }
                    }
                    ExportToggle(
                        state.text("Preserve Layers", "حفظ الطبقات", "保留图层"),
                        tiffLayers,
                        !state.busy,
                        detail =
                            state.text(
                                "Stores individual editable layers inside the TIFF file instead of flattening.",
                                "يحفظ الطبقات القابلة للتعديل داخل ملف TIFF بدلاً من تسطيحها.",
                                "在 TIFF 文件中保留独立可编辑图层，而不拼合。",
                            ),
                    ) {
                        tiffLayers = it
                    }
                }
            }
        }
        if (format in photoMetadataFormats) {
            Column(
                Modifier.fillMaxWidth()
                    .clip(HearthShapes.field)
                    .background(HearthColors.surface2)
                    .border(1.dp, HearthColors.line.copy(alpha = 0.65f), HearthShapes.field)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    state.text("Metadata & Color Profile", "البيانات الوصفية وملف الألوان", "元数据与色彩配置文件"),
                    style = HearthType.label,
                    color = HearthColors.textPrimary,
                )
                ExportToggle(
                    state.text("Strip EXIF / XMP (Privacy)", "إزالة EXIF / XMP (الخصوصية)", "移除 EXIF / XMP（隐私）"),
                    stripMetadata,
                    !state.busy,
                    detail =
                        state.text(
                            "Removes camera, GPS, and XMP metadata before writing the file.",
                            "يزيل بيانات الكاميرا والموقع وXMP قبل حفظ الملف.",
                            "写入文件前移除相机、GPS 与 XMP 元数据。",
                        ),
                ) {
                    stripMetadata = it
                }
                ExportToggle(
                    state.text("Embed ICC Color Profile", "تضمين ملف ألوان ICC", "嵌入 ICC 色彩配置文件"),
                    embedIcc,
                    !state.busy,
                    detail =
                        state.text(
                            "Preserves accurate color reproduction across displays and apps.",
                            "يحافظ على دقة الألوان عبر الشاشات والتطبيقات.",
                            "在不同显示器与应用间保持准确色彩还原。",
                        ),
                ) {
                    embedIcc = it
                }
            }
        }
    }
    if (!state.photo) {
        if (!audioOnly) {
            val remaining = extras?.withoutVideoPresetOverrides()
            val overridden = remaining != extras
            fun choosePreset(preset: VideoExportPreset?) {
                if (overridden) extra = remaining.toString()
                width = preset?.width?.toString().orEmpty()
                height = preset?.height?.toString().orEmpty()
                fps = preset?.fps?.toString().orEmpty()
            }
            val presets = remember(state.width, state.height) { videoExportPresets(state.width, state.height) }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                HearthChoiceChip(
                    state.text("Original", "الأصلي", "原始"),
                    !overridden && width.isBlank() && height.isBlank() && fps.isBlank(),
                    { choosePreset(null) },
                    enabled = !state.busy,
                )
                presets.forEach { preset ->
                    HearthChoiceChip(
                        "${preset.width} × ${preset.height} · ${preset.fps} fps",
                        !overridden && width == preset.width.toString() && height == preset.height.toString() && fps == preset.fps.toString(),
                        { choosePreset(preset) },
                        enabled = !state.busy,
                    )
                }
            }
        }
        if (!audioOnly && format != "gif") {
            ExportToggle(
                state.text("Include audio", "تضمين الصوت", "包含音频"),
                includeAudio,
                !state.busy,
            ) {
                includeAudio = it
            }
        }
        if (!audioOnly) {
            ExportToggle(
                state.text("Burn captions into video", "دمج الترجمة في الفيديو", "将字幕烧录到视频"),
                captions,
                !state.busy,
            ) {
                captions = it
            }
        }
        HearthButton(
            if (advanced) state.text("Hide advanced options", "إخفاء الخيارات المتقدمة", "隐藏高级选项")
            else state.text("Advanced options", "خيارات متقدمة", "高级选项"),
            { advanced = !advanced },
            variant = HearthButtonVariant.Quiet,
            compact = true,
        )
        AnimatedVisibility(
            visible = advanced,
            enter = fadeIn(hearthMotionSpec(HearthMotion.standardMillis)) + expandVertically(hearthMotionSpec(HearthMotion.standardMillis)),
            exit = fadeOut(hearthMotionSpec(HearthMotion.quickMillis)) + shrinkVertically(hearthMotionSpec(HearthMotion.quickMillis)),
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!audioOnly) {
                ExportProfileChoices(state, format, extras) { extra = it.toString() }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HearthTextField(
                        width,
                        { width = normalizeDigitsAndUnits(it) },
                        state.text("Width", "العرض", "宽度"),
                        Modifier.weight(1f),
                        enabled = !state.busy,
                        numeric = true,
                    )
                    HearthTextField(
                        height,
                        { height = normalizeDigitsAndUnits(it) },
                        state.text("Height", "الارتفاع", "高度"),
                        Modifier.weight(1f),
                        enabled = !state.busy,
                        numeric = true,
                    )
                }
                HearthTextField(
                    fps,
                    { fps = normalizeDigitsAndUnits(it).replace(',', '.') },
                    state.text(
                        "Frames per second · optional",
                        "الإطارات بالثانية · اختياري",
                        "每秒帧数 · 可选",
                    ),
                    Modifier.fillMaxWidth(),
                    enabled = !state.busy,
                )
            }
            Text(
                state.text(
                    "Additional FilmCraft settings (JSON)",
                    "إعدادات FilmCraft إضافية (JSON)",
                    "其他 FilmCraft 设置（JSON）",
                ),
                style = HearthType.label,
                color = HearthColors.textPrimary,
            )
            HearthTextField(
                extra,
                { extra = it },
                state.text("Additional settings", "إعدادات إضافية", "其他设置"),
                Modifier.fillMaxWidth(),
                enabled = !state.busy,
                singleLine = false,
                error =
                    if (extras == null)
                        state.text("Enter a JSON object", "أدخل كائن JSON", "请输入 JSON 对象")
                    else null,
            )
            Text(
                state.text(
                    "These settings override the controls above; the file destination is chosen separately.",
                    "تتجاوز هذه الإعدادات عناصر التحكم أعلاه؛ يُختار موقع الملف بشكل منفصل.",
                    "这些设置覆盖上方控件；文件位置另行选择。",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            }
        }
        if (review.issue != null) {
            Text(
                state.exportIssueLabel(review.issue),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
        } else if (review.request != null) {
            val resolved = review.request
            val details = buildList {
                add(choice.label)
                if (!audioOnly) {
                    if ("preset" in resolved || "scale" in resolved || "settings" in resolved) {
                        add(state.text("Custom settings", "إعدادات مخصصة", "自定义设置"))
                    } else {
                        val w = resolved["width"] ?: state.width
                        val h = resolved["height"] ?: state.height
                        add("$w × $h")
                        val rate = (resolved["fps"] as? JsonPrimitive)?.content?.removeSuffix(".0")
                        add(rate?.let { "$it fps" } ?: state.text("Source fps", "معدل المصدر", "原始帧率"))
                    }
                    resolved["bitrateKbps"]?.let { add("$it kbps") }
                    if (resolved["audio"] == JsonPrimitive(false)) add(state.text("Silent", "بدون صوت", "静音"))
                }
                if (!clipRange && resolved["range"] != JsonPrimitive("entire"))
                    add(state.text("Custom range", "نطاق مخصص", "自定义范围"))
            }
            Text(details.joinToString(" · "), style = HearthType.caption,
                color = HearthColors.textPrimary, modifier = Modifier.hearthTag("craft.export.summary"))
        }
    }
    HearthButton(
        state.text("Export file…", "تصدير ملف…", "导出文件…"),
        {
            haptic.hearthConfirm()
            val optionsJson =
                if (state.photo) {
                    buildPhotoExportOptionsJson(
                        format = format,
                        quality = quality.toInt(),
                        webpLossless = webpLossless,
                        pngCompression = pngCompression,
                        jpegFormat = jpegFormat,
                        psdMaximizeCompatibility = psdMaximizeCompatibility,
                        tiffCompression = tiffCompression,
                        tiffLayers = tiffLayers,
                        stripMetadata = stripMetadata,
                        embedIcc = embedIcc,
                    )
                } else {
                    review.json ?: return@HearthButton
                }
            val shouldTrim = state.photo && trimToArtwork && format != "svg"
            onAction(CraftAction.Export(format, optionsJson, trimTransparent = shouldTrim))
        },
        Modifier.fillMaxWidth().padding(top = 4.dp).hearthTag("craft.export.submit"),
        icon = HearthIconName.Export,
        enabled = !state.busy && !state.exportActive && !state.exportRetryAvailable && state.draftCount == 0 && valid,
    )
    if (state.photo) PhotoBatchPanel(state, onAction)
    if (state.photo && state.layers.size > 1 && onExportLayersZip != null) {
        var visibleOnly by rememberSaveable(state.projectId) { mutableStateOf(true) }
        val count = remember(state.layers, visibleOnly) { selectExportableLayers(state.layers, visibleOnly).size }
        Column(
            Modifier.fillMaxWidth()
                .clip(HearthShapes.field)
                .background(HearthColors.surface2)
                .border(1.dp, HearthColors.line.copy(alpha = 0.65f), HearthShapes.field)
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HearthIcon(HearthIconName.Layers, null, Modifier.size(16.dp), tint = HearthColors.ember)
                    Text(
                        state.text("Multi-Layer Package", "حزمة الطبقات المتعددة", "多图层打包导出"),
                        style = HearthType.label,
                        color = HearthColors.textPrimary,
                    )
                }
                Text(
                    "$count ${state.text("layers", "طبقات", "个图层")}",
                    style = HearthType.numeric,
                    color = HearthColors.ember,
                )
            }
            Text(
                state.text(
                    "One full-canvas PNG per artwork layer. Groups and adjustments are excluded.",
                    "ملف PNG بمقاس اللوحة لكل طبقة رسم، باستثناء المجموعات وطبقات الضبط.",
                    "每个图像图层导出为全画布 PNG，不包含组和调整图层。",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HearthChoiceChip(state.text("Visible only", "الظاهرة فقط", "仅可见"), visibleOnly,
                    { visibleOnly = true }, enabled = !state.busy)
                HearthChoiceChip(state.text("Include hidden", "تضمين المخفية", "包含隐藏图层"), !visibleOnly,
                    { visibleOnly = false }, enabled = !state.busy)
            }
            HearthButton(
                state.text("Export $count layers (ZIP)", "تصدير $count طبقة (ZIP)", "导出 $count 个图层 (ZIP)"),
                {
                    haptic.hearthConfirm()
                    onExportLayersZip(visibleOnly)
                },
                Modifier.fillMaxWidth().hearthTag("craft.export.layers_zip"),
                icon = HearthIconName.Layers,
                variant = HearthButtonVariant.Secondary,
                enabled = count > 0 && !state.busy && state.draftCount == 0,
            )
        }
    }
}

@Composable
private fun ExportToggle(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    detail: String? = null,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier.weight(1f).padding(end = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(label, style = HearthType.label, color = HearthColors.textPrimary)
            if (!detail.isNullOrBlank()) {
                Text(detail, style = HearthType.caption, color = HearthColors.textSecondary)
            }
        }
        Switch(checked, onChange, enabled = enabled)
    }
}

private fun CraftWorkspaceState.deliveryLabel(delivery: VideoDelivery) = when (delivery.id) {
    "original" -> text("Match source", "مثل المصدر", "匹配源") + " · H.264"
    "share" -> text("Share", "مشاركة", "分享") + " · 720p"
    "full_hd" -> "H.264 · 1080p"
    "compact" -> "HEVC · 1080p"
    "master" -> "ProRes HQ"
    "gif" -> "GIF · 12 fps"
    else -> text("Audio", "صوت", "音频") + " · WAV"
}

private fun CraftWorkspaceState.exportIssueLabel(issue: VideoExportIssue) = when (issue) {
    VideoExportIssue.SIZE -> text(
        "Enter both dimensions from 2 to 32,768 px, up to 268 MP in total.",
        "أدخل البعدين من ٢ إلى ٣٢٧٦٨ بكسل، بحد أقصى ٢٦٨ ميغابكسل.", "宽度和高度均需为 2 至 32,768 像素，总像素最多为 2.68 亿。",
    )
    VideoExportIssue.EVEN -> text("Use even numbers for video width and height.",
        "استخدم أرقاماً زوجية لعرض الفيديو وارتفاعه.", "视频宽高均需为偶数。")
    VideoExportIssue.RATE -> text("Choose a frame rate above 0 and up to 1,000 fps.",
        "اختر معدل إطارات أكبر من ٠ وحتى ١٠٠٠ إطار في الثانية.", "帧率须大于 0 且不超过 1,000 fps。")
    VideoExportIssue.MULTIPLE_FILES -> text("Export one file at a time. Remove the separate subtitle file in Advanced options.",
        "أزِل ملف الترجمة المنفصل من الخيارات المتقدمة لتصدير ملف واحد.", "一次只能导出一个文件。请在高级选项中移除单独的字幕文件。")
    VideoExportIssue.FORMAT -> text("The advanced settings conflict with this format. Pick a quick export to reset them.",
        "الإعدادات المتقدمة غير متوافقة مع هذه الصيغة. اختر تصديراً سريعاً لإعادة ضبطها.", "高级设置与当前格式冲突。选择快速导出可重置。")
    VideoExportIssue.SETTINGS -> text("Check the JSON in Advanced options. The project and destination are set by the editor.",
        "راجع JSON في الخيارات المتقدمة. يحدّد المحرر المشروع ومكان الحفظ.", "请检查高级选项中的 JSON。项目和目标位置由编辑器指定。")
    VideoExportIssue.TOO_LARGE -> text("Reduce export settings to 64 KiB or less.",
        "قلل حجم إعدادات التصدير إلى ٦٤ كيلوبايت أو أقل.", "导出设置不能超过 64 KiB。")
}

@Composable
private fun ExportProfileChoices(
    state: CraftWorkspaceState,
    format: String,
    extras: JsonObject?,
    onChange: (JsonObject) -> Unit,
) {
    val (field, choices) = when (format) {
        "h264", "hevc" -> "bitrateKbps" to listOf("2000", "4000", "8000", "16000", "32000")
        "prores" -> "proresProfile" to listOf("proxy", "lt", "standard", "hq", "4444", "4444xq")
        "dnxhr" -> "dnxProfile" to listOf("lb", "sq", "hq", "hqx")
        "apv" -> "apvProfile" to listOf("422-10", "422-12", "444-10", "444-12")
        else -> return
    }
    val bitrate = field == "bitrateKbps"
    Text(
        if (bitrate) state.text("Target bitrate", "معدل البت المستهدف", "目标码率")
        else state.text("Codec profile", "ملف الترميز", "编码配置"),
        style = HearthType.label, color = HearthColors.textPrimary,
    )
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        HearthChoiceChip(
            state.text("Default", "افتراضي", "默认"),
            extras != null && field !in extras,
            { if (extras != null) onChange(JsonObject(extras - field)) },
            enabled = !state.busy && extras != null,
        )
        choices.forEach { value ->
            HearthChoiceChip(
                if (bitrate) "${value.toInt() / 1000} Mbps" else value.uppercase(),
                (extras?.get(field) as? JsonPrimitive)?.content == value,
                {
                    if (extras != null) {
                        val updated = if (bitrate) JsonPrimitive(value.toInt()) else JsonPrimitive(value)
                        onChange(JsonObject(extras + (field to updated)))
                    }
                },
                enabled = !state.busy && extras != null,
            )
        }
    }
}

@Composable
private fun ExportJobStatus(state: CraftWorkspaceState, onAction: (CraftAction) -> Unit) {
    AnimatedVisibility(
        visible = state.exportActive || state.exportProgress != null,
        enter = fadeIn(hearthMotionSpec(HearthMotion.standardMillis)) + expandVertically(hearthMotionSpec(HearthMotion.standardMillis)),
        exit = fadeOut(hearthMotionSpec(HearthMotion.quickMillis)) + shrinkVertically(hearthMotionSpec(HearthMotion.quickMillis)),
    ) {
        val rawProgress = state.exportProgress
        val smoothProgress by animateFloatAsState(
            targetValue = (rawProgress ?: 0f).coerceIn(0f, 1f),
            animationSpec = hearthGentleSpring(visibilityThreshold = 0.005f),
            label = "export progress",
        )
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (state.exportCancelling)
                        state.text("Stopping export…", "جارٍ إيقاف التصدير…", "正在停止导出…")
                    else if (state.exportSaving) state.text("Saving file…", "جارٍ حفظ الملف…", "正在保存文件…")
                    else state.text("Exporting…", "جارٍ التصدير…", "正在导出…"),
                    style = HearthType.caption,
                    color = HearthColors.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                if (rawProgress != null) {
                    Text(
                        "${(smoothProgress * 100).toInt()}%",
                        style = HearthType.numeric,
                        color = HearthColors.ember,
                    )
                }
            }
            if (rawProgress != null) {
                Box(
                    Modifier.fillMaxWidth()
                        .height(6.dp)
                        .clip(HearthShapes.pill)
                        .background(HearthColors.surface3),
                ) {
                    Box(
                        Modifier.fillMaxHeight()
                            .fillMaxWidth(smoothProgress.coerceAtLeast(0.03f))
                            .clip(HearthShapes.pill)
                            .background(HearthColors.ember),
                    )
                }
            }
        }
    }
    if (state.exportActive)
        HearthButton(
            if (state.exportCancelling)
                state.text("Stopping…", "جارٍ الإيقاف…", "正在停止…")
            else state.text("Cancel export", "إلغاء التصدير", "取消导出"),
            { onAction(CraftAction.CancelExport) },
            Modifier.fillMaxWidth().hearthTag("craft.export.cancel"),
            enabled = !state.exportCancelling,
            variant = HearthButtonVariant.Quiet,
        )
    if (state.exportRetryAvailable)
        HearthButton(
            state.text("Retry saving export", "إعادة محاولة حفظ التصدير", "重试保存导出"),
            { onAction(CraftAction.RetryExport) },
            Modifier.fillMaxWidth().hearthTag("craft.export.retry"),
            enabled = !state.busy,
            variant = HearthButtonVariant.Secondary,
        )
    if (state.exportRetryAvailable)
        HearthButton(
            state.text("Discard pending export", "حذف التصدير المعلق", "丢弃待保存的导出"),
            { onAction(CraftAction.DiscardExport) },
            Modifier.fillMaxWidth().hearthTag("craft.export.discard"),
            enabled = !state.busy,
            variant = HearthButtonVariant.Quiet,
        )
}

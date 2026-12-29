package dev.hearth.feature.craft

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthIcon
import dev.hearth.core.ui.HearthIconName
import dev.hearth.core.ui.HearthShapes
import dev.hearth.core.ui.HearthType
import dev.hearth.core.ui.hearthTag
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

internal const val PHOTO_RESIZE_MIN_PX = 1
internal const val PHOTO_RESIZE_MAX_PX = 16_384

internal data class PhotoResizeSize(val width: Int, val height: Int)

internal data class PhotoResizeExactPreset(
    val id: String,
    val label: String,
    val width: Int,
    val height: Int,
)

internal val photoResizeExactPresets: List<PhotoResizeExactPreset> =
    listOf(
        PhotoResizeExactPreset("sticker_512", "512² Sticker", 512, 512),
        PhotoResizeExactPreset("ig_square", "1080² IG", 1080, 1080),
        PhotoResizeExactPreset("ig_4_5", "1080×1350", 1080, 1350),
        PhotoResizeExactPreset("x_header", "1500×500 X", 1500, 500),
        PhotoResizeExactPreset("story_9_16", "1080×1920", 1080, 1920),
        PhotoResizeExactPreset("full_hd", "1920×1080", 1920, 1080),
        PhotoResizeExactPreset("square_2k", "2048²", 2048, 2048),
        PhotoResizeExactPreset("uhd_4k", "4K", 3840, 2160),
    )

private val resizeMethods =
    setOf(
        "automatic",
        "preserveDetails",
        "bicubicSmoother",
        "bicubicSharper",
        "bicubicAutomatic",
        "bicubic",
        "nearest",
        "bilinear",
        "lanczos",
    )

private val resizeScalePercents = listOf(25, 50, 75, 100, 150, 200, 400)

/** Match PhotoCraft's rounding; refuse oversized presets instead of silently clamping them. */
internal fun photoResizePercentage(width: Int, height: Int, percent: Int): PhotoResizeSize? {
    if (width !in 1..300_000 || height !in 1..300_000 || percent !in 1..1000) return null
    val w = ((width.toLong() * percent + 50) / 100).coerceAtLeast(1)
    val h = ((height.toLong() * percent + 50) / 100).coerceAtLeast(1)
    if (w > 300_000 || h > 300_000) return null
    return PhotoResizeSize(w.toInt(), h.toInt())
}

/** Compute target dimensions after changing width, preserving source aspect ratio when locked. */
internal fun photoResizeForWidth(
    newWidth: Int,
    sourceWidth: Int,
    sourceHeight: Int,
    lockAspect: Boolean,
    currentHeight: Int,
): PhotoResizeSize? {
    if (sourceWidth !in 1..300_000 || sourceHeight !in 1..300_000) return null
    val width = newWidth.coerceIn(PHOTO_RESIZE_MIN_PX, PHOTO_RESIZE_MAX_PX)
    val height =
        if (lockAspect) {
            ((width.toDouble() * sourceHeight.toDouble()) / sourceWidth.toDouble())
                .roundToLong()
                .coerceIn(PHOTO_RESIZE_MIN_PX.toLong(), PHOTO_RESIZE_MAX_PX.toLong())
                .toInt()
        } else {
            currentHeight.coerceIn(PHOTO_RESIZE_MIN_PX, PHOTO_RESIZE_MAX_PX)
        }
    return PhotoResizeSize(width, height)
}

/** Compute target dimensions after changing height, preserving source aspect ratio when locked. */
internal fun photoResizeForHeight(
    newHeight: Int,
    sourceWidth: Int,
    sourceHeight: Int,
    lockAspect: Boolean,
    currentWidth: Int,
): PhotoResizeSize? {
    if (sourceWidth !in 1..300_000 || sourceHeight !in 1..300_000) return null
    val height = newHeight.coerceIn(PHOTO_RESIZE_MIN_PX, PHOTO_RESIZE_MAX_PX)
    val width =
        if (lockAspect) {
            ((height.toDouble() * sourceWidth.toDouble()) / sourceHeight.toDouble())
                .roundToLong()
                .coerceIn(PHOTO_RESIZE_MIN_PX.toLong(), PHOTO_RESIZE_MAX_PX.toLong())
                .toInt()
        } else {
            currentWidth.coerceIn(PHOTO_RESIZE_MIN_PX, PHOTO_RESIZE_MAX_PX)
        }
    return PhotoResizeSize(width, height)
}

/** Format pixel count as a concise locale-independent megapixel readout (e.g. "2.1 MP", "0.26 MP"). */
internal fun photoResizeMegapixelsLabel(width: Int, height: Int): String {
    if (width <= 0 || height <= 0) return "0.0 MP"
    val pixels = width.toLong() * height.toLong()
    val mp = pixels.toDouble() / 1_000_000.0
    if (mp >= 1.0) {
        val tenths = (mp * 10.0).roundToLong()
        return "${tenths / 10}.${tenths % 10} MP"
    }
    val hundredths = (mp * 100.0).roundToLong()
    if (hundredths >= 100L) return "1.0 MP"
    if (hundredths == 0L) return "<0.01 MP"
    val frac = hundredths.toString().padStart(2, '0')
    return "0.$frac MP"
}

/** Format uniform ("150%") or non-proportional ("56%×100%") scale relative to the original size. */
internal fun photoResizeScaleBadge(
    sourceWidth: Int,
    sourceHeight: Int,
    targetWidth: Int,
    targetHeight: Int,
): String {
    if (sourceWidth !in 1..300_000 || sourceHeight !in 1..300_000 || targetWidth <= 0 || targetHeight <= 0) {
        return "100%"
    }
    val wPct = (targetWidth.toDouble() * 100.0 / sourceWidth.toDouble()).roundToLong().coerceAtLeast(1L)
    val hPct = (targetHeight.toDouble() * 100.0 / sourceHeight.toDouble()).roundToLong().coerceAtLeast(1L)
    val expectedH = ((targetWidth.toDouble() * sourceHeight.toDouble()) / sourceWidth.toDouble()).roundToLong()
    val expectedW = ((targetHeight.toDouble() * sourceWidth.toDouble()) / sourceHeight.toDouble()).roundToLong()
    val proportional =
        abs(expectedH - targetHeight.toLong()) <= 1L || abs(expectedW - targetWidth.toLong()) <= 1L
    return if (proportional || wPct == hPct) {
        val uniform =
            (sqrt((targetWidth.toDouble() / sourceWidth.toDouble()) * (targetHeight.toDouble() / sourceHeight.toDouble())) * 100.0)
                .roundToLong()
                .coerceAtLeast(1L)
        "$uniform%"
    } else {
        "$wPct%×$hPct%"
    }
}

/** Resolve the simple subset; leave percentage/PPI/other advanced data to Exact parameters. */
internal fun photoResizeSize(params: JsonObject, width: Int, height: Int): PhotoResizeSize? {
    if (width !in 1..300_000 || height !in 1..300_000) return null
    if (params.keys.any { it !in setOf("width", "height", "resample", "keepPrintSize") })
        return null
    val keep = params["keepPrintSize"]
    if (
        keep != null &&
            keep !is JsonNull &&
            ((keep as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull != false)
    )
        return null
    val method = params["resample"]
    if (method != null && method !is JsonNull) {
        val name = (method as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        if (name !in resizeMethods) return null
    }
    fun side(key: String): Int? {
        val value = params[key] ?: return null
        if (value is JsonNull) return null
        val number =
            (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: return -1
        if (
            !number.isFinite() ||
                number !in 1.0..300_000.0 ||
                number != number.roundToInt().toDouble()
        )
            return -1
        return number.toInt()
    }
    val w = side("width")
    val h = side("height")
    if (w == -1 || h == -1) return null
    val resolvedWidth =
        w ?: h?.let { (it.toDouble() * width / height).roundToInt().coerceIn(1, 300_000) } ?: width
    val resolvedHeight =
        h ?: w?.let { (it.toDouble() * height / width).roundToInt().coerceIn(1, 300_000) } ?: height
    return PhotoResizeSize(resolvedWidth, resolvedHeight)
}

/** Only recognized, exact-size drafts are safe to remove as no effect. */
fun photoResizeIsNeutral(params: JsonObject, width: Int, height: Int): Boolean =
    photoResizeSize(params, width, height) == PhotoResizeSize(width, height)

internal fun photoResizeParameters(params: JsonObject, size: PhotoResizeSize): JsonObject? {
    if (size.width !in 1..300_000 || size.height !in 1..300_000) return null
    return buildJsonObject {
        params.forEach { (key, value) -> put(key, value) }
        put("width", size.width)
        put("height", size.height)
    }
}

internal fun photoResizeCanReplace(staged: Set<String>): Boolean = staged.none { id ->
    val key = id.lowercase()
    key == "hearth.place" ||
        (key != "image.imagesize" &&
            (key.startsWith("image.crop") ||
                key.startsWith("image.imagesize") ||
                key.startsWith("image.canvassize") ||
                key.startsWith("image.imagerotation.") ||
                key.contains("rotatecanvas") ||
                key.contains("perspectivecrop") ||
                key.startsWith("edit.transform")))
}

private fun exactPresetChipLabel(state: CraftWorkspaceState, preset: PhotoResizeExactPreset): String =
    when (preset.id) {
        "sticker_512" -> state.text("512² Sticker", "512² ملصق", "512² 贴纸")
        "ig_square" -> state.text("1080² IG", "1080² إنستغرام", "1080² 方形")
        "x_header" -> state.text("1500×500 X", "1500×500 X", "1500×500 X")
        "uhd_4k" -> state.text("4K", "4K", "4K")
        else -> preset.label
    }

private fun resampleHint(state: CraftWorkspaceState, method: String): String =
    when (method) {
        "automatic" ->
            state.text(
                "Auto selects crisp downscaling or smooth upscaling automatically.",
                "يختار الوضع التلقائي الخوارزمية الأنسب للتصغير الحاد أو التكبير الناعم.",
                "自动模式会为缩小选择锐利算法，为放大选择平滑算法。",
            )
        "preserveDetails" ->
            state.text(
                "Preserve Details enhances edges during enlargement without harsh haloing.",
                "يحافظ حفظ التفاصيل على حدة الحواف أثناء التكبير دون هالات حادة.",
                "保留细节在放大时强化边缘细节，减少生硬光晕。",
            )
        "bicubicSharper" ->
            state.text(
                "Bicubic Sharper is tuned for reducing image size while keeping details crisp.",
                "ثنائي التكعيب الحاد مخصص لتصغير الصور مع الحفاظ على وضوح التفاصيل.",
                "双三次锐化适合缩小图像尺寸并保持细节清晰。",
            )
        "bicubicSmoother" ->
            state.text(
                "Bicubic Smoother produces clean tonal gradients when enlarging photos.",
                "ينتج ثنائي التكعيب الناعم تدرجات لونية سلسة عند تكبير الصور.",
                "双三次平滑适合放大照片，呈现柔和自然的渐变。",
            )
        "bicubic" ->
            state.text(
                "Bicubic offers balanced photographic resampling for general resizing.",
                "يقدم ثنائي التكعيب إعادة أخذ عينات متوازنة لتغيير الحجم العام.",
                "双三次提供均衡的图像重采样效果，适合常规缩放。",
            )
        "lanczos" ->
            state.text(
                "Lanczos uses a high-acuity windowed sinc filter for maximum sharpness.",
                "يستخدم Lanczos مرشحاً عالي الدقة لأقصى قدر من الوضوح والحدة.",
                "Lanczos 采用高精度窗函数滤镜，呈现极佳清晰度。",
            )
        "nearest" ->
            state.text(
                "Nearest Neighbor keeps hard pixel edges — ideal for pixel art and sprites.",
                "يحافظ الأقرب على حواف البكسل الحادة — مثالي لفن البكسل والرموز.",
                "最近邻保留硬朗像素边缘，非常适合像素画和精灵图。",
            )
        else ->
            state.text(
                "Sizes are relative to the saved image and rounded to pixels.",
                "الأحجام نسبة للصورة المحفوظة وتُقرّب إلى البكسل.",
                "尺寸相对于已保存图像，并取整到像素。",
            )
    }

/** Pro Image Resize Studio; native PhotoCraft owns all pixel resampling. */
@Composable
internal fun PhotoCraftResizePresets(
    state: CraftWorkspaceState,
    tool: CraftTool,
    onAction: (CraftAction) -> Unit,
) {
    if (!state.photo || tool.id != "image.imageSize") return
    val params =
        parseCraftParameters(state.parameters[tool.id] ?: craftDefaultParameters(tool.parameters))
    val size = params?.let { photoResizeSize(it, state.width, state.height) }
    val compatible = photoResizeCanReplace(state.stagedTools)
    val enabled = !state.busy && tool.enabled && tool.previewable && compatible && size != null
    val currentMethod =
        (params?.get("resample") as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "bicubic"
    var stepSize by rememberSaveable(state.projectId) { mutableIntStateOf(10) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (params == null || size == null || !compatible) {
            Text(
                state.text(
                    "Apply or cancel other geometry changes. Use Exact parameters for advanced resizing.",
                    "طبّق تغييرات الأبعاد الأخرى أو ألغِها. استخدم المعاملات الدقيقة للحجم المتقدم.",
                    "应用或取消其他几何更改，高级缩放请使用精确参数。",
                ),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
            return@Column
        }

        val initialProportional =
            state.width > 0 &&
                state.height > 0 &&
                abs(
                    ((size.width.toDouble() * state.height.toDouble()) / state.width.toDouble()).roundToLong() -
                        size.height.toLong()
                ) <= 1L
        var lockAspect by rememberSaveable(state.projectId) { mutableStateOf(initialProportional) }
        var liveW by remember(state.projectId, state.revision) { mutableIntStateOf(size.width) }
        var liveH by remember(state.projectId, state.revision) { mutableIntStateOf(size.height) }
        LaunchedEffect(size.width, size.height) {
            liveW = size.width
            liveH = size.height
        }

        fun update(next: JsonObject) = onAction(CraftAction.Parameters(tool.id, next.toString()))

        fun applySize(next: PhotoResizeSize) {
            liveW = next.width
            liveH = next.height
            photoResizeParameters(params, next)?.let(::update)
        }

        val isModified = liveW != state.width || liveH != state.height
        val scaleBadge = photoResizeScaleBadge(state.width, state.height, liveW, liveH)
        val sourceMp = photoResizeMegapixelsLabel(state.width, state.height)
        val targetMp = photoResizeMegapixelsLabel(liveW, liveH)

        // Live Current -> Target dimension & megapixel readout + scale badge + 1-tap Reset
        Column(
            Modifier.fillMaxWidth()
                .clip(HearthShapes.field)
                .background(if (isModified) HearthColors.ember.copy(alpha = 0.08f) else HearthColors.surface2)
                .border(
                    1.dp,
                    if (isModified) HearthColors.ember.copy(alpha = 0.35f) else HearthColors.line.copy(alpha = 0.6f),
                    HearthShapes.field,
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HearthIcon(
                        HearthIconName.Resize,
                        null,
                        Modifier.size(15.dp),
                        if (isModified) HearthColors.ember else HearthColors.textSecondary,
                    )
                    Text(
                        state.text(
                            "Current · ${state.width} × ${state.height} px · $sourceMp",
                            "الحالي · ${state.width} × ${state.height} بكسل · $sourceMp",
                            "当前 · ${state.width} × ${state.height} 像素 · $sourceMp",
                        ),
                        style = HearthType.caption,
                        color = HearthColors.textSecondary,
                    )
                }
                Text(
                    scaleBadge,
                    Modifier.hearthTag("resize.scale_badge")
                        .clip(HearthShapes.pill)
                        .background(
                            if (isModified) HearthColors.ember.copy(alpha = 0.18f) else HearthColors.surface3
                        )
                        .border(
                            1.dp,
                            if (isModified) HearthColors.ember.copy(alpha = 0.45f) else HearthColors.line.copy(alpha = 0.7f),
                            HearthShapes.pill,
                        )
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    style = HearthType.clipLabel,
                    color = if (isModified) HearthColors.ember else HearthColors.textSecondary,
                )
            }
            Text(
                state.text(
                    "→ $liveW × $liveH px · $targetMp",
                    "→ $liveW × $liveH بكسل · $targetMp",
                    "→ $liveW × $liveH 像素 · $targetMp",
                ),
                style = HearthType.numeric,
                color = HearthColors.textPrimary,
            )
            if (isModified) {
                HearthChoiceChip(
                    state.text("Reset to Original", "إعادة للحجم الأصلي", "重置为原尺寸"),
                    false,
                    {
                        lockAspect = true
                        applySize(PhotoResizeSize(state.width, state.height))
                    },
                    modifier = Modifier.hearthTag("resize.reset"),
                    enabled = enabled,
                )
            }
        }

        // Aspect lock toggle: Linked W/H vs Free W/H
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HearthIcon(
                if (lockAspect) HearthIconName.Link else HearthIconName.Unlock,
                null,
                Modifier.size(16.dp),
                if (lockAspect) HearthColors.ember else HearthColors.textTertiary,
            )
            HearthChoiceChip(
                state.text("Linked W/H", "ربط العرض/الارتفاع", "锁定宽高比"),
                lockAspect,
                {
                    lockAspect = true
                    photoResizeForWidth(liveW, state.width, state.height, true, liveH)
                        ?.takeIf { it.width != liveW || it.height != liveH }
                        ?.let(::applySize)
                },
                modifier = Modifier.hearthTag("resize.aspect.linked"),
                enabled = enabled,
            )
            HearthChoiceChip(
                state.text("Free W/H", "عرض/ارتفاع حر", "自由宽高"),
                !lockAspect,
                { lockAspect = false },
                modifier = Modifier.hearthTag("resize.aspect.free"),
                enabled = enabled,
            )
        }

        // Step size selector for precision hold-to-repeat numeric stepping
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                state.text("Step", "الخطوة", "步长"),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            listOf(1, 10, 50, 100).forEach { inc ->
                HearthChoiceChip(
                    "±$inc px",
                    stepSize == inc,
                    { stepSize = inc },
                    modifier = Modifier.hearthTag("resize.step.$inc"),
                    enabled = enabled,
                )
            }
        }

        // Direct numeric Width & Height controls with auto-select keyboard & hold-to-repeat steppers
        PhotoNumericStepperRow(
            label = state.text("Width", "العرض", "宽度"),
            value = liveW,
            minValue = PHOTO_RESIZE_MIN_PX,
            maxValue = PHOTO_RESIZE_MAX_PX,
            step = stepSize,
            unit = "px",
            enabled = enabled,
            onValueCommit = { nw ->
                photoResizeForWidth(nw, state.width, state.height, lockAspect, liveH)?.let(::applySize)
            },
            modifier = Modifier.hearthTag("resize.width"),
            allowNegative = false,
            resetValue = state.width.takeIf { it in PHOTO_RESIZE_MIN_PX..PHOTO_RESIZE_MAX_PX },
        )
        PhotoNumericStepperRow(
            label = state.text("Height", "الارتفاع", "高度"),
            value = liveH,
            minValue = PHOTO_RESIZE_MIN_PX,
            maxValue = PHOTO_RESIZE_MAX_PX,
            step = stepSize,
            unit = "px",
            enabled = enabled,
            onValueCommit = { nh ->
                photoResizeForHeight(nh, state.width, state.height, lockAspect, liveW)?.let(::applySize)
            },
            modifier = Modifier.hearthTag("resize.height"),
            allowNegative = false,
            resetValue = state.height.takeIf { it in PHOTO_RESIZE_MIN_PX..PHOTO_RESIZE_MAX_PX },
        )

        // Scale % quick chips
        Text(
            state.text("Scale", "المقياس", "缩放比例"),
            style = HearthType.label,
            color = HearthColors.textPrimary,
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            resizeScalePercents.forEach { percent ->
                val preset = photoResizePercentage(state.width, state.height, percent)
                val withinBounds =
                    preset != null &&
                        ((preset.width <= PHOTO_RESIZE_MAX_PX && preset.height <= PHOTO_RESIZE_MAX_PX) ||
                            percent == 100)
                HearthChoiceChip(
                    "$percent%",
                    preset != null && preset.width == liveW && preset.height == liveH,
                    {
                        if (preset != null) applySize(preset)
                    },
                    modifier = Modifier.hearthTag("resize.scale.$percent"),
                    enabled = enabled && withinBounds,
                )
            }
        }

        // Exact social / sticker / display pixel presets
        Text(
            state.text("Exact Pixel Presets", "أحجام بكسل جاهزة", "精确像素预设"),
            style = HearthType.label,
            color = HearthColors.textPrimary,
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            photoResizeExactPresets.forEach { preset ->
                HearthChoiceChip(
                    exactPresetChipLabel(state, preset),
                    liveW == preset.width && liveH == preset.height,
                    {
                        val matchesAspect =
                            preset.width.toLong() * state.height.toLong() ==
                                preset.height.toLong() * state.width.toLong()
                        if (!matchesAspect) lockAspect = false
                        applySize(PhotoResizeSize(preset.width, preset.height))
                    },
                    modifier = Modifier.hearthTag("resize.preset.${preset.id}"),
                    enabled = enabled,
                )
            }
        }

        // Full native PhotoCraft resampling engines
        Text(
            state.text("Resampling", "إعادة أخذ العينات", "重采样"),
            style = HearthType.label,
            color = HearthColors.textPrimary,
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(
                    "automatic" to state.text("Auto", "تلقائي", "自动"),
                    "preserveDetails" to state.text("Preserve Details", "حفظ التفاصيل", "保留细节"),
                    "bicubicSharper" to state.text("Bicubic Sharper", "ثنائي التكعيب حاد", "双三次锐化"),
                    "bicubicSmoother" to state.text("Bicubic Smoother", "ثنائي التكعيب ناعم", "双三次平滑"),
                    "bicubic" to state.text("Bicubic", "ثنائي التكعيب", "双三次"),
                    "lanczos" to "Lanczos",
                    "nearest" to state.text("Nearest", "الأقرب", "最近邻"),
                )
                .forEach { (method, label) ->
                    HearthChoiceChip(
                        label,
                        currentMethod == method,
                        {
                            update(
                                buildJsonObject {
                                    params.forEach { (key, value) -> put(key, value) }
                                    if (isModified) {
                                        put("width", liveW)
                                        put("height", liveH)
                                    }
                                    put("resample", method)
                                }
                            )
                        },
                        modifier = Modifier.hearthTag("resize.resample.${method.lowercase()}"),
                        enabled = enabled,
                    )
                }
        }

        // Contextual studio tip for active resampling engine
        Text(
            resampleHint(state, currentMethod),
            Modifier.fillMaxWidth()
                .clip(HearthShapes.field)
                .background(HearthColors.surface2)
                .border(1.dp, HearthColors.line.copy(alpha = 0.5f), HearthShapes.field)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            style = HearthType.caption,
            color = HearthColors.textSecondary,
        )
    }
}

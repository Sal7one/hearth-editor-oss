package dev.hearth.feature.photo

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.hearth.core.ui.*
import kotlin.math.roundToInt

/** Format, quality and size choices. Each control changes the choice the host will encode. */
@Composable
internal fun PhotoExportOptions(
    state: PhotoState,
    settings: PhotoExportSettings,
    target: PhotoExportTarget,
    onSettings: (PhotoExportSettings) -> Unit,
    onCustomInputValid: (Boolean) -> Unit,
) {
    Text(
        state.text("Format", "الصيغة", "格式"),
        style = HearthType.label,
        color = HearthColors.textPrimary,
    )
    HearthSegmentedControl(
        PhotoExportFormat.entries.map { it.label },
        settings.format.ordinal,
        { onSettings(settings.copy(format = PhotoExportFormat.entries[it])) },
        Modifier.fillMaxWidth().hearthTag("photo.export.format"),
        enabled = !state.busy,
    )
    Text(
        when (settings.format) {
            PhotoExportFormat.JPEG ->
                state.text(
                    "JPEG · lossy, smaller file. Transparent areas are flattened onto white.",
                    "JPEG · ضغط مع فقدان وملف أصغر. تُدمج المناطق الشفافة على خلفية بيضاء.",
                    "JPEG · 有损压缩，文件更小。透明区域将合并到白色背景上。",
                )
            PhotoExportFormat.PNG ->
                state.text(
                    "PNG · lossless and keeps transparency. Larger file.",
                    "PNG · دون فقدان مع الحفاظ على الشفافية. ملف أكبر.",
                    "PNG · 无损并保留透明度，文件较大。",
                )
            PhotoExportFormat.WEBP ->
                state.text(
                    "WebP · lossy and keeps transparency.",
                    "WebP · ضغط مع فقدان مع الحفاظ على الشفافية.",
                    "WebP · 有损压缩并保留透明度。",
                )
        },
        style = HearthType.caption,
        color = HearthColors.textTertiary,
    )
    if (settings.format.usesQuality) {
        HearthRulerSlider(
            settings.quality.toFloat(),
            { onSettings(settings.copy(quality = it.roundToInt().coerceIn(1, 100))) },
            state.text("Quality", "الجودة", "质量"),
            settings.quality.toString(),
            Modifier.fillMaxWidth().hearthTag("photo.export.quality"),
            range = 1f..100f,
            step = 1f,
            enabled = !state.busy,
        )
    }
    Text(
        state.text("Image size", "حجم الصورة", "图像尺寸"),
        style = HearthType.label,
        color = HearthColors.textPrimary,
    )
    HearthSegmentedControl(
        listOf(
            state.text("Full size", "الحجم الكامل", "原始尺寸"),
            "${PhotoExportSettings.PRESET_LONG_EDGE} px",
            state.text("Custom", "مخصص", "自定义"),
        ),
        settings.size.ordinal,
        { onSettings(settings.copy(size = PhotoExportSize.entries[it])) },
        Modifier.fillMaxWidth().hearthTag("photo.export.size"),
        enabled = !state.busy,
    )
    if (settings.size == PhotoExportSize.CUSTOM) {
        HearthIntegerField(
            settings.customLongEdge,
            PhotoExportSettings.MIN_LONG_EDGE..PhotoExportSettings.MAX_LONG_EDGE,
            state.text("Long edge", "الضلع الأطول", "长边"),
            { onSettings(settings.copy(customLongEdge = it)) },
            Modifier.fillMaxWidth().hearthTag("photo.export.custom-long-edge"),
            "px",
            state.text("Enter a whole number", "أدخل عددًا صحيحًا", "输入整数"),
            state.text("Use 16–16,384 px", "استخدم 16–16384 بكسل", "范围为 16–16384 像素"),
            onCustomInputValid,
        )
    }
    Text(
        photoExportSizeCaption(state, target),
        style = HearthType.caption,
        color =
            if (target is PhotoExportTarget.Invalid) HearthColors.danger
            else HearthColors.textTertiary,
    )
}

private fun photoExportSizeCaption(state: PhotoState, target: PhotoExportTarget): String {
    val longEdge = maxOf(state.width, state.height)
    return when {
        target is PhotoExportTarget.Invalid ->
            when (target.problem) {
                PhotoExportTarget.Problem.TOO_MANY_PIXELS,
                PhotoExportTarget.Problem.EMPTY_SOURCE ->
                    state.text(
                        "This size is above 12 MP or 16,384 px per side. Choose a smaller size.",
                        "هذا الحجم يتجاوز 12 ميغابكسل أو 16384 بكسل لكل ضلع. اختر حجمًا أصغر.",
                        "此尺寸超过 1200 万像素或每边 16384 像素，请选择更小的尺寸。",
                    )
                PhotoExportTarget.Problem.LONG_EDGE_OUT_OF_RANGE ->
                    state.text("Use 16–16,384 px", "استخدم 16–16384 بكسل", "范围为 16–16384 像素")
            }
        target is PhotoExportTarget.Pixels && target.keptFullSize ->
            state.text(
                "This photo is already $longEdge px on its long edge, so it exports at full size. Hearth never enlarges a photo.",
                "الضلع الأطول لهذه الصورة $longEdge بكسل بالفعل، لذا تُصدَّر بحجمها الكامل. لا يكبّر Hearth الصور.",
                "此照片长边已是 $longEdge 像素，将按原始尺寸导出。Hearth 不会放大照片。",
            )
        target is PhotoExportTarget.Pixels && target.downscaled ->
            state.text(
                "Long edge ${target.requestedLongEdge} px, aspect ratio kept. Scaled down with the bilinear resize.",
                "الضلع الأطول ${target.requestedLongEdge} بكسل مع الحفاظ على نسبة الأبعاد. يُصغَّر باستيفاء ثنائي.",
                "长边 ${target.requestedLongEdge} 像素，保持宽高比，使用双线性缩小。",
            )
        else ->
            state.text(
                "Full rendered size: ${state.width} × ${state.height}.",
                "الحجم الكامل بعد التعديل: ${state.width} × ${state.height}.",
                "完整渲染尺寸：${state.width} × ${state.height}。",
            )
    }
}

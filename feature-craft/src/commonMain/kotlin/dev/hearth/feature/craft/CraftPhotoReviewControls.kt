package dev.hearth.feature.craft

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthType
import dev.hearth.core.ui.hearthTag
import kotlin.math.roundToInt

internal fun AppLanguage.photoControlText(en: String, ar: String, zh: String): String =
    when (this) {
        AppLanguage.AR -> ar
        AppLanguage.ZH -> zh
        else -> en
    }

/** Shared Color chips. The caller owns the manual or assistant draft. */
@Composable
fun CraftPhotoBlackWhiteChoices(
    language: AppLanguage,
    active: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        HearthChoiceChip(
            language.photoControlText("None", "بلا تأثير", "无"),
            !active,
            { onChange(false) },
            Modifier.hearthTag("craft.photo.mono.none"),
            enabled = enabled,
        )
        HearthChoiceChip(
            language.photoControlText("Black & white", "أبيض وأسود", "黑白"),
            active,
            { onChange(true) },
            Modifier.hearthTag("craft.photo.mono.black_white"),
            enabled = enabled,
        )
    }
}

/**
 * Crop controls for an uncropped review image. Source dimensions define frame coordinates,
 * even when [image] is a downsampled bitmap. [gestureKey] identifies the review and source.
 */
@Composable
fun CraftPhotoReviewCrop(
    image: ImageBitmap?,
    width: Int,
    height: Int,
    aspect: PhotoCropAspect?,
    frame: PhotoCropFrame?,
    language: AppLanguage,
    enabled: Boolean,
    onAspect: (PhotoCropAspect) -> Unit,
    onFrame: (PhotoCropFrame) -> Unit,
    modifier: Modifier = Modifier,
    gestureKey: Any? = null,
) {
    val space = remember(width, height) { photoCropSpace(PhotoGeometry(), width, height) } ?: return
    val options = remember(width, height) {
        PhotoCropAspect.entries.filter {
            it != PhotoCropAspect.ORIGINAL && it.ratioWidth <= width && it.ratioHeight <= height
        }
    }
    val cropFrame = aspect?.let { photoCropFrame(PhotoGeometry(aspect = it, frame = frame), space) }
    Column(
        modifier.fillMaxWidth().hearthTag("craft.assistant.photo.crop"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            if (aspect == null) language.photoControlText("Choose a ratio", "اختر نسبة الأبعاد", "选择比例")
            else language.photoControlText("Aspect ratio", "نسبة الأبعاد", "长宽比"),
            style = HearthType.label,
            color = HearthColors.textPrimary,
        )
        PhotoCropAspectChoices(language, aspect, enabled, onAspect, options)
        if (image != null) {
            BoxWithConstraints(
                Modifier.fillMaxWidth().height(176.dp).background(HearthColors.surface2),
                contentAlignment = Alignment.Center,
            ) {
                val ratio = width.toFloat() / height
                val fittedWidth = minOf(maxWidth, maxHeight * ratio)
                val fittedHeight = minOf(maxHeight, maxWidth / ratio)
                val fittedSize = Modifier.size(fittedWidth, fittedHeight)
                Image(
                    image,
                    language.photoControlText("Photo before crop", "الصورة قبل القص", "裁剪前的照片"),
                    fittedSize,
                    contentScale = ContentScale.FillBounds,
                )
                if (aspect != null && cropFrame != null) {
                    PhotoCropFrameOverlay(
                        space,
                        photoCropRatio(aspect, space),
                        cropFrame,
                        language,
                        enabled,
                        gestureKey,
                        { onFrame(snapReviewCropFrame(it, aspect, width, height)) },
                        fittedSize,
                    )
                }
            }
        }
        cropFrame?.let {
            val left = it.left.roundToInt().coerceIn(0, width - 1)
            val top = it.top.roundToInt().coerceIn(0, height - 1)
            val cropWidth = it.right.roundToInt().coerceIn(left + 1, width) - left
            val cropHeight = it.bottom.roundToInt().coerceIn(top + 1, height) - top
            Text(
                language.photoControlText(
                    "X $left · Y $top · $cropWidth × $cropHeight px",
                    "س $left · ص $top · $cropWidth × $cropHeight بكسل",
                    "X $left · Y $top · $cropWidth × $cropHeight 像素",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
        }
    }
}

/** Snap a gesture to whole source pixels, keeping the same unit on both axes for fixed ratios. */
private fun snapReviewCropFrame(
    frame: PhotoCropFrame,
    aspect: PhotoCropAspect,
    width: Int,
    height: Int,
): PhotoCropFrame {
    val fixed = aspect.ratioWidth in 1..width && aspect.ratioHeight in 1..height
    val unitWidth = if (fixed) aspect.ratioWidth else 1
    val unitHeight = if (fixed) aspect.ratioHeight else 1
    val unitsWide = (frame.width / unitWidth).roundToInt().coerceIn(1, width / unitWidth)
    val unitsTall = (frame.height / unitHeight).roundToInt().coerceIn(1, height / unitHeight)
    val ratioUnits = minOf(unitsWide, unitsTall)
    val cropWidth = (if (fixed) ratioUnits else unitsWide) * unitWidth
    val cropHeight = (if (fixed) ratioUnits else unitsTall) * unitHeight
    val left = (frame.left + (frame.width - cropWidth) / 2).roundToInt().coerceIn(0, width - cropWidth)
    val top = (frame.top + (frame.height - cropHeight) / 2).roundToInt().coerceIn(0, height - cropHeight)
    return PhotoCropFrame(left.toDouble(), top.toDouble(), (left + cropWidth).toDouble(), (top + cropHeight).toDouble())
}

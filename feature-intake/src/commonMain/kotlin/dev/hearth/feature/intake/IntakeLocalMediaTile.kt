package dev.hearth.feature.intake

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*

internal enum class IntakeLocalMediaKind {
    PHOTO,
    VIDEO,
}

internal enum class IntakeLocalChoiceLayout {
    TWO_COLUMN,
    STACKED,
}

internal fun intakeLocalChoiceLayout(fontScale: Float): IntakeLocalChoiceLayout =
    if (fontScale >= 1.5f) IntakeLocalChoiceLayout.STACKED else IntakeLocalChoiceLayout.TWO_COLUMN

internal data class IntakeLocalMediaDirections(
    val row: LayoutDirection,
    val content: LayoutDirection,
)

internal fun intakeLocalMediaDirections(appDirection: LayoutDirection) =
    IntakeLocalMediaDirections(LayoutDirection.Ltr, appDirection)

/** This order is physical, including in RTL; the labels within each tile remain localized. */
internal val intakeLocalMediaPhysicalOrder =
    listOf(IntakeLocalMediaKind.PHOTO, IntakeLocalMediaKind.VIDEO)

@Composable
internal fun IntakeLocalMediaTile(
    kind: IntakeLocalMediaKind,
    language: AppLanguage,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    horizontal: Boolean = false,
) {
    val photo = kind == IntakeLocalMediaKind.PHOTO
    val tint = if (photo) HearthColors.photo else HearthColors.video
    val fill = if (photo) HearthColors.photoFill else HearthColors.videoFill
    val icon = if (photo) HearthIconName.Photo else HearthIconName.Video
    val title =
        if (photo) language.copy("Import photo", "استيراد صورة", "导入照片")
        else language.copy("Import video", "استيراد فيديو", "导入视频")
    var focused by remember { mutableStateOf(false) }
    val tileModifier =
        modifier
            .heightIn(min = if (horizontal) 64.dp else 96.dp)
            .clip(HearthShapes.field)
            .background(fill)
            .border(
                1.dp,
                if (focused) HearthColors.selection else tint.copy(alpha = .56f),
                HearthShapes.field,
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(12.dp)
    if (horizontal)
        Row(
            tileModifier,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IntakeMediaGlyph(icon, tint)
            Text(title, style = HearthType.headline, color = HearthColors.textPrimary)
        }
    else
        Column(tileModifier, verticalArrangement = Arrangement.SpaceBetween) {
            IntakeMediaGlyph(icon, tint)
            Text(title, style = HearthType.label, color = HearthColors.textPrimary)
        }
}

@Composable
private fun IntakeMediaGlyph(icon: HearthIconName, tint: Color) {
    Box(
        Modifier.size(38.dp).clip(CircleShape).background(tint.copy(alpha = .16f)),
        contentAlignment = Alignment.Center,
    ) {
        HearthIcon(icon, null, Modifier.size(22.dp), tint)
    }
}

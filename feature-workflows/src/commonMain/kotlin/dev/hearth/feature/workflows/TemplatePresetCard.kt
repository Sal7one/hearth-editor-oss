package dev.hearth.feature.workflows

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.MediaProjectKind
import dev.hearth.core.model.ProjectTemplate
import dev.hearth.core.ui.*

@Composable
internal fun TemplatePresetCard(
    template: ProjectTemplate,
    strings: StudioStrings,
    onDelete: () -> Unit,
    onApply: (() -> Unit)? = null,
) {
    val tint =
        if (template.kind == MediaProjectKind.PHOTO) HearthColors.photo else HearthColors.video
    val ratio = template.canvas?.let { it.width.toFloat() / it.height } ?: 0.75f
    val bounded = ratio.coerceIn(0.5f, 1.7f)
    val previewWidth = if (bounded > 1f) 68.dp else 68.dp * bounded
    val previewHeight = if (bounded > 1f) 68.dp / bounded else 68.dp
    HearthCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        template.name,
                        style = HearthType.headline,
                        color = HearthColors.textPrimary,
                        modifier = Modifier.semantics { heading() },
                    )
                    HearthBadge(strings.kind(template.kind), tint = tint)
                }
                HearthIconButton(
                    HearthIconName.Delete,
                    strings.deleteLabel(template.name),
                    onDelete,
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(84.dp).background(tint.copy(alpha = .12f), HearthShapes.image),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(previewWidth, previewHeight)
                            .background(HearthColors.surface1, RoundedCornerShape(4.dp))
                            .border(1.dp, tint, RoundedCornerShape(4.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        HearthIcon(
                            if (template.kind == MediaProjectKind.PHOTO) HearthIconName.Photo
                            else HearthIconName.Video,
                            null,
                            tint = tint,
                        )
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        template.canvas?.let { isolateStudioValue("${it.width} × ${it.height} px") }
                            ?: strings.originalSize,
                        style = HearthType.title,
                        color = HearthColors.textPrimary,
                    )
                    Text(
                        if (onApply != null) strings.templatePhotoCaption
                        else strings.templateStoredOnly,
                        style = HearthType.caption,
                        color = HearthColors.textSecondary,
                    )
                }
            }
            if (template.description.isNotBlank())
                Text(
                    template.description,
                    style = HearthType.body,
                    color = HearthColors.textSecondary,
                )
            if (onApply != null)
                HearthButton(
                    strings.applyToPhoto,
                    onApply,
                    Modifier.fillMaxWidth(),
                    icon = HearthIconName.Photo,
                    variant = HearthButtonVariant.Secondary,
                )
        }
    }
}

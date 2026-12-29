package dev.hearth.feature.photo

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import dev.hearth.editor.core.basePhotoEdits

@Composable
internal fun PhotoLayerBaseRow(state: PhotoState, image: @Composable (Modifier) -> Unit) {
    val base = state.text("Base photo", "الصورة الأصلية", "底图")
    val visible = state.text("visible", "مرئية", "可见")
    val locked = state.text("locked", "مقفلة", "已锁定")
    // Layer changes are listed in their own rows; this row counts the base photo's own edits.
    val edits = photoEditCount(state.project.basePhotoEdits().size, state.language)
    Surface(
        color = HearthColors.surface3,
        shape = HearthShapes.field,
        border = BorderStroke(1.dp, HearthColors.ember),
        modifier =
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
                contentDescription = "$base, $edits, $visible, $locked"
            },
    ) {
        Row(
            Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(56.dp).clip(HearthShapes.image)) { image(Modifier.fillMaxSize()) }
            Column(Modifier.weight(1f)) {
                Text(
                    state.project.title,
                    style = HearthType.headline,
                    color = HearthColors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${state.text("Photo", "صورة", "照片")} · $edits",
                    style = HearthType.caption,
                    color = HearthColors.textSecondary,
                )
            }
            HearthIcon(HearthIconName.Lock, locked, tint = HearthColors.textSecondary)
            HearthIcon(HearthIconName.Visible, visible, tint = HearthColors.textSecondary)
        }
    }
}

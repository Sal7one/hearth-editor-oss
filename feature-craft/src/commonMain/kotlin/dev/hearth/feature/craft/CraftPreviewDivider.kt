package dev.hearth.feature.craft

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthShapes
import dev.hearth.core.ui.hearthTag

/** Drag for a precise split or activate the handle to cycle between fitted and expanded preview. */
@Composable
internal fun CraftPreviewDivider(
    state: CraftWorkspaceState,
    expanded: Boolean,
    orientation: Orientation,
    onDrag: (Float) -> Unit,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    timeline: Boolean = false,
) {
    val label = if (timeline) {
        if (expanded) state.text("Fit timeline height", "ضبط ارتفاع الخط الزمني", "适应时间线高度")
        else state.text("Expand timeline", "توسيع الخط الزمني", "展开时间线")
    } else if (expanded) state.text("Fit preview", "ملاءمة المعاينة", "适应预览")
    else state.text("Expand preview", "توسيع المعاينة", "扩大预览")
    Box(
        modifier.draggable(rememberDraggableState(onDrag), orientation)
            .clickable(onClickLabel = label, role = Role.Button, onClick = onToggle)
            .hearthTag(if (timeline) "craft.video.timeline.resize" else "craft.preview.resize"),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            (if (orientation == Orientation.Vertical) Modifier.size(42.dp, 4.dp) else Modifier.size(4.dp, 42.dp))
                .background(HearthColors.textTertiary, HearthShapes.pill)
        )
    }
}

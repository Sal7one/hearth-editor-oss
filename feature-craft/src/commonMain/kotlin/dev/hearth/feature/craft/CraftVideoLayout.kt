package dev.hearth.feature.craft

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

internal data class VideoTrackSpace(val minimum: Dp, val preferred: Dp, val maximum: Dp) {
    fun height(request: Float) = if (request < 0) preferred else request.dp.coerceIn(minimum, maximum)
}

// The transport, ruler and divider occupy a fixed band. Keep room above it for the
// monitor, including its stacked inspector on compact screens. Extra lanes scroll.
internal fun videoTrackSpace(height: Dp, trackCount: Int, side: Boolean, inspector: Boolean): VideoTrackSpace {
    val fixed = 110.dp + 20.dp + if (!side && !inspector) 52.dp else 0.dp
    val preview = if (inspector && !side) 200.dp else 116.dp
    val lanes = trackCount.coerceAtLeast(1)
    val maximum = (height - fixed - preview).coerceIn(44.dp, (lanes * 88).dp)
    val minimum = minOf(maximum, 48.dp)
    val preferred = minOf(height * (if (side) .255f else .23f), (lanes * 72).dp)
        .coerceIn(minimum, maximum)
    return VideoTrackSpace(minimum, preferred, maximum)
}

// Bound both panes after the tool rail and divider have been measured.
internal fun videoMonitorRange(width: Dp): ClosedFloatingPointRange<Float> {
    val usable = (width - 24.dp).value.coerceAtLeast(1f)
    val minimum = minOf(.46f, 228f / usable)
    val maximum = maxOf(minimum, minOf(.78f, 1f - 258f / usable))
    return minimum..maximum
}

@Composable
internal fun VideoToolRail(state: CraftWorkspaceState, area: CraftDockItem, open: (CraftDockItem) -> Unit) {
    val haptic = LocalHapticFeedback.current
    Column(
        Modifier.width(74.dp).fillMaxHeight().background(HearthColors.surface1)
            .verticalScroll(rememberScrollState()).selectableGroup().hearthTag("craft.dock")
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        craftVideoDock.forEach { item ->
            val selected = item == area
            val tint = when {
                state.busy -> HearthColors.textTertiary
                selected -> HearthColors.ember
                else -> HearthColors.textSecondary
            }
            Column(
                Modifier.fillMaxWidth().clip(HearthShapes.image)
                    .background(if (selected) HearthColors.ember.copy(alpha = .14f) else HearthColors.surface1)
                    .selectable(selected, enabled = !state.busy, role = Role.Tab) {
                        haptic.hearthTick()
                        open(item)
                    }.hearthTag("craft.dock.${item.name.lowercase()}")
                    .heightIn(min = 62.dp).padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
            ) {
                HearthIcon(item.icon, null, Modifier.size(22.dp), tint)
                Text(state.dockName(item), style = HearthType.clipLabel, color = tint, textAlign = TextAlign.Center)
            }
        }
    }
}

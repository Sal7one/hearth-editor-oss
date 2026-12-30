package dev.hearth.feature.craft

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private class VideoShortcut(
    val label: String,
    val icon: HearthIconName,
    val enabled: Boolean,
    val onClick: () -> Unit,
)

/** Both layouts use the same clip checks and dispatch the same editor actions. */
@Composable
internal fun CraftVideoShortcuts(
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
    onCut: (CraftCutPage) -> Unit,
    onSound: () -> Unit,
    modifier: Modifier = Modifier,
    expanded: Boolean = false,
) {
    val facts = remember(state.clips, state.busy, state.playing, state.draftCount, state.previewBusy) {
        TimelineFacts(state)
    }
    val selected = facts.selected
    val clipId = facts.clipId
    val frame = state.videoTransitionContext?.takeIf { it.revision == state.revision }?.ticksPerFrame
    val razor = remember(state.tools) { state.tools.firstOrNull { it.id == "timeline.razor" } }
    val canOpen = !state.busy && !state.playing
    val shortcuts = buildList<VideoShortcut> {
        if (selected != null) {
            val audio = selected.track.startsWith("A")
            val trim = if (audio) state.text("Clip", "المقطع", "剪辑") else state.text("Trim", "قص", "修剪")
            add(VideoShortcut(trim, HearthIconName.Range, canOpen) { onCut(CraftCutPage.TRIM) })
            val canSplit = facts.editable && clipId != null && selected.trackLocked == false &&
                razor?.enabled == true && razor.previewable &&
                canSplitLinkedClips(selected, state.clips, state.time) &&
                craftTimelineCanSplitAtRate(
                    facts.editable, state.previewBusy, state.timelineSeekReady,
                    selected.start, selected.duration, state.time, frame,
                )
            add(VideoShortcut(state.text("Split", "تقسيم", "分割"), HearthIconName.Split, canSplit) {
                val params = buildJsonObject {
                    put("clip", requireNotNull(clipId))
                    put("time", state.time)
                }
                onAction(CraftAction.Gesture("timeline.razor", params.toString()))
            })
            if (audio) {
                add(VideoShortcut(state.dockName(CraftDockItem.AUDIO), HearthIconName.Audio, canOpen, onSound))
            } else if (selected.track.startsWith("V")) {
                fun cut(page: CraftCutPage, icon: HearthIconName, label: String) {
                    add(VideoShortcut(label, icon, canOpen) { onCut(page) })
                }
                cut(CraftCutPage.TRANSFORM, HearthIconName.Resize, state.text("Transform", "التحويل", "变换"))
                cut(CraftCutPage.TIMING, HearthIconName.History, state.text("Speed", "السرعة", "速度"))
                cut(CraftCutPage.CLIP, HearthIconName.Fade, state.text("Transition", "انتقال", "转场"))
                cut(CraftCutPage.MOVE, HearthIconName.Move, state.text("Move", "نقل", "移动"))
                if (facts.editable && state.canDuplicateVideo(
                        craftVideoDuplicatePlan(state.videoMoveContext, state.revision, state.clips, state.time),
                    )
                ) {
                    add(VideoShortcut(state.text("Duplicate", "تكرار", "复制"), HearthIconName.Copy, true) {
                        onAction(CraftAction.StageVideoDuplicate)
                    })
                }
            }
        }
        add(VideoShortcut(state.text("Add media", "إضافة", "添加媒体"), HearthIconName.Add, facts.editable) {
            onAction(CraftAction.AddMedia)
        })
        if (state.duration > 0) {
            add(VideoShortcut(
                state.text("Launch video", "فيديو إطلاق", "发布短片"),
                HearthIconName.Sparkles, facts.editable && state.timelineSeekReady,
            ) { onAction(CraftAction.OpenLaunchVideo) })
        }
    }
    if (expanded) {
        VideoShortcutGrid(shortcuts, modifier)
    } else {
        Row(
            modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            shortcuts.forEach { item ->
                HearthChoiceChip(item.label, false, item.onClick, enabled = item.enabled)
            }
        }
    }
}

@Composable
private fun VideoShortcutGrid(shortcuts: List<VideoShortcut>, modifier: Modifier) {
    val haptic = LocalHapticFeedback.current
    val style = HearthType.clipLabel
    val measurer = rememberTextMeasurer(cacheSize = 9)
    val gap = 6.dp
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // Give larger fonts and longer translations fewer columns before wrapping a label.
        val widest = shortcuts.maxOf { measurer.measure(it.label, style, softWrap = false).size.width }
        val cellWidth = with(LocalDensity.current) { maxOf(72.dp, widest.toDp() + 12.dp) }
        val viewport = if (constraints.hasBoundedHeight) maxHeight else 195.dp
        // At maximum track height there is still room for two rows of four text
        // buttons on a typical inner display. Longer translations can wrap.
        val dense = viewport < 160.dp && shortcuts.size <= 8 && maxWidth >= 286.dp &&
            LocalDensity.current.fontScale <= 1.25f
        val columns = if (dense) 4 else ((maxWidth + gap) / (cellWidth + gap)).toInt().coerceIn(1, 3)
        val rows = (shortcuts.size + columns - 1) / columns
        val rowHeight = ((viewport - gap * (rows - 1) - 2.dp) / rows).coerceIn(48.dp, 84.dp)
        Column(
            Modifier.fillMaxWidth().heightIn(max = viewport).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            for (start in shortcuts.indices step columns) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    repeat(minOf(columns, shortcuts.size - start)) { column ->
                        val item = shortcuts[start + column]
                        val textColor = if (item.enabled) HearthColors.textPrimary else HearthColors.textTertiary
                        val iconColor = if (item.enabled && item.icon == HearthIconName.Add) HearthColors.ember else textColor
                        Surface(
                            onClick = {
                                haptic.hearthTick()
                                item.onClick()
                            },
                            enabled = item.enabled,
                            modifier = Modifier.weight(1f).semantics { role = Role.Button },
                            shape = HearthShapes.image,
                            color = HearthColors.surface2,
                            border = BorderStroke(1.dp, HearthColors.line.copy(alpha = .7f)),
                        ) {
                            Column(
                                Modifier.fillMaxWidth().heightIn(min = rowHeight).padding(horizontal = 3.dp, vertical = 2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                            ) {
                                if (!dense) HearthIcon(item.icon, null, Modifier.size(20.dp), iconColor)
                                Text(item.label, style = style, color = textColor, textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
            }
        }
    }
}

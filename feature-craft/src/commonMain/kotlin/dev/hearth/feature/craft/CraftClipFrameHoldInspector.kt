package dev.hearth.feature.craft

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** Stages a whole-clip frame hold or its removal; it never commits while browsing. */
@Composable
internal fun CraftClipFrameHoldInspector(
    state: CraftWorkspaceState,
    clip: CraftClip,
    onAction: (CraftAction) -> Unit,
) {
    val command = state.tools.firstOrNull { it.id == CRAFT_FRAME_HOLD_COMMAND }
    val raw = state.parameters[CRAFT_FRAME_HOLD_COMMAND]
    val draft = raw?.let { craftFrameHoldDraft(clip.id, it) }
    val draftsSafe = craftFrameHoldCanEdit(state.draftCount, state.stagedTools, raw, clip.id)
    val id = clip.id.toLongOrNull()?.takeIf { it > 0 }
    val single = state.clips.count { it.selected } == 1 && clip.selected
    val targetSafe = !state.photo && single && clip.track.startsWith("V") && clip.enabled == true &&
        clip.trackLocked == false && clip.trackEnabled == true && id != null
    val inClip = craftVideoClipContains(clip.start, clip.duration, state.time)
    val frame = state.videoTransitionContext?.ticksPerFrame?.takeIf { it > 0 }
    val canCompare = id != null && craftFrameHoldReviewTime(
        clip.start, clip.duration, state.time, frame, CraftFrameHoldDraft.Hold(id, state.time),
    ) != null
    val enabled = targetSafe && draftsSafe && !state.busy && !state.previewBusy && !state.playing &&
        state.timelineSeekReady && command?.enabled == true && command.previewable
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(state.text("Frame hold", "تجميد الإطار", "定格画面"), style = HearthType.title, color = HearthColors.textPrimary)
        if (!targetSafe || !draftsSafe || command?.enabled != true || command.previewable != true) {
            Text(
                command?.reason?.takeIf { it.isNotBlank() } ?: state.text(
                    "Select one enabled video clip on an unlocked track. Apply or cancel other changes first.",
                    "اختر مقطع فيديو مفعلاً على مسار غير مقفل، وطبّق التغييرات الأخرى أو ألغِها أولاً.",
                    "请选择未锁定轨道上的一个已启用视频剪辑，并先应用或取消其他更改。",
                ),
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
        } else {
            if (draft != null) Text(
                when (draft) {
                    is CraftFrameHoldDraft.Hold -> state.text("Frame hold is staged", "تم تجهيز تجميد الإطار", "已暂存定格")
                    is CraftFrameHoldDraft.Remove -> state.text("Removing the hold is staged", "تم تجهيز إزالة التجميد", "已暂存移除定格")
                },
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HearthButton(
                    state.text("Hold frame here", "جمّد الإطار هنا", "在此定格"),
                    { id?.let { onAction(CraftAction.Parameters(CRAFT_FRAME_HOLD_COMMAND,
                        craftFrameHoldParameters(CraftFrameHoldDraft.Hold(it, state.time)))) } },
                    enabled = enabled && canCompare,
                    variant = HearthButtonVariant.Secondary, compact = true,
                )
                HearthButton(
                    state.text("Remove hold", "أزل التجميد", "移除定格"),
                    { id?.let { onAction(CraftAction.Parameters(CRAFT_FRAME_HOLD_COMMAND,
                        craftFrameHoldParameters(CraftFrameHoldDraft.Remove(it)))) } },
                    enabled = enabled && inClip,
                    variant = HearthButtonVariant.Secondary, compact = true,
                )
            }
            if (draft != null) HearthButton(
                state.text("Remove staged change", "إزالة التغيير المجهز", "移除暂存更改"),
                { onAction(CraftAction.RemoveDraft(CRAFT_FRAME_HOLD_COMMAND)) },
                enabled = enabled, variant = HearthButtonVariant.Secondary, compact = true,
            )
            Text(
                state.text(
                    "Hold replaces any existing hold for the entire clip. Animated filters keep moving; audio is unchanged. Hold preview compares a nearby frame; removal compares the current frame. Apply saves the change.",
                    "يستبدل التجميد أي تجميد سابق للمقطع كله. تستمر المرشحات المتحركة، ولا يتغير الصوت. تعرض المعاينة إطاراً واحداً؛ يحفظ التطبيق التغيير.",
                    "定格会替换整个剪辑已有的定格；滤镜动画继续，音频不变。预览显示单帧，应用后保存更改。",
                ),
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
            if (!inClip) Text(
                state.text("Move the playhead inside the clip to hold a frame.", "انقل المؤشر داخل المقطع لتجميد إطار.", "将播放头移到剪辑内以定格画面。"),
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
            else if (!canCompare) Text(
                state.text("A nearby frame is required to review a hold.", "يلزم إطار قريب لمراجعة التجميد.", "需要相邻帧才能审核定格。"),
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
        }
    }
}

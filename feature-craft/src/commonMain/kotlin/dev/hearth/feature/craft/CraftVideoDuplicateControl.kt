package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.hearth.core.ui.*

internal fun CraftWorkspaceState.canDuplicateVideo(plan: CraftVideoDuplicatePlan?): Boolean =
    !photo && !busy && !previewBusy && !playing && timelineSeekReady && draftCount == 0 && plan != null &&
        tools.firstOrNull { it.id == CRAFT_VIDEO_MOVE_COMMAND }?.let { it.enabled && it.previewable } == true

@Composable
internal fun CraftVideoDuplicateControl(state: CraftWorkspaceState, context: CraftVideoMoveContext?, onAction: (CraftAction) -> Unit) {
    val plan = craftVideoDuplicatePlan(context, state.revision, state.clips, state.time)
    val enabled = state.canDuplicateVideo(plan)
    Column(Modifier.fillMaxWidth()) {
        HearthButton(state.text("Preview duplicate", "معاينة النسخة", "预览副本"),
            { onAction(CraftAction.StageVideoDuplicate) }, enabled = enabled,
            variant = HearthButtonVariant.Secondary, compact = true)
        if (plan != null && context != null) {
            val frame = context.trim.ticksPerFrame
            Text(state.text("Copy starts at frame ${plan.start / frame} · ${plan.duration / frame} frames. The original stays in place.",
                "تبدأ النسخة عند الإطار ${plan.start / frame} ومدتها ${plan.duration / frame} إطاراً. يبقى الأصل في مكانه.",
                "副本从第 ${plan.start / frame} 帧开始，时长 ${plan.duration / frame} 帧。原片段保持不变。"),
                style = HearthType.caption, color = HearthColors.textPrimary)
        }
        Text(state.text("Preview shows a corresponding frame and proposed timing. The timeline changes only on Apply. A clear gap of the full clip duration is required.",
            "تعرض المعاينة إطاراً مطابقاً والتوقيت المقترح. لا يتغير الخط الزمني حتى التطبيق. يلزم فراغ بطول المقطع.",
            "预览显示对应帧和建议时间。应用后时间线才会变化；需要与剪辑同长的空隙。"),
            style = HearthType.caption, color = HearthColors.textSecondary)
    }
}

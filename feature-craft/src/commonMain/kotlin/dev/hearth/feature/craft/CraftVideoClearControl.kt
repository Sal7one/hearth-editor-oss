package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

@Composable
internal fun CraftVideoClearControl(state: CraftWorkspaceState, context: CraftVideoMoveContext?, onAction: (CraftAction) -> Unit) {
    val raw = state.parameters[CRAFT_VIDEO_CLEAR_COMMAND]
    val own = context != null && raw != null && craftVideoClearParamsValid(context.trim.clipId, raw) &&
        state.draftCount == 1 && state.stagedTools == setOf(CRAFT_VIDEO_CLEAR_COMMAND)
    val empty = state.draftCount == 0 && state.stagedTools.isEmpty()
    val tool = state.tools.singleOrNull { it.id == CRAFT_VIDEO_CLEAR_COMMAND }
    val enabled = !state.photo && !state.busy && !state.previewBusy && !state.playing && state.timelineSeekReady &&
        (empty || own) && tool?.let { it.enabled && it.previewable } == true &&
        craftVideoClearValid(context, state.revision, state.clips, state.time)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HearthButton(
            if (own) state.text("Keep clip", "الإبقاء على المقطع", "保留剪辑") else state.text("Remove clip · no ripple", "إزالة المقطع دون تحريك البقية", "移除剪辑，不移动其他剪辑"),
            {
                if (own) onAction(CraftAction.RemoveDraft(CRAFT_VIDEO_CLEAR_COMMAND))
                else context?.let { craftVideoClearParams(it.trim.clipId) }?.let { onAction(CraftAction.Parameters(CRAFT_VIDEO_CLEAR_COMMAND, it)) }
            }, enabled = enabled, variant = HearthButtonVariant.Quiet, compact = true,
        )
        Text(state.text("Preview removes this unlinked clip at the playhead. Other clips stay in place and the original media is kept. The timeline may shorten if this is the last material.",
            "تعاين الإزالة لهذا المقطع غير المرتبط عند المؤشر. تبقى المقاطع الأخرى والوسائط الأصلية، وقد يقصر الخط الزمني عند إزالة آخر مادة.",
            "预览会移除播放头处的未链接剪辑，其他剪辑和原始媒体保持不变。移除末尾素材时，时间线可能缩短。"),
            style = HearthType.caption, color = HearthColors.textSecondary)
    }
}

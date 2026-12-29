package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.hearth.core.ui.*
import kotlin.math.roundToInt

/** Mount only after the host has integrated revision-bound roll validation and preview. */
@Composable
internal fun CraftVideoRollControl(
    state: CraftWorkspaceState,
    clip: CraftClip,
    context: CraftVideoRollContext?,
    onAction: (CraftAction) -> Unit,
) {
    val right = context?.rightClip
    val tool = state.tools.firstOrNull { it.id == CRAFT_VIDEO_ROLL_COMMAND }
    val draft = right?.let { craftVideoRollDraft(state.parameters[CRAFT_VIDEO_ROLL_COMMAND], clip.id, it.id) }
    val own = draft != null && state.draftCount == 1 && state.stagedTools == setOf(CRAFT_VIDEO_ROLL_COMMAND)
    val usable = right != null && listOf(-1, 1).any {
        craftVideoRollPlan(context, state.revision, state.clips, state.time, CraftVideoRollDraft(clip.id, right.id, it)) != null
    }
    val available = !state.photo && !state.busy && !state.playing && state.timelineSeekReady &&
        (state.draftCount == 0 || own) && usable && tool?.let { it.enabled && it.previewable } == true
    // Compute the bounded slider range once from the same media handles and one-frame margin
    // as the planner. Avoid hundreds of clip-list scans on every slider recomposition.
    val frame = context?.trim?.ticksPerFrame ?: 0
    val earlier = if (!usable || context == null || frame <= 0) 0 else
        minOf(300L, (context.trim.duration - frame) / frame, context.rightSourceIn / frame).coerceAtLeast(0).toInt()
    val later = if (!usable || context == null || right == null || frame <= 0) 0 else
        minOf(300L, (right.duration - frame) / frame,
            (context.leftSourceDuration - context.leftSourceIn - context.trim.duration) / frame).coerceAtLeast(0).toInt()
    Column(Modifier.fillMaxWidth()) {
        Text(state.text("Roll cut", "تحريك القطع", "滚动剪切点"), style = HearthType.label, color = HearthColors.textPrimary)
        HearthRulerSlider((if (own) draft!!.deltaFrames else 0).toFloat(), { raw ->
            if (available && right != null && raw.isFinite()) {
                val frames = raw.roundToInt().coerceIn(-earlier, later)
                if (frames == 0) {
                    if (own) onAction(CraftAction.RemoveDraft(CRAFT_VIDEO_ROLL_COMMAND))
                } else {
                    val next = CraftVideoRollDraft(clip.id, right.id, frames)
                    if (craftVideoRollPlan(context, state.revision, state.clips, state.time, next) != null)
                        craftVideoRollParams(next)?.let { onAction(CraftAction.Parameters(CRAFT_VIDEO_ROLL_COMMAND, it)) }
                }
            }
        }, state.text("Earlier / later cut", "قطع أبكر / لاحق", "提前 / 推迟剪切点"),
            (if (own) draft!!.deltaFrames else 0).toString(),
            range = (if (earlier == 0 && later == 0) -1f else -earlier.toFloat())..
                (if (earlier == 0 && later == 0) 1f else later.toFloat()), step = 1f, enabled = available)
        if (own) HearthButton(state.text("Remove roll preview", "إزالة معاينة القطع", "移除滚动预览"),
            { onAction(CraftAction.RemoveDraft(CRAFT_VIDEO_ROLL_COMMAND)) }, variant = HearthButtonVariant.Quiet,
            enabled = !state.busy, compact = true)
        Text(if (usable) state.text("Move the cut earlier or later. Both clips change length, but the full sequence span stays the same. Review, then Apply or Cancel.",
            "حرّك القطع إلى وقت أبكر أو لاحق. يتغير طول المقطعين وتبقى المدة الكلية كما هي. راجع ثم طبّق أو ألغِ.",
            "提前或推迟剪切点。两个剪辑的长度会改变，但序列总长度保持不变。检查后应用或取消。")
        else state.text("Select the first of two adjacent, unlinked movie clips with source handles and no transitions. Place the playhead on that clip.",
            "اختر الأول من مقطعي فيديو متجاورين وغير مرتبطين مع إطارات مصدر إضافية ودون انتقالات، وضع رأس التشغيل عليه.",
            "请选择两个相邻、未链接且具有源余量的视频剪辑中的第一个，确保没有转场，并将播放头放在该剪辑上。"),
            style = HearthType.caption, color = HearthColors.textSecondary)
    }
}

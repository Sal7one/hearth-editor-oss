package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.hearth.core.ui.*
import kotlin.math.roundToInt

/** Slip moves the source window, not the clip's timeline position. */
@Composable
internal fun CraftVideoSlipControl(state: CraftWorkspaceState, clip: CraftClip, context: CraftVideoSlipContext?, onAction: (CraftAction) -> Unit) {
    val tool = state.tools.firstOrNull { it.id == CRAFT_VIDEO_SLIP_COMMAND }
    val draft = craftVideoSlipDraft(state.parameters[CRAFT_VIDEO_SLIP_COMMAND], clip.id)
    val own = draft != null && CRAFT_VIDEO_SLIP_COMMAND in state.stagedTools && state.draftCount == 1
    val current = if (own) draft!!.deltaFrames else 0
    val bounds = context?.takeIf { it.trim.ticksPerFrame > 0 && it.sourceIn >= 0 && it.trim.duration > 0 &&
        it.sourceIn <= Long.MAX_VALUE - it.trim.duration && it.sourceDuration >= it.sourceIn + it.trim.duration }
    val earlier = bounds?.let { minOf(300L, it.sourceIn / it.trim.ticksPerFrame).toInt() } ?: 0
    val later = bounds?.let { minOf(300L, (it.sourceDuration - it.sourceIn - it.trim.duration) / it.trim.ticksPerFrame).toInt() } ?: 0
    val usable = listOf(-1, 1).any { craftVideoSlipPlan(context, state.revision, state.clips, state.time, CraftVideoSlipDraft(clip.id, it)) }
    val enabled = !state.photo && !state.busy && !state.playing && state.timelineSeekReady &&
        (state.draftCount == 0 || own) && usable && tool?.let { it.enabled && it.previewable } == true

    fun stage(frames: Int) {
        if (!enabled || frames == current) return
        if (frames == 0) {
            if (own) onAction(CraftAction.RemoveDraft(CRAFT_VIDEO_SLIP_COMMAND))
            return
        }
        val next = CraftVideoSlipDraft(clip.id, frames)
        if (craftVideoSlipPlan(context, state.revision, state.clips, state.time, next))
            craftVideoSlipParams(next)?.let { onAction(CraftAction.Parameters(CRAFT_VIDEO_SLIP_COMMAND, it)) }
    }
    Column(Modifier.fillMaxWidth()) {
        val heading = if (context?.audioTrack != null) {
            val tracks = "${context.trim.track} + ${context.audioTrack}"
            state.text("Slip video and audio · $tracks", "إزاحة الفيديو والصوت · $tracks", "同步滑移视频和音频 · $tracks")
        } else state.text("Slip source", "إزاحة المصدر", "滑移源片段")
        Text(heading, style = HearthType.label, color = HearthColors.textPrimary)
        if (usable && bounds != null) {
            val start = bounds.sourceIn / bounds.trim.ticksPerFrame + current
            val end = start + bounds.trim.duration / bounds.trim.ticksPerFrame - 1
            HearthRulerSlider(current.toFloat(), { raw ->
                if (raw.isFinite()) stage(raw.roundToInt().coerceIn(-earlier, later))
            }, state.text("Source at timeline rate · $start–$end", "المصدر بمعدل الخط الزمني · $start–$end", "按时间线帧率计的源帧 · $start–$end"),
                current.toString(), Modifier.hearthTag("craft.slip.frames"),
                range = -earlier.toFloat()..later.toFloat(), step = 1f, enabled = enabled)
            CraftVideoFrameSteps(state, "craft.slip", current, -earlier..later, enabled, ::stage)
        }
        val note = when {
            state.draftCount > 0 && !own -> state.text(
                "Apply or cancel the other preview first.", "طبّق المعاينة الأخرى أو ألغها أولاً.", "请先应用或取消其他预览。")
            tool?.enabled != true || !tool.previewable -> state.text(
                "Slip preview is unavailable in this session.", "معاينة إزاحة المصدر غير متاحة في هذه الجلسة.", "此会话无法预览滑移。")
            own && !usable -> state.text("The source changed. Cancel this preview.", "تغيّر المصدر. ألغِ هذه المعاينة.", "源已更改。请取消此次预览。")
            bounds != null && earlier == 0 && later == 0 -> state.text(
                "Trim a clip edge first to free up source frames.",
                "قصّ طرف المقطع أولاً لتوفير إطارات من المصدر.", "先修剪剪辑边缘，留出可滑移的源帧。")
            !usable -> state.text(
                "Place the playhead on a normal-speed movie. Linked sound must be in sync and both tracks free of transitions.",
                "ضع رأس التشغيل على فيديو بسرعة عادية. يجب تزامن الصوت المرتبط وخلو المسارين من الانتقالات.",
                "将播放头放在常速视频上。链接的音频须同步，且两条轨道均无转场。")
            else -> state.text("Shift the source frames while keeping the same position and duration.",
                "غيّر إطارات المصدر مع الحفاظ على الموضع والمدة.", "滑移源帧，保持剪辑位置和时长不变。")
        }
        Text(note, style = HearthType.caption, color = HearthColors.textSecondary)
    }
}

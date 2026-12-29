package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.hearth.core.ui.*
import kotlin.math.roundToInt

@Composable
internal fun CraftVideoMoveControl(state: CraftWorkspaceState, clip: CraftClip, context: CraftVideoMoveContext?, onAction: (CraftAction) -> Unit) {
    val tool = state.tools.firstOrNull { it.id == CRAFT_VIDEO_MOVE_COMMAND }
    val draft = context?.let { craftVideoMoveDraft(state.parameters[CRAFT_VIDEO_MOVE_COMMAND], it) }
    val own = draft != null && CRAFT_VIDEO_MOVE_COMMAND in state.stagedTools && state.draftCount == 1
    val offsets = remember(context) { context?.moveOffsets().orEmpty() }
    val gaps = remember(context) { context?.gapOffsets().orEmpty() }
    val current = if (own) draft!!.frames else 0
    val canMove = offsets.firstOrNull { it != 0 }?.let {
        craftVideoMovePlan(context, state.revision, state.clips, state.time, CraftVideoMoveDraft(clip.id, it)) != null
    } == true
    val enabled = !state.photo && !state.busy && !state.playing && state.timelineSeekReady &&
        (state.draftCount == 0 || own) && canMove && tool?.let { it.enabled && it.previewable } == true
    val plan = if (own && draft != null) craftVideoMovePlan(context, state.revision, state.clips, state.time, draft) else null
    Column(Modifier.fillMaxWidth()) {
        Text(if (context?.audioTrack != null) state.text(
            "Move video and audio together", "نقل الفيديو والصوت معًا", "同步移动视频和音频")
        else state.text("Move clip into gap", "نقل المقطع إلى فراغ", "将剪辑移入空隙"), style = HearthType.label, color = HearthColors.textPrimary)
        fun stage(frames: Int) {
            if (!enabled || context == null || frames == current) return
            if (frames == 0) {
                onAction(CraftAction.RemoveDraft(CRAFT_VIDEO_MOVE_COMMAND))
                return
            }
            val next = CraftVideoMoveDraft(clip.id, frames)
            craftVideoMovePlan(context, state.revision, state.clips, state.time, next)?.let {
                onAction(CraftAction.Parameters(CRAFT_VIDEO_MOVE_COMMAND, craftVideoMoveParams(context, it)))
            }
        }
        if (canMove) {
            // Skip occupied frames while keeping double-tap reset at the original position.
            val origin = offsets.indexOf(0)
            val index = offsets.indexOf(current)
            HearthRulerSlider((index - origin).toFloat(), { raw ->
                if (raw.isFinite()) offsets.getOrNull(origin + raw.roundToInt())?.let(::stage)
            }, state.text("Earlier / later frames", "تقديم أو تأخير بالإطارات", "向前 / 向后帧数"),
                current.toString(), range = (-origin).toFloat()..(offsets.lastIndex - origin).toFloat(), step = 1f, enabled = enabled)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                val earlier = offsets.lastOrNull { it < current }
                val later = offsets.firstOrNull { it > current }
                for (target in listOfNotNull(earlier, later)) {
                    val change = target - current
                    val delta = if (change > 0) "+$change" else change.toString()
                    HearthButton(state.text("$delta f", "$delta إطار", "$delta 帧"), { stage(target) },
                        enabled = enabled, variant = HearthButtonVariant.Quiet, compact = true)
                }
                for (target in gaps) {
                    val before = target < 0
                    val label = if (before) state.text(
                        "Close gap before", "سدّ الفراغ السابق", "闭合前方空隙")
                    else state.text("Close gap after", "سدّ الفراغ التالي", "闭合后方空隙")
                    HearthButton(label, { stage(target) },
                        Modifier.hearthTag(if (before) "craft.move.close-before" else "craft.move.close-after"),
                        variant = HearthButtonVariant.Quiet, enabled = enabled && target != current, compact = true)
                }
            }
        }
        if (own) HearthButton(state.text("Remove move preview", "إزالة معاينة النقل", "移除移动预览"),
            { onAction(CraftAction.RemoveDraft(CRAFT_VIDEO_MOVE_COMMAND)) }, variant = HearthButtonVariant.Quiet,
            enabled = !state.busy, compact = true)
        if (plan != null && context != null) Text(
            state.text("Start frame ${context.trim.start / context.trim.ticksPerFrame} → ${plan.start / context.trim.ticksPerFrame}",
                "إطار البداية ${context.trim.start / context.trim.ticksPerFrame} ← ${plan.start / context.trim.ticksPerFrame}",
                "起始帧 ${context.trim.start / context.trim.ticksPerFrame} → ${plan.start / context.trim.ticksPerFrame}"),
            style = HearthType.caption, color = HearthColors.textPrimary)
        Text(if (canMove && context?.audioTrack != null) state.text(
            "Move ${context.trim.track} and ${context.audioTrack} together. Other clips stay in place.",
            "حرّك ${context.trim.track} و${context.audioTrack} معًا. تبقى المقاطع الأخرى في مكانها.",
            "同步移动 ${context.trim.track} 和 ${context.audioTrack}。其他剪辑保持原位。")
        else if (canMove) state.text(
            "Preview shows the playhead frame and proposed timing. The timeline stays unchanged until Apply; only empty space is allowed.",
            "تعرض المعاينة إطار رأس التشغيل والتوقيت المقترح. لا يتغير الخط الزمني حتى التطبيق؛ يُسمح بالفراغ فقط.",
            "预览显示播放头帧和建议时间。应用前时间线不变；仅允许移入空隙。")
        else state.text("Place the playhead on a clip with a free destination and no transitions.",
            "ضع رأس التشغيل على مقطع دون انتقالات مع توفر فراغ لنقله.",
            "请将播放头放在无转场且有可用目标空隙的剪辑上。"),
            style = HearthType.caption, color = HearthColors.textSecondary)
    }
}

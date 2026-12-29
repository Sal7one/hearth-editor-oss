package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlin.math.roundToInt

/** Typed inward trim; moving the ruler updates a draft only, never the saved clip. */
@Composable
internal fun CraftVideoTrimControl(
    state: CraftWorkspaceState,
    clip: CraftClip,
    context: CraftVideoTrimContext?,
    onAction: (CraftAction) -> Unit,
) {
    val tool = state.tools.firstOrNull { it.id == CRAFT_VIDEO_TRIM_COMMAND }
    val parsed = craftVideoTrimDraft(state.parameters[CRAFT_VIDEO_TRIM_COMMAND], clip.id, context?.audioPartnerId)
    val ownDraft = parsed != null && CRAFT_VIDEO_TRIM_COMMAND in state.stagedTools && state.draftCount == 1
    val otherDraft = state.draftCount != 0 && !ownDraft
    var choice by rememberSaveable(state.projectId, clip.id) { mutableStateOf(CraftVideoTrimEdge.START.name) }
    val edge = if (ownDraft) parsed!!.edge else CraftVideoTrimEdge.valueOf(choice)
    val maximum = context?.takeIf { it.ticksPerFrame > 0 && it.duration > 0 }
        ?.let { minOf(300L, (it.duration / it.ticksPerFrame - 1).coerceAtLeast(0L)).toInt() } ?: 0
    val initial = CraftVideoTrimDraft(clip.id, edge, 1)
    val usable = craftVideoTrimPlan(context, state.revision, state.clips, initial) != null
    val enabled = !state.photo && !state.busy && !state.playing && state.timelineSeekReady &&
        !otherDraft && usable && maximum > 0 && tool?.enabled == true && tool.previewable
    val amount = if (ownDraft) parsed!!.frames else 0
    val plan = parsed?.takeIf { ownDraft }?.let { craftVideoTrimPlan(context, state.revision, state.clips, it) }
    val baseCut = craftVideoTrimToBaseCut(context, state.revision, state.clips)
    val atPlayhead = craftVideoTrimAt(context, state.revision, state.clips, edge, state.time)
    fun stage(draft: CraftVideoTrimDraft) {
        if (!enabled || craftVideoTrimPlan(context, state.revision, state.clips, draft) == null) return
        craftVideoTrimParams(draft, context?.audioPartnerId)?.let {
            onAction(CraftAction.Parameters(CRAFT_VIDEO_TRIM_COMMAND, it))
        }
    }
    fun changeAmount(frames: Int) {
        if (!enabled || frames == amount) return
        if (frames == 0) {
            if (ownDraft) onAction(CraftAction.RemoveDraft(CRAFT_VIDEO_TRIM_COMMAND))
        } else stage(CraftVideoTrimDraft(clip.id, edge, frames))
    }
    Column(Modifier.fillMaxWidth()) {
        val heading = if (context?.audioPartnerId != null) {
            state.text("Trim video and audio together", "قص الفيديو والصوت معًا", "同步修剪视频和音频")
        } else state.text("Trim clip", "قص المقطع", "修剪剪辑")
        Text(heading, style = HearthType.label, color = HearthColors.textPrimary)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            CraftVideoTrimEdge.entries.forEach { option ->
                HearthChoiceChip(
                    if (option == CraftVideoTrimEdge.START) state.text("Start", "البداية", "起点")
                    else state.text("End", "النهاية", "终点"),
                    edge == option,
                    { choice = option.name },
                    enabled = enabled && !ownDraft,
                )
            }
            if (baseCut != null) HearthChoiceChip(
                state.text("End at V1 cut", "إنهاء عند قص V1", "在 V1 切点结束"),
                ownDraft && parsed == baseCut, { stage(baseCut) },
                Modifier.hearthTag("craft.trim.v1"), enabled = enabled && !ownDraft,
            )
            if (atPlayhead != null && atPlayhead != baseCut) HearthChoiceChip(
                if (edge == CraftVideoTrimEdge.START) state.text("Start here", "ابدأ هنا", "从此开始")
                else state.text("End here", "أنه هنا", "到此结束"),
                ownDraft && parsed == atPlayhead, { stage(atPlayhead) },
                Modifier.hearthTag("craft.trim.playhead"), enabled = enabled && !ownDraft,
            )
        }
        Spacer(Modifier.height(6.dp))
        HearthRulerSlider(
            amount.toFloat(),
            { raw -> if (raw.isFinite()) changeAmount(raw.roundToInt().coerceIn(0, maximum)) },
            state.text("Frames to remove", "الإطارات المراد إزالتها", "要移除的帧数"),
            amount.toString(),
            range = 0f..maximum.coerceAtLeast(1).toFloat(),
            step = 1f,
            enabled = enabled,
        )
        if (usable) CraftVideoFrameSteps(state, "craft.trim", amount, 0..maximum, enabled, ::changeAmount)
        val note = when {
            otherDraft -> state.text("Apply or cancel the other preview first.", "طبّق المعاينة الأخرى أو ألغها أولاً.", "请先应用或取消其他预览。")
            tool?.enabled != true || !tool.previewable -> state.text("Trim preview is unavailable in this session.", "معاينة القص غير متاحة في هذه الجلسة.", "此会话无法预览修剪。")
            !usable -> state.text(
                "Select one normal-speed video clip with optional matching audio. Both tracks must be enabled, unlocked and free of transitions.",
                "اختر مقطع فيديو بسرعة عادية مع صوت مطابق أو بدونه. يجب تفعيل المسارين وإلغاء قفلهما وإزالة الانتقالات.",
                "选择一个正常速度的视频剪辑，可带同步音频。两条轨道均需启用、解锁且无转场。",
            )
            !state.timelineSeekReady -> state.text("Wait for the playhead to settle.", "انتظر حتى يستقر رأس التشغيل.", "请等待播放头定位完成。")
            plan != null -> state.text(
                "${plan.resultDuration / context!!.ticksPerFrame} frames remain. Use Show before to compare edges.",
                "تتم معاينة الحافة الجديدة. تبقى ${plan.resultDuration / context!!.ticksPerFrame} إطاراً؛ طبّق للحفظ أو ألغِ.",
                "正在预览新边缘。剩余 ${plan.resultDuration / context!!.ticksPerFrame} 帧；应用以保存或取消。",
            )
            else -> state.text(
                "Drag to trim or step one frame at a time. Other clips stay in place.",
                "اسحب للقص أو تقدّم إطارًا في كل مرة. تبقى المقاطع الأخرى في مكانها.",
                "拖动标尺或逐帧修剪。其他剪辑保持原位。",
            )
        }
        Text(note, style = HearthType.caption, color = HearthColors.textSecondary)
    }
}

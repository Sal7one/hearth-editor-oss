package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlin.math.roundToInt

@Composable
internal fun CraftVideoTransitionRemovalControl(state: CraftWorkspaceState, context: CraftTransitionRemovalContext?, onAction: (CraftAction) -> Unit) {
    if (context == null || context.transitions.isEmpty() || CRAFT_VIDEO_TRANSITION_COMMAND in state.stagedTools) return
    val command = state.stagedTools.singleOrNull()?.takeIf { it in setOf(CRAFT_REMOVE_VIDEO_TRANSITION, CRAFT_EDIT_VIDEO_TRANSITION) }
    val raw = command?.let { state.parameters[it] }
    val selectedId = when (command) {
        CRAFT_REMOVE_VIDEO_TRANSITION -> raw?.let(::craftTransitionRemoveId)
        CRAFT_EDIT_VIDEO_TRANSITION -> raw?.let { craftTransitionDurationDraft(it)?.first ?: craftTransitionReverseDraft(it)?.first ?: craftTransitionDirectionDraft(it)?.first ?: craftTransitionWipeDraft(it)?.transition }
        else -> null
    }
    val own = selectedId != null && state.draftCount == 1 && command != null
    val ready = !state.photo && !state.busy && !state.previewBusy && !state.playing && state.timelineSeekReady &&
        (own || state.draftCount == 0 && state.stagedTools.isEmpty())
    fun canStage(id: String) = ready && (command == null || command == id) &&
        state.tools.singleOrNull { it.id == id }?.let { it.enabled && it.previewable } == true
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(state.text("Existing transitions", "الانتقالات الموجودة", "现有转场"), style = HearthType.label, color = HearthColors.textPrimary)
        context.transitions.forEach { transition ->
            val label = transition.effect.replace('_', ' ')
            val inside = craftTransitionRemoveValid(context, state.revision, state.clips, state.time, transition.id)
            val durationDraft = raw?.let(::craftTransitionDurationDraft)
            val reverseDraft = raw?.let(::craftTransitionReverseDraft)
            val directionDraft = raw?.let(::craftTransitionDirectionDraft)
            val wipeDraft = raw?.let(::craftTransitionWipeDraft)
            val savedReverse = craftTransitionReverseCurrent(context, transition.id)
            val savedDirection = craftTransitionDirectionCurrent(context, transition.id)
            val savedWipe = craftTransitionWipeCurrent(context, transition.id)
            val sameTarget = !own || selectedId == transition.id
            Text("$label · #${transition.id}", style = HearthType.caption, color = HearthColors.textPrimary)
            if (!inside && !own) HearthButton(
                state.text("Move playhead to transition", "انقل المؤشر إلى الانتقال", "将播放头移到转场"),
                { onAction(CraftAction.Seek(transition.start + (transition.duration / context.frame / 2) * context.frame)) }, enabled = ready,
                variant = HearthButtonVariant.Quiet, compact = true,
            )
            HearthButton(
                state.text("Preview removal", "معاينة الإزالة", "预览移除"),
                { craftTransitionRemoveParams(transition.id)?.let { onAction(CraftAction.Parameters(CRAFT_REMOVE_VIDEO_TRANSITION, it)) } },
                enabled = canStage(CRAFT_REMOVE_VIDEO_TRANSITION) && inside && sameTarget, variant = HearthButtonVariant.Secondary, compact = true,
            )
            Text(state.text("Shorten to frames", "تقليل المدة إلى إطارات", "缩短至帧数"), style = HearthType.caption, color = HearthColors.textSecondary)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1, 2, 4, 8, 12, 24, 48, 120).forEach { frames ->
                    val plan = craftTransitionDurationPlan(context, state.revision, state.clips, state.time, transition.id, frames)
                    HearthChoiceChip(frames.toString(), command == CRAFT_EDIT_VIDEO_TRANSITION && raw?.let(::craftTransitionDurationDraft) == (transition.id to frames), {
                        craftTransitionDurationParams(transition.id, frames)?.let { onAction(CraftAction.Parameters(CRAFT_EDIT_VIDEO_TRANSITION, it)) }
                    }, enabled = canStage(CRAFT_EDIT_VIDEO_TRANSITION) && plan != null && sameTarget && reverseDraft == null && directionDraft == null && wipeDraft == null)
                }
            }
            if (savedReverse != null) {
                Text(state.text("Transition playback", "تشغيل الانتقال", "转场播放"), style = HearthType.caption, color = HearthColors.textSecondary)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(false, true).forEach { reverse ->
                        val chosen = (reverseDraft?.takeIf { it.first == transition.id }?.second ?: savedReverse) == reverse
                        HearthChoiceChip(
                            if (reverse) state.text("Reverse", "عكسي", "反向") else state.text("Normal", "عادي", "正常"), chosen,
                            {
                                if (reverse == savedReverse && reverseDraft?.first == transition.id) onAction(CraftAction.RemoveDraft(CRAFT_EDIT_VIDEO_TRANSITION))
                                else craftTransitionReverseParams(transition.id, reverse)?.let { onAction(CraftAction.Parameters(CRAFT_EDIT_VIDEO_TRANSITION, it)) }
                            },
                            enabled = canStage(CRAFT_EDIT_VIDEO_TRANSITION) && inside && sameTarget && durationDraft == null && directionDraft == null && wipeDraft == null && (!chosen || reverseDraft != null),
                        )
                    }
                }
            }
            if (savedDirection != null) {
                Text(state.text("Transition direction", "اتجاه الانتقال", "转场方向"), style = HearthType.caption, color = HearthColors.textSecondary)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val labels = listOf(state.text("North", "أعلى", "上"), state.text("East", "يمين", "右"),
                        state.text("South", "أسفل", "下"), state.text("West", "يسار", "左"))
                    labels.forEachIndexed { index, label ->
                        val chosen = (directionDraft?.takeIf { it.first == transition.id }?.second ?: savedDirection) == index
                        HearthChoiceChip(label, chosen, {
                            if (index == savedDirection && directionDraft?.first == transition.id) onAction(CraftAction.RemoveDraft(CRAFT_EDIT_VIDEO_TRANSITION))
                            else craftTransitionDirectionParams(transition.id, index)?.let { onAction(CraftAction.Parameters(CRAFT_EDIT_VIDEO_TRANSITION, it)) }
                        }, enabled = canStage(CRAFT_EDIT_VIDEO_TRANSITION) && inside && sameTarget && durationDraft == null && reverseDraft == null && wipeDraft == null && (!chosen || directionDraft != null))
                    }
                }
            }
            if (savedWipe != null) {
                val wipe = wipeDraft?.takeIf { it.transition == transition.id } ?: savedWipe
                val canWipe = !state.photo && !state.busy && !state.playing && state.timelineSeekReady && inside && sameTarget &&
                    durationDraft == null && reverseDraft == null && directionDraft == null &&
                    (state.draftCount == 0 && state.stagedTools.isEmpty() || own && wipeDraft != null) &&
                    state.tools.singleOrNull { it.id == CRAFT_EDIT_VIDEO_TRANSITION }?.let { it.enabled && it.previewable } == true
                fun change(next: CraftTransitionWipeDraft) {
                    if (!canWipe) return
                    if (next == savedWipe && wipeDraft != null) onAction(CraftAction.RemoveDraft(CRAFT_EDIT_VIDEO_TRANSITION))
                    else if (next != savedWipe) craftTransitionWipeParams(next)?.let { onAction(CraftAction.Parameters(CRAFT_EDIT_VIDEO_TRANSITION, it)) }
                }
                HearthRulerSlider(wipe.angle.toFloat(), { value ->
                    if (value.isFinite()) change(wipe.copy(angle = value.roundToInt().coerceIn(-180, 180).toDouble()))
                }, state.text("Wipe angle", "زاوية المسح", "擦除角度"), "${wipe.angle}°", range = -180f..180f, step = 1f, enabled = canWipe)
                HearthRulerSlider(wipe.feather.toFloat(), { value ->
                    if (value.isFinite()) change(wipe.copy(feather = value.roundToInt().coerceIn(0, 500).toDouble()))
                }, state.text("Wipe feather", "نعومة المسح", "擦除羽化"), "${wipe.feather} px", range = 0f..500f, step = 1f, enabled = canWipe)
            } else if (transition.effect in setOf("linear_wipe", "soft_wipe")) {
                Text(state.text("Wipe controls are unavailable for animated, missing or out-of-range settings.",
                    "أدوات المسح غير متاحة للقيم المتحركة أو المفقودة أو خارج النطاق.",
                    "擦除设置带动画、缺失或超出范围时无法在此编辑。"), style = HearthType.caption, color = HearthColors.textSecondary)
            }
        }
        if (own && command != null) HearthButton(state.text("Keep saved transition", "الإبقاء على الانتقال المحفوظ", "保留已保存转场"),
            { onAction(CraftAction.RemoveDraft(command)) }, enabled = !state.busy,
            variant = HearthButtonVariant.Quiet, compact = true)
        if (own) Text(state.text("Apply to save this change or cancel to keep the original transition.",
            "طبّق لحفظ التغيير أو ألغِ للإبقاء على الانتقال الأصلي.",
            "应用以保存更改，或取消以保留原有转场。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}

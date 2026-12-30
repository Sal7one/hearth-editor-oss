package dev.hearth.feature.craft

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

internal fun craftGainAllowsApply(state: CraftWorkspaceState): Boolean =
    (CRAFT_CLIP_GAIN_COMMAND !in state.stagedTools && CRAFT_AUDIO_TRACK_COMMAND !in state.stagedTools && CRAFT_AUDIO_FADE_COMMAND !in state.stagedTools) ||
        (state.gainAuditionExperimentalAvailable && state.gainAuditionReviewed && !state.gainAuditionActive)

internal fun craftGradeAllowsApply(state: CraftWorkspaceState): Boolean {
    val draft = state.videoGradeDraft ?: return true
    return craftVideoGradePlan(state.videoGradeContext, state.revision, state.clips, state.time, draft)
        ?.isNotEmpty() == true
}

internal fun craftCanApply(state: CraftWorkspaceState): Boolean =
    state.draftCount > 0 && state.previewReady && !state.previewBusy && !state.busy &&
        craftGainAllowsApply(state) && craftGradeAllowsApply(state)

/** Contextual footer that appears only while a draft or background render is active. */
@Composable
internal fun CraftDraftBar(
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
    onReview: (() -> Unit)? = null,
    compactActions: Boolean = false,
) {
    val dirty = state.draftCount > 0
    if (!dirty && !state.busy && !state.previewBusy) return
    val topLine by animateColorAsState(
        if (dirty) HearthColors.ember.copy(alpha = .55f) else HearthColors.line.copy(alpha = .45f),
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "draft top line",
    )
    Column(Modifier.fillMaxWidth().background(HearthColors.surface2)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(topLine))
        Row(
            Modifier.fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.busy || state.previewBusy) {
                HearthProgressRing(
                    null,
                    state.text("Updating preview", "جارٍ تحديث المعاينة", "正在更新预览"),
                    Modifier.size(18.dp),
                )
            }
            if (dirty && onReview != null) {
                HearthDraftReviewButton(state, onReview, Modifier.weight(1f))
            } else {
                val status =
                    when {
                        state.busy -> state.text("Working…", "جارٍ العمل…", "处理中…")
                        state.previewBusy -> state.text("Updating preview…", "جارٍ تحديث المعاينة…", "正在更新预览…")
                        dirty ->
                            if (state.draftCount == 1) state.text("1 pending edit", "تعديل واحد معلّق", "1 项待应用编辑")
                            else state.text("${state.draftCount} pending edits", "${state.draftCount} تعديلات معلّقة", "${state.draftCount} 项待应用编辑")
                        else -> ""
                    }
                Text(status, Modifier.weight(1f), style = HearthType.caption, color = HearthColors.textSecondary)
            }
            if (!dirty) return@Row
            if (compactActions) {
                HearthIconButton(
                    HearthIconName.Close, state.text("Cancel", "إلغاء", "取消"),
                    { onAction(CraftAction.Cancel) }, Modifier.hearthTag("craft.draft.cancel"),
                    enabled = !state.busy,
                )
                HearthIconButton(
                    HearthIconName.Check, state.text("Apply", "تطبيق", "应用"),
                    { onAction(CraftAction.Apply) }, Modifier.hearthTag("craft.draft.apply"),
                    enabled = craftCanApply(state), emphasized = true,
                )
                return@Row
            }
            HearthButton(
                state.text("Cancel", "إلغاء", "取消"),
                { onAction(CraftAction.Cancel) },
                Modifier.hearthTag("craft.draft.cancel"),
                variant = HearthButtonVariant.Quiet,
                enabled = !state.busy,
                compact = true,
            )
            HearthButton(
                state.text("Apply", "تطبيق", "应用"),
                { onAction(CraftAction.Apply) },
                Modifier.hearthTag("craft.draft.apply"),
                enabled = craftCanApply(state),
                compact = true,
            )
        }
    }
}

@Composable
private fun HearthDraftReviewButton(state: CraftWorkspaceState, onReview: () -> Unit, modifier: Modifier) {
    val label =
        when {
            state.previewBusy -> state.text("Updating…", "جارٍ التحديث…", "更新中…")
            state.draftCount == 1 -> state.text("Review 1 edit", "مراجعة تعديل واحد", "检查 1 项编辑")
            else -> state.text("Review ${state.draftCount} edits", "مراجعة ${state.draftCount} تعديلات", "检查 ${state.draftCount} 项编辑")
        }
    val quickFade = hearthMotionSpec<Float>(HearthMotion.quickMillis)
    androidx.compose.material3.TextButton(
        onReview,
        modifier.hearthTag("craft.draft.review"),
        enabled = !state.busy,
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
    ) {
        AnimatedContent(
            targetState = label,
            transitionSpec = {
                fadeIn(quickFade) togetherWith fadeOut(quickFade)
            },
            label = "draft review label",
        ) { text ->
            Text(text, style = HearthType.label, color = HearthColors.ember)
        }
    }
}

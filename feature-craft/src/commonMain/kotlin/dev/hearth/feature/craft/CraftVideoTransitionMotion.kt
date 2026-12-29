package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.hearthTag
import kotlin.math.roundToInt

/** All adjustments replace the same reviewed sequence.applyVideoTransition draft. */
@Composable
internal fun CraftVideoTransitionMotion(
    state: CraftWorkspaceState,
    draft: CraftVideoTransitionDraft,
    enabled: Boolean,
    update: (CraftVideoTransitionDraft) -> Unit,
) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        HearthChoiceChip(state.text("Normal", "عادي", "正常"), !draft.reverse,
            { update(draft.copy(reverse = false)) }, Modifier.hearthTag("craft.transition.normal"), enabled = enabled)
        HearthChoiceChip(state.text("Reverse", "عكسي", "反向"), draft.reverse,
            { update(draft.copy(reverse = true)) }, Modifier.hearthTag("craft.transition.reverse"), enabled = enabled)
    }
    if (draft.effect.family == CraftVideoTransitionFamily.SLIDE) {
        val directions = listOf(
            state.text("From top", "من الأعلى", "从上方"),
            state.text("From right", "من اليمين", "从右侧"),
            state.text("From bottom", "من الأسفل", "从下方"),
            state.text("From left", "من اليسار", "从左侧"),
        )
        // FilmCraft DIR_OPTS order, with From West as the default.
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            directions.forEachIndexed { index, name ->
                HearthChoiceChip(name, (draft.direction ?: 3) == index,
                    { update(draft.copy(direction = index)) }, Modifier.hearthTag("craft.transition.direction.$index"),
                    enabled = enabled)
            }
        }
    }
    val wipe = draft.wipe ?: draft.effect.wipeDefaults ?: return
    HearthRulerSlider(wipe.angle.toFloat(), { value ->
        if (value.isFinite()) update(draft.copy(wipe = wipe.copy(angle = value.roundToInt().coerceIn(-180, 180))))
    }, state.text("Wipe angle", "زاوية المسح", "擦除角度"), "${wipe.angle}°",
        Modifier.hearthTag("craft.transition.angle"), range = -180f..180f, step = 1f, enabled = enabled)
    HearthRulerSlider(wipe.feather.toFloat(), { value ->
        if (value.isFinite()) update(draft.copy(wipe = wipe.copy(feather = value.roundToInt().coerceIn(0, 500))))
    }, state.text("Wipe feather", "نعومة المسح", "擦除羽化"), "${wipe.feather} px",
        Modifier.hearthTag("craft.transition.feather"), range = 0f..500f, step = 1f, enabled = enabled)
}

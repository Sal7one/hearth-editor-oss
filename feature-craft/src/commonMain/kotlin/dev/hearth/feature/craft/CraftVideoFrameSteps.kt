package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.hearth.core.ui.*

/** On a phone, one pixel of a ±300-frame ruler can span several frames. */
@Composable
internal fun CraftVideoFrameSteps(
    state: CraftWorkspaceState,
    tag: String,
    current: Int,
    range: IntRange,
    enabled: Boolean,
    onChange: (Int) -> Unit,
) {
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        HearthButton(state.text("−1 f", "−1 إطار", "−1 帧"), { onChange(current - 1) },
            Modifier.hearthTag("$tag.decrement"), variant = HearthButtonVariant.Quiet,
            enabled = enabled && current > range.first, compact = true)
        HearthButton(state.text("+1 f", "+1 إطار", "+1 帧"), { onChange(current + 1) },
            Modifier.hearthTag("$tag.increment"), variant = HearthButtonVariant.Quiet,
            enabled = enabled && current < range.last, compact = true)
        if (current != 0) HearthButton(state.text("Reset", "إعادة ضبط", "重置"), { onChange(0) },
            Modifier.hearthTag("$tag.reset"), variant = HearthButtonVariant.Quiet, enabled = enabled, compact = true)
    }
}

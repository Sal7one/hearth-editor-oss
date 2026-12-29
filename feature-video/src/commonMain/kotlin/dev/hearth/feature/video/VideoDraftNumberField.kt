package dev.hearth.feature.video

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.hearth.core.ui.HearthValueField

/** Validates inspector drafts before they can be mistaken for meaningful numeric settings. */
internal fun draftNumberInRange(value: String, range: ClosedFloatingPointRange<Float>): Boolean =
    value.toFloatOrNull()?.let { it.isFinite() && it in range } == true

@Composable
internal fun VideoDraftNumberField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    range: ClosedFloatingPointRange<Float>,
    errorMessage: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    HearthValueField(
        value,
        onValueChange,
        label,
        modifier,
        enabled = enabled,
        error = if (draftNumberInRange(value, range)) null else errorMessage,
    )
}

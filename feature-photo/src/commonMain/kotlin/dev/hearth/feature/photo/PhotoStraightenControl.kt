package dev.hearth.feature.photo

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.hearth.core.ui.*
import kotlin.math.abs
import kotlin.math.roundToInt

/** Signed degrees with one decimal, e.g. "−2.5°". */
internal fun straightenText(centidegrees: Int): String {
    val tenths = (abs(centidegrees) + 5) / 10
    val sign = if (centidegrees > 0) "+" else if (centidegrees < 0) "−" else ""
    return "$sign${tenths / 10}.${tenths % 10}°"
}

/**
 * The P02 Straighten ruler changes the temporary crop result. The footer applies the entire draft.
 */
@Composable
internal fun PhotoStraightenControl(
    state: PhotoState,
    centidegrees: Int,
    onAngle: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        HearthRulerSlider(
            centidegrees / 100f,
            { onAngle((it * 10).roundToInt().coerceIn(-450, 450) * 10) },
            state.text("Straighten", "استقامة", "校正倾斜"),
            straightenText(centidegrees),
            Modifier.fillMaxWidth().hearthTag("photo.straighten"),
            range = -45f..45f,
            step = .1f,
            enabled = !state.busy,
        )
    }
}

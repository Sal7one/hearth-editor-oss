package dev.hearth.core.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType

object HearthMotion {
    const val quickMillis = 90
    const val standardMillis = 170
    const val liftMillis = 130
    const val workspaceMillis = 240
    val emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)
}

/** Platform consumer supplies system remove-animation preference; no hidden platform reads. */
val LocalHearthReducedMotion = staticCompositionLocalOf { false }

@Composable
fun <T> hearthMotionSpec(durationMillis: Int = HearthMotion.quickMillis): FiniteAnimationSpec<T> =
    if (LocalHearthReducedMotion.current) snap()
    else tween(durationMillis, easing = HearthMotion.emphasized)

/** Snappy tactile spring for buttons, chips, dials, and interactive handles. */
@Composable
fun <T> hearthSnappySpring(visibilityThreshold: T? = null): FiniteAnimationSpec<T> =
    if (LocalHearthReducedMotion.current) snap()
    else spring(
        dampingRatio = 0.72f,
        stiffness = Spring.StiffnessMedium,
        visibilityThreshold = visibilityThreshold,
    )

/** Gentle fluid spring for trays, layer highlights, and zoom transitions. */
@Composable
fun <T> hearthGentleSpring(visibilityThreshold: T? = null): FiniteAnimationSpec<T> =
    if (LocalHearthReducedMotion.current) snap()
    else spring(
        dampingRatio = 0.86f,
        stiffness = Spring.StiffnessMediumLow,
        visibilityThreshold = visibilityThreshold,
    )

/** Spring-driven press scale factor for tactile buttons, chips, cards, and dock tabs. */
@Composable
fun hearthPressScale(pressed: Boolean, pressedScale: Float = 0.96f): State<Float> =
    animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = hearthSnappySpring(visibilityThreshold = 0.002f),
        label = "hearth press scale",
    )

/** Light tactile tick for taps, chip switches, and slider ticks. */
fun HapticFeedback.hearthTick() {
    performHapticFeedback(HapticFeedbackType.TextHandleMove)
}

/** Firm tactile confirmation for primary actions, resets, solo toggles, and apply. */
fun HapticFeedback.hearthConfirm() {
    performHapticFeedback(HapticFeedbackType.LongPress)
}

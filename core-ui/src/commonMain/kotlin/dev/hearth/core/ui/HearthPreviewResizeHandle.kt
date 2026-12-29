package dev.hearth.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.min

/** Reserve room for scrollable controls; the preview cannot be measured away by their content. */
fun hearthPreviewHeightRange(availableHeight: Dp): ClosedFloatingPointRange<Float> {
    require(availableHeight.value.isFinite() && availableHeight.value >= 0)
    val maximum = min(availableHeight.value * .65f, availableHeight.value - 208f).coerceAtLeast(72f)
    return min(140f, maximum)..maximum
}

/** Resizes the workspace pane only. Image zoom, pixels and the editor document are untouched. */
@Composable
fun HearthPreviewResizeHandle(
    height: Float,
    range: ClosedFloatingPointRange<Float>,
    onHeightChange: (Float) -> Unit,
    label: String,
    smallerLabel: String,
    largerLabel: String,
    modifier: Modifier = Modifier,
) {
    val current by rememberUpdatedState(height.coerceIn(range))
    val callback by rememberUpdatedState(onHeightChange)
    val density = LocalDensity.current.density
    Row(
        modifier.fillMaxWidth().height(48.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HearthIconButton(
            HearthIconName.Remove,
            smallerLabel,
            { callback((current - 40f).coerceIn(range)) },
            enabled = current > range.start,
        )
        Column(
            Modifier.weight(1f)
                .fillMaxHeight()
                .semantics(mergeDescendants = true) {
                    contentDescription = label
                    progressBarRangeInfo = ProgressBarRangeInfo(current, range)
                    setProgress { value ->
                        if (!value.isFinite()) false
                        else {
                            callback(value.coerceIn(range))
                            true
                        }
                    }
                }
                .onKeyEvent {
                    if (it.type != KeyEventType.KeyDown) false
                    else
                        when (it.key) {
                            Key.DirectionUp -> {
                                callback((current - 20f).coerceIn(range))
                                true
                            }
                            Key.DirectionDown -> {
                                callback((current + 20f).coerceIn(range))
                                true
                            }
                            else -> false
                        }
                }
                .focusable()
                // Current height is deliberately not a key: each update must not cancel the drag.
                .pointerInput(range, density) {
                    var start = current
                    var delta = 0f
                    detectDragGestures(
                        onDragStart = {
                            start = current
                            delta = 0f
                        },
                        onDragCancel = { callback(start.coerceIn(range)) },
                    ) { change, distance ->
                        change.consume()
                        delta += distance.y / density
                        callback((start + delta).coerceIn(range))
                    }
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                Modifier.width(40.dp)
                    .height(4.dp)
                    .background(HearthColors.surface4, HearthShapes.pill)
            )
            Text(
                label,
                style = HearthType.caption,
                color = HearthColors.textSecondary,
                maxLines = 1,
            )
        }
        HearthIconButton(
            HearthIconName.Add,
            largerLabel,
            { callback((current + 40f).coerceIn(range)) },
            enabled = current < range.endInclusive,
        )
    }
}

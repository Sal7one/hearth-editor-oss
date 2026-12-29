package dev.hearth.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp

/**
 * Pixel delta only; the document owner supplies snapping, time conversion and cancellation
 * rollback.
 */
@Composable
fun HearthTrimHandle(
    start: Boolean,
    label: String,
    valueText: String,
    onDrag: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    atSourceLimit: Boolean = false,
    onDragStart: () -> Unit = {},
    onDragEnd: () -> Unit = {},
    onDragCancel: () -> Unit = {},
    onKeyboardStep: (Int) -> Unit = {},
    accessibilityActions: List<CustomAccessibilityAction> = emptyList(),
) {
    val drag by rememberUpdatedState(onDrag)
    val begin by rememberUpdatedState(onDragStart)
    val end by rememberUpdatedState(onDragEnd)
    val cancel by rememberUpdatedState(onDragCancel)
    HearthMediaLtr {
        Box(
            modifier
                .width(44.dp)
                .heightIn(min = 84.dp)
                .semantics {
                    contentDescription = label
                    stateDescription = valueText
                    if (!enabled) disabled() else customActions = accessibilityActions
                }
                .onKeyEvent {
                    if (!enabled || it.type != KeyEventType.KeyDown) false
                    else
                        when (it.key) {
                            Key.DirectionLeft -> {
                                onKeyboardStep(-1)
                                true
                            }
                            Key.DirectionRight -> {
                                onKeyboardStep(1)
                                true
                            }
                            else -> false
                        }
                }
                .focusable(enabled)
                .pointerInput(enabled) {
                    if (enabled)
                        detectDragGestures(
                            onDragStart = { begin() },
                            onDragEnd = { end() },
                            onDragCancel = { cancel() },
                        ) { change, amount ->
                            change.consume()
                            drag(amount.x)
                        }
                },
            contentAlignment = if (start) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Canvas(Modifier.width(14.dp).height(84.dp)) {
                drawRoundRect(
                    HearthColors.ember.copy(alpha = if (enabled) 1f else .38f),
                    cornerRadius = CornerRadius(4.dp.toPx()),
                )
                if (atSourceLimit)
                    for (i in 0..8) drawLine(
                        HearthColors.onEmber.copy(alpha = .35f),
                        Offset(0f, i * 12.dp.toPx()),
                        Offset(size.width, i * 12.dp.toPx() - 10.dp.toPx()),
                        2.dp.toPx(),
                    )
                drawLine(
                    HearthColors.onEmber,
                    Offset(size.width / 2, size.height / 2 - 10.dp.toPx()),
                    Offset(size.width / 2, size.height / 2 + 10.dp.toPx()),
                    2.dp.toPx(),
                )
            }
        }
    }
}

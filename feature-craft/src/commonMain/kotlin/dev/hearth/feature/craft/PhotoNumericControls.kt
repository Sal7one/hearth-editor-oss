package dev.hearth.feature.craft

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthShapes
import dev.hearth.core.ui.HearthType
import dev.hearth.core.ui.hearthTick
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Sanitize integer text input with optional leading minus sign and clamping length. */
internal fun sanitizeIntegerInput(raw: String, allowNegative: Boolean, maxDigits: Int = 6): String {
    val trimmed = raw.trim()
    val neg = allowNegative && trimmed.startsWith("-")
    val digits = trimmed.filter(Char::isDigit).take(maxDigits)
    return if (neg) "-$digits" else digits
}

/** Parse a sanitized integer string within [minValue]..[maxValue], or null if incomplete/invalid. */
internal fun parseClampedInteger(raw: String, minValue: Int, maxValue: Int): Int? =
    raw.trim().toIntOrNull()?.coerceIn(minValue, maxValue)

/**
 * Tactile hold-to-repeat button for precision pixel/degree/percent stepping.
 * Fires once immediately on press, then smoothly repeats while held so small 1-unit taps
 * never jump and long adjustments feel effortless.
 */
@Composable
internal fun PhotoHoldRepeatButton(
    label: String,
    contentDesc: String,
    enabled: Boolean,
    onStep: () -> Unit,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    onPressingChange: (Boolean) -> Unit = {},
) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val latestStep by rememberUpdatedState(onStep)
    val latestEnabled by rememberUpdatedState(enabled)
    val latestOnPressing by rememberUpdatedState(onPressingChange)
    var pressed by remember { mutableStateOf(false) }

    Box(
        modifier
            .height(40.dp)
            .widthIn(min = 42.dp)
            .clip(HearthShapes.field)
            .background(
                when {
                    pressed && enabled -> HearthColors.ember.copy(alpha = 0.28f)
                    highlighted -> HearthColors.ember.copy(alpha = 0.15f)
                    else -> HearthColors.surface2
                }
            )
            .border(
                1.dp,
                if ((pressed && enabled) || highlighted) HearthColors.ember else HearthColors.line.copy(alpha = 0.8f),
                HearthShapes.field,
            )
            .alpha(if (enabled) 1f else 0.4f)
            .semantics { contentDescription = contentDesc }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    latestOnPressing(true)
                    haptic.hearthTick()
                    latestStep()
                    val repeatJob = scope.launch {
                        delay(320)
                        while (latestEnabled) {
                            latestStep()
                            delay(55)
                        }
                    }
                    try {
                        waitForUpOrCancellation()
                    } finally {
                        repeatJob.cancel()
                        pressed = false
                        latestOnPressing(false)
                    }
                }
            }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = HearthType.label,
            color = if (pressed || highlighted) HearthColors.ember else HearthColors.textPrimary,
        )
    }
}

/**
 * Studio precision numeric control:
 *  - Large hold-to-repeat `−` and `+` buttons that never skip or snap back
 *  - Auto-select-all numeric text field (tapping "0" and typing "2" produces "2", never "02")
 *  - Clean number pad with `ImeAction.Done` and automatic commit on Done or focus loss
 *  - Optional 1-tap `±` sign toggle for negative values on any Android keyboard
 */
@Composable
internal fun PhotoNumericStepperRow(
    label: String,
    value: Int,
    minValue: Int,
    maxValue: Int,
    step: Int,
    unit: String,
    enabled: Boolean,
    onValueCommit: (Int) -> Unit,
    modifier: Modifier = Modifier,
    allowNegative: Boolean = minValue < 0,
    resetValue: Int? = null,
) {
    val focusManager = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    var focused by remember { mutableStateOf(false) }
    var stepping by remember { mutableStateOf(false) }
    var pendingLocal by remember { mutableIntStateOf(value) }
    var fieldValue by remember { mutableStateOf(TextFieldValue(value.toString())) }

    // Keep synced with external state only when not actively typing or hold-stepping.
    LaunchedEffect(value, stepping) {
        if (!stepping) {
            pendingLocal = value
            if (!focused && fieldValue.text.toIntOrNull() != value) {
                fieldValue = TextFieldValue(value.toString(), TextRange(value.toString().length))
            }
        }
    }

    fun applyImmediate(target: Int) {
        val clamped = target.coerceIn(minValue, maxValue)
        pendingLocal = clamped
        val text = clamped.toString()
        fieldValue = TextFieldValue(text, TextRange(text.length))
        onValueCommit(clamped)
    }

    fun commitTypedText() {
        val parsed = parseClampedInteger(fieldValue.text, minValue, maxValue)
        if (parsed != null) {
            pendingLocal = parsed
            val text = parsed.toString()
            fieldValue = TextFieldValue(text, TextRange(text.length))
            if (parsed != value) onValueCommit(parsed)
        } else {
            val fallback = pendingLocal.toString()
            fieldValue = TextFieldValue(fallback, TextRange(fallback.length))
        }
    }

    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = HearthType.label,
            color = HearthColors.textPrimary,
            modifier = Modifier.widthIn(min = 56.dp),
        )
        if (allowNegative) {
            Box(
                Modifier
                    .height(40.dp)
                    .widthIn(min = 36.dp)
                    .clip(HearthShapes.field)
                    .background(HearthColors.surface2)
                    .border(1.dp, HearthColors.line.copy(alpha = 0.75f), HearthShapes.field)
                    .alpha(if (enabled) 1f else 0.4f)
                    .clickable(enabled = enabled, role = Role.Button) {
                        haptic.hearthTick()
                        if (focused) {
                            val cur = fieldValue.text
                            val toggled = if (cur.startsWith("-")) cur.removePrefix("-") else "-$cur"
                            fieldValue = TextFieldValue(toggled, TextRange(toggled.length))
                        } else {
                            applyImmediate(-pendingLocal)
                        }
                    }
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("±", style = HearthType.label, color = HearthColors.textSecondary)
            }
        }
        PhotoHoldRepeatButton(
            label = "−",
            contentDesc = "$label decrease by $step",
            enabled = enabled && pendingLocal > minValue,
            onStep = {
                if (focused) focusManager.clearFocus()
                applyImmediate(pendingLocal - step)
            },
            onPressingChange = { stepping = it },
        )
        Box(
            Modifier
                .weight(1f)
                .height(40.dp)
                .clip(HearthShapes.field)
                .background(HearthColors.surface1)
                .border(
                    width = if (focused) 1.5.dp else 1.dp,
                    color = if (focused) HearthColors.ember else HearthColors.line,
                    shape = HearthShapes.field,
                )
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicTextField(
                    value = fieldValue,
                    onValueChange = { incoming ->
                        val clean = sanitizeIntegerInput(incoming.text, allowNegative)
                        val selEnd = incoming.selection.end.coerceIn(0, clean.length)
                        val selStart = incoming.selection.start.coerceIn(0, clean.length)
                        fieldValue = incoming.copy(text = clean, selection = TextRange(selStart, selEnd))
                    },
                    enabled = enabled,
                    singleLine = true,
                    textStyle = HearthType.numeric.copy(
                        color = HearthColors.textPrimary,
                        textAlign = TextAlign.Center,
                        textDirection = TextDirection.Ltr,
                    ),
                    cursorBrush = SolidColor(HearthColors.ember),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            commitTypedText()
                            focusManager.clearFocus()
                        },
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .onFocusChanged { fs ->
                            if (fs.isFocused && !focused) {
                                focused = true
                                // Select all immediately so the very first typed digit cleanly replaces "0".
                                fieldValue = fieldValue.copy(selection = TextRange(0, fieldValue.text.length))
                            } else if (!fs.isFocused && focused) {
                                focused = false
                                commitTypedText()
                            }
                        },
                )
                if (unit.isNotEmpty()) {
                    Text(
                        unit,
                        style = HearthType.clipLabel,
                        color = HearthColors.textTertiary,
                    )
                }
            }
        }
        PhotoHoldRepeatButton(
            label = "+",
            contentDesc = "$label increase by $step",
            enabled = enabled && pendingLocal < maxValue,
            onStep = {
                if (focused) focusManager.clearFocus()
                applyImmediate(pendingLocal + step)
            },
            onPressingChange = { stepping = it },
        )
        if (resetValue != null && pendingLocal != resetValue) {
            Box(
                Modifier
                    .height(40.dp)
                    .widthIn(min = 36.dp)
                    .clip(HearthShapes.field)
                    .background(HearthColors.surface2)
                    .border(1.dp, HearthColors.line.copy(alpha = 0.75f), HearthShapes.field)
                    .alpha(if (enabled) 1f else 0.4f)
                    .clickable(enabled = enabled, role = Role.Button) {
                        haptic.hearthTick()
                        if (focused) focusManager.clearFocus()
                        applyImmediate(resetValue)
                    }
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("↺", style = HearthType.label, color = HearthColors.ember)
            }
        }
    }
}

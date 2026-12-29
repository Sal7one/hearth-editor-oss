package dev.hearth.core.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test

class HearthRulerSliderGestureTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun verticalDragOnSliderScrollsInspectorWithoutChangingValue() {
        val value = mutableFloatStateOf(20f)
        val scroll = ScrollState(0)
        compose.setContent {
            MaterialTheme {
                Column(Modifier.height(220.dp).verticalScroll(scroll)) {
                    HearthRulerSlider(
                        value.floatValue,
                        { value.floatValue = it },
                        "Amount",
                        "20%",
                        range = 0f..100f,
                        step = 1f,
                    )
                    Spacer(Modifier.height(500.dp))
                }
            }
        }
        compose.onNodeWithContentDescription("Amount").performTouchInput {
            down(center)
            moveBy(Offset(0f, -80f))
            up()
        }
        compose.runOnIdle {
            assertTrue(scroll.value > 0)
            assertEquals(20f, value.floatValue)
        }
    }

    @Test
    fun interruptedDragRestoresValueBeforeGesture() {
        val value = mutableFloatStateOf(20f)
        val visible = mutableStateOf(true)
        val changes = mutableListOf<Float>()
        compose.setContent {
            MaterialTheme {
                if (visible.value)
                    HearthRulerSlider(
                        value.floatValue,
                        {
                            changes += it
                            value.floatValue = it
                        },
                        "Gain",
                        "${value.floatValue.toInt()}%",
                        range = 0f..100f,
                        step = 1f,
                    )
            }
        }
        compose.runOnIdle { value.floatValue = 35f }

        compose.onNodeWithContentDescription("Gain").performTouchInput {
            down(center)
            moveBy(Offset(120f, 0f))
            cancel()
        }
        compose.runOnIdle { visible.value = false }
        compose.waitUntil(1_000) { changes.lastOrNull() == 35f }
        compose.runOnIdle {
            assertTrue(changes.any { it != 35f })
            assertEquals(35f, value.floatValue, "changes=$changes")
        }
    }

    @Test
    fun completedDragKeepsTheNewValue() {
        val value = mutableFloatStateOf(20f)
        compose.setContent {
            MaterialTheme {
                HearthRulerSlider(
                    value.floatValue,
                    { value.floatValue = it },
                    "Opacity",
                    "${value.floatValue.toInt()}%",
                    range = 0f..100f,
                    step = 1f,
                )
            }
        }

        compose.onNodeWithContentDescription("Opacity").performTouchInput {
            down(center)
            moveBy(Offset(120f, 0f))
            up()
        }
        compose.runOnIdle { assertTrue(value.floatValue != 20f) }
    }
}

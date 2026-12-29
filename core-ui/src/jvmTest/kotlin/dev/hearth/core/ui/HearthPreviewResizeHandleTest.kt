package dev.hearth.core.ui

import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import kotlin.test.*
import org.junit.Rule
import org.junit.Test

class HearthPreviewResizeHandleTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun recomposingDuringADragDoesNotCancelOrResetItsAccumulatedDistance() {
        val height = mutableFloatStateOf(200f)
        compose.setContent {
            MaterialTheme {
                HearthPreviewResizeHandle(
                    height.floatValue,
                    140f..400f,
                    { height.floatValue = it },
                    "Resize preview",
                    "Smaller",
                    "Larger",
                    Modifier.width(360.dp),
                )
            }
        }
        val handle = compose.onNodeWithContentDescription("Resize preview")
        handle.performTouchInput {
            down(center)
            moveBy(Offset(0f, 40f))
        }
        compose.waitForIdle()
        val intermediate = height.floatValue
        handle.performTouchInput {
            moveBy(Offset(0f, 40f))
            up()
        }
        compose.runOnIdle {
            assertTrue(height.floatValue > intermediate)
            assertTrue(height.floatValue <= 400f)
        }
        handle.performSemanticsAction(SemanticsActions.SetProgress) {
            assertTrue(it(900f))
            assertFalse(it(Float.NaN))
        }
        compose.runOnIdle { assertEquals(400f, height.floatValue) }
    }

    @Test
    fun cancelledResizeRestoresPaneHeight() {
        val height = mutableFloatStateOf(200f)
        val visible = mutableStateOf(true)
        compose.setContent {
            MaterialTheme {
                if (visible.value)
                    HearthPreviewResizeHandle(
                        height.floatValue,
                        140f..400f,
                        { height.floatValue = it },
                        "Resize preview",
                        "Smaller",
                        "Larger",
                    )
            }
        }
        compose.onNodeWithContentDescription("Resize preview").performTouchInput {
            down(center)
            moveBy(Offset(0f, 30f))
            cancel()
        }
        compose.runOnIdle { visible.value = false }
        compose.waitUntil(1_000) { height.floatValue == 200f }
        compose.runOnIdle { assertEquals(200f, height.floatValue) }
    }
}

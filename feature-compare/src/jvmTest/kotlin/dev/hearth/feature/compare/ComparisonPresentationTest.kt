package dev.hearth.feature.compare

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.*
import dev.hearth.core.model.AppLanguage
import java.io.File
import kotlin.test.*
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.Rule
import org.junit.Test

class ComparisonPresentationTest {
    @get:Rule val compose = createComposeRule()
    private val initial =
        ComparisonSession(
            "00000000-0000-4000-8000-000000000001",
            ComparedImage("a.png", "Screenshot A", 600, 1000, "Fixture", ImageCalibration(600.0)),
            ComparedImage("b.png", "Screenshot B", 480, 800, "Fixture", ImageCalibration(480.0)),
            line1 = 40.0,
            line2 = 220.0,
            unit = MeasureUnit.DP,
        )

    private fun image(w: Int, h: Int, background: Color): ImageBitmap {
        val bitmap = ImageBitmap(w, h)
        val canvas = Canvas(bitmap)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { color = background })
        canvas.drawRect(
            w * .1f,
            h * .15f,
            w * .9f,
            h * .3f,
            Paint().apply { color = Color(0xFFF5C04E) },
        )
        canvas.drawRect(
            w * .1f,
            h * .4f,
            w * .9f,
            h * .8f,
            Paint().apply { color = Color(0xFF8E9BFF) },
        )
        return bitmap
    }

    @Test
    fun layoutsMeasurementsAndSelectedImageNudgesUseRealCallbacks() {
        val state = mutableStateOf(initial)
        val a = image(120, 200, Color(0xFF231E1A))
        val b = image(96, 160, Color(0xFF3A312B))
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(390.dp).height(844.dp)) {
                    ComparisonScreen(
                        state.value,
                        a,
                        b,
                        AppLanguage.EN,
                        { transform -> state.value = transform(state.value) },
                        {},
                        {},
                        {},
                        onRetrySave = {},
                    )
                }
            }
        }
        compose.onNodeWithText("Top / bottom").performClick()
        compose.runOnIdle { assertEquals(CompareLayout.TOP_BOTTOM, state.value.layout) }
        compose.onNodeWithText("Overlay", useUnmergedTree = true).performClick()
        compose.runOnIdle { assertEquals(CompareLayout.OVERLAY, state.value.layout) }
        compose.onNodeWithText("Measure", useUnmergedTree = true).performClick()
        compose
            .onNodeWithTag("compare.distance")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextEquals("48 dp")
        screenshot("overlay-measure")
        compose.onNodeWithText("Images", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("compare.nudge.3").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(1.0, state.value.placementB.x)
            assertEquals(0.0, state.value.placementA.x)
        }
        compose.onNodeWithTag("compare.controls").performScrollToNode(hasText("Move A"))
        compose.onNodeWithText("Move A").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(CompareSlot.A, state.value.selected) }
        compose.onNodeWithTag("compare.nudge.1").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(-1.0, state.value.placementA.y)
            assertEquals(0.0, state.value.placementB.y)
        }
    }

    @Test
    fun allLayoutsRenderAndLargeArabicControlsRemainReachable() {
        val state = mutableStateOf(initial)
        val font = mutableFloatStateOf(1f)
        val language = mutableStateOf(AppLanguage.EN)
        val a = image(120, 200, Color(0xFF231E1A))
        val b = image(96, 160, Color(0xFF3A312B))
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(
                    LocalDensity provides Density(1f, font.floatValue),
                    LocalLayoutDirection provides
                        if (language.value == AppLanguage.AR) LayoutDirection.Rtl
                        else LayoutDirection.Ltr,
                ) {
                    Box(Modifier.width(390.dp).height(844.dp)) {
                        ComparisonScreen(
                            state.value,
                            a,
                            b,
                            language.value,
                            { transform -> state.value = transform(state.value) },
                            {},
                            {},
                            {},
                            onRetrySave = {},
                        )
                    }
                }
            }
        }
        for (layout in CompareLayout.entries) {
            compose.runOnIdle { state.value = state.value.copy(layout = layout) }
            screenshot(layout.name.lowercase())
        }
        compose.runOnIdle {
            font.floatValue = 2f
            language.value = AppLanguage.AR
        }
        compose.onNodeWithText("القياس", useUnmergedTree = true).performScrollTo().performClick()
        compose.onNodeWithTag("compare.line.2").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("compare.units").performScrollTo().assertIsDisplayed()
        screenshot("arabic-large")
        compose
            .onNodeWithText("ضبط القياس", useUnmergedTree = true)
            .performScrollTo()
            .performClick()
        compose.onNodeWithTag("compare.dpi").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("compare.normalize").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("compare.normalize").performClick()
        compose.runOnIdle { assertEquals(1.25, state.value.placementB.scale) }
    }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        val capture = compose.onRoot().captureToImage()
        val data =
            Image.makeFromBitmap(capture.asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)!!
        File("build/reports/comparison/$name.png").apply {
            parentFile.mkdirs()
            writeBytes(data.bytes)
        }
    }

    @Test
    fun currentDeviceDensityShortcutAndRawPixelSpanExplainTheFourDpConversion() {
        val state =
            mutableStateOf(
                initial.copy(
                    imageA =
                        initial.imageA.copy(calibration = ImageCalibration(logicalDpi = 384.0)),
                    axis = GuideAxis.HORIZONTAL,
                    line1 = 100.0,
                    line2 = 111.25,
                    measurementSource = CompareSlot.A,
                )
            )
        compose.setContent {
            dev.hearth.core.ui.HearthTheme {
                Box(Modifier.width(390.dp).height(844.dp)) {
                    ComparisonScreen(
                        state.value,
                        null,
                        null,
                        AppLanguage.EN,
                        { transform -> state.value = transform(state.value) },
                        {},
                        {},
                        {},
                        deviceLogicalDpi = 450,
                        onRetrySave = {},
                    )
                }
            }
        }
        compose.onNodeWithText("Calibration", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("compare.calibration.preview").performClick()
        compose.onNodeWithTag("compare.dpi.help").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Use this device's 450 DPI").performScrollTo().performClick()
        compose
            .onNodeWithTag("compare.dpi.example")
            .performScrollTo()
            .assertTextContains("4 dp ≈ 11.25 image px", substring = true)
        compose.runOnIdle { assertEquals(450.0, state.value.imageA.calibration.logicalDpi) }
        compose.onNodeWithText("Measure", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("compare.distance").performScrollTo().assertTextEquals("4 dp")
        compose
            .onNodeWithTag("compare.source.span")
            .performScrollTo()
            .assertTextContains("11.25 source-image px", substring = true)
    }

    @Test
    fun calibrationCanHideTheCanvasApplyADeviceAndReturnWithoutChangingImages() {
        val state =
            mutableStateOf(initial.copy(imageA = initial.imageA.copy(width = 1080, height = 2340)))
        compose.setContent {
            dev.hearth.core.ui.HearthTheme {
                Box(Modifier.width(390.dp).height(844.dp)) {
                    ComparisonScreen(
                        state.value,
                        null,
                        null,
                        AppLanguage.EN,
                        { transform -> state.value = transform(state.value) },
                        {},
                        {},
                        {},
                        onRetrySave = {},
                    )
                }
            }
        }
        compose.onNodeWithText("Calibration", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("compare.calibration.preview").performClick()
        compose.onNodeWithTag("compare.canvas.a").assertDoesNotExist()
        compose.onNodeWithTag("compare.canvas.b").assertDoesNotExist()
        compose.onNodeWithTag("compare.layout").assertDoesNotExist()
        compose.onNodeWithTag("compare.device.preset").performScrollTo().performClick()
        compose.onNodeWithTag("dropdown.option.galaxy-s24").performScrollTo().performClick()
        compose.onNodeWithTag("compare.device.apply").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals("galaxy-s24", state.value.imageA.calibration.devicePresetId)
            assertEquals(600.0, state.value.imageA.calibration.logicalDpi)
            assertEquals(418.0, state.value.imageA.calibration.ppiX)
            assertEquals(initial.placementA, state.value.placementA)
            assertEquals(initial.line1, state.value.line1)
        }
        screenshot("calibration-forms-only")
        compose.onNodeWithTag("compare.calibration.preview").performClick()
        compose.onNodeWithTag("compare.layout").assertExists()
        compose.onNodeWithText("Images", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("compare.calibration.preview").assertDoesNotExist()
    }

    @Test
    fun largeArabicDropdownKeepsFoldablePanelsReachableAndRejectsMismatchedFullCapture() {
        val state = mutableStateOf(initial)
        compose.setContent {
            dev.hearth.core.ui.HearthTheme {
                CompositionLocalProvider(
                    LocalDensity provides Density(1f, 2f),
                    LocalLayoutDirection provides LayoutDirection.Rtl,
                ) {
                    Box(Modifier.width(390.dp).height(844.dp)) {
                        ComparisonScreen(
                            state.value,
                            null,
                            null,
                            AppLanguage.AR,
                            { transform -> state.value = transform(state.value) },
                            {},
                            {},
                            {},
                            onRetrySave = {},
                        )
                    }
                }
            }
        }
        compose
            .onNodeWithText("ضبط القياس", useUnmergedTree = true)
            .performScrollTo()
            .performClick()
        compose.onNodeWithTag("compare.calibration.preview").performClick()
        compose.onNodeWithTag("compare.device.preset").performScrollTo().performClick()
        compose
            .onNodeWithTag("dropdown.option.galaxy-z-fold7-cover")
            .performScrollTo()
            .performClick()
        compose.onNodeWithTag("compare.device.apply").performScrollTo().assertIsNotEnabled()
        compose
            .onNodeWithText("قص ببكسل أصلي", useUnmergedTree = true)
            .performScrollTo()
            .performClick()
        compose
            .onNodeWithTag("compare.device.apply")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        compose.runOnIdle {
            assertEquals("galaxy-z-fold7-cover", state.value.imageA.calibration.devicePresetId)
            assertEquals(422.0, state.value.imageA.calibration.ppiX)
            assertEquals(initial.imageB, state.value.imageB)
        }
        compose.onNodeWithTag("compare.physical.factor").performScrollTo().assertIsDisplayed()
        screenshot("calibration-arabic-large")
    }

    @Test
    fun disposingAnInterruptedDragRestoresItsStartingPlacement() {
        val state = mutableStateOf(initial.copy(layout = CompareLayout.OVERLAY, freeMove = true))
        val visible = mutableStateOf(true)
        val a = image(120, 200, Color.DarkGray)
        val b = image(96, 160, Color.Gray)
        compose.setContent {
            MaterialTheme {
                if (visible.value)
                    ComparisonCanvas(
                        state.value,
                        a,
                        b,
                        AppLanguage.EN,
                        { transform -> state.value = transform(state.value) },
                        Modifier.width(300.dp).height(320.dp),
                    )
            }
        }
        val node = compose.onNodeWithTag("compare.canvas.ab")
        val bounds = node.getUnclippedBoundsInRoot()
        val view =
            ComparisonViewport(
                (bounds.right - bounds.left).value.toDouble(),
                (bounds.bottom - bounds.top).value.toDouble(),
                initial.imageA.width,
                initial.imageA.height,
                1.0,
                0.0,
                0.0,
            )
        val insideB =
            androidx.compose.ui.geometry.Offset(
                view.screenX(380.0).toFloat(),
                view.screenY(650.0).toFloat(),
            )
        node.performTouchInput {
            down(insideB)
            moveBy(androidx.compose.ui.geometry.Offset(40f, 20f))
            cancel()
        }
        // As in the core slider suite, this proves disposal rollback, not Android CANCEL delivery.
        compose.runOnIdle { visible.value = false }
        compose.waitUntil(1000) { state.value.placementB == initial.placementB }
        compose.runOnIdle { assertEquals(initial.placementB, state.value.placementB) }
    }

    @Test
    fun selectedImageMovesAndGuideHandlesTakePriority() {
        val state = mutableStateOf(initial.copy(layout = CompareLayout.OVERLAY, freeMove = true))
        val finished = mutableListOf<Boolean>()
        val a = image(120, 200, Color.DarkGray)
        val b = image(96, 160, Color.Gray)
        compose.setContent {
            MaterialTheme {
                ComparisonCanvas(
                    state.value,
                    a,
                    b,
                    AppLanguage.EN,
                    { transform -> state.value = transform(state.value) },
                    Modifier.width(300.dp).height(320.dp),
                    onGestureFinished = finished::add,
                )
            }
        }
        val node = compose.onNodeWithTag("compare.canvas.ab")
        val bounds = node.getUnclippedBoundsInRoot()
        val view =
            ComparisonViewport(
                (bounds.right - bounds.left).value.toDouble(),
                (bounds.bottom - bounds.top).value.toDouble(),
                initial.imageA.width,
                initial.imageA.height,
                1.0,
                0.0,
                0.0,
            )
        val insideB =
            androidx.compose.ui.geometry.Offset(
                view.screenX(380.0).toFloat(),
                view.screenY(650.0).toFloat(),
            )
        node.performTouchInput {
            down(insideB)
            moveBy(androidx.compose.ui.geometry.Offset(40f, 20f))
            up()
        }
        compose.runOnIdle {
            assertTrue(state.value.placementB.x > 0)
            assertEquals(initial.placementA, state.value.placementA)
            assertEquals(listOf(true), finished)
        }
        val movedB = state.value.placementB
        val onLine =
            androidx.compose.ui.geometry.Offset(
                view.screenX(initial.line1).toFloat(),
                view.height.toFloat() / 2,
            )
        node.performTouchInput {
            down(onLine)
            moveBy(androidx.compose.ui.geometry.Offset(40f, 0f))
            up()
        }
        compose.runOnIdle {
            assertTrue(state.value.line1 > initial.line1)
            assertEquals(movedB, state.value.placementB)
            assertEquals(initial.line2, state.value.line2)
        }
    }
}

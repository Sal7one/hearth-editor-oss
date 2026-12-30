package dev.hearth.feature.craft

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PhotoWorkspaceLayoutTest {
    @Test fun unfoldedAndNearSquareWindowsUseAnInspectorInEitherRotation() {
        assertTrue(photoUsesSideInspector(788.dp, 548.dp))
        assertTrue(photoUsesSideInspector(641.dp, 698.dp))
        assertTrue(photoUsesSideInspector(698.dp, 641.dp))
        assertTrue(photoUsesSideInspector(600.dp, 600.dp))
        assertTrue(photoUsesSideInspector(900.dp, 1150.dp))
    }

    @Test fun coverDisplayAndNarrowMultiWindowKeepTheTray() {
        assertFalse(photoUsesSideInspector(360.dp, 800.dp))
        assertFalse(photoUsesSideInspector(599.dp, 390.dp))
        assertFalse(photoUsesSideInspector(620.dp, 960.dp))
    }

    @Test fun resizingKeepsBothTheInspectorAndCanvasUsable() {
        for (width in listOf(600, 640, 788, 1024, 1440)) {
            val full = photoInspectorWidth(width.dp, .35f)
            val middle = photoInspectorWidth(width.dp, .54f)
            val small = photoInspectorWidth(width.dp, .74f)
            assertTrue(full > middle && middle > small)
            assertTrue(small >= 256.dp)
            assertTrue(full <= (width - 16).dp * .65f)
        }
    }

    @Test fun largeTextCanUseSpareSpaceBesideAPortrait() {
        val window = 744.dp
        val portrait = photoDefaultCanvasShare(window, 1.38f, true)
        val landscape = photoDefaultCanvasShare(window, 1.38f, false)
        assertTrue(portrait < landscape)
        assertTrue(portrait < photoDefaultCanvasShare(window, 1f, true))
        assertFalse(stackInspectorSlider(photoInspectorWidth(window, portrait) - 28.dp, 1.38f))
        assertTrue(stackInspectorSlider(225.dp, 1.38f))
    }

    @Test fun sideModesUseTheAvailableHeightAndTextSize() {
        assertEquals(PhotoAdjustLayout.TABS, photoSideAdjustLayout(354.dp, 380.dp, 1.15f))
        assertEquals(PhotoAdjustLayout.TABS, photoSideAdjustLayout(350.dp, 535.dp, 1.15f))
        assertEquals(PhotoAdjustLayout.TABS, photoSideAdjustLayout(256.dp, 660.dp, 1.38f))
        assertEquals(PhotoAdjustLayout.GROUPS, photoSideAdjustLayout(448.dp, 610.dp, 1.15f))
    }
}

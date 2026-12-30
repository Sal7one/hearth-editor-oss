package dev.hearth.feature.craft

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VideoWorkspaceLayoutTest {
    @Test fun unfoldedEditorsRetainTheSamePreviewHeightWhenOpeningATool() {
        val editing = videoTrackSpace(438.dp, 2, side = true, inspector = false)
        assertEquals(editing, videoTrackSpace(438.dp, 2, side = true, inspector = true))
        assertTrue(editing.preferred in 108.dp..116.dp)
        assertEquals(176.dp, editing.height(250f))
        assertEquals(48.dp, editing.height(0f))
        assertEquals(editing.preferred, editing.height(-1f))
    }

    @Test fun constrainedAndTallLayoutsClampTheUsersChoiceWithoutLosingIt() {
        val short = videoTrackSpace(262.dp, 2, side = true, inspector = true)
        val tall = videoTrackSpace(800.dp, 5, side = false, inspector = true)
        assertEquals(44.dp, short.height(180f))
        assertEquals(180.dp, tall.height(180f))
        for (height in 0..1024 step 16) for (count in 0..8) for (side in listOf(true, false)) {
            val space = videoTrackSpace(height.dp, count, side, inspector = true)
            assertTrue(space.minimum >= 44.dp)
            assertTrue(space.preferred in space.minimum..space.maximum)
            assertTrue(space.maximum <= (count.coerceAtLeast(1) * 88).dp)
        }
    }

    @Test fun horizontalResizeKeepsBothPanesUsable() {
        for (width in 526..1500) {
            val range = videoMonitorRange(width.dp)
            assertTrue(range.start <= range.endInclusive)
            assertTrue((width - 24) * range.start >= 227.99f)
            assertTrue((width - 24) * (1f - range.endInclusive) >= 257.99f)
        }
    }
}

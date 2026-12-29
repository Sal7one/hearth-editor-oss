package dev.hearth.feature.craft

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PhotoRectangleGestureTest {
    @Test
    fun `a drag beyond the fitted image reaches the true crop edge`() {
        val viewport = IntSize(400, 400)
        val start = craftImagePoint(Offset(100f, 150f), viewport, 1000, 500)!!
        val end = photoRectangleEnd(Offset(500f, 350f), viewport, 1000, 500)!!
        assertEquals(Offset(1000f, 500f), end)
        assertEquals(PhotoRectangle(250, 125, 750, 375), photoRectangle(start, end, 1000, 500))
        assertNull(craftImagePoint(Offset(10f, 20f), viewport, 1000, 500))
    }

    @Test
    fun `both boundaries round independently in either drag direction`() {
        val first = Offset(10.6f, 12.6f)
        val last = Offset(20.4f, 22.4f)
        val expected = PhotoRectangle(11, 13, 9, 9)
        assertEquals(expected, photoRectangle(first, last, 100, 100))
        assertEquals(expected, photoRectangle(last, first, 100, 100))
        assertNull(photoRectangle(first, first, 100, 100))
        assertNull(photoRectangle(Offset(Float.NaN, 1f), last, 100, 100))
    }
}

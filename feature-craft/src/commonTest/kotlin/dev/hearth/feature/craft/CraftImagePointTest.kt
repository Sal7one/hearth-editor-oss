package dev.hearth.feature.craft

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CraftImagePointTest {
    @Test
    fun mapsFittedImageAndExcludesLetterbox() {
        val viewport = IntSize(400, 400)
        assertNull(craftImagePoint(Offset(200f, 40f), viewport, 1000, 500))
        assertEquals(Offset(500f, 250f), craftImagePoint(Offset(200f, 200f), viewport, 1000, 500))
        assertEquals(Offset.Zero, craftImagePoint(Offset(0f, 100f), viewport, 1000, 500))
        assertNull(craftImagePoint(Offset(400f, 300f), viewport, 1000, 500))
    }

    @Test
    fun rejectsEmptyDimensions() {
        assertNull(craftImagePoint(Offset.Zero, IntSize.Zero, 10, 10))
        assertNull(craftImagePoint(Offset.Zero, IntSize(100, 100), 0, 10))
    }
}

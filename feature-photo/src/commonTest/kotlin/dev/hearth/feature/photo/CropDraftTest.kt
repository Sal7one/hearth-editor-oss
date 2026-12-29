package dev.hearth.feature.photo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CropDraftTest {
    @Test
    fun exactPixelsAfterFixedRatioBecomeFreeWithoutLosingTheSelection() {
        val fixed = CropDraft().selectRatio(CropRatio.SQUARE, 4000, 3000)
        assertEquals(CropRatio.SQUARE, fixed.ratio)
        assertEquals(3000, fixed.selection.toEdit(4000, 3000).width)

        val exact = CropSelection.fromPixels(4000, 3000, 100, 200, 1200, 800)
        val draft = fixed.setExact(exact)
        assertEquals(CropRatio.FREE, draft.ratio)
        assertEquals(exact, draft.selection)
        assertEquals(1200, draft.selection.toEdit(4000, 3000).width)
        assertEquals(800, draft.selection.toEdit(4000, 3000).height)
        assertTrue(draft.dirty)

        val dragged = draft.drag(draft.selection.move(.1f, 0f))
        assertEquals(CropRatio.FREE, dragged.ratio)
        assertEquals(1200, dragged.selection.toEdit(4000, 3000).width)
        assertEquals(800, dragged.selection.toEdit(4000, 3000).height)
    }

    @Test
    fun ratioChoiceReplacesExactCropAndResetClearsDraft() {
        val exact = CropDraft().setExact(CropSelection.fromPixels(4000, 3000, 100, 200, 1200, 800))
        val portrait = exact.selectRatio(CropRatio.PORTRAIT, 4000, 3000)
        assertEquals(CropRatio.PORTRAIT, portrait.ratio)
        val crop = portrait.selection.toEdit(4000, 3000)
        assertEquals(2400, crop.width)
        assertEquals(3000, crop.height)
        assertEquals(CropDraft(), portrait.reset())
        assertFalse(portrait.reset().dirty)
    }
}

package dev.hearth.feature.photo

import kotlin.test.Test
import kotlin.test.assertEquals

class CropDragSessionTest {
    @Test
    fun successivePointerDeltasAccumulateWithoutWaitingForRecomposition() {
        val start = CropSelection(.2f, .2f, .8f, .8f)
        val drag = CropDragSession(start, CropHandle.MOVE, .01f, .01f)
        assertEquals(.25f, drag.drag(.05f, 0f) { it }.left)
        assertEquals(.3f, drag.drag(.05f, 0f) { it }.left)
    }

    @Test
    fun snappingBecomesTheBaseForTheNextDeltaAndCancellationRestoresTheStart() {
        val start = CropSelection(.1f, .2f, .5f, .8f)
        val drag = CropDragSession(start, CropHandle.RIGHT, .01f, .01f)
        val snapped = drag.drag(.02f, 0f) { it.copy(right = .5f) }
        assertEquals(.5f, snapped.right)
        assertEquals(.53f, drag.drag(.03f, 0f) { it }.right)
        assertEquals(start, drag.cancel())
    }

    @Test
    fun edgeDragStillClampsAtSourceBounds() {
        val drag = CropDragSession(CropSelection(.2f, .2f, .8f, .8f), CropHandle.LEFT, .1f, .1f)
        assertEquals(0f, drag.drag(-100f, 0f) { it }.left)
        assertEquals(.7f, drag.drag(100f, 0f) { it }.left)
    }
}

package dev.hearth.feature.photo

import dev.hearth.editor.core.PhotoEditKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ResizeDraftTest {
    @Test
    fun linkedDimensionsUseOriginalAspectWithIntegerRounding() {
        val source = ResizeDraft(600, 400)
        assertEquals(ResizeDraft(600, 400, 300, 200), source.withWidth(300))
        assertEquals(ResizeDraft(600, 400, 900, 600), source.withHeight(600))
        assertTrue(source.withWidth(300).valid)
        assertEquals(PhotoEditKind.RESIZE, source.withWidth(300).edit().kind)
    }

    @Test
    fun unlockedDimensionsAndPixelBudgetAreExplicit() {
        val unlocked = ResizeDraft(600, 400, keepAspect = false)
        assertEquals(ResizeDraft(600, 400, 300, 400, false), unlocked.withWidth(300))
        assertFalse(ResizeDraft(600, 400).valid)
        assertFalse(unlocked.withWidth(4000).withHeight(4000).valid)
        assertTrue(unlocked.withWidth(4000).withHeight(3000).valid)
    }

    @Test
    fun linkedExtremeAspectCannotWrapIntoAnApparentlyValidDimension() {
        val draft = ResizeDraft(1, 12_000_000).withWidth(16_384)
        assertEquals(16_385, draft.height)
        assertFalse(draft.valid)
    }

    @Test
    fun incompleteFieldIsDirtyEvenBeforeAParsedValueChanges() {
        val initial = ResizeDraft(600, 400)
        assertFalse(resizeDraftDirty(initial, true, true))
        assertTrue(resizeDraftDirty(initial, false, true))
        assertTrue(resizeDraftDirty(initial.withWidth(300), true, true))
        assertFalse(resizeDraftDirty(ResizeDraft(600, 400), true, true))
    }
}

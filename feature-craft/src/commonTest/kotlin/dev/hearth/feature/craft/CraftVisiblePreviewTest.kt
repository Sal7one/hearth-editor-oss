package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class CraftVisiblePreviewTest {
    @Test fun beforeFrameReplacementKeepsLastPreviewVisible() {
        assertEquals("before", craftVisiblePreview(true, "before", "preview"))
        assertEquals("preview", craftVisiblePreview(true, null, "preview"))
        assertEquals("preview", craftVisiblePreview(false, "before", "preview"))
        assertNull(craftVisiblePreview(true, null as String?, null))
    }

    @Test fun replacementAndFailedRenderKeepTheExistingPreviewObject() {
        val firstBefore = Any()
        val firstPreview = Any()
        val updatedBefore = Any()
        val updatedPreview = Any()
        // The old preview remains on screen while before/after are being rendered, and if
        // rendering fails. A stale Show-before choice must never turn a valid image into null.
        assertSame(firstBefore, craftVisiblePreview(true, firstBefore, firstPreview))
        assertSame(firstPreview, craftVisiblePreview(true, null, firstPreview))
        assertSame(firstPreview, craftVisiblePreview(false, null, firstPreview))
        assertSame(updatedBefore, craftVisiblePreview(true, updatedBefore, updatedPreview))
        assertSame(updatedPreview, craftVisiblePreview(false, updatedBefore, updatedPreview))
    }
}

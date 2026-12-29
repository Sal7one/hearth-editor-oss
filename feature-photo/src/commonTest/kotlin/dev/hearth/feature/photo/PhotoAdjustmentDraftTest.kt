package dev.hearth.feature.photo

import dev.hearth.editor.core.PhotoEditKind
import dev.hearth.editor.core.PhotoFilterKind
import kotlin.test.*

class PhotoAdjustmentDraftTest {
    @Test
    fun exposureTypingHasExactHundredthsAndLocalDigits() {
        assertEquals(35, parseAdjustmentAmount(PhotoFilterKind.EXPOSURE, "+0.35"))
        assertEquals(-7, parseAdjustmentAmount(PhotoFilterKind.EXPOSURE, "−0.07"))
        assertEquals(35, parseAdjustmentAmount(PhotoFilterKind.EXPOSURE, "٠٫٣٥"))
        assertEquals(-200, parseAdjustmentAmount(PhotoFilterKind.EXPOSURE, "-2"))
        assertEquals(200, parseAdjustmentAmount(PhotoFilterKind.EXPOSURE, "2.00"))
        for (text in
            listOf("", "-", "1.", "2.01", "1e0", "0.005", "NaN", "1234567890123")) assertNull(
            parseAdjustmentAmount(PhotoFilterKind.EXPOSURE, text),
            text,
        )
        assertEquals(-100, parseAdjustmentAmount(PhotoFilterKind.CONTRAST, "-100"))
        assertNull(parseAdjustmentAmount(PhotoFilterKind.CONTRAST, "101"))
        assertNull(parseAdjustmentAmount(PhotoFilterKind.CONTRAST, "1.5"))
    }

    @Test
    fun everySupportedAmountRoundTripsWithoutFloatingPointOrSilentClamping() {
        for (kind in BASE_ADJUST_KINDS) {
            for (amount in kind.sliderRange) assertEquals(
                amount,
                parseAdjustmentAmount(kind, adjustmentInputText(kind, amount)),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            PhotoAdjustmentDraft("p", "r").withAmount(201)
        }
    }

    @Test
    fun invalidTypingIsDirtyAndCannotProduceACommandOrPreview() {
        val initial = PhotoAdjustmentDraft("photo-a", "revision-a")
        assertFalse(initial.dirty)
        assertNull(initial.edit)
        val typing = initial.withText("-")
        assertTrue(typing.dirty)
        assertNull(typing.edit)
        assertFalse(typing.reset().dirty)
        val exposure = initial.withAmount(35)
        assertEquals(PhotoEditKind.EXPOSURE, exposure.edit!!.kind)
        assertEquals(35, exposure.edit!!.amount)
        assertEquals("0.35", exposure.text)
    }

    @Test
    fun rotationKeepsExactDraftOnlyForItsOriginalContentIdentity() {
        val saved = listOf("photo-a", "revision-a", "CONTRAST", "-28")
        val restored = PhotoAdjustmentDraft.restore(saved, "photo-a", "revision-a")
        assertEquals(-28, restored.amount)
        assertTrue(restored.belongsTo("photo-a", "revision-a"))
        assertFalse(restored.belongsTo("photo-a", "revision-b"))
        assertFalse(restored.belongsTo("photo-b", "revision-a"))
        // Same number of history entries is irrelevant: a new content identity invalidates it.
        assertFalse(PhotoAdjustmentDraft.restore(saved, "photo-a", "revision-b").dirty)
        assertFalse(PhotoAdjustmentDraft.restore(saved, "photo-b", "revision-a").dirty)
        assertFalse(PhotoAdjustmentDraft.restore(saved.take(2), "photo-a", "revision-a").dirty)
        assertFalse(
            PhotoAdjustmentDraft.restore(
                    listOf("photo-a", "revision-a", "UNKNOWN", "28"),
                    "photo-a",
                    "revision-a",
                )
                .dirty
        )
    }

    @Test
    fun browsingKeepsAllAmountsAndUnfinishedTextWithoutRequiringACommit() {
        val draft = PhotoAdjustmentDraft("p", "r").withAmount(35)
        assertEquals(draft, draft.select(PhotoFilterKind.EXPOSURE))
        assertTrue(draft.select(PhotoFilterKind.CONTRAST).dirty)
        assertEquals(0, draft.select(PhotoFilterKind.CONTRAST).amount)
        assertEquals(
            35,
            draft.select(PhotoFilterKind.CONTRAST).select(PhotoFilterKind.EXPOSURE).amount,
        )
        val invalid = draft.withText("-").select(PhotoFilterKind.CONTRAST)
        assertTrue(invalid.dirty)
        assertFalse(invalid.valid)
        assertEquals(listOf(PhotoFilterKind.EXPOSURE), invalid.invalidKinds)
        assertEquals("-", invalid.select(PhotoFilterKind.EXPOSURE).text)
        val contrast = draft.reset().select(PhotoFilterKind.CONTRAST)
        assertFalse(contrast.dirty)
        assertEquals(PhotoEditKind.CONTRAST, contrast.withAmount(-25).edit!!.kind)
    }

    @Test
    fun everyUntouchedFilterStartsNeutralAndCancelRemovesAllDraftAmounts() {
        val clean = PhotoAdjustmentDraft("p", "r")
        BASE_ADJUST_KINDS.forEach { kind ->
            val selected = clean.select(kind)
            assertFalse(selected.dirty)
            assertEquals(0, selected.amount)
            assertNull(selected.edit)
            assertEquals(0, selected.withAmount(20).reset().select(kind).amount)
        }
    }

    @Test
    fun restoringRetainsAllSettingsAndRejectsDamagedOrStaleDrafts() {
        val draft =
            PhotoAdjustmentDraft("p", "r")
                .withAmount(35)
                .select(PhotoFilterKind.CONTRAST)
                .withAmount(-20)
                .select(PhotoFilterKind.BLUR)
                .withAmount(15)
                .select(PhotoFilterKind.INVERT)
                .withText("-")
        val saved = draft.save()
        assertEquals(draft, PhotoAdjustmentDraft.restore(saved, "p", "r"))
        assertFalse(PhotoAdjustmentDraft.restore(saved, "p", "new-r").dirty)
        assertFalse(PhotoAdjustmentDraft.restore(saved, "other", "r").dirty)
        assertFalse(PhotoAdjustmentDraft.restore(saved.dropLast(1), "p", "r").dirty)
        assertFalse(PhotoAdjustmentDraft.restore(saved + listOf("BLUR", "3"), "p", "r").dirty)
        assertFalse(PhotoAdjustmentDraft.restore(saved + listOf("UNKNOWN", "3"), "p", "r").dirty)
        assertFalse(
            PhotoAdjustmentDraft.restore(saved + listOf("HUE", "1".repeat(13)), "p", "r").dirty
        )
    }

    @Test
    fun resettingSelectedLeavesItsPeersAndColorChoiceUntouched() {
        val draft =
            PhotoAdjustmentDraft("p", "r")
                .withColor(true, false)
                .withAmount(35)
                .select(PhotoFilterKind.BLUR)
                .withAmount(20)
        val reset = draft.resetSelected()
        assertEquals(0, reset.amount)
        assertEquals(35, reset.amountFor(PhotoFilterKind.EXPOSURE))
        assertEquals(true, reset.blackAndWhite)
        assertTrue(reset.dirty)
        assertFalse(reset.reset().dirty)
    }
}

package dev.hearth.editor.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PhotoAdjustTest {
    private val base = fixturePhoto.copy(redoEdits = emptyList())

    @Test
    fun toneEditsAreOrdinaryHistoryEntriesWithAnAmount() {
        val edits =
            listOf(
                PhotoAdjustments.exposure(35),
                PhotoAdjustments.contrast(-20),
                PhotoAdjustments.highlights(-40),
                PhotoAdjustments.shadows(25),
                PhotoAdjustments.saturation(60),
            )
        val doc = edits.fold(base) { d, e -> DocumentCommand.AddPhotoEdit(e).applyTo(d) }
        assertEquals(edits, doc.photoEdits.takeLast(5))
        assertEquals(doc, ProjectCodec.decode(ProjectCodec.encode(doc)))
        assertTrue(
            ProjectBundleFormat.CAPABILITY_PHOTO_ADJUST in
                ProjectBundleCodec.requiredCapabilities(doc)
        )
        assertTrue(
            ProjectBundleFormat.CAPABILITY_PHOTO_ADJUST in ProjectBundleFormat.READABLE_CAPABILITIES
        )
        // Documents without tone edits never encode an amount.
        assertFalse("\"amount\"" in ProjectCodec.encode(base))
        assertEquals(SCHEMA1_PHOTO, ProjectCodec.encode(fixturePhoto))
    }

    @Test
    fun invalidAmountsAreRefused() {
        listOf(
                { PhotoEdit(PhotoEditKind.EXPOSURE) },
                { PhotoAdjustments.exposure(0) },
                { PhotoAdjustments.exposure(201) },
                { PhotoAdjustments.contrast(-101) },
                { PhotoAdjustments.saturation(0) },
                { PhotoEdit(PhotoEditKind.GRAYSCALE, amount = 5) },
                { PhotoEdit(PhotoEditKind.CONTRAST, x = 1, amount = 5) },
                { PhotoEdit(PhotoEditKind.STRAIGHTEN, amount = 100) },
                { PhotoAdjustments.straighten(600, 400, 4501) },
                { PhotoAdjustments.straighten(600, 400, 0) },
            )
            .forEach { make -> assertFailsWith<IllegalArgumentException> { make() } }
    }

    @Test
    fun straightenRecordsTheNoCornerSizeAndFramesFollowIt() {
        // 10 degrees on 600x400: s = min(600/(600c+400s), 400/(600s+400c)) = 400/(104.19+393.92).
        val edit = PhotoAdjustments.straighten(600, 400, 1000)
        assertEquals(PhotoEditKind.STRAIGHTEN, edit.kind)
        assertEquals(1000, edit.amount)
        assertEquals(481 to 321, edit.width to edit.height)
        // Sign does not change the size.
        val mirror = PhotoAdjustments.straighten(600, 400, -1000)
        assertEquals(edit.width to edit.height, mirror.width to mirror.height)
        // A tiny angle keeps nearly the whole frame.
        assertEquals(
            596 to 397,
            PhotoAdjustments.straighten(600, 400, 25).let { it.width to it.height },
        )
        val doc = DocumentCommand.AddPhotoEdit(edit).applyTo(base)
        assertTrue(
            ProjectBundleFormat.CAPABILITY_PHOTO_STRAIGHTEN in
                ProjectBundleCodec.requiredCapabilities(doc)
        )
        assertEquals(doc, ProjectCodec.decode(ProjectCodec.encode(doc)))
    }
}

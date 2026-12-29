package dev.hearth.editor.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PhotoFilterChoiceTest {
    private val photo =
        EditorProject(
            id = "p1",
            title = "Colors",
            kind = ProjectKind.PHOTO,
            assets = listOf(ProjectAsset("source", AssetKind.PHOTO, "assets/original", "a.png")),
        )
    private val crop = PhotoEdit(PhotoEditKind.CROP, 2, 3, 8, 7)

    @Test
    fun sameChoiceCannotAppendAndNoneKeepsGeometry() {
        val cropped = photo.addPhotoEdit(crop)
        val gray = SetBlackAndWhite(true).applyTo(cropped)
        assertTrue(gray.blackAndWhiteEnabled())
        assertEquals(1, gray.photoEdits.activeGrayscaleIndex())
        assertFailsWith<IllegalArgumentException> { SetBlackAndWhite(true).applyTo(gray) }

        val color = SetBlackAndWhite(false).applyTo(gray)
        assertFalse(color.blackAndWhiteEnabled())
        assertEquals(-1, color.photoEdits.activeGrayscaleIndex())
        assertEquals(crop, color.photoEdits.first())
        assertFailsWith<IllegalArgumentException> { SetBlackAndWhite(false).applyTo(color) }
        assertTrue(color.undoPhotoEdit().blackAndWhiteEnabled())
        assertFalse(color.undoPhotoEdit().redoPhotoEdit().blackAndWhiteEnabled())
    }

    @Test
    fun legacyDuplicateGrayscaleIsEvaluatedOnlyOnceAndNoneCancelsIt() {
        val legacy =
            photo.copy(
                photoEdits =
                    listOf(
                        PhotoEdit(PhotoEditKind.GRAYSCALE),
                        crop,
                        PhotoEdit(PhotoEditKind.GRAYSCALE),
                    )
            )
        assertEquals(0, legacy.photoEdits.activeGrayscaleIndex())
        val color = SetBlackAndWhite(false).applyTo(legacy)
        assertEquals(-1, color.photoEdits.activeGrayscaleIndex())
        val grayAgain = SetBlackAndWhite(true).applyTo(color)
        assertEquals(color.photoEdits.size, grayAgain.photoEdits.activeGrayscaleIndex())
    }

    @Test
    fun journalReplayAndBundleDeclareTheNewChoice() {
        val enabled = SetBlackAndWhite(true).applyTo(photo)
        val current = ProjectCheckpoint(0, enabled)
        val append =
            AutosaveJournal.prepareAppend(current, 0, SetBlackAndWhite(false)) as AppendResult.Ready
        assertTrue(append.record.decodeToString().contains("photo.filter.black_white"))
        val replay = AutosaveJournal.replay(current, append.record) as ReplayResult.Recovered
        assertEquals(append.next, replay.state)
        assertEquals(
            listOf(
                ProjectBundleFormat.CAPABILITY_DOCUMENT,
                ProjectBundleFormat.CAPABILITY_PHOTO_EDIT,
                ProjectBundleFormat.CAPABILITY_PHOTO_FILTER_CHOICE,
            ),
            ProjectBundleCodec.requiredCapabilities(replay.state.project),
        )
    }
}

package dev.hearth.editor.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LegacyCraftCompatibilityTest {
    @Test fun evenUneditedProjectsAreNotClaimedMigratable() {
        val project = EditorProject(id = "p", title = "Photo", kind = ProjectKind.PHOTO)
        val report = legacyCraftCompatibility(project, LegacyCompanionPresence.ABSENT,
            LegacyCompanionPresence.ABSENT, LegacyCompanionPresence.ABSENT)
        assertTrue(LegacyCraftBlocker.NATIVE_CONVERSION_NOT_IMPLEMENTED in report.blockers)
        assertTrue(LegacyCraftBlocker.SOURCE_ASSETS_NOT_VERIFIED in report.blockers)
        assertTrue(LegacyCraftBlocker.RENDERED_OUTPUT_PARITY_NOT_VERIFIED in report.blockers)
        assertTrue(LegacyCraftBlocker.EDITABLE_HISTORY_PARITY_NOT_VERIFIED in report.blockers)
        assertFalse(LegacyCraftBlocker.PHOTO_EDITS_NOT_MAPPED in report.blockers)
    }

    @Test fun editsAndUnreplayedHistoryAreReportedWithoutClaimingConversion() {
        val project = EditorProject(id = "p", title = "Photo", kind = ProjectKind.PHOTO,
            photoEdits = listOf(PhotoEdit(PhotoEditKind.GRAYSCALE), PhotoEdit(PhotoEditKind.ROTATE_90)),
            redoEdits = listOf(PhotoEdit(PhotoEditKind.FLIP_VERTICAL)))
        val report = legacyCraftCompatibility(project, LegacyCompanionPresence.PRESENT,
            LegacyCompanionPresence.UNKNOWN, LegacyCompanionPresence.PRESENT)
        assertEquals(mapOf(PhotoEditKind.GRAYSCALE to 1, PhotoEditKind.ROTATE_90 to 1), report.appliedPhotoEditKinds)
        assertEquals(1, report.redoPhotoEditCount)
        assertTrue(LegacyCraftBlocker.PHOTO_EDITS_NOT_MAPPED in report.blockers)
        assertTrue(LegacyCraftBlocker.CHECKPOINT_OR_JOURNAL_NOT_RECONCILED in report.blockers)
        assertTrue(LegacyCraftBlocker.INTERRUPTED_MIRROR_WRITE_POSSIBLE in report.blockers)
    }

    @Test fun videoTimelineIsExplicitlyNotMapped() {
        val asset = ProjectAsset("a", AssetKind.VIDEO, "assets/a.mp4", "Video")
        val project = EditorProject(id = "p", title = "Video", kind = ProjectKind.VIDEO,
            assets = listOf(asset), tracks = listOf(TimelineTrack("v", TrackKind.VIDEO,
                listOf(TimelineClip("c", "a", 0, 0, 1_000_000)))))
        val report = legacyCraftCompatibility(project, LegacyCompanionPresence.ABSENT,
            LegacyCompanionPresence.ABSENT, LegacyCompanionPresence.ABSENT)
        assertEquals(1, report.assetCount)
        assertEquals(1, report.timelineTrackCount)
        assertEquals(1, report.timelineClipCount)
        assertTrue(LegacyCraftBlocker.VIDEO_TIMELINE_NOT_MAPPED in report.blockers)
    }
}

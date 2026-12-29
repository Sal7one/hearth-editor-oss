package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CraftPanelNavigationTest {
    private val photo = CraftWorkspaceState(projectId = "project", revision = "7", photo = true, panel = CraftPanel.ADJUST)

    @Test fun offersOnlyActualOtherPanelsAndResolvesExplicitIds() {
        val offer = assertNotNull(CraftPanelNavigationOffer.create(photo, "session"))
        assertTrue(offer.options.none { it.panel == CraftPanel.ADJUST || it.panel == CraftPanel.TIMELINE })
        assertEquals(CraftPanel.CROP, offer.resolve("panel.crop", "session", photo))
        assertEquals(CraftPanel.EXPORT, offer.resolve("panel.export", "session", photo))
        assertNull(offer.resolve("panel.fake", "session", photo))
        assertNull(offer.resolve("file.export", "session", photo))
        assertNull(offer.resolve("keep_current", "session", photo))
    }

    @Test fun refusesStaleOrBusySessionsAndDrafts() {
        val offer = assertNotNull(CraftPanelNavigationOffer.create(photo, "session"))
        for (changed in listOf(
            photo.copy(projectId = "other"), photo.copy(revision = "8"), photo.copy(panel = CraftPanel.PAINT),
            photo.copy(photo = false), photo.copy(busy = true), photo.copy(previewBusy = true),
            photo.copy(draftCount = 1), photo.copy(stagedTools = setOf("filter.blur")), photo.copy(playing = true),
        )) assertNull(offer.resolve("panel.crop", "session", changed))
        assertNull(offer.resolve("panel.crop", "reopened", photo))
        assertNull(CraftPanelNavigationOffer.create(photo.copy(revision = "unknown"), "session"))
    }

    @Test fun videoOffersTimelinePanelsOnlyWhenReady() {
        val video = photo.copy(photo = false, panel = CraftPanel.TIMELINE)
        val offer = assertNotNull(CraftPanelNavigationOffer.create(video, "session"))
        assertEquals(CraftPanel.AUDIO, offer.resolve("panel.audio", "session", video))
        assertNull(offer.resolve("panel.layers", "session", video))
        assertNull(CraftPanelNavigationOffer.create(video.copy(timelineSeekReady = false), "session"))
    }
}

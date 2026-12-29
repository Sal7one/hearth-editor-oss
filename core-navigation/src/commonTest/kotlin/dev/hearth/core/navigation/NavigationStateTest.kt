package dev.hearth.core.navigation

import kotlin.test.*

class NavigationStateTest {
    @Test
    fun deepJourneyRestoresAndReturnsToDocument() {
        val state =
            NavigationState()
                .root(Screen.LIBRARY)
                .push(Destination(Screen.PHOTO, "photo-1"))
                .push(Destination(Screen.PHOTO_EXPORT, "photo-1"))
        assertEquals(Screen.PHOTO, NavigationState.restore(state.encode()).back().current.screen)
        assertEquals(Screen.LIBRARY, state.back().back().current.screen)
    }

    @Test
    fun photoExportToVideoHandoffReturnsToExportSheetAfterCloseOrRestore() {
        val photo = Destination(Screen.PHOTO, "photo-1")
        val export = Destination(Screen.PHOTO_EXPORT, "photo-1")
        val handoff = Destination(Screen.PHOTO_TO_VIDEO, "photo-1")
        val state = NavigationState().open(photo).open(export).open(handoff)

        assertEquals(listOf(Destination(Screen.HOME), photo, export, handoff), state.stack)
        assertEquals(export, state.back().current)
        assertEquals(export, NavigationState.restore(state.encode()).back().current)
        assertEquals(photo, state.back().back().current)

        // A direct deep link has no export-sheet origin to return to.
        assertEquals(photo, NavigationState().open(handoff).back().current)
    }

    @Test
    fun malformedRestorationHasSafeHome() {
        assertEquals(Screen.HOME, NavigationState.restore("{bad}").current.screen)
        assertFailsWith<IllegalArgumentException> { Destination(Screen.PHOTO) }
    }

    @Test
    fun orphanSavedPanelGetsItsOwningEditorOnRestore() {
        val orphan =
            NavigationState(listOf(Destination(Screen.HOME), Destination(Screen.PHOTO_CROP, "a")))
        val repaired = NavigationState.restore(orphan.encode())
        assertEquals(Destination(Screen.PHOTO_CROP, "a"), repaired.current)
        assertEquals(Destination(Screen.PHOTO, "a"), repaired.back().current)
        assertEquals(Screen.HOME, repaired.back().back().current.screen)
    }

    @Test
    fun everyDocumentPanelOpensWithItsOwningEditorAndRestores() {
        val panels =
            mapOf(
                Screen.PHOTO_CROP to Screen.PHOTO,
                Screen.PHOTO_LAYERS to Screen.PHOTO,
                Screen.PHOTO_EXPORT to Screen.PHOTO,
                Screen.PHOTO_TO_VIDEO to Screen.PHOTO,
                Screen.AUDIO_SELECTED to Screen.VIDEO,
                Screen.OVERLAY_SELECTED to Screen.VIDEO,
                Screen.TEXT_SELECTED to Screen.VIDEO,
                Screen.ADD_MEDIA to Screen.VIDEO,
                Screen.VIDEO_CLIP_AUDIO to Screen.VIDEO,
                Screen.EXPORT to Screen.VIDEO,
            )
        panels.forEach { (panel, owner) ->
            val destination = Destination(panel, "project-1")
            val state = NavigationState().open(destination)
            assertEquals(destination, state.current)
            assertEquals(Destination(owner, "project-1"), state.back().current)
            assertEquals(state, NavigationState.restore(state.encode()))
        }
    }

    @Test
    fun fullHistoryStillOpensNewPanelAndKeepsBackOwner() {
        val full =
            (1..31).fold(NavigationState()) { state, index ->
                state.open(Destination(Screen.LINK_INTAKE, intakeId = "intake-$index"))
            }
        assertEquals(32, full.stack.size)
        val opened = full.open(Destination(Screen.PHOTO_CROP, "photo-new"))
        assertEquals(Destination(Screen.PHOTO_CROP, "photo-new"), opened.current)
        assertEquals(Destination(Screen.PHOTO, "photo-new"), opened.back().current)
        assertEquals(Destination(Screen.HOME), opened.stack.first())
        assertTrue(opened.stack.size <= 32)
        assertEquals(opened, NavigationState.restore(opened.encode()))
    }
}

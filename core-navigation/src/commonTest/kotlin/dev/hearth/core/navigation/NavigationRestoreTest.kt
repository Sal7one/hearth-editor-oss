package dev.hearth.core.navigation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class NavigationRestoreTest {
    @Test
    fun selectedOwnerIsReusedWithoutLosingItsSelectionOrLibraryOrigin() {
        val owner = Destination(Screen.VIDEO, "a", clipId = "main-clip", trackId = "v1")
        val panel = Destination(Screen.AUDIO_SELECTED, "a", clipId = "audio-clip", trackId = "a1")
        val state =
            NavigationState()
                .root(Screen.LIBRARY)
                .open(owner)
                .open(Destination(Screen.PHOTO, "b"))
                .open(panel)
        assertEquals(
            listOf(Destination(Screen.HOME), Destination(Screen.LIBRARY), owner, panel),
            state.stack,
        )
        assertEquals(owner, state.back().current)
        assertEquals(state, NavigationState.restore(state.encode()))
    }

    @Test
    fun inspectorAndEditorSelectionChangesReplaceStateWithoutAddingHistory() {
        val owner = Destination(Screen.VIDEO, "a", clipId = "first", trackId = "v1")
        val changedOwner = owner.copy(clipId = "second")
        val ownerState = NavigationState().open(owner).open(changedOwner)
        assertEquals(listOf(Destination(Screen.HOME), changedOwner), ownerState.stack)
        val first = Destination(Screen.OVERLAY_SELECTED, "a", clipId = "image-1", trackId = "i1")
        val second = first.copy(clipId = "image-2", trackId = "i2")
        val state = ownerState.open(first).open(second).open(second)
        assertEquals(listOf(Destination(Screen.HOME), changedOwner, second), state.stack)
        assertEquals(state, NavigationState.restore(state.encode()))
    }

    @Test
    fun reopeningSelectedEditorBelowAnotherWorkspaceReusesItsOriginalOrigin() {
        val first = Destination(Screen.VIDEO, "a", clipId = "first", trackId = "v1")
        val changed = first.copy(clipId = "second")
        val state =
            NavigationState()
                .root(Screen.LIBRARY)
                .open(first)
                .open(Destination(Screen.PHOTO, "b"))
                .open(changed)
        assertEquals(
            listOf(Destination(Screen.HOME), Destination(Screen.LIBRARY), changed),
            state.stack,
        )
        assertEquals(Screen.LIBRARY, state.back().current.screen)
        assertEquals(state, NavigationState.restore(state.encode()))
    }

    @Test
    fun pushAlsoCreatesAnOwnerAndNeverDuplicatesHome() {
        val panel = Destination(Screen.PHOTO_CROP, "a")
        val state = NavigationState().push(panel)
        assertEquals(Destination(Screen.PHOTO, "a"), state.back().current)
        assertEquals(NavigationState(), state.push(Destination(Screen.HOME)))
        assertEquals(NavigationState(), NavigationState().push(Destination(Screen.HOME)))
    }

    @Test
    fun legacySnapshotsRestoreAndFutureSchemaFailsSafely() {
        val legacy = """{"stack":[{"screen":"HOME"},{"screen":"PHOTO_CROP","projectId":"a"}]}"""
        val restored = NavigationState.restore(legacy)
        assertEquals(Destination(Screen.PHOTO_CROP, "a"), restored.current)
        assertEquals(Destination(Screen.PHOTO, "a"), restored.back().current)
        val encoded = restored.encode()
        assertTrue(encoded.contains("\"schemaVersion\":1"))
        assertEquals(
            NavigationState(),
            NavigationState.restore(encoded.replace("\"schemaVersion\":1", "\"schemaVersion\":2")),
        )
        assertEquals(restored, NavigationState.restore(encoded))
    }

    @Test
    fun oversizedUnknownOrMismatchedSavedRoutesFallBackOrRepairWithoutThrowing() {
        val oversized = " ".repeat(65_536) + NavigationState().encode()
        assertEquals(NavigationState(), NavigationState.restore(oversized))
        assertEquals(
            NavigationState(),
            NavigationState.restore("""{"stack":[{"screen":"UNKNOWN"}]}"""),
        )
        assertEquals(
            NavigationState(),
            NavigationState.restore("""{"stack":[{"screen":"LIBRARY"}]}"""),
        )
        assertEquals(
            NavigationState(),
            NavigationState.restore("""{"stack":[{"screen":"HOME"},{"screen":"PHOTO_CROP"}]}"""),
        )
        val mismatched =
            """{"stack":[{"screen":"HOME"},{"screen":"PHOTO","projectId":"a"},{"screen":"PHOTO_CROP","projectId":"b"}]}"""
        val repaired = NavigationState.restore(mismatched)
        assertEquals(Destination(Screen.PHOTO_CROP, "b"), repaired.current)
        assertEquals(Destination(Screen.PHOTO, "b"), repaired.back().current)
    }

    @Test
    fun invalidIdentifierControlsAndNonDocumentSelectionsAreRejected() {
        assertFailsWith<IllegalArgumentException> { Destination(Screen.PHOTO, "a\nb") }
        assertFailsWith<IllegalArgumentException> { Destination(Screen.JOBS, jobId = "a\u0000b") }
        assertFailsWith<IllegalArgumentException> { Destination(Screen.HOME, "a", clipId = "clip") }
        assertFailsWith<IllegalArgumentException> {
            Destination(Screen.SETTINGS, "a", trackId = "track")
        }
        assertFailsWith<IllegalArgumentException> {
            Destination(Screen.VIDEO, "a", clipId = "x".repeat(129))
        }
    }

    @Test
    fun applicationRootsCannotDisguiseAnOwnerAndWorkflowDetailNeedsItsRecord() {
        assertFailsWith<IllegalArgumentException> {
            Destination(Screen.HOME, projectId = "photo-a")
        }
        assertFailsWith<IllegalArgumentException> { Destination(Screen.HOME, jobId = "job-a") }
        assertFailsWith<IllegalArgumentException> {
            Destination(Screen.LIBRARY, intakeId = "intake-a")
        }
        assertFailsWith<IllegalArgumentException> {
            Destination(Screen.JOBS, workflowId = "workflow-a")
        }
        assertFailsWith<IllegalArgumentException> {
            Destination(Screen.SETTINGS, projectId = "photo-a")
        }
        assertFailsWith<IllegalArgumentException> { Destination(Screen.WORKFLOW_DETAIL) }
        assertFailsWith<IllegalArgumentException> {
            Destination(Screen.WORKFLOW_DETAIL, projectId = "photo-a", workflowId = "workflow-a")
        }

        val focusedJob = NavigationState().open(Destination(Screen.JOBS, jobId = "job-a"))
        assertEquals(focusedJob, NavigationState.restore(focusedJob.encode()))
        val detail =
            NavigationState().open(Destination(Screen.WORKFLOW_DETAIL, workflowId = "workflow-a"))
        assertEquals(detail, NavigationState.restore(detail.encode()))

        val malformedRoot =
            """{"stack":[{"screen":"HOME"},{"screen":"JOBS","projectId":"photo-a"}]}"""
        assertEquals(NavigationState(), NavigationState.restore(malformedRoot))
        val missingWorkflow = """{"stack":[{"screen":"HOME"},{"screen":"WORKFLOW_DETAIL"}]}"""
        assertEquals(NavigationState(), NavigationState.restore(missingWorkflow))
    }

    @Test
    fun repeatedTabChangesHaveOneHomeAndOneCurrentRoot() {
        var state = NavigationState()
        repeat(100) {
            val screen = listOf(Screen.LIBRARY, Screen.JOBS, Screen.HOME)[it % 3]
            state = state.root(screen).root(screen)
            assertEquals(screen, state.current.screen)
            assertEquals(1, state.stack.count { it.screen == Screen.HOME })
            assertTrue(state.stack.size <= 2)
            assertEquals(NavigationState(), state.back())
            assertEquals(state, NavigationState.restore(state.encode()))
        }
    }
}

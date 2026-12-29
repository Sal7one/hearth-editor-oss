package com.sal7one.heartheditor

import org.junit.Assert.*
import org.junit.Test

class OsPickerRequestsTest {
    private val firstId = "05f38811-e499-43c8-930f-cafb39ffdd82"
    private val secondId = "ed1891e2-04b2-49c1-af22-ff5d05a36ea0"

    private fun request(id: String = firstId, kind: OsPickerKind = OsPickerKind.PHOTO_IMPORT) =
        OsPickerRequest(id, kind, 7, originKey = "home")

    @Test
    fun onlyOnePendingPickerCanOwnTheSlot() {
        val state = OsPickerRequests()
        assertTrue(state.begin(request()))
        assertFalse(state.begin(request(secondId, OsPickerKind.PHOTO_EXPORT)))
        assertEquals(firstId, state.pending?.id)
    }

    @Test
    fun recreatedLaunchedRequestDoesNotLaunchAgain() {
        val state = OsPickerRequests()
        state.begin(request())
        assertTrue(state.launched(firstId))
        val restored = OsPickerRequests(state.pending!!.encode())
        assertFalse(restored.launched(firstId))
        assertTrue(restored.returned(firstId, "content://media/one"))
        assertEquals(OsPickerPhase.RETURNED, restored.pending?.phase)
    }

    @Test
    fun lateCallbackCannotConsumeANewerSameKindRequest() {
        val state = OsPickerRequests()
        state.begin(request())
        state.launched(firstId)
        state.remove(firstId)
        state.begin(request(secondId))
        state.launched(secondId)
        assertFalse(state.returned(firstId, "content://media/old"))
        assertNull(state.remove(firstId))
        assertEquals(secondId, state.pending?.id)
        assertTrue(state.returned(secondId, "content://media/new"))
    }

    @Test
    fun duplicateResultIsIgnoredBeforeAndAfterConsumption() {
        val state = OsPickerRequests()
        state.begin(request())
        assertFalse(state.returned(firstId, "content://media/premature"))
        state.launched(firstId)
        assertTrue(state.returned(firstId, "content://media/one"))
        assertFalse(state.returned(firstId, "content://media/two"))
        assertEquals("content://media/one", state.pending?.resultUri)
        assertNotNull(state.remove(firstId))
        assertFalse(state.returned(firstId, "content://media/one"))
        assertNull(state.remove(firstId))
    }

    @Test
    fun returnedResultSurvivesReadinessWaitButImportRequiresExactOrigin() {
        val state = OsPickerRequests()
        state.begin(request())
        state.launched(firstId)
        state.returned(firstId, "content://media/one")
        val restored = OsPickerRequests(state.pending!!.encode())
        assertEquals(state.pending, restored.pending)
        assertTrue(restored.pending!!.matchesOrigin(7))
        assertFalse(restored.pending!!.matchesOrigin(8))
        assertFalse(restored.pending!!.matchesOrigin(7, "library"))
        assertTrue(request(kind = OsPickerKind.PHOTO_EXPORT).matchesOrigin(8, "library"))
    }

    @Test
    fun editableProjectChoiceKeepsItsOwnIdentityAndCancellationFreesTheSlot() {
        val state = OsPickerRequests()
        assertTrue(state.begin(request(kind = OsPickerKind.PROJECT_IMPORT)))
        assertTrue(state.launched(firstId))
        val restored = OsPickerRequests(state.pending!!.encode())
        assertEquals(OsPickerKind.PROJECT_IMPORT, restored.pending?.kind)
        assertNull(restored.remove(secondId))
        assertEquals(firstId, restored.pending?.id)
        assertNotNull(restored.remove(firstId))
        assertNull(restored.pending)
        assertFalse(restored.returned(firstId, "content://media/late-bundle"))
        assertTrue(restored.begin(request(secondId, OsPickerKind.FILE_IMPORT)))
    }

    @Test
    fun malformedOrOversizedSavedRequestsHaveNoPendingOperation() {
        assertNull(OsPickerRequest.restore(listOf("bad")))
        val base = request().encode()
        assertNull(OsPickerRequest.restore(base.toMutableList().apply { this[1] = "RUN_COMMAND" }))
        assertNull(OsPickerRequest.restore(base.toMutableList().apply { this[2] = "-1" }))
        assertNull(
            OsPickerRequest.restore(base.toMutableList().apply { this[6] = "x".repeat(2049) })
        )
        assertNull(
            OsPickerRequest.restore(
                base.toMutableList().apply {
                    this[3] = "RETURNED"
                    this[5] = "file:///unowned"
                }
            )
        )
        assertNull(
            OsPickerRequest.restore(base.toMutableList().apply { this[4] = "x".repeat(257) })
        )
        assertNull(
            OsPickerRequest.restore(
                base.toMutableList().apply {
                    this[3] = "RETURNED"
                    this[5] = "x".repeat(8193)
                }
            )
        )
        assertNull(
            OsPickerRequest.restore(
                base.toMutableList().apply {
                    this[3] = "RETURNED"
                    this[5] = "content://media/\n"
                }
            )
        )
    }

    @Test
    fun videoClipPickerRetainsIdentityAndRefusesDifferentProjectOrigin() {
        val state = OsPickerRequests()
        assertTrue(state.begin(request(kind = OsPickerKind.VIDEO_CLIP_IMPORT)))
        assertTrue(state.launched(firstId))
        val restored = OsPickerRequests(state.pending!!.encode())
        assertEquals(OsPickerKind.VIDEO_CLIP_IMPORT, restored.pending?.kind)
        assertFalse(restored.launched(firstId))
        assertTrue(restored.returned(firstId, "content://media/video/second"))
        assertTrue(restored.pending!!.matchesOrigin(7, "home"))
        assertFalse(restored.pending!!.matchesOrigin(8, "home"))
        assertFalse(restored.pending!!.matchesOrigin(7, "video:other-project"))
        assertNotNull(restored.remove(firstId))
        assertFalse(restored.returned(firstId, "content://media/video/duplicate"))
    }
}

package com.sal7one.heartheditor

import dev.hearth.core.navigation.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class PhotoPageStateKeyTest {
    @Test
    fun discardingAndReopeningTheSamePhotoUsesAFreshSaveableBucket() {
        val projectId = "2bd4a173-b535-4400-8a2c-4875989546c4"
        val unsavedDraft = photoPageStateKey(Screen.PHOTO, projectId, draftGeneration = 0)
        val keptDraft = photoPageStateKey(Screen.PHOTO, projectId, draftGeneration = 0)
        val afterDiscard = photoPageStateKey(Screen.PHOTO, projectId, draftGeneration = 1)

        assertEquals(unsavedDraft, keptDraft)
        assertNotEquals(unsavedDraft, afterDiscard)
        assertNotEquals(afterDiscard, photoPageStateKey(Screen.PHOTO, "another-project", 1))
    }

    @Test
    fun otherPhotoPagesKeepTheirExistingProjectScopedStateKeys() {
        val projectId = "2bd4a173-b535-4400-8a2c-4875989546c4"
        assertEquals(
            photoPageStateKey(Screen.PHOTO_EXPORT, projectId, 0),
            photoPageStateKey(Screen.PHOTO_EXPORT, projectId, 1),
        )
    }
}

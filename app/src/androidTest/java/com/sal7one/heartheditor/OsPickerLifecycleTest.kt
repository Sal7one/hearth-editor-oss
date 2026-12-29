package com.sal7one.heartheditor

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.hearth.core.navigation.Screen
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Isolated fixture; reconstructs view models, not an actual OS process-kill or provider grant test.
 */
@RunWith(AndroidJUnit4::class)
class OsPickerLifecycleTest {
    @Test
    fun launchedRequestReconstructsWithoutRelaunchAndCancellationDoesNotImport() =
        EditorTestFixture().use { fixture ->
            val saved = SavedStateHandle()
            val first = ready(fixture, saved)
            val id = onEditorMain {
                first.prepareImportPicker(OsPickerKind.PHOTO_IMPORT)
                first.pickerRequest.value!!.id.also { assertTrue(first.markPickerLaunched(it)) }
            }
            val restored = onEditorMain {
                SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) })
            }
            fixture.clearModels()
            val second = ready(fixture, restored)
            onEditorMain {
                assertEquals(id, second.pickerRequest.value!!.id)
                assertFalse(second.markPickerLaunched(id))
                second.receivePickerResult(id, null)
                second.receivePickerResult(id, Uri.parse("content://unowned/duplicate"))
                assertNull(second.pickerRequest.value)
            }
            assertTrue(second.projectStore.list().isEmpty())
            assertEquals(Screen.HOME, second.navigation.value.current.screen)
        }

    @Test
    fun lateResultFromPreviousOriginDoesNotImportOrNavigate() =
        EditorTestFixture().use { fixture ->
            val model = ready(fixture)
            onEditorMain {
                model.prepareImportPicker(OsPickerKind.FILE_IMPORT)
                val id = model.pickerRequest.value!!.id
                model.markPickerLaunched(id)
                model.root(Screen.LIBRARY)
                model.receivePickerResult(id, Uri.parse("content://unowned/late"))
                assertNull(model.pickerRequest.value)
            }
            assertEquals(Screen.LIBRARY, model.navigation.value.current.screen)
            assertTrue(model.projectStore.list().isEmpty())
            assertFalse(model.session.value.busy)
        }

    @Test
    fun oldCallbackCannotConsumeNewRequestAndLaunchFailureReleasesSlot() =
        EditorTestFixture().use { fixture ->
            val model = ready(fixture)
            onEditorMain {
                model.prepareImportPicker(OsPickerKind.VIDEO_IMPORT)
                val old = model.pickerRequest.value!!.id
                model.markPickerLaunched(old)
                model.dismissPicker(old)
                model.prepareImportPicker(OsPickerKind.VIDEO_IMPORT)
                val current = model.pickerRequest.value!!.id
                model.markPickerLaunched(current)
                model.receivePickerResult(old, Uri.parse("content://unowned/old"))
                assertEquals(current, model.pickerRequest.value!!.id)
                model.pickerLaunchFailed(current, "No activity")
                assertNull(model.pickerRequest.value)
            }
            assertTrue(model.projectStore.list().isEmpty())
        }

    @Test
    fun repositoryFailureHasOwnErrorRejectsPickerAndRetryIsIdempotent() =
        EditorTestFixture().use { fixture ->
            fixture.databaseOpenFailure = IllegalStateException("fixture database unavailable")
            val model = onEditorMain { fixture.createModel() }
            awaitEditor { model.repositoryOpenError.value != null && !model.session.value.busy }
            onEditorMain {
                assertNull(model.session.value.projectError)
                model.prepareImportPicker(OsPickerKind.PHOTO_IMPORT)
                assertNull(model.pickerRequest.value)
                fixture.databaseOpenFailure = null
                repeat(10) { model.retryRepositoryOpen() }
            }
            awaitEditor { model.repositories.value != null && !model.session.value.busy }
            val attempts = fixture.databaseOpenAttempts.get()
            val repositories = model.repositories.value
            onEditorMain { repeat(10) { model.retryRepositoryOpen() } }
            assertSame(repositories, model.repositories.value)
            assertEquals(attempts, fixture.databaseOpenAttempts.get())
            assertNull(model.repositoryOpenError.value)
        }

    private fun ready(
        fixture: EditorTestFixture,
        saved: SavedStateHandle = SavedStateHandle(),
    ): EditorViewModel =
        onEditorMain { fixture.createModel(saved) }
            .also { model ->
                awaitEditor { model.repositories.value != null && !model.session.value.busy }
            }
}

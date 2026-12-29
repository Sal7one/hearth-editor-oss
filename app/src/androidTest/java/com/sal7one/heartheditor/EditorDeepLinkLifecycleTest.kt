package com.sal7one.heartheditor

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.hearth.core.navigation.DeepLink
import dev.hearth.core.navigation.Destination
import dev.hearth.core.navigation.NavigationState
import dev.hearth.core.navigation.Screen
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.ProjectKind
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Actual ViewModel + SQLite + project storage. Reconstruction is not an Activity/process-kill test.
 */
@RunWith(AndroidJUnit4::class)
class EditorDeepLinkLifecycleTest {
    @Test
    fun sharedPhotoWaitsForDirtyDraftChoiceAndKeepDropsOnlyTheShare() =
        EditorTestFixture().use { fixture ->
            val project = video(fixture)
            val saved =
                SavedStateHandle(
                    mapOf(
                        "navigation" to
                            NavigationState().open(Destination(Screen.VIDEO, project.id)).encode()
                    )
                )
            val model = onEditorMain { fixture.createModel(saved) }
            ready(model)
            val photo = Uri.parse("content://photos.example/1")
            onEditorMain {
                model.draftChanged(true)
                model.receiveSharedMedia(photo, ProjectKind.PHOTO, "photo-delivery")
            }
            awaitEditor { model.pendingExit.value != null }
            assertEquals(Screen.HOME, model.pendingExit.value?.current?.screen)
            assertEquals(project.id, model.navigation.value.current.projectId)
            assertEquals(photo.toString(), saved.get<String>("pendingSharedMediaUri"))
            onEditorMain { model.receiveExternal("hearth://jobs", "competing-link") }
            assertTrue(nextMessage(model).contains("pending navigation"))
            onEditorMain { model.keepEditing() }
            assertNull(saved.get<String>("pendingSharedMediaUri"))
            assertEquals(project.id, model.navigation.value.current.projectId)
            assertTrue(model.draftDirty.value)
        }

    @Test
    fun sharedEditableProjectKeepsTheCurrentDraftUntilDiscardAndKeepDropsIt() =
        EditorTestFixture().use { fixture ->
            val project = video(fixture)
            val saved =
                SavedStateHandle(
                    mapOf(
                        "navigation" to
                            NavigationState().open(Destination(Screen.VIDEO, project.id)).encode()
                    )
                )
            val model = onEditorMain { fixture.createModel(saved) }
            ready(model)
            val bundle = Uri.parse("content://documents.example/photo.hearthproj")
            onEditorMain {
                model.draftChanged(true)
                model.receiveSharedBundle(bundle, "bundle-delivery")
            }
            awaitEditor { model.pendingExit.value != null }
            assertEquals(bundle.toString(), saved.get<String>("pendingSharedMediaUri"))
            assertEquals("BUNDLE", saved.get<String>("pendingSharedMediaKind"))
            onEditorMain { model.keepEditing() }
            assertNull(saved.get<String>("pendingSharedMediaUri"))
            assertEquals(project.id, model.navigation.value.current.projectId)
            assertTrue(model.draftDirty.value)
            assertEquals(1, model.projectStore.list().size)
        }

    @Test
    fun restoredSharedPhotoChoiceKeepsCurrentProjectUntilResolved() =
        EditorTestFixture().use { fixture ->
            val project = video(fixture)
            val saved =
                SavedStateHandle(
                    mapOf(
                        "navigation" to
                            NavigationState().open(Destination(Screen.VIDEO, project.id)).encode(),
                        "pendingNavigation" to NavigationState().root(Screen.HOME).encode(),
                        "pendingSharedMediaUri" to "content://photos.example/1",
                        "pendingSharedMediaKind" to ProjectKind.PHOTO.name,
                        "draftDirty" to true,
                        "externalDelivery" to "restored-share",
                    )
                )
            val model = onEditorMain { fixture.createModel(saved) }
            ready(model)
            assertEquals(project.id, model.navigation.value.current.projectId)
            assertEquals(Screen.HOME, model.pendingExit.value?.current?.screen)
            onEditorMain {
                model.receiveSharedMedia(
                    Uri.parse("content://photos.example/1"),
                    ProjectKind.PHOTO,
                    "restored-share",
                )
                model.keepEditing()
            }
            assertNull(saved.get<String>("pendingSharedMediaUri"))
            assertEquals(project.id, model.navigation.value.current.projectId)
        }

    @Test
    fun coldStartQueuesLinkUntilRepositoryAndDocumentAreReady() =
        EditorTestFixture().use { fixture ->
            val project = video(fixture)
            val saved = SavedStateHandle()
            val model = onEditorMain {
                fixture.createModel(saved).also {
                    it.receiveExternal(link(project.id, "?panel=export"), "cold-delivery")
                    assertTrue(it.session.value.loading)
                    assertEquals(Screen.HOME, it.navigation.value.current.screen)
                    assertNotNull(saved.get<String>("pendingExternal"))
                }
            }
            awaitEditor {
                !model.session.value.busy && model.session.value.project?.id == project.id
            }
            assertEquals(
                listOf(
                    Destination(Screen.HOME),
                    Destination(Screen.VIDEO, project.id),
                    Destination(Screen.EXPORT, project.id),
                ),
                model.navigation.value.stack,
            )
            assertNotNull(model.repositories.value)
            assertTrue(model.repositories.value!!.jobs.records.value.isEmpty())
            onEditorMain { assertNull(saved.get<String>("pendingExternal")) }
        }

    @Test
    fun consumedDeliveryDoesNotReopenAfterViewModelReconstruction() =
        EditorTestFixture().use { fixture ->
            val saved = SavedStateHandle()
            val first = onEditorMain { fixture.createModel(saved) }
            ready(first)
            onEditorMain { first.receiveExternal("hearth://jobs", "same-delivery") }
            awaitEditor { first.navigation.value.current.screen == Screen.JOBS }
            onEditorMain { first.root(Screen.HOME) }
            val restored = onEditorMain {
                SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) })
            }
            fixture.clearModels()
            val second = onEditorMain { fixture.createModel(restored) }
            ready(second)
            onEditorMain {
                second.receiveExternal("hearth://jobs", "same-delivery")
                assertEquals(Destination(Screen.HOME), second.navigation.value.current)
                assertNull(restored.get<String>("pendingExternal"))
            }
            onEditorMain { second.receiveExternal("hearth://jobs", "new-delivery") }
            awaitEditor { second.navigation.value.current.screen == Screen.JOBS }
            assertEquals(2, second.navigation.value.stack.size)
        }

    @Test
    fun restoredPendingLinkWaitsForRestoredProjectThenOpensExactlyOnce() =
        EditorTestFixture().use { fixture ->
            val first = video(fixture)
            val second = video(fixture)
            val destination = Destination(Screen.VIDEO_CLIP_AUDIO, second.id)
            val saved =
                SavedStateHandle(
                    mapOf(
                        "navigation" to
                            NavigationState().open(Destination(Screen.VIDEO, first.id)).encode(),
                        "pendingExternal" to
                            Json.encodeToString(DeepLink.serializer(), DeepLink(destination)),
                        "externalDelivery" to "restored-delivery",
                    )
                )
            val model = onEditorMain { fixture.createModel(saved) }
            awaitEditor {
                !model.session.value.busy && model.session.value.project?.id == second.id
            }
            assertEquals(destination, model.navigation.value.current)
            assertEquals(1, model.navigation.value.stack.count { it == destination })
            onEditorMain {
                assertNull(saved.get<String>("pendingExternal"))
                model.receiveExternal(link(second.id, "?panel=clip-audio"), "restored-delivery")
            }
            assertEquals(1, model.navigation.value.stack.count { it == destination })
        }

    @Test
    fun invalidMissingAndWrongKindLinksKeepCurrentDocumentAndRoute() =
        EditorTestFixture().use { fixture ->
            val current = video(fixture)
            val wrongKind =
                EditorProject(
                    id = UUID.randomUUID().toString(),
                    title = "Photo fixture",
                    kind = ProjectKind.PHOTO,
                )
            ProjectStore(fixture.application).save(wrongKind)
            val saved =
                SavedStateHandle(
                    mapOf(
                        "navigation" to
                            NavigationState().open(Destination(Screen.VIDEO, current.id)).encode()
                    )
                )
            val model = onEditorMain { fixture.createModel(saved) }
            ready(model)
            assertEquals(current, model.session.value.project)
            val before = model.navigation.value
            listOf("javascript:alert(1)", link(UUID.randomUUID().toString()), link(wrongKind.id))
                .forEachIndexed { index, raw ->
                    onEditorMain { model.receiveExternal(raw, "rejected-$index") }
                    assertTrue(nextMessage(model).isNotBlank())
                    awaitEditor { onEditorMain { saved.get<String>("pendingExternal") == null } }
                    assertEquals(before, model.navigation.value)
                    assertEquals(current, model.session.value.project)
                    assertFalse(model.session.value.busy)
                    assertNull(model.session.value.projectError)
                    assertNull(model.pendingExit.value)
                }
        }

    @Test
    fun validExternalDocumentLinkHonorsUnsavedDraftChoice() =
        EditorTestFixture().use { fixture ->
            val current = video(fixture)
            val next = video(fixture)
            val saved =
                SavedStateHandle(
                    mapOf(
                        "navigation" to
                            NavigationState().open(Destination(Screen.VIDEO, current.id)).encode()
                    )
                )
            val model = onEditorMain { fixture.createModel(saved) }
            ready(model)
            onEditorMain {
                model.draftChanged(true)
                model.receiveExternal(link(next.id), "draft-delivery")
            }
            awaitEditor { model.pendingExit.value != null }
            assertEquals(current.id, model.navigation.value.current.projectId)
            assertEquals(current, model.session.value.project)
            assertTrue(model.draftDirty.value)
            onEditorMain { model.keepEditing() }
            assertNull(model.pendingExit.value)
            assertTrue(model.draftDirty.value)
            onEditorMain { model.receiveExternal(link(next.id), "new-draft-delivery") }
            awaitEditor { model.pendingExit.value != null }
            onEditorMain { model.discardAndNavigate() }
            awaitEditor { !model.session.value.busy && model.session.value.project?.id == next.id }
            assertEquals(next.id, model.navigation.value.current.projectId)
            assertFalse(model.draftDirty.value)
            assertNull(model.pendingExit.value)
        }

    @Test
    fun incomingIntakeUrlChangesOnlyAfterDiscardingTheCurrentDraft() =
        EditorTestFixture().use { fixture ->
            val project = video(fixture)
            val saved =
                SavedStateHandle(
                    mapOf(
                        "navigation" to
                            NavigationState().open(Destination(Screen.VIDEO, project.id)).encode(),
                        "intakeUrl" to "https://example.com/existing",
                    )
                )
            val model = onEditorMain { fixture.createModel(saved) }
            ready(model)
            onEditorMain {
                model.draftChanged(true)
                model.receiveExternal(
                    "hearth://intake?url=https%3A%2F%2Fexample.com%2Fnew",
                    "intake-keep",
                )
            }
            awaitEditor { model.pendingExit.value != null }
            assertEquals("https://example.com/existing", model.intakeUrl.value)
            assertEquals("https://example.com/new", saved.get<String>("pendingIntakeUrl"))
            onEditorMain { model.receiveExternal("hearth://jobs", "while-choice-pending") }
            assertTrue(nextMessage(model).contains("pending navigation"))
            assertEquals(Screen.LINK_INTAKE, model.pendingExit.value?.current?.screen)
            assertEquals("https://example.com/new", saved.get<String>("pendingIntakeUrl"))
            onEditorMain { model.keepEditing() }
            assertEquals("https://example.com/existing", model.intakeUrl.value)
            assertNull(saved.get<String>("pendingIntakeUrl"))
            assertEquals(Screen.VIDEO, model.navigation.value.current.screen)

            onEditorMain {
                model.receiveExternal(
                    "hearth://intake?url=https%3A%2F%2Fexample.com%2Fnew",
                    "intake-discard",
                )
            }
            awaitEditor { model.pendingExit.value != null }
            onEditorMain { model.discardAndNavigate() }
            assertEquals(Screen.LINK_INTAKE, model.navigation.value.current.screen)
            assertEquals("https://example.com/new", model.intakeUrl.value)
            assertNull(saved.get<String>("pendingIntakeUrl"))
            assertFalse(model.draftDirty.value)
        }

    @Test
    fun restoredPendingIntakeChoiceKeepsTheFormUntilDiscard() =
        EditorTestFixture().use { fixture ->
            val project = video(fixture)
            val saved =
                SavedStateHandle(
                    mapOf(
                        "navigation" to
                            NavigationState().open(Destination(Screen.VIDEO, project.id)).encode(),
                        "pendingNavigation" to
                            NavigationState().open(Destination(Screen.LINK_INTAKE)).encode(),
                        "pendingExternal" to
                            Json.encodeToString(
                                DeepLink.serializer(),
                                DeepLink(
                                    Destination(Screen.LINK_INTAKE),
                                    "https://example.com/new",
                                ),
                            ),
                        "pendingIntakeUrl" to "https://example.com/new",
                        "intakeUrl" to "https://example.com/existing",
                        "draftDirty" to true,
                    )
                )
            val model = onEditorMain { fixture.createModel(saved) }
            ready(model)
            assertEquals(Screen.LINK_INTAKE, model.pendingExit.value?.current?.screen)
            assertEquals("https://example.com/existing", model.intakeUrl.value)
            assertNull(saved.get<String>("pendingExternal"))
            onEditorMain { model.discardAndNavigate() }
            assertEquals(Screen.LINK_INTAKE, model.navigation.value.current.screen)
            assertEquals("https://example.com/new", model.intakeUrl.value)
            assertNull(saved.get<String>("pendingIntakeUrl"))
        }

    @Test
    fun dirtyInspectorBackKeepsOrDiscardsTheActualDraft() =
        EditorTestFixture().use { fixture ->
            val project = video(fixture)
            val saved =
                SavedStateHandle(
                    mapOf(
                        "navigation" to
                            NavigationState()
                                .open(Destination(Screen.AUDIO_SELECTED, project.id))
                                .encode()
                    )
                )
            val model = onEditorMain { fixture.createModel(saved) }
            ready(model)
            onEditorMain {
                model.draftChanged(true)
                model.back()
                assertEquals(Screen.AUDIO_SELECTED, model.navigation.value.current.screen)
                assertEquals(Screen.VIDEO, model.pendingExit.value?.current?.screen)
                model.keepEditing()
                assertTrue(model.draftDirty.value)
                model.back()
                model.discardAndNavigate()
                assertEquals(Screen.VIDEO, model.navigation.value.current.screen)
                assertEquals(project.id, model.session.value.project?.id)
                assertFalse(model.draftDirty.value)
                assertEquals(1, model.session.value.draftGeneration)
                assertEquals(1, saved.get<Int>("draftGeneration"))
            }
        }

    @Test
    fun sharedLinkCannotOverwriteAnExistingIntakeDraft() =
        EditorTestFixture().use { fixture ->
            val model = onEditorMain { fixture.createModel() }
            ready(model)
            onEditorMain {
                model.receiveExternal("https://example.com/first", "share-first", shared = true)
            }
            awaitEditor { model.navigation.value.current.screen == Screen.LINK_INTAKE }
            onEditorMain {
                model.receiveExternal("https://example.com/second", "share-second", shared = true)
            }
            assertTrue(nextMessage(model).isNotBlank())
            assertEquals("https://example.com/first", model.intakeUrl.value)
            assertEquals(Screen.LINK_INTAKE, model.navigation.value.current.screen)
            assertTrue(model.repositories.value!!.jobs.records.value.isEmpty())
            onEditorMain {
                model.editIntakeUrl("")
                model.receiveExternal("https://example.com/second", "share-retry", shared = true)
            }
            awaitEditor { model.intakeUrl.value == "https://example.com/second" }
            assertEquals(1, model.navigation.value.stack.count { it.screen == Screen.LINK_INTAKE })
        }

    private fun ready(model: EditorViewModel) = awaitEditor {
        model.repositories.value != null && !model.session.value.busy
    }

    private fun nextMessage(model: EditorViewModel): String = runBlocking {
        withTimeout(10_000) { model.messages.first() }
    }

    private fun link(id: String, panel: String = "") = "hearth://project/$id/video$panel"

    private fun video(fixture: EditorTestFixture) =
        EditorProject(
                id = UUID.randomUUID().toString(),
                title = "Empty timeline fixture",
                kind = ProjectKind.VIDEO,
            )
            .also { ProjectStore(fixture.application).save(it) }
}

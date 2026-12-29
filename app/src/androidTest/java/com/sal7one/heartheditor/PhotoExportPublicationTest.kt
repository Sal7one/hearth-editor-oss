package com.sal7one.heartheditor

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.hearth.core.model.JobState
import dev.hearth.core.navigation.Destination
import dev.hearth.core.navigation.NavigationState
import dev.hearth.core.navigation.Screen
import dev.hearth.editor.core.AssetKind
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.PhotoEdit
import dev.hearth.editor.core.PhotoEditKind
import dev.hearth.editor.core.ProjectAsset
import dev.hearth.editor.core.ProjectKind
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** A private in-process provider and tiny generated PNG exercise publication without user media. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class PhotoExportPublicationTest {
    @Test
    fun missingSourceDeletesUnpublishedDestinationAndRecordsFailure() =
        EditorTestFixture().use { fixture ->
            val provider = provider(fixture)
            val model = model(fixture)
            onEditorMain { model.exportPhoto(provider.uri, UUID.randomUUID().toString()) }
            finished(model)
            assertEquals(
                JobState.FAILED,
                model.repositories.value!!.jobs.records.value.single().state,
            )
            assertNull(model.repositories.value!!.jobs.records.value.single().outputReference)
            assertEquals(0, provider.opens.get())
            assertEquals(1, provider.deletes.get())
            assertFalse(provider.output.exists())
        }

    @Test
    fun providerWriteFailureDeletesUnpublishedDestinationAndNeverReportsSuccess() =
        EditorTestFixture().use { fixture ->
            val provider = provider(fixture, failOpen = true)
            val project = photo(fixture)
            val model = model(fixture)
            onEditorMain { model.exportPhoto(provider.uri, project.id) }
            finished(model)
            val job = model.repositories.value!!.jobs.records.value.single()
            assertEquals(JobState.FAILED, job.state)
            assertNull(job.outputReference)
            assertTrue(job.error.orEmpty().contains("Fixture write failure"))
            assertEquals(1, provider.opens.get())
            assertEquals(1, provider.deletes.get())
            assertFalse(provider.output.exists())
            assertTrue(
                model.repositories.value!!.jobs.events.value.none { it.state == JobState.SUCCEEDED }
            )
        }

    @Test
    fun verifiedPngRemainsPublishedWithSuccessfulJobReference() =
        EditorTestFixture().use { fixture ->
            val provider = provider(fixture)
            val project = photo(fixture)
            val model = model(fixture)
            onEditorMain { model.exportPhoto(provider.uri, project.id) }
            finished(model)
            val job = model.repositories.value!!.jobs.records.value.single()
            assertEquals(JobState.SUCCEEDED, job.state)
            assertEquals(1.0, job.progress, 0.0)
            assertEquals(provider.uri.toString(), job.outputReference)
            assertEquals(0, provider.deletes.get())
            val output = checkNotNull(BitmapFactory.decodeFile(provider.output.path))
            try {
                assertEquals(2, output.width)
                assertEquals(2, output.height)
                assertEquals(0xff123456.toInt(), output.getPixel(0, 0))
            } finally {
                output.recycle()
            }
        }

    @Test
    fun preparedDocumentSurvivesReconstructionAndExportsOriginalEditsAfterProjectChanges() =
        EditorTestFixture().use { fixture ->
            val provider = provider(fixture)
            val original =
                photo(fixture).addPhotoEdit(PhotoEdit(PhotoEditKind.CROP, width = 1, height = 2))
            val store = ProjectStore(fixture.application)
            store.save(original)
            val saved = SavedStateHandle()
            val first = model(fixture, saved)
            onEditorMain { assertTrue(first.preparePhotoExport(original)) }

            // The persisted document and reopened preview change while the picker is away.
            val later =
                original.copy(
                    photoEdits = listOf(PhotoEdit(PhotoEditKind.CROP, width = 2, height = 1))
                )
            store.save(later)
            val restored = onEditorMain {
                SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) }).apply {
                    set(
                        "navigation",
                        NavigationState().open(Destination(Screen.PHOTO, original.id)).encode(),
                    )
                }
            }
            fixture.clearModels()
            val second = model(fixture, restored)
            assertEquals(later, second.session.value.project)
            assertEquals(2, second.session.value.image!!.width)
            assertEquals(1, second.session.value.image!!.height)
            val selected = onEditorMain {
                checkNotNull(second.takePhotoExport()).also { assertNull(second.takePhotoExport()) }
            }
            assertEquals(original, selected)
            onEditorMain { second.exportPhoto(provider.uri, selected.id, selected) }
            finished(second)

            assertEquals(
                JobState.SUCCEEDED,
                second.repositories.value!!.jobs.records.value.single().state,
            )
            assertEquals(0, provider.deletes.get())
            val output = checkNotNull(BitmapFactory.decodeFile(provider.output.path))
            try {
                assertEquals(1, output.width)
                assertEquals(2, output.height)
                assertEquals(0xff123456.toInt(), output.getPixel(0, 0))
            } finally {
                output.recycle()
            }
            assertEquals(later, store.load(original.id))
        }

    @Test
    fun oversizedSnapshotIsRefusedAndPickerCancellationConsumesPreparedDocument() =
        EditorTestFixture().use { fixture ->
            val project = photo(fixture)
            val model = model(fixture)
            onEditorMain {
                // Fewer than128K characters, but more than128KiB when serialized as UTF-8.
                assertFalse(model.preparePhotoExport(project.copy(title = "界".repeat(50_000))))
                assertNull(model.takePhotoExport())
                assertTrue(model.preparePhotoExport(project))
                assertFalse(model.preparePhotoExport(project.copy(title = "Second selection")))
                assertEquals(
                    project,
                    model.takePhotoExport(),
                ) // same operation used on picker cancellation
                assertNull(model.takePhotoExport())
                assertTrue(model.preparePhotoExport(project))
                assertEquals(project, model.takePhotoExport())
            }
            assertTrue(model.repositories.value!!.jobs.records.value.isEmpty())
        }

    @Test
    fun mismatchedSnapshotIdentityDeletesDestinationWithoutWriting() =
        EditorTestFixture().use { fixture ->
            val provider = provider(fixture)
            val project = photo(fixture)
            val model = model(fixture)
            onEditorMain { model.exportPhoto(provider.uri, UUID.randomUUID().toString(), project) }
            finished(model)
            assertEquals(
                JobState.FAILED,
                model.repositories.value!!.jobs.records.value.single().state,
            )
            assertEquals(0, provider.opens.get())
            assertEquals(1, provider.deletes.get())
            assertFalse(provider.output.exists())
        }

    private fun model(
        fixture: EditorTestFixture,
        saved: SavedStateHandle = SavedStateHandle(),
    ): EditorViewModel =
        onEditorMain { fixture.createModel(saved) }
            .also { model ->
                awaitEditor { model.repositories.value != null && !model.session.value.busy }
            }

    private fun finished(model: EditorViewModel) = awaitEditor {
        val jobs = model.repositories.value!!.jobs.records.value
        !model.session.value.busy &&
            jobs.size == 1 &&
            jobs.single().state in setOf(JobState.SUCCEEDED, JobState.FAILED)
    }

    private fun provider(fixture: EditorTestFixture, failOpen: Boolean = false): ExportProvider {
        val provider =
            ExportProvider(
                File(fixture.directory, "output.png").apply { writeText("unpublished") },
                failOpen,
            )
        provider.attachInfo(
            fixture.application,
            ProviderInfo().apply { authority = provider.uri.authority },
        )
        fixture.resolver = ContentResolver.wrap(provider)
        return provider
    }

    private fun photo(fixture: EditorTestFixture): EditorProject {
        val project =
            EditorProject(
                id = UUID.randomUUID().toString(),
                title = "Generated two pixel square",
                kind = ProjectKind.PHOTO,
                assets =
                    listOf(
                        ProjectAsset(
                            "source",
                            AssetKind.PHOTO,
                            "assets/original.png",
                            "Generated PNG",
                        )
                    ),
            )
        val store = ProjectStore(fixture.application)
        store.save(project)
        val source =
            store.assetFile(project, project.assets.single()).apply { parentFile!!.mkdirs() }
        val bitmap =
            Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply {
                eraseColor(0xff123456.toInt())
            }
        try {
            source.outputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            bitmap.recycle()
        }
        return project
    }

    private class ExportProvider(val output: File, private val failOpen: Boolean) :
        ContentProvider() {
        val uri: Uri = Uri.parse("content://hearth.test.export/${UUID.randomUUID()}")
        val opens = AtomicInteger()
        val deletes = AtomicInteger()

        override fun onCreate() = true

        override fun getType(uri: Uri) = "image/png"

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = null

        override fun insert(uri: Uri, values: ContentValues?): Uri? =
            error("No insert in this fixture")

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ) = 0

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            check(uri == this.uri)
            deletes.incrementAndGet()
            return if (output.delete()) 1 else 0
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            check(uri == this.uri)
            opens.incrementAndGet()
            if (failOpen) throw FileNotFoundException("Fixture write failure")
            return ParcelFileDescriptor.open(
                output,
                ParcelFileDescriptor.MODE_CREATE or
                    ParcelFileDescriptor.MODE_WRITE_ONLY or
                    ParcelFileDescriptor.MODE_TRUNCATE,
            )
        }
    }
}

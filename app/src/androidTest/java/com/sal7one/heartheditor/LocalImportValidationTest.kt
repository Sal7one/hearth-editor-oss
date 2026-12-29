package com.sal7one.heartheditor

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.hearth.editor.core.BundleFormatException
import dev.hearth.editor.core.ProjectKind
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocalImportValidationTest {
    @Test
    fun unknownMimeClassifiesDecodedPhotoAfterCopy() =
        EditorTestFixture().use { fixture ->
            val source = photoFile(fixture)
            val provider = provider(fixture, source, null)
            val store = ProjectStore(fixture.application)
            val project = store.import(provider.uri)
            assertEquals(ProjectKind.PHOTO, project.kind)
            assertArrayEquals(
                source.readBytes(),
                store.assetFile(project, project.assets.single()).readBytes(),
            )
            assertEquals(1, provider.opens)
        }

    @Test
    fun explicitEditableProjectImportRejectsPhotoWithoutCreatingAnyProject() =
        EditorTestFixture().use { fixture ->
            val provider = provider(fixture, photoFile(fixture), null)
            val store = ProjectStore(fixture.application)
            val error =
                expectEditorFailure<BundleFormatException> {
                    store.importBundle(provider.uri)
                }
            assertTrue(error.message.orEmpty().contains("not a Hearth project"))
            assertTrue(store.scan().projects.isEmpty())
            assertTrue(
                File(fixture.application.filesDir, "projects").listFiles().orEmpty().isEmpty()
            )
            assertTrue(
                File(fixture.application.filesDir, "bundle-staging").listFiles().orEmpty().isEmpty()
            )
        }

    @Test
    fun headerOnlyPhotoFailsPixelValidationAndLeavesNoProject() =
        EditorTestFixture().use { fixture ->
            val source = photoFile(fixture).apply { writeBytes(readBytes().copyOf(33)) }
            val provider = provider(fixture, source, null)
            val store = ProjectStore(fixture.application)
            expectEditorFailure<IllegalStateException> {
                store.import(provider.uri, ProjectKind.PHOTO)
            }
            assertTrue(store.scan().projects.isEmpty())
            assertTrue(
                File(fixture.application.filesDir, "projects").listFiles().orEmpty().isEmpty()
            )
        }

    @Test
    fun declaredOversizeIsRejectedBeforeOpeningProviderAndWithoutProject() =
        EditorTestFixture().use { fixture ->
            val provider = provider(fixture, photoFile(fixture), PHOTO_IMPORT_MAX_BYTES + 1)
            val store = ProjectStore(fixture.application)
            expectEditorFailure<IllegalStateException> {
                store.import(provider.uri, ProjectKind.PHOTO)
            }
            assertEquals(0, provider.opens)
            assertTrue(
                File(fixture.application.filesDir, "projects").listFiles().orEmpty().isEmpty()
            )
        }

    @Test
    fun observedByteLimitRejectsProviderThatLiesAboutSize() {
        val output = ByteArrayOutputStream()
        expectEditorFailure<IllegalStateException> {
            copyBoundedMedia(
                ByteArrayInputStream(ByteArray(9)),
                output,
                maxBytes = 8,
                checkSpace = {},
            )
        }
        assertEquals(0, output.size())
    }

    @Test
    fun lyingProviderOverLimitCleansItsPartialProjectDirectory() =
        EditorTestFixture().use { fixture ->
            val source = photoFile(fixture)
            val provider = provider(fixture, source, 1)
            val store = ProjectStore(fixture.application, photoByteLimit = source.length() - 1)
            expectEditorFailure<IllegalStateException> {
                store.import(provider.uri, ProjectKind.PHOTO)
            }
            assertEquals(1, provider.opens)
            assertTrue(
                File(fixture.application.filesDir, "projects").listFiles().orEmpty().isEmpty()
            )
        }

    @Test
    fun providerReturningEmptyReadsFailsInsteadOfLoopingForever() {
        val stalled =
            object : InputStream() {
                override fun read(): Int = 0

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int = 0
            }
        expectEditorFailure<IOException> {
            copyBoundedMedia(stalled, ByteArrayOutputStream(), maxBytes = 8, checkSpace = {})
        }
    }

    private fun photoFile(fixture: EditorTestFixture): File {
        val file = File(fixture.directory, "source.png")
        val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(0xff2068a8.toInt())
            file.outputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            bitmap.recycle()
        }
        return file
    }

    private fun provider(
        fixture: EditorTestFixture,
        source: File,
        declaredBytes: Long?,
    ): ImportProvider {
        val provider = ImportProvider(source, declaredBytes)
        provider.attachInfo(
            fixture.application,
            ProviderInfo().apply { authority = provider.uri.authority },
        )
        fixture.resolver = ContentResolver.wrap(provider)
        return provider
    }

    private class ImportProvider(private val source: File, private val declaredBytes: Long?) :
        ContentProvider() {
        val uri: Uri = Uri.parse("content://hearth.test.import/${UUID.randomUUID()}")
        var opens = 0
            private set

        override fun onCreate() = true

        override fun getType(uri: Uri): String? = null

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor =
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                addRow(arrayOf("fixture.png", declaredBytes))
            }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ) = 0

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            check(uri == this.uri)
            opens++
            return ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY)
        }
    }
}

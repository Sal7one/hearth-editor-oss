package com.sal7one.heartheditor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OutgoingShareTest {
    @Test
    fun photoIsEncodedAndReadableOnlyThroughTheConfiguredShareProvider() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap = Bitmap.createBitmap(2, 3, Bitmap.Config.ARGB_8888)
        val prepared =
            try {
                OutgoingShare(context).photo(bitmap, "Test photo")
            } finally {
                bitmap.recycle()
            }
        try {
            val uri =
                FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.shares",
                    prepared.file,
                )
            val decoded =
                context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it) }
            assertEquals(2, decoded.width)
            assertEquals(3, decoded.height)
            decoded.recycle()
            assertEquals("image/png", prepared.mimeType)
        } finally {
            prepared.discard()
        }
    }

    @Test
    fun originalVideoShareCopiesExactBytesAndCleansCancelledStage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = File(context.cacheDir, "share-test-${UUID.randomUUID()}.mp4")
        val bytes = ByteArray(17_049) { it.toByte() }
        source.writeBytes(bytes)
        try {
            val prepared = OutgoingShare(context).originalVideo(source, "sample.mp4") { false }
            try {
                assertEquals("video/mp4", prepared.mimeType)
                assertArrayEquals(bytes, prepared.file.readBytes())
            } finally {
                prepared.discard()
            }
            expectEditorFailure<java.util.concurrent.CancellationException> {
                OutgoingShare(context).originalVideo(source, "sample.mp4") { true }
            }
        } finally {
            source.delete()
        }
    }
}

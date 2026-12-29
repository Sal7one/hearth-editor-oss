package dev.hearth.core.ai.models

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class D3DecisionImageTest {
    @Test fun frozenImageDoesNotExposeCallerOrConsumerArrays() = runBlocking {
        val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        val source = try {
            ByteArrayOutputStream().use { output ->
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                output.toByteArray()
            }
        } finally { bitmap.recycle() }
        val expected = source.copyOf()
        val frozen = D3DecisionImage.freeze(source)
        source.fill(0)
        val handedToNative = frozen.copyBytes()
        assertArrayEquals(expected, handedToNative)
        handedToNative.fill(0)
        assertArrayEquals(expected, frozen.copyBytes())
    }

    @Test fun invalidAndOversizedInputIsRejectedBeforeUse() {
        assertThrows(IllegalArgumentException::class.java) { runBlocking { D3DecisionImage.freeze(byteArrayOf(1, 2, 3)) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { D3DecisionImage.freeze(ByteArray(4 * 1024 * 1024 + 1)) } }
    }
}

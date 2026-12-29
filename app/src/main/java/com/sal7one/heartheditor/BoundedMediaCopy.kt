package com.sal7one.heartheditor

import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream

internal const val PHOTO_IMPORT_MAX_BYTES = 256L * 1024 * 1024
internal const val VIDEO_IMPORT_MAX_BYTES = 2L * 1024 * 1024 * 1024
internal const val AUDIO_IMPORT_MAX_BYTES = 512L * 1024 * 1024
internal const val IMPORT_FREE_SPACE_RESERVE_BYTES = 128L * 1024 * 1024
private const val COPY_SPACE_CHECK_INTERVAL_BYTES = 8L * 1024 * 1024

/** Enforce the limit on observed bytes, even when the content provider reports no size. */
internal fun copyBoundedMedia(
    input: InputStream,
    output: OutputStream,
    maxBytes: Long,
    checkSpace: () -> Unit,
    progress: (Long) -> Unit = {},
): Long {
    require(maxBytes > 0)
    val buffer = ByteArray(256 * 1024)
    var total = 0L
    var nextSpaceCheck = 0L
    var emptyReads = 0
    while (true) {
        if (Thread.currentThread().isInterrupted)
            throw InterruptedIOException("Media import was interrupted")
        val count = input.read(buffer)
        if (count < 0) break
        if (count == 0) {
            emptyReads++
            if (emptyReads >= 16) throw IOException("Selected file provider stopped producing data")
            continue
        }
        emptyReads = 0
        check(count.toLong() <= maxBytes - total) { "Selected file exceeds the import size limit" }
        if (total >= nextSpaceCheck) {
            checkSpace()
            nextSpaceCheck = total + COPY_SPACE_CHECK_INTERVAL_BYTES
        }
        output.write(buffer, 0, count)
        total += count
        progress(total)
    }
    output.flush()
    return total
}

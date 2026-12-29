package com.sal7one.heartheditor

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A pipe or remote provider can have an unknown size. Local files have a verifiable byte count. */
internal class CraftExportDestination(
    val stream: OutputStream,
    val size: () -> Long = { -1L },
)

internal fun ContentResolver.openCraftExportDestination(uri: Uri): CraftExportDestination {
    // Use truncate mode. Plain "w" can leave a previous file's tail on some providers.
    val fd = checkNotNull(openFileDescriptor(uri, "wt")) { "Could not open the destination" }
    return try {
        CraftExportDestination(ParcelFileDescriptor.AutoCloseOutputStream(fd)) { fd.statSize }
    } catch (failure: Throwable) {
        fd.close()
        throw failure
    }
}

/**
 * Runs on IO while the project lease is held. Keep the rendered source and COPY record on
 * every failure, including a late provider flush/close failure. An interrupted SAF document
 * can belong to an external provider, so never delete it on the user's behalf.
 */
internal suspend fun CraftPublicationJournal.publishExport(
    record: CraftPublicationRecord,
    file: File,
    openDestination: () -> CraftExportDestination,
    progress: suspend (Float) -> Unit = {},
) {
    val context = currentCoroutineContext()
    context.ensureActive()
    val ready = inspect() as? CraftPublicationRecovery.Ready
    check(ready != null && ready.record == record && ready.stagedFile == file) { "The pending export changed or needs recovery" }
    val expected = file.length()
    check(expected > 0L) { "The rendered file is empty" }
    val copying = markCopying(record)
    file.inputStream().use { input ->
        context.ensureActive()
        val destination = openDestination()
        destination.stream.use { output ->
            val buffer = ByteArray(256 * 1024)
            var written = 0L
            var lastUpdate = 0L
            var lastPercent = 0
            while (true) {
                context.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                check(count <= expected - written) { "The rendered file grew during export" }
                output.write(buffer, 0, count)
                written += count
                val percent = (written.toDouble() / expected * 100).toInt()
                if (percent in (lastPercent + 1)..99) {
                    val now = System.nanoTime()
                    if (lastPercent == 0 || now - lastUpdate >= 100_000_000L) {
                        progress(percent / 100f)
                        lastPercent = percent
                        lastUpdate = now
                    }
                }
            }
            check(written == expected && file.length() == expected) { "The rendered file changed during export" }
            context.ensureActive()
            output.flush()
            val size = destination.size()
            check(size < 0 || size == expected) { "Destination contains $size bytes, expected $expected" }
        }
    }
    // This is the commit point. A cancellation racing after it cannot undo publication.
    context.ensureActive()
    clearAfterSuccessfulCopy(copying)
    file.delete()
}

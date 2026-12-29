package com.sal7one.heartheditor

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val PHOTO_ZIP_BUFFER_BYTES = 65_536

/**
 * The producer keeps its caller's dispatcher for progress callbacks and engine transactions.
 * Each append completes on IO before returning, so the producer can release the staged item
 * immediately. No archive is published unless every expected item was written and closed.
 */
internal suspend fun streamPhotoFilesToZip(
    outputZip: File,
    expectedCount: Int,
    produce: suspend (append: suspend (String, File) -> Unit) -> Unit,
): Int {
    val caller = currentCoroutineContext()[ContinuationInterceptor] ?: Dispatchers.Default
    return withContext(Dispatchers.IO) {
        val context = currentCoroutineContext()
        writePhotoArchive(outputZip, expectedCount, { context.ensureActive() }) { append ->
            withContext(caller) {
                produce { name, file -> withContext(Dispatchers.IO) { append(name, file) } }
            }
        }
    }
}

internal fun packagePhotoFilesToZip(
    entries: List<Pair<String, File>>,
    outputZip: File,
    checkActive: () -> Unit = {},
): Int = writePhotoArchive(outputZip, entries.size, checkActive) { append ->
    entries.forEach { (name, file) -> append(name, file) }
}

private inline fun writePhotoArchive(
    outputZip: File,
    expectedCount: Int,
    crossinline checkActive: () -> Unit,
    produce: (append: (String, File) -> Unit) -> Unit,
): Int {
    checkActive()
    require(expectedCount > 0) { "No processed photo files to package into ZIP" }
    val parent = outputZip.absoluteFile.parentFile ?: error("Missing output ZIP parent directory")
    check(parent.isDirectory || parent.mkdirs() || parent.isDirectory) {
        "Unable to create output directory for ZIP archive"
    }
    val seenNames = HashSet<String>()
    var written = 0
    val tmpFile = File.createTempFile("hearth-photos-", ".tmp", parent)
    try {
        ZipOutputStream(BufferedOutputStream(FileOutputStream(tmpFile), PHOTO_ZIP_BUFFER_BYTES)).use { zos ->
            // Native JPEG, PNG, and WebP files are compressed already. Avoid a second compression pass.
            zos.setLevel(Deflater.NO_COMPRESSION)
            val buffer = ByteArray(PHOTO_ZIP_BUFFER_BYTES)
            produce { rawEntryName, sourceFile ->
                checkActive()
                check(written < expectedCount) { "Unexpected extra photo output" }
                require(rawEntryName.none { it.isISOControl() }) {
                    "Unsafe ZIP entry name: $rawEntryName"
                }
                val entryName = rawEntryName.trim()
                require(
                    entryName.isNotEmpty() &&
                        entryName != "." &&
                        !entryName.contains('/') &&
                        !entryName.contains('\\') &&
                        !entryName.contains("..")
                ) { "Unsafe ZIP entry name: $rawEntryName" }
                val expectedSize = sourceFile.length()
                check(sourceFile.isFile && expectedSize > 0L) { "Missing photo output: $entryName" }
                require(seenNames.add(entryName.lowercase())) {
                    "Duplicate ZIP entry name: $entryName"
                }
                zos.putNextEntry(ZipEntry(entryName))
                FileInputStream(sourceFile).use { input ->
                    var copied = 0L
                    while (true) {
                        checkActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        copied += read
                        check(read > 0 && copied <= expectedSize) { "Invalid photo output: $entryName" }
                        zos.write(buffer, 0, read)
                    }
                    check(copied == expectedSize) { "Incomplete photo output: $entryName" }
                }
                zos.closeEntry()
                written++
            }
            check(written == expectedCount) { "Incomplete photo archive ($written/$expectedCount)" }
        }
        check(tmpFile.isFile && tmpFile.length() > 0L) { "No output for photo archive" }
        // The staging file is a sibling on app storage. Never sacrifice an existing archive
        // by falling back to a non-atomic replace when the filesystem refuses the rename.
        checkActive()
        Files.move(
            tmpFile.toPath(),
            outputZip.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE,
        )
        return written
    } finally {
        tmpFile.delete()
    }
}

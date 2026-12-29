package com.sal7one.heartheditor

import dev.hearth.feature.compare.*
import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.OutputStream
import java.util.UUID

/** Comparison storage is separate from editor projects; no project document is written here. */
internal class ComparisonSessionFiles(
    filesDir: File,
    private val projectId: String,
    private val atomic: AtomicFiles,
) {
    private val directory: File
    private val manifest: File

    init {
        require(UUID.fromString(projectId).toString() == projectId)
        directory = File(File(filesDir, "comparisons"), projectId)
        check(directory.isDirectory || directory.mkdirs()) { "Cannot create comparison storage" }
        manifest = File(directory, "session.json")
    }

    fun read(): ComparisonSession? =
        synchronized(lock) {
            require(
                listOf(manifest, File(directory, "session.json.bak")).all { it.length() <= 16_384 }
            ) {
                "Comparison session is too large"
            }
            val bytes = atomic.read(manifest) ?: return@synchronized null
            val session =
                ComparisonSessionCodec.decode(bytes.decodeToString(throwOnInvalidSequence = true))
            check(session.projectId == projectId) { "Comparison belongs to another project" }
            listOfNotNull(session.imageA, session.imageB).forEach { imageFile(it) }
            session
        }

    fun imageFile(image: ComparedImage): File {
        val file = File(directory, image.fileName)
        check(
            file.canonicalFile.parentFile == directory.canonicalFile &&
                file.isFile &&
                file.length() in 1..MAX_IMAGE_BYTES
        ) {
            "Comparison image is missing or exceeds 64 MiB"
        }
        return file
    }

    /**
     * A new immutable copy is reserved until a session references it; failed imports discard it.
     */
    fun stage(
        extension: String,
        checkCancelled: () -> Unit = {},
        write: (OutputStream) -> Unit,
    ): File {
        require(extension == "png" || extension == "image")
        val target = File(directory, "${UUID.randomUUID()}.$extension")
        val temporary = File(directory, "${target.name}.partial")
        synchronized(lock) { reserved += target.absolutePath }
        try {
            FileOutputStream(temporary).use { stream ->
                var count = 0L
                val bounded =
                    object : FilterOutputStream(stream) {
                        override fun write(value: Int) {
                            checkCancelled()
                            check(++count <= MAX_IMAGE_BYTES) { "Comparison image exceeds 64 MiB" }
                            out.write(value)
                        }

                        override fun write(bytes: ByteArray, offset: Int, length: Int) {
                            checkCancelled()
                            count += length
                            check(count <= MAX_IMAGE_BYTES) { "Comparison image exceeds 64 MiB" }
                            out.write(bytes, offset, length)
                        }
                    }
                write(bounded)
                checkCancelled()
                check(count > 0) { "The image provider returned an empty file" }
                stream.fd.sync()
            }
            check(temporary.renameTo(target)) { "Cannot publish the comparison image copy" }
            return target
        } catch (error: Throwable) {
            discard(target)
            throw error
        } finally {
            temporary.delete()
        }
    }

    fun save(session: ComparisonSession) =
        synchronized(lock) {
            check(session.projectId == projectId)
            val images = listOfNotNull(session.imageA, session.imageB)
            images.forEach { imageFile(it) }
            atomic.write(manifest, ComparisonSessionCodec.encode(session).encodeToByteArray())
            images.forEach { reserved.remove(File(directory, it.fileName).absolutePath) }
            // Cleanup only after the atomic replacement succeeds. In-flight imports stay reserved.
            val keep = images.map { it.fileName }.toSet()
            directory
                .listFiles()
                .orEmpty()
                .filter {
                    it.extension in setOf("png", "image") &&
                        it.name !in keep &&
                        it.absolutePath !in reserved
                }
                .forEach { it.delete() }
        }

    fun discard(file: File) =
        synchronized(lock) {
            require(file.parentFile == directory)
            // Only files this import still owns can be removed; a committed image is never
            // discarded.
            if (reserved.remove(file.absolutePath)) file.delete()
        }

    companion object {
        const val MAX_IMAGE_BYTES = 64L * 1024 * 1024
        private val lock = Any()
        private val reserved = mutableSetOf<String>()
    }
}

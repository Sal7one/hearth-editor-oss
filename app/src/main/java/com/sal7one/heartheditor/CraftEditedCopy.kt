package com.sal7one.heartheditor

import dev.hearth.craft.CraftExtras
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*

/**
 * A private FilmCraft fork, absent from the library until the reviewed document is published.
 * Only the native document and immutable import media belong to the copy. Drafts, assistant
 * approvals, export journals and thumbnails belong to the old project and stay there.
 */
internal class CraftEditedCopy private constructor(
    val directory: File,
    val project: CraftProject,
    private val original: File,
    private val originalDigest: ByteArray,
    private val previewDigest: ByteArray,
    private val media: Map<File, Long>,
    private val transform: (String, String, String) -> Unit,
) {
    private var finished = false

    @Synchronized
    fun discard() {
        if (finished) return
        finished = true
        removeStage(directory)
    }

    /** Open and close the preview engine before calling this. The final folder must be new. */
    @Synchronized
    fun publish(library: File, writeRecord: (File, CraftProject) -> Unit): CraftProject {
        check(!finished) { "This review has already ended" }
        val target = File(library.canonicalFile, project.id)
        check(target.parentFile == original.parentFile && Files.notExists(target.toPath(), NOFOLLOW_LINKS)) {
            "The edited copy needs a new project folder"
        }
        val document = File(directory, DOCUMENT)
        check(previewDigest.contentEquals(digest(directory)) && originalDigest.contentEquals(digest(original))) {
            "The project changed. Preview the edit again."
        }
        check(media.all { (file, size) ->
            Files.isDirectory(requireNotNull(file.parentFile).toPath(), NOFOLLOW_LINKS) &&
                validFile(file) && file.length() == size
        }) { "The preview media changed. Preview the edit again." }
        val finalDocument = File(directory, "publish.fcproj")
        transform(document.path, finalDocument.path, relocation(directory, target))
        check(validFile(finalDocument)) { "The edited project could not be saved" }
        Files.move(finalDocument.toPath(), document.toPath(), ATOMIC_MOVE)
        val saved = project.copy(updated = System.currentTimeMillis())
        writeRecord(directory, saved)
        check(validFile(File(directory, "library.json"))) { "The library record could not be saved" }
        Files.delete(File(directory, MARKER).toPath())
        Files.move(directory.toPath(), target.toPath(), ATOMIC_MOVE)
        finished = true
        return saved
    }

    companion object {
        private const val DOCUMENT = "project.fcproj"
        private const val PREFIX = ".craft-edit-"
        private const val MARKER = ".hearth-unpublished-edit-v1"
        private val initialized = mutableSetOf<File>()

        // All editors live in the app process. Sweep abandoned reviews once, before its first
        // preview, so an interrupted edit can't keep deleted originals alive via hard links.
        @Synchronized
        private fun cleanAbandoned(filesRoot: File) {
            if (!initialized.add(filesRoot)) return
            filesRoot.listFiles()?.forEach { dir ->
                if (!dir.name.startsWith(PREFIX) || !Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS)) return@forEach
                val id = dir.name.removePrefix(PREFIX)
                if (runCatching { UUID.fromString(id).toString() }.getOrNull() != id) return@forEach
                val marker = File(dir, MARKER)
                if (validFile(marker) && marker.length() == id.length.toLong() &&
                    runCatching { marker.readText() }.getOrNull() == id) removeStage(dir)
            }
        }

        suspend fun stage(
            source: File,
            project: CraftProject,
            title: String,
            operationJson: String,
            transform: (String, String, String) -> Unit = { input, output, operation ->
                try {
                    CraftExtras.transform(input, output, operation)
                } catch (failure: LinkageError) {
                    throw IllegalStateException("FilmCraft project editing is unavailable in this build.", failure)
                }
            },
        ): CraftEditedCopy {
            require(!project.photo && source.name == project.id)
            require(Json.parseToJsonElement(operationJson).jsonObject["kind"]?.jsonPrimitive?.content in
                setOf("retime", "reorder")) { "Unexpected video operation" }
            check(Files.isDirectory(source.toPath(), NOFOLLOW_LINKS)) { "Missing video project" }
            val original = source.canonicalFile
            val before = digest(original)
            val id = UUID.randomUUID().toString()
            val copy = project.copy(id = id, title = project.title + " · " + title.trim())
            // Same private filesystem as the library, so one rename can publish the whole copy.
            val filesRoot = requireNotNull(original.parentFile?.parentFile)
            cleanAbandoned(filesRoot)
            val directory = File(filesRoot, PREFIX + id)
            Files.createDirectory(directory.toPath())
            try {
                Files.write(File(directory, MARKER).toPath(), id.toByteArray(), java.nio.file.StandardOpenOption.CREATE_NEW)
                val edited = File(directory, "edited.fcproj")
                transform(File(original, DOCUMENT).path, edited.path, operationJson)
                check(validFile(edited)) { "FilmCraft did not produce an edited copy" }
                val media = mutableMapOf<File, Long>()
                for (name in listOf("assets", "overlays")) {
                    stageMedia(File(original, name), File(directory, name), media)
                }
                currentCoroutineContext().ensureActive()
                transform(edited.path, File(directory, DOCUMENT).path, relocation(original, directory))
                Files.delete(edited.toPath())
                val preview = digest(directory)
                check(before.contentEquals(digest(original))) { "The project changed. Preview the edit again." }
                currentCoroutineContext().ensureActive()
                return CraftEditedCopy(directory, copy, original, before, preview, media, transform)
            } catch (failure: Throwable) {
                removeStage(directory)
                throw failure
            }
        }

        private fun relocation(source: File, destination: File) = buildJsonObject {
            put("kind", "relocate")
            put("sourceRoot", source.path)
            put("destinationRoot", destination.path)
        }.toString()

        private fun validFile(file: File) =
            Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) && file.length() > 0

        private fun digest(folder: File): ByteArray {
            val document = File(folder, DOCUMENT)
            check(Files.isDirectory(folder.toPath(), NOFOLLOW_LINKS) && validFile(document)) {
                "Missing or unsafe video project"
            }
            val digest = MessageDigest.getInstance("SHA-256")
            Files.newInputStream(document.toPath(), NOFOLLOW_LINKS).use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            return digest.digest()
        }

        private suspend fun stageMedia(source: File, destination: File, media: MutableMap<File, Long>) {
            if (Files.notExists(source.toPath(), NOFOLLOW_LINKS)) return
            check(Files.isDirectory(source.toPath(), NOFOLLOW_LINKS)) { "Unsafe video media folder" }
            Files.createDirectory(destination.toPath())
            val files = checkNotNull(source.listFiles()) { "Cannot read video media" }
            for (file in files) {
                currentCoroutineContext().ensureActive()
                if (file.name.endsWith(".partial")) continue
                check(validFile(file)) { "Missing or unsafe video media" }
                val target = File(destination, file.name).toPath()
                // Each import is write-once under a unique name. A separate directory entry
                // survives deletion of the original, without duplicating multi-GB recordings.
                try {
                    Files.createLink(target, file.toPath())
                } catch (_: IOException) {
                    Files.copy(file.toPath(), target, NOFOLLOW_LINKS)
                } catch (_: UnsupportedOperationException) {
                    Files.copy(file.toPath(), target, NOFOLLOW_LINKS)
                }
                check(validFile(target.toFile())) { "Could not stage video media" }
                media[target.toFile()] = file.length()
            }
        }

        /** Only this instance's unpublished, randomly allocated directory. Never follow links. */
        private fun removeStage(directory: File) {
            runCatching {
                Files.walk(directory.toPath()).use { files ->
                    files.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
                }
            }
        }
    }
}

package com.sal7one.heartheditor

import dev.hearth.editor.core.DocumentRead
import dev.hearth.editor.core.DocumentSchema
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.ProjectCheckpoint
import dev.hearth.editor.core.ProjectCodec
import dev.hearth.editor.core.ProjectDocumentCodec
import dev.hearth.editor.core.ProjectKind
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID

/** A reviewable, preserved photo document. The token binds the review to exact on-disk bytes. */
internal data class RecoveryVersion(
    val projectId: String,
    val fileName: String,
    val sha256: String,
    val savedRevision: Long,
    val currentRevision: Long,
    val currentSha256: String,
    val title: String,
    val savedEdits: Int,
    val currentEdits: Int,
)

/** Replacement started; the caller must reload before it can report the resulting state. */
internal class RecoveryCommittedException(message: String, cause: Throwable? = null) :
    IllegalStateException(message, cause)

/**
 * Reads only the filename/schema shape used for preserved older-APK photo snapshots. Arbitrary
 * recovery bytes (journals, invalid manifests and files from other projects) are never restorable.
 * ProjectStore holds its process-wide document lock around both [list] and [restore].
 */
internal class ProjectRecoveryFiles(private val directory: File, private val files: AtomicFiles) {
    private val recovery = File(directory, "recovery")
    private val document = ProjectDocumentFiles(directory, files)

    fun list(): List<RecoveryVersion> {
        val opened = document.open()
        if (!opened.editable || opened.document.project.kind != ProjectKind.PHOTO)
            return emptyList()
        val current = opened.document
        return recovery
            .listFiles()
            .orEmpty()
            .asSequence()
            .filter { it.name.matches(RECOVERED_NAME) && isRegularChild(it) }
            .sortedByDescending { it.name }
            .take(MAX_VISIBLE)
            .mapNotNull { candidate ->
                runCatching {
                        val bytes = readBounded(candidate)
                        val recovered = decode(bytes)
                        requireCompatible(current.project, recovered.project)
                        require(recovered.project != current.project) {
                            "Preserved version is already current"
                        }
                        RecoveryVersion(
                            current.project.id,
                            candidate.name,
                            sha256(bytes),
                            recovered.revision,
                            current.revision,
                            sha256(ProjectCodec.encode(current.project).encodeToByteArray()),
                            recovered.project.title,
                            recovered.project.photoEdits.size,
                            current.project.photoEdits.size,
                        )
                    }
                    .getOrNull()
            }
            .toList()
    }

    /**
     * Refuses a changed review without writing. On success the exact current mirror, checkpoint,
     * journal and full document are saved in a new recovery directory before replacement.
     */
    fun restore(
        review: RecoveryVersion,
        verifyPixels: (EditorProject) -> Unit = {},
    ): StoredDocument {
        require(review.fileName.matches(RECOVERED_NAME)) { "Unrecognized recovery item" }
        val candidate = File(recovery, review.fileName)
        require(isRegularChild(candidate)) { "Recovery item is missing or unsafe" }
        val bytes = readBounded(candidate)
        if (sha256(bytes) != review.sha256)
            throw ProjectChangedException("Recovery item changed; review it again")
        val saved = decode(bytes)
        val opened = document.open()
        check(opened.editable) { "This project is read-only in this Hearth version" }
        val current = opened.document
        if (
            current.revision != review.currentRevision ||
                sha256(ProjectCodec.encode(current.project).encodeToByteArray()) !=
                    review.currentSha256
        )
            throw ProjectChangedException("The project changed; review recovery again")
        require(saved.revision == review.savedRevision) { "Recovery item revision changed" }
        requireCompatible(current.project, saved.project)
        if (saved.project == current.project)
            throw ProjectChangedException("Preserved version is already current")
        verifyPixels(saved.project)
        saveCurrentBytes(current)
        try {
            document.replace(saved.project)
            val resulting = document.open().document
            check(resulting.project == saved.project && resulting.revision > current.revision) {
                "Restored project could not be verified"
            }
            return resulting
        } catch (error: Exception) {
            throw RecoveryCommittedException(
                "Restoration started but could not be verified. Reopen the project to inspect it; " +
                    "both prior versions remain in recovery.",
                error,
            )
        }
    }

    private fun requireCompatible(current: EditorProject, recovered: EditorProject) {
        require(current.id == directory.name && recovered.id == current.id) {
            "Recovery item belongs to another project"
        }
        require(current.kind == ProjectKind.PHOTO && recovered.kind == ProjectKind.PHOTO) {
            "Only photo history can be restored here"
        }
        require(recovered.assets == current.assets) {
            "Recovery item refers to different source assets"
        }
        recovered.assets.forEach { asset ->
            val file = File(directory, asset.relativePath)
            require(file.canonicalFile.toPath().startsWith(directory.canonicalFile.toPath())) {
                "Recovery asset escapes project storage"
            }
            require(file.isFile && !Files.isSymbolicLink(file.toPath())) {
                "Recovery source asset is missing or unsafe"
            }
        }
    }

    private fun saveCurrentBytes(current: StoredDocument) {
        check(recovery.isDirectory || recovery.mkdirs()) { "Cannot create recovery storage" }
        val snapshot = File(recovery, "restore-before-r${current.revision}-${UUID.randomUUID()}")
        check(snapshot.mkdir()) { "Cannot preserve the current project" }
        val paths =
            listOf("project.json", ProjectDocumentFiles.CHECKPOINT, ProjectDocumentFiles.JOURNAL)
        paths.forEach { name ->
            val source = File(directory, name)
            if (source.isFile) {
                require(!Files.isSymbolicLink(source.toPath())) { "Unsafe project file: $name" }
                check(source.length() <= MAX_HISTORY_BYTES) { "History is too large to preserve" }
                val content = source.readBytes()
                check(content.size <= MAX_HISTORY_BYTES) { "History is too large to preserve" }
                files.write(File(snapshot, name), content)
            }
        }
        val checkpoint = ProjectCheckpoint(current.revision, current.project)
        files.write(
            File(snapshot, "current-document.json"),
            ProjectDocumentCodec.encode(checkpoint).encodeToByteArray(),
        )
    }

    private fun decode(bytes: ByteArray): ProjectCheckpoint {
        val text = bytes.decodeToString(throwOnInvalidSequence = true)
        val read = ProjectDocumentCodec.read(text)
        require(read is DocumentRead.Opened && read.migratedFrom == null) {
            "Recovery item is not a valid schema-2 document"
        }
        return read.checkpoint
    }

    private fun readBounded(file: File): ByteArray {
        require(file.length() in 1..DocumentSchema.MAX_DOCUMENT_BYTES.toLong()) {
            "Recovery item exceeds document limit"
        }
        return file.readBytes().also {
            require(it.size in 1..DocumentSchema.MAX_DOCUMENT_BYTES) {
                "Recovery item changed while reading"
            }
        }
    }

    private fun isRegularChild(file: File): Boolean =
        file.isFile &&
            !Files.isSymbolicLink(file.toPath()) &&
            file.canonicalFile.parentFile == recovery.canonicalFile

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    companion object {
        private val RECOVERED_NAME = Regex("\\d{8}T\\d{6}Z(?:-\\d+)?-newer-history-r\\d+\\.json")
        private const val MAX_VISIBLE = 32
        private const val MAX_HISTORY_BYTES = 4 * 1024 * 1024
    }
}

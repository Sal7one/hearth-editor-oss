package com.sal7one.heartheditor

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.AtomicFile
import java.io.File
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*

/** Library identity only. Craft's native files contain every editable property and history. */
internal data class CraftProject(
    val id: String,
    val title: String,
    val photo: Boolean,
    val updated: Long,
)

/** Files are never repaired, rewritten, or removed when these incidents are discovered. */
internal enum class CraftProjectIncidentKind {
    LIBRARY_UNREADABLE,
    UNSAFE_DIRECTORY,
    INVALID_DIRECTORY,
    INTERRUPTED_METADATA_WRITE,
    MISSING_METADATA,
    CORRUPT_METADATA,
    UNSUPPORTED_METADATA,
    INCOMPLETE_IMPORT,
    MISSING_DOCUMENT,
    EMPTY_DOCUMENT,
    UNSAFE_DOCUMENT,
}

internal data class CraftProjectIncident(
    /** Stable for a particular project directory even when the reported problem changes. */
    val id: String,
    val directoryName: String,
    val title: String?,
    val kind: CraftProjectIncidentKind,
    val message: String,
)

internal data class CraftProjectScan(
    val projects: List<CraftProject>,
    val incidents: List<CraftProjectIncident>,
)

internal class CraftProjectStore(private val context: Context) {
    private val paths = CraftProjectPaths(File(context.filesDir, "craft-projects"))
    private val metadataLock = Any()

    fun directory(id: String): File {
        return paths.project(id)
    }

    fun exportDirectory(id: String): File = paths.exports(id)

    fun list(): List<CraftProject> = scan().projects

    /**
     * Inspect without repairing: AtomicFile.openRead can rename/delete recovery files, so this
     * deliberately reads the base file directly and reports any interrupted atomic write. Native
     * decoding still happens when the user opens a project; this is not a full integrity check of
     * its contents.
     */
    fun scan(): CraftProjectScan =
        synchronized(metadataLock) {
            val projects = mutableListOf<CraftProject>()
            val incidents = mutableListOf<CraftProjectIncident>()
            val folders = runCatching { paths.root().listFiles() }.getOrNull()
            if (folders == null) {
                return@synchronized CraftProjectScan(
                    emptyList(),
                    listOf(
                        CraftProjectIncident(
                            "craft-library",
                            "",
                            null,
                            CraftProjectIncidentKind.LIBRARY_UNREADABLE,
                            "The project library cannot be read. Its files were not changed.",
                        )
                    ),
                )
            }
            folders
                .filter { it.isDirectory || Files.isSymbolicLink(it.toPath()) }
                .forEach { folder ->
                    fun issue(
                        kind: CraftProjectIncidentKind,
                        message: String,
                        title: String? = null,
                    ) {
                        incidents +=
                            CraftProjectIncident(
                                "craft:${folder.name}",
                                folder.name,
                                title,
                                kind,
                                message,
                            )
                    }
                    if (Files.isSymbolicLink(folder.toPath())) {
                        issue(
                            CraftProjectIncidentKind.UNSAFE_DIRECTORY,
                            "This project folder is a symbolic link. Its files were not changed.",
                        )
                        return@forEach
                    }
                    if (!validId(folder.name)) {
                        issue(
                            CraftProjectIncidentKind.INVALID_DIRECTORY,
                            "This project folder has an invalid ID. Its files are preserved.",
                        )
                        return@forEach
                    }
                    val metadata = File(folder, "library.json")
                    if (Files.isSymbolicLink(metadata.toPath())) {
                        issue(
                            CraftProjectIncidentKind.CORRUPT_METADATA,
                            "This project library record is a symbolic link. Its files were not changed.",
                        )
                        return@forEach
                    }
                    if (
                        File(folder, "library.json.new").exists() ||
                            File(folder, "library.json.bak").exists()
                    ) {
                        issue(
                            CraftProjectIncidentKind.INTERRUPTED_METADATA_WRITE,
                            "A project metadata write was interrupted. All versions are preserved.",
                        )
                        return@forEach
                    }
                    if (!metadata.isFile) {
                        issue(
                            CraftProjectIncidentKind.MISSING_METADATA,
                            "This project has no readable library record. Its files are preserved.",
                        )
                        return@forEach
                    }
                    // Keep a corrupt or unexpectedly large record discoverable without reading
                    // unbounded data.
                    val record =
                        runCatching {
                                require(metadata.length() in 1L..65_536L)
                                Json.parseToJsonElement(metadata.readText()).jsonObject
                            }
                            .getOrNull()
                    if (record == null) {
                        issue(
                            CraftProjectIncidentKind.CORRUPT_METADATA,
                            "The project library record cannot be read. Its files are preserved.",
                        )
                        return@forEach
                    }
                    val versionValue = record["version"] as? JsonPrimitive
                    val version = versionValue?.takeUnless { it.isString }?.intOrNull
                    val stateValue = record["state"] as? JsonPrimitive
                    val state = stateValue?.takeIf { it.isString }?.contentOrNull
                    if (
                        (record.containsKey("version") && version == null) ||
                            (version != null && version != 1) ||
                            (record.containsKey("state") && state == null) ||
                            (state != null && state !in setOf("importing", "ready"))
                    ) {
                        issue(
                            CraftProjectIncidentKind.UNSUPPORTED_METADATA,
                            "This project uses an unsupported library record. Its files are preserved.",
                        )
                        return@forEach
                    }
                    val project =
                        runCatching {
                                val title = record.getValue("title").jsonPrimitive
                                val photo = record.getValue("photo").jsonPrimitive
                                val updated = record.getValue("updated").jsonPrimitive
                                require(title.isString && !photo.isString && !updated.isString)
                                CraftProject(
                                    folder.name,
                                    title.content,
                                    photo.boolean,
                                    updated.long,
                                )
                            }
                            .getOrNull()
                    if (project == null) {
                        issue(
                            CraftProjectIncidentKind.CORRUPT_METADATA,
                            "The project library record is incomplete. Its files are preserved.",
                        )
                        return@forEach
                    }
                    if (state == "importing") {
                        issue(
                            CraftProjectIncidentKind.INCOMPLETE_IMPORT,
                            "Import did not finish. The source and any created project files are preserved.",
                            project.title,
                        )
                        return@forEach
                    }
                    val document =
                        File(folder, if (project.photo) "document.pcraft" else "project.fcproj")
                    if (Files.isSymbolicLink(document.toPath())) {
                        issue(
                            CraftProjectIncidentKind.UNSAFE_DOCUMENT,
                            "The native project document is a symbolic link. Its files were not changed.",
                            project.title,
                        )
                        return@forEach
                    }
                    if (!document.isFile) {
                        issue(
                            CraftProjectIncidentKind.MISSING_DOCUMENT,
                            "The native project document is missing or inaccessible. Other files are preserved.",
                            project.title,
                        )
                        return@forEach
                    }
                    if (document.length() == 0L) {
                        issue(
                            CraftProjectIncidentKind.EMPTY_DOCUMENT,
                            "The native project document is empty. Other files are preserved.",
                            project.title,
                        )
                        return@forEach
                    }
                    projects += project
                }
            CraftProjectScan(
                projects.sortedByDescending { it.updated },
                incidents.sortedBy { it.directoryName },
            )
        }

    /** Make a new project discoverable before copying media or asking an engine to open it. */
    fun beginImport(project: CraftProject) =
        synchronized(metadataLock) {
            val folder = directory(project.id)
            check(!Files.isSymbolicLink(folder.toPath()) && folder.listFiles()?.isEmpty() == true) {
                "Project folder is not empty or cannot be read; existing files were preserved"
            }
            writeMetadata(project, "importing")
        }

    fun save(project: CraftProject) =
        synchronized(metadataLock) {
            val folder = directory(project.id)
            val document = File(folder, if (project.photo) "document.pcraft" else "project.fcproj")
            check(
                !Files.isSymbolicLink(folder.toPath()) &&
                    !Files.isSymbolicLink(document.toPath()) &&
                    document.isFile &&
                    document.length() > 0L
            ) {
                "The native document is not ready; project files were preserved"
            }
            writeMetadata(project, "ready")
        }

    /** Called on IO after the active video session has committed its current revision. */
    suspend fun stageEditedCopy(
        project: CraftProject,
        title: String,
        operationJson: String,
    ): CraftEditedCopy =
        CraftEditedCopy.stage(directory(project.id), project, title, operationJson)

    /** The staged directory stays outside the project scan until every file is ready. */
    fun publishEditedCopy(pending: CraftEditedCopy): CraftProject =
        synchronized(metadataLock) {
            pending.publish(paths.root()) { folder, project ->
                writeMetadata(project, "ready", folder)
            }
        }

    private fun writeMetadata(
        project: CraftProject,
        state: String,
        folder: File = directory(project.id),
    ) =
        synchronized(metadataLock) {
            check(
                !Files.isSymbolicLink(folder.toPath()) &&
                    !Files.isSymbolicLink(File(folder, "library.json").toPath())
            ) {
                "Project metadata is a symbolic link; existing files were preserved"
            }
            check(
                !File(folder, "library.json.new").exists() &&
                    !File(folder, "library.json.bak").exists()
            ) {
                "Project metadata needs recovery; existing files were preserved"
            }
            val bytes =
                buildJsonObject {
                        put("version", 1)
                        put("state", state)
                        put("title", project.title)
                        put("photo", project.photo)
                        put("updated", project.updated)
                    }
                    .toString()
                    .toByteArray()
            val atomic = AtomicFile(File(folder, "library.json"))
            val output = atomic.startWrite()
            try {
                output.write(bytes)
                atomic.finishWrite(output)
            } catch (e: Exception) {
                atomic.failWrite(output)
                throw e
            }
        }

    private fun validId(id: String) =
        runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)

    fun title(uri: Uri): String =
        runCatching {
                context.contentResolver
                    .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
            }
            .getOrNull() ?: "Imported media"

    /** Only this request's incomplete, unpublished directory is eligible for cancellation. */
    fun discardDemoImport(project: CraftProject, copies: List<File>) = synchronized(metadataLock) {
        val root = directory(project.id)
        val record = File(root, "library.json")
        if (project.photo || !record.isFile || Files.isSymbolicLink(record.toPath()) ||
            File(root, "project.fcproj").exists()) return@synchronized
        val metadata = Json.parseToJsonElement(record.readText()).jsonObject
        if (metadata["state"]?.jsonPrimitive?.content != "importing" ||
            metadata["updated"]?.jsonPrimitive?.longOrNull != project.updated) return@synchronized
        // No link traversal and no recursive deletion of unknown content.
        val assets = File(root, "assets")
        if (!Files.isSymbolicLink(assets.toPath())) {
            copies.filter { it.parentFile == assets && it.isFile && !Files.isSymbolicLink(it.toPath()) }
                .forEach { it.delete() }
            assets.delete()
        }
        File(root, "director.png").delete()
        if (root.listFiles()?.singleOrNull() == record) {
            record.delete()
            root.delete()
        }
        Unit
    }

    /** An editable project keeps its own copy across app and asset upgrades. */
    fun copyDemoMusic(project: CraftProject): File {
        require(!project.photo)
        val target = File(paths.assets(project.id), "daybreak.wav")
        context.assets.open("brag/daybreak.wav").use { input ->
            Files.newOutputStream(target.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { output ->
                try {
                    input.copyTo(output)
                } catch (failure: Exception) {
                    target.delete()
                    throw failure
                }
            }
        }
        return target
    }

    suspend fun copy(uri: Uri, project: CraftProject, remaining: Long = Long.MAX_VALUE): File {
        val directory = paths.assets(project.id)
        val extension =
            title(uri).substringAfterLast('.', "").lowercase().takeIf {
                it.matches(Regex("[a-z0-9]{1,12}"))
            }
        val target =
            File(directory, UUID.randomUUID().toString() + extension?.let { ".$it" }.orEmpty())
        val partial = File(directory, target.name + ".partial")
        var created = false
        try {
            requireNotNull(context.contentResolver.openInputStream(uri)) {
                    "The provider could not open this file"
                }
                .use { input ->
                    FileChannel.open(
                            partial.toPath(),
                            StandardOpenOption.CREATE_NEW,
                            StandardOpenOption.WRITE,
                            LinkOption.NOFOLLOW_LINKS,
                        ).use { channel ->
                        created = true
                        val output = Channels.newOutputStream(channel)
                        val buffer = ByteArray(64 * 1024)
                        var count = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val size = input.read(buffer)
                            if (size < 0) break
                            count += size
                            val limit =
                                if (project.photo) 64L * 1024 * 1024 else 16L * 1024 * 1024 * 1024
                            require(count <= remaining) { "Demo media is limited to 2 GiB in total." }
                            require(count <= limit) {
                                if (project.photo) "Photo imports are limited to 64 MiB"
                                else "The file exceeds the 16 GiB import limit"
                            }
                            output.write(buffer, 0, size)
                        }
                        require(count > 0) { "The selected file is empty" }
                        channel.force(true)
                    }
                }
            if (project.photo) {
                val bounds =
                    android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(partial.absolutePath, bounds)
                if (bounds.outWidth > 0 && bounds.outHeight > 0)
                    require(bounds.outWidth.toLong() * bounds.outHeight <= 64L * 1024 * 1024) {
                        "The photo exceeds the 64 megapixel preview limit"
                    }
            }
            Files.move(partial.toPath(), target.toPath())
            return target
        } finally {
            if (created) partial.delete()
        }
    }
}

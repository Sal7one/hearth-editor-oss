package com.sal7one.heartheditor

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.AtomicFile
import dev.hearth.editor.core.AddAudioClip
import dev.hearth.editor.core.AddStillClip
import dev.hearth.editor.core.AddVideoClip
import dev.hearth.editor.core.AssetKind
import dev.hearth.editor.core.DocumentCommand
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.PhotoLinkRef
import dev.hearth.editor.core.ProjectAsset
import dev.hearth.editor.core.ProjectKind
import dev.hearth.editor.core.RecordVideoEdit
import dev.hearth.editor.core.ReplaceStillAsset
import dev.hearth.editor.core.TimelineClip
import dev.hearth.editor.core.TimelineSequence
import dev.hearth.editor.core.TimelineTrack
import dev.hearth.editor.core.TrackKind
import dev.hearth.editor.core.timelineSequencePlan
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID

internal class ProjectStore(
    private val context: Context,
    private val photoByteLimit: Long = PHOTO_IMPORT_MAX_BYTES,
    private val videoByteLimit: Long = VIDEO_IMPORT_MAX_BYTES,
    private val bundlesEnabled: Boolean = BuildConfig.PROJECT_BUNDLE_AVAILABLE,
) {
    init {
        require(photoByteLimit in 1..PHOTO_IMPORT_MAX_BYTES)
        require(videoByteLimit in 1..VIDEO_IMPORT_MAX_BYTES)
    }

    private val root = LegacyWriterOwnership.withWriter { File(context.filesDir, "projects").apply { mkdirs() } }
    private val bundles =
        LegacyWriterOwnership.withWriter { ProjectBundleImport(context, root).also {
            synchronized(documentLock) {
                if (!stagingCleared) {
                    it.clearAbandonedStaging()
                    stagingCleared = true
                }
            }
        } }

    fun list(): List<EditorProject> = scan().projects

    /** One damaged document cannot hide the rest of the user's library. */
    fun scan(): ProjectScan = LegacyWriterOwnership.withWriter {
        val projects = mutableListOf<EditorProject>()
        val issues = mutableListOf<ProjectLoadIssue>()
        root
            .listFiles()
            .orEmpty()
            .filter { it.isDirectory }
            .sortedByDescending { File(it, "project.json").lastModified() }
            .forEach { directory ->
                try {
                    projects += load(directory.name)
                } catch (error: Exception) {
                    issues += ProjectLoadIssue(directory.name, error.message ?: error.toString())
                }
            }
        return@withWriter ProjectScan(projects, issues)
    }

    private fun projectDirectory(id: String): File {
        require(id.matches(Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")))
        return File(root, id).canonicalFile.also {
            require(it.parentFile == root.canonicalFile && it.name == id) {
                "Project directory escapes library storage"
            }
        }
    }

    fun load(id: String): EditorProject = open(id).project

    /** Reconciles project.json with this build's checkpoint/journal; see ProjectDocumentFiles. */
    fun open(id: String): StoredDocument =
        LegacyWriterOwnership.withWriter { synchronized(documentLock) {
            val opened = documents(id).open()
            notices += opened.notices
            opened.document.also {
                check(it.project.id == id) {
                    "Project identity does not match its storage directory"
                }
            }
        } }

    /** Whole-document save for new projects and fixtures; edits go through [commit]. */
    fun save(project: EditorProject): Unit = LegacyWriterOwnership.withWriter {
        project.validate()
        val directory = projectDirectory(project.id).apply { mkdirs() }
        synchronized(documentLock) {
            notices += ProjectDocumentFiles(directory, AndroidAtomicFiles).replace(project)
        }
    }

    /**
     * Commits [command] if [base] (and [expectedRevision], when given) is still the committed
     * document. Throws [ProjectChangedException] when it is stale; nothing is written then.
     */
    fun commit(
        base: EditorProject,
        command: DocumentCommand,
        expectedRevision: Long? = null,
    ): StoredDocument =
        LegacyWriterOwnership.withWriter { synchronized(documentLock) {
            val result = documents(base.id).commit(base, expectedRevision, command)
            notices += result.notices
            result.document
        } }

    /** Reconciliation messages the user has not seen yet, oldest first. */
    fun drainNotices(): List<String> =
        synchronized(documentLock) { notices.toList().also { notices.clear() } }

    /** Reviewable snapshots preserved after an older build changed the schema-1 mirror. */
    fun recoveryVersions(id: String): List<RecoveryVersion> =
        LegacyWriterOwnership.withWriter { synchronized(documentLock) {
            ProjectRecoveryFiles(projectDirectory(id), AndroidAtomicFiles).list()
        } }

    fun recoveryVersions(projects: List<EditorProject>): List<RecoveryVersion> =
        LegacyWriterOwnership.withWriter { synchronized(documentLock) {
            projects.flatMap { project ->
                runCatching {
                        ProjectRecoveryFiles(projectDirectory(project.id), AndroidAtomicFiles)
                            .list()
                    }
                    .getOrDefault(emptyList())
            }
        } }

    /** A restore is a new revision. The saved source must still render before any bytes change. */
    fun restoreRecovery(review: RecoveryVersion): StoredDocument =
        LegacyWriterOwnership.withWriter { synchronized(documentLock) {
            ProjectRecoveryFiles(projectDirectory(review.projectId), AndroidAtomicFiles).restore(
                review
            ) { candidate ->
                PhotoPipeline(this).render(candidate).recycle()
            }
        } }

    private fun documents(id: String) =
        ProjectDocumentFiles(projectDirectory(id), AndroidAtomicFiles)

    fun assetFile(project: EditorProject, asset: ProjectAsset): File {
        require(asset in project.assets) { "Asset does not belong to this project" }
        val directory = projectDirectory(project.id)
        return File(directory, asset.relativePath).canonicalFile.also {
            require(it.toPath().startsWith(directory.toPath())) { "Asset escapes project storage" }
        }
    }

    /**
     * Copies a second local video into this project's private storage and inserts its complete
     * measured range at [index]. The timeline and undo state commit together; an unsuccessful copy,
     * probe or revision check cannot leave a new clip in the document.
     */
    fun importVideoClip(
        project: EditorProject,
        uri: Uri,
        index: Int,
        progress: (Long) -> Unit = {},
    ): StoredDocument = LegacyWriterOwnership.withWriter {
        val sequence = project.timelineSequencePlan()
        require(index in 0..sequence.clips.size) { "The insertion position changed" }
        require(sequence.clips.size < TimelineSequence.MAX_CLIPS) {
            "The timeline already has ${TimelineSequence.MAX_CLIPS} clips"
        }
        val directory = projectDirectory(project.id)
        val assets = File(directory, "assets")
        check(assets.isDirectory) { "Cannot find this project's storage" }
        val id = "video-${UUID.randomUUID()}"
        val partial = File(assets, ".$id.partial")
        val target = File(assets, id)
        check(partial.createNewFile()) { "Cannot create video storage" }
        var commitAttempted = false
        try {
            val info = queryProviderInfo(uri)
            check(info.declaredBytes == null || info.declaredBytes <= videoByteLimit) {
                "Selected video exceeds the import size limit"
            }
            checkImportSpace(directory, info.declaredBytes)
            context.contentResolver.openInputStream(uri).use { input ->
                checkNotNull(input) { "Cannot open the selected video" }
                partial.outputStream().use { output ->
                    copyBoundedMedia(
                        input,
                        output,
                        videoByteLimit,
                        { checkImportSpace(directory) },
                        progress,
                    )
                    output.flush()
                    output.fd.sync()
                }
            }
            check(partial.length() > 0) { "Selected video is empty" }
            val durationUs = validateVideo(partial)
            require(durationUs <= TimelineSequence.MAX_DURATION_US - sequence.durationUs) {
                "Adding this video would make the timeline longer than 600 seconds"
            }
            progress(partial.length())
            check(!target.exists() && partial.renameTo(target)) {
                "Cannot store the selected video"
            }
            val name =
                (info.displayName ?: "Video")
                    .filterNot { it < ' ' || it == '\u007f' }
                    .take(200)
                    .ifBlank { "Video" }
            val asset = ProjectAsset(id, AssetKind.VIDEO, "assets/$id", name)
            commitAttempted = true
            return@withWriter commit(
                project,
                RecordVideoEdit(
                    AddVideoClip(asset, "v-${id.takeLast(12)}", index, 0, durationUs, durationUs)
                ),
            )
        } catch (error: Throwable) {
            partial.delete()
            if (!commitAttempted) target.delete()
            throw error
        }
    }

    /**
     * Copies one local audio file into [project]'s own storage and commits it as the A1 clip at
     * timeline [startUs] through the revision-checked journal. Only an audio file with a readable
     * duration is accepted. A copy is retained if a commit's outcome is uncertain.
     */
    fun importAudioClip(
        project: EditorProject,
        uri: Uri,
        startUs: Long,
        progress: (Long) -> Unit = {},
    ): StoredDocument = LegacyWriterOwnership.withWriter {
        val directory = projectDirectory(project.id)
        val id = "audio-${UUID.randomUUID()}"
        val relativePath = "assets/$id"
        val assets = File(directory, "assets")
        check(assets.isDirectory) { "Cannot find this project's storage" }
        val partial = File(assets, ".$id.partial")
        val target = File(directory, relativePath)
        var commitAttempted = false
        try {
            val info = queryProviderInfo(uri)
            check(info.declaredBytes == null || info.declaredBytes <= AUDIO_IMPORT_MAX_BYTES) {
                "Selected audio exceeds the import size limit"
            }
            checkImportSpace(directory, info.declaredBytes)
            context.contentResolver.openInputStream(uri).use { input ->
                checkNotNull(input) { "Cannot open the selected file" }
                partial.outputStream().use { output ->
                    copyBoundedMedia(
                        input,
                        output,
                        AUDIO_IMPORT_MAX_BYTES,
                        { checkImportSpace(directory) },
                        progress,
                    )
                }
            }
            check(partial.length() > 0) { "Selected file is empty" }
            val durationUs = audioDurationUs(partial)
            check(partial.renameTo(target)) { "Cannot store the selected audio" }
            val name =
                (info.displayName ?: "Audio")
                    .filterNot { it < ' ' || it == '\u007f' }
                    .take(200)
                    .ifBlank {
                        "Audio"
                    }
            val asset = ProjectAsset(id, AssetKind.AUDIO, relativePath, name)
            val command =
                AddAudioClip(asset, "a1-${id.takeLast(12)}", startUs, 0, durationUs, durationUs)
            commitAttempted = true
            return@withWriter commit(project, RecordVideoEdit(command))
        } catch (error: Throwable) {
            partial.delete()
            if (!commitAttempted) target.delete()
            throw error
        }
    }

    /**
     * Copies one local photo into [project]'s storage and commits it as a held still at V1 position
     * [index] through the revision-checked journal, with the same byte and 12 MP bounds as a photo
     * import. A copy is retained if a commit's outcome is uncertain.
     */
    fun importStillImage(
        project: EditorProject,
        uri: Uri,
        index: Int,
        progress: (Long) -> Unit = {},
    ): StoredDocument = LegacyWriterOwnership.withWriter {
        val directory = projectDirectory(project.id)
        val assets = File(directory, "assets")
        check(assets.isDirectory) { "Cannot find this project's storage" }
        val id = "still-${UUID.randomUUID()}"
        val target = File(assets, id)
        // createNewFile is atomic: the copy never overwrites an existing project file.
        check(target.createNewFile()) { "Cannot create photo storage" }
        var commitAttempted = false
        try {
            val info = queryProviderInfo(uri)
            check(info.declaredBytes == null || info.declaredBytes <= photoByteLimit) {
                "Selected photo exceeds the import size limit"
            }
            checkImportSpace(directory, info.declaredBytes)
            context.contentResolver.openInputStream(uri).use { input ->
                checkNotNull(input) { "Cannot open the selected photo" }
                target.outputStream().use { output ->
                    copyBoundedMedia(
                        input,
                        output,
                        photoByteLimit,
                        { checkImportSpace(directory) },
                        progress,
                    )
                }
            }
            check(target.length() > 0) { "Selected photo is empty" }
            validatePhoto(
                target,
                photoBounds(target),
                "Photo exceeds the current 12 MP limit; no still was added",
            )
            val asset =
                ProjectAsset(
                    id,
                    AssetKind.PHOTO,
                    "assets/$id",
                    if (info.displayName.isNullOrBlank()) "Photo"
                    else layerImageName(info.displayName),
                )
            val command =
                AddStillClip(
                    asset,
                    "s-${id.takeLast(12)}",
                    index,
                    TimelineSequence.DEFAULT_STILL_US,
                )
            commitAttempted = true
            return@withWriter commit(project, RecordVideoEdit(command))
        } catch (error: Throwable) {
            if (!commitAttempted) target.delete()
            throw error
        }
    }

    /** Writes a rendered still into [directory]'s assets, checked like a photo import. */
    private fun writeStill(directory: File, png: ByteArray): String {
        val assets = File(directory, "assets")
        check(assets.isDirectory) { "Cannot find this project's storage" }
        val id = "still-${UUID.randomUUID()}"
        val target = File(assets, id)
        check(target.createNewFile()) { "Cannot create photo storage" }
        try {
            require(png.isNotEmpty() && png.size <= photoByteLimit) {
                "The rendered photo is too large"
            }
            checkImportSpace(directory, png.size.toLong())
            target.writeBytes(png)
            validatePhoto(
                target,
                photoBounds(target),
                "Photo exceeds the current 12 MP limit; no still was added",
            )
            return id
        } catch (error: Throwable) {
            target.delete()
            throw error
        }
    }

    /**
     * P06: adds a rendered photo ([png]) as a held still at the end of video [project]'s V1 through
     * the revision-checked journal. [link] keeps the photo project it came from.
     */
    fun addStillPng(
        project: EditorProject,
        png: ByteArray,
        displayName: String,
        link: PhotoLinkRef?,
    ): StoredDocument = LegacyWriterOwnership.withWriter {
        val directory = projectDirectory(project.id)
        val id = writeStill(directory, png)
        var commitAttempted = false
        try {
            val asset = ProjectAsset(id, AssetKind.PHOTO, "assets/$id", displayName, link)
            val index = project.timelineSequencePlan().clips.size
            commitAttempted = true
            return@withWriter commit(
                project,
                RecordVideoEdit(
                    AddStillClip(
                        asset,
                        "s-${id.takeLast(12)}",
                        index,
                        TimelineSequence.DEFAULT_STILL_US,
                    )
                ),
            )
        } catch (error: Throwable) {
            if (!commitAttempted) File(directory, "assets/$id").delete()
            throw error
        }
    }

    /** Replaces a linked still only while its rendered source remains the current photo. */
    fun replaceStillPng(
        project: EditorProject,
        clipId: String,
        fromAssetId: String,
        png: ByteArray,
        displayName: String,
        expectedPhoto: EditorProject,
        link: PhotoLinkRef,
    ): StoredDocument = LegacyWriterOwnership.withWriter {
        require(expectedPhoto.kind == ProjectKind.PHOTO && link.photoProjectId == expectedPhoto.id)
        require(link.photoRevision == ProjectRevision.of(expectedPhoto))
        val directory = projectDirectory(project.id)
        val id = writeStill(directory, png)
        var commitAttempted = false
        try {
            val asset = ProjectAsset(id, AssetKind.PHOTO, "assets/$id", displayName, link)
            // The process lock covers source validation and target commit together. The rendered
            // bytes were prepared outside the lock, so a changed source must be rendered again.
            synchronized(documentLock) {
                if (open(expectedPhoto.id).project != expectedPhoto)
                    throw ProjectChangedException("The source photo changed; update the still again")
                // A failed append or fsync can leave an uncertain durable journal record. Never
                // remove an asset that a later recovery might find referenced by that record.
                commitAttempted = true
                commit(project, RecordVideoEdit(ReplaceStillAsset(clipId, fromAssetId, asset)))
            }
        } catch (error: Throwable) {
            if (!commitAttempted) File(directory, "assets/$id").delete()
            throw error
        }
    }

    /** P06 "New video": a video project whose V1 is this one still (rendered on a 16:9 canvas). */
    fun createVideoFromStill(
        title: String,
        png: ByteArray,
        displayName: String,
        link: PhotoLinkRef?,
    ): EditorProject = LegacyWriterOwnership.withWriter {
        val id = UUID.randomUUID().toString()
        val directory = File(root, id)
        // mkdir is atomic: a collision never gives this project ownership of another one.
        check(directory.mkdir()) { "Cannot create project storage" }
        var saveAttempted = false
        try {
            check(File(directory, "assets").mkdir()) { "Cannot create asset storage" }
            val stillId = writeStill(directory, png)
            val asset = ProjectAsset(stillId, AssetKind.PHOTO, "assets/$stillId", displayName, link)
            val project =
                EditorProject(
                        id = id,
                        title = title,
                        kind = ProjectKind.VIDEO,
                        assets = listOf(asset),
                        tracks =
                            listOf(
                                TimelineTrack(
                                    "v1",
                                    TrackKind.VIDEO,
                                    listOf(
                                        TimelineClip(
                                            "s-${stillId.takeLast(12)}",
                                            stillId,
                                            0,
                                            0,
                                            TimelineSequence.DEFAULT_STILL_US,
                                        )
                                    ),
                                )
                            ),
                    )
                    .validate()
            project.timelineSequencePlan()
            saveAttempted = true
            save(project)
            return@withWriter project
        } catch (error: Throwable) {
            if (!saveAttempted) directory.deleteRecursively()
            throw error
        }
    }

    private fun audioDurationUs(file: File): Long {
        val retriever = MediaMetadataRetriever()
        try {
            try {
                retriever.setDataSource(file.absolutePath)
            } catch (error: RuntimeException) {
                throw IllegalArgumentException("The selected file is not readable audio", error)
            }
            check(
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            ) {
                "The selected file has no audio track"
            }
            val millis =
                retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()
            check(millis != null && millis in 1..Long.MAX_VALUE / 1000L) {
                "Cannot read the selected audio's duration"
            }
            return millis * 1000L
        } finally {
            retriever.release()
        }
    }

    fun import(uri: Uri, kind: ProjectKind? = null, progress: (Long) -> Unit = {}): EditorProject = LegacyWriterOwnership.withWriter {
        // A .hearthproj is staged and validated outside the library before it becomes a project.
        if (kind == null && bundlesEnabled && bundles.looksLikeBundle(uri))
            return@withWriter bundles.import(uri, { checkImportSpace(it) }, progress)
        val id = UUID.randomUUID().toString()
        val directory = File(root, id)
        val assets = File(directory, "assets")
        // mkdir is atomic: a collision never gives this import ownership of another project.
        check(directory.mkdir()) { "Cannot create project storage" }
        val destination = File(assets, "original")
        var saveAttempted = false
        try {
            check(assets.mkdir()) { "Cannot create asset storage" }
            val providerInfo = queryProviderInfo(uri)
            val maxBytes = if (kind == ProjectKind.PHOTO) photoByteLimit else videoByteLimit
            check(providerInfo.declaredBytes == null || providerInfo.declaredBytes <= maxBytes) {
                "Selected file exceeds the import size limit"
            }
            checkImportSpace(directory, providerInfo.declaredBytes)
            context.contentResolver.openInputStream(uri).use { input ->
                checkNotNull(input) { "Cannot open the selected file" }
                destination.outputStream().use { output ->
                    copyBoundedMedia(
                        input,
                        output,
                        maxBytes,
                        { checkImportSpace(directory) },
                        progress,
                    )
                }
            }
            check(destination.length() > 0) { "Selected file is empty" }
            val photoBounds = photoBounds(destination)
            val actualKind =
                kind ?: if (photoBounds != null) ProjectKind.PHOTO else ProjectKind.VIDEO
            val durationUs =
                when (actualKind) {
                    ProjectKind.PHOTO -> {
                        check(destination.length() <= photoByteLimit) {
                            "Photo exceeds the import size limit; no project was created"
                        }
                        validatePhoto(destination, photoBounds)
                        null
                    }
                    ProjectKind.VIDEO ->
                        if (kind == null)
                            try {
                                validateVideo(destination)
                            } catch (error: IllegalArgumentException) {
                                throw IllegalArgumentException(
                                    "Selected file is not a decodable photo or video",
                                    error,
                                )
                            }
                        else validateVideo(destination)
                }
            val displayName =
                providerInfo.displayName
                    ?: if (actualKind == ProjectKind.PHOTO) "Photo" else "Video"
            val asset =
                ProjectAsset(
                    "source",
                    if (actualKind == ProjectKind.PHOTO) AssetKind.PHOTO else AssetKind.VIDEO,
                    "assets/original",
                    displayName,
                )
            val videoClips =
                if (durationUs != null && durationUs > 0)
                    listOf(TimelineClip("clip-1", asset.id, 0, 0, durationUs))
                else emptyList()
            val project =
                EditorProject(
                    id = id,
                    title = displayName.substringBeforeLast('.').ifBlank { displayName },
                    kind = actualKind,
                    assets = listOf(asset),
                    tracks =
                        if (actualKind == ProjectKind.VIDEO)
                            listOf(TimelineTrack("v1", TrackKind.VIDEO, videoClips))
                        else emptyList(),
                )
            saveAttempted = true
            save(project)
            return@withWriter project
        } catch (error: Throwable) {
            if (!saveAttempted) directory.deleteRecursively()
            throw error
        }
    }

    /**
     * Copies a picked local image into [project]'s `assets/` as a future layer image, with the same
     * byte, space and 12 MP bounds as a photo import. The returned asset is **not** in the document
     * until a caller commits `AddPhotoLayer`; otherwise call [discardPhotoLayerImage]. A partial
     * copy is removed on any failure.
     */
    fun importPhotoLayerImage(
        project: EditorProject,
        uri: Uri,
        progress: (Long) -> Unit = {},
    ): ProjectAsset = LegacyWriterOwnership.withWriter {
        require(project.kind == ProjectKind.PHOTO) { "Layers need a photo project" }
        val directory = projectDirectory(project.id)
        val assets = File(directory, "assets")
        check(assets.isDirectory) { "Cannot find this photo's image storage" }
        val id = "layer-${UUID.randomUUID()}"
        val destination = File(assets, id)
        // createNewFile is atomic: the copy never overwrites an existing project file.
        check(destination.createNewFile()) { "Cannot create layer image storage" }
        try {
            val providerInfo = queryProviderInfo(uri)
            check(
                providerInfo.declaredBytes == null || providerInfo.declaredBytes <= photoByteLimit
            ) {
                "Selected image exceeds the import size limit"
            }
            checkImportSpace(directory, providerInfo.declaredBytes)
            context.contentResolver.openInputStream(uri).use { input ->
                checkNotNull(input) { "Cannot open the selected image" }
                destination.outputStream().use { output ->
                    copyBoundedMedia(
                        input,
                        output,
                        photoByteLimit,
                        { checkImportSpace(directory) },
                        progress,
                    )
                }
            }
            check(destination.length() > 0) { "Selected image is empty" }
            validatePhoto(
                destination,
                photoBounds(destination),
                "Layer image exceeds the current 12 MP limit; no layer was added",
            )
            return@withWriter ProjectAsset(
                id,
                AssetKind.PHOTO,
                "assets/$id",
                layerImageName(providerInfo.displayName),
            )
        } catch (error: Throwable) {
            destination.delete()
            throw error
        }
    }

    /**
     * Deletes a copied layer image that the committed document does not reference, after a refused
     * or failed add. Anything the committed document names, or any state that cannot be read, is
     * kept.
     */
    fun discardPhotoLayerImage(projectId: String, asset: ProjectAsset): Unit = LegacyWriterOwnership.withWriter {
        require(asset.id.startsWith("layer-") && asset.relativePath == "assets/${asset.id}") {
            "Only a copied layer image can be discarded"
        }
        synchronized(documentLock) {
            val committed = runCatching { open(projectId).project }.getOrNull() ?: return@withWriter
            if (committed.assets.any { it.id == asset.id }) return@withWriter
            val directory = projectDirectory(projectId)
            val file = File(directory, asset.relativePath).canonicalFile
            if (file.toPath().startsWith(directory.toPath())) file.delete()
        }
    }

    /** Explicit editable-project intake never falls back to importing photo/video media. */
    fun importBundle(uri: Uri, progress: (Long) -> Unit = {}): EditorProject = LegacyWriterOwnership.withWriter {
        check(bundlesEnabled) { "Editable project files are unavailable in this build" }
        return@withWriter bundles.import(uri, { checkImportSpace(it) }, progress)
    }

    private fun queryProviderInfo(uri: Uri): ProviderInfo =
        runCatching {
                context.contentResolver
                    .query(
                        uri,
                        arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                        null,
                        null,
                        null,
                    )
                    ?.use { cursor ->
                        if (!cursor.moveToFirst()) return@use ProviderInfo(null, null)
                        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                        ProviderInfo(
                            if (nameIndex >= 0 && !cursor.isNull(nameIndex))
                                cursor.getString(nameIndex)?.take(200)?.takeIf { it.isNotBlank() }
                            else null,
                            if (sizeIndex >= 0 && !cursor.isNull(sizeIndex))
                                cursor.getLong(sizeIndex).takeIf { it >= 0 }
                            else null,
                        )
                    }
            }
            .getOrNull() ?: ProviderInfo(null, null)

    private fun checkImportSpace(directory: File, expectedBytes: Long? = null) {
        val free = directory.usableSpace
        // A zero reading means the filesystem did not report usable space. The bounded write
        // remains authoritative in that case, and provider/write errors still abort the import.
        if (free > 0) {
            check(free > IMPORT_FREE_SPACE_RESERVE_BYTES) { "Not enough space to import this file" }
            if (expectedBytes != null)
                check(expectedBytes <= free - IMPORT_FREE_SPACE_RESERVE_BYTES) {
                    "Not enough space to import this file"
                }
        }
    }

    private fun photoBounds(file: File): Pair<Int, Int>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        return if (bounds.outWidth > 0 && bounds.outHeight > 0) bounds.outWidth to bounds.outHeight
        else null
    }

    private fun validatePhoto(
        file: File,
        bounds: Pair<Int, Int>?,
        tooLarge: String = "Photo exceeds the current 12 MP limit; no project was created",
    ) {
        checkNotNull(bounds) { "Cannot decode selected photo" }
        check(bounds.first.toLong() * bounds.second <= 12_000_000L) { tooLarge }
        var sample = 1
        while (maxOf(bounds.first, bounds.second) / sample > 1024) sample *= 2
        val decoded =
            BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sample },
            )
        checkNotNull(decoded) { "Cannot decode selected photo pixels" }.recycle()
    }

    private fun validateVideo(file: File): Long {
        val retriever = MediaMetadataRetriever()
        try {
            try {
                retriever.setDataSource(file.absolutePath)
                val millis =
                    retriever
                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull()
                check(millis != null && millis in 1..Long.MAX_VALUE / 1000L) {
                    "Cannot read video duration from selected file"
                }
                checkNotNull(
                        retriever.getScaledFrameAtTime(
                            0,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                            160,
                            90,
                        )
                    ) {
                        "Cannot decode a video frame from selected file"
                    }
                    .recycle()
                return millis * 1000L
            } catch (error: IllegalArgumentException) {
                if (error.message?.startsWith("Cannot ") == true) throw error
                throw IllegalArgumentException("Cannot decode selected video", error)
            } catch (error: RuntimeException) {
                throw IllegalArgumentException("Cannot decode selected video", error)
            }
        } finally {
            retriever.release()
        }
    }

    private data class ProviderInfo(val displayName: String?, val declaredBytes: Long?)

    private val notices = mutableListOf<String>()

    private companion object {
        /** One writer per process: every ProjectStore instance shares the document files. */
        val documentLock = Any()

        /** Abandoned bundle staging is removed once per process, before any import can start. */
        var stagingCleared = false
    }
}

/** Android's AtomicFile, the same mechanism older Hearth builds use for project.json. */
internal object AndroidAtomicFiles : AtomicFiles {
    override fun read(file: File): ByteArray? =
        try {
            AtomicFile(file).readFully()
        } catch (missing: FileNotFoundException) {
            null
        }

    override fun write(file: File, bytes: ByteArray) {
        val atom = AtomicFile(file)
        val stream = atom.startWrite()
        try {
            stream.write(bytes)
            atom.finishWrite(stream)
        } catch (error: Throwable) {
            atom.failWrite(stream)
            throw error
        }
    }
}

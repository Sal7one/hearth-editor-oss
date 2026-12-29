package com.sal7one.heartheditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import dev.hearth.core.automation.PhotoFrame
import dev.hearth.editor.core.BundleAsset
import dev.hearth.editor.core.BundleDocument
import dev.hearth.editor.core.BundleFormatException
import dev.hearth.editor.core.BundleMedia
import dev.hearth.editor.core.BundlePayload
import dev.hearth.editor.core.BundlePreview
import dev.hearth.editor.core.BundleProject
import dev.hearth.editor.core.BundleProvenance
import dev.hearth.editor.core.BundleWriter
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.ProjectBundleCodec
import dev.hearth.editor.core.ProjectBundleFormat
import dev.hearth.editor.core.ProjectBundleManifest
import dev.hearth.editor.core.ProjectCheckpoint
import dev.hearth.editor.core.ProjectCodec
import dev.hearth.editor.core.ProjectDocumentCodec
import dev.hearth.editor.core.ProjectKind
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/** Pixel bounds and EXIF orientation as stored, before any rotation; what the manifest records. */
private fun probePhoto(file: File): BundleMedia {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0)
        throw BundleFormatException("An asset is not a decodable photo")
    val orientation =
        ExifInterface(file.absolutePath)
            .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            .takeIf { it in 1..8 } ?: 1
    return BundleMedia(bounds.outWidth, bounds.outHeight, orientation)
}

/** A bundle cannot publish a photo whose saved or redo history fails the real frame rules. */
internal fun validateImportedPhotoEdits(project: EditorProject, media: BundleMedia) {
    val source =
        if (media.orientation in setOf(5, 6, 7, 8)) PhotoFrame(media.height, media.width)
        else PhotoFrame(media.width, media.height)
    try {
        source.after(project.photoEdits + project.redoEdits.asReversed())
    } catch (error: IllegalArgumentException) {
        throw BundleFormatException("The photo's saved edits do not fit its source image")
    }
}

/**
 * Exports one frozen photo revision as `.hearthproj` format 1 (docs/portable-project-format.md
 * section 10). Synchronous: call on a worker. Nothing reaches [export]'s destination until the
 * finished archive has been re-read and validated by [ProjectBundleReader].
 */
internal class ProjectBundleExport(
    context: Context,
    private val store: ProjectStore,
    private val photo: PhotoPipeline,
) {
    private val context = context.applicationContext

    fun export(
        checkpoint: ProjectCheckpoint,
        destination: Uri,
        isCancelled: () -> Boolean = { false },
    ): Long {
        val project = checkpoint.project
        require(project.kind == ProjectKind.PHOTO) {
            "Only photo projects can be saved as editable projects yet"
        }
        val work = File(context.cacheDir, "project-bundles/${UUID.randomUUID()}")
        check(work.mkdirs()) { "Cannot prepare the project file" }
        try {
            val files = project.assets.associateWith { store.assetFile(project, it) }
            val digests =
                files.values.toSet().associateWith {
                    ProjectBundleWriter.digest(BundleSource.FromFile(it), isCancelled)
                }
            val payloads =
                files.values.toSet().map { file ->
                    val digest = digests.getValue(file)
                    val type =
                        ProjectBundleReader.sniff(file)
                            ?: error("This photo's file type cannot be saved in a project yet")
                    BundlePayload("assets/${digest.sha256}", digest.bytes, digest.sha256, type) to
                        file
                }
            val assets =
                project.assets.map { asset ->
                    val file = files.getValue(asset)
                    BundleAsset(
                        asset.id,
                        asset.kind,
                        "assets/${digests.getValue(file).sha256}",
                        probePhoto(file),
                    )
                }
            val rendered = photo.render(project, isCancelled)
            val merged: ByteArray
            val thumbnail: ByteArray
            val thumbnailSize: Pair<Int, Int>
            try {
                merged = png(rendered, isCancelled)
                val scale =
                    minOf(
                        1f,
                        ProjectBundleFormat.MAX_THUMBNAIL_EDGE.toFloat() /
                            maxOf(rendered.width, rendered.height),
                    )
                if (isCancelled())
                    throw java.util.concurrent.CancellationException("Project export cancelled")
                val small =
                    Bitmap.createScaledBitmap(
                        rendered,
                        (rendered.width * scale)
                            .toInt()
                            .coerceIn(1, ProjectBundleFormat.MAX_THUMBNAIL_EDGE),
                        (rendered.height * scale)
                            .toInt()
                            .coerceIn(1, ProjectBundleFormat.MAX_THUMBNAIL_EDGE),
                        true,
                    )
                thumbnail = png(small, isCancelled)
                thumbnailSize = small.width to small.height
                if (small !== rendered) small.recycle()
            } finally {
                rendered.recycle()
            }
            val renderedSize = checkNotNull(pngDimensions(merged))
            val document = ProjectDocumentCodec.encode(checkpoint).encodeToByteArray()
            val documentDigest =
                ProjectBundleWriter.digest(BundleSource.Bytes(document), isCancelled)
            val thumbnailDigest =
                ProjectBundleWriter.digest(BundleSource.Bytes(thumbnail), isCancelled)
            val mergedDigest = ProjectBundleWriter.digest(BundleSource.Bytes(merged), isCancelled)
            val manifest =
                ProjectBundleManifest(
                    format = ProjectBundleFormat.FORMAT,
                    formatVersion = ProjectBundleFormat.VERSION,
                    minReaderVersion = ProjectBundleFormat.VERSION,
                    writer = BundleWriter(BuildConfig.APPLICATION_ID, BuildConfig.VERSION_NAME),
                    project = BundleProject(project.id, checkpoint.revision, project.kind),
                    document =
                        BundleDocument(
                            ProjectBundleFormat.DOCUMENT,
                            2,
                            documentDigest.bytes,
                            documentDigest.sha256,
                        ),
                    requiredCapabilities = ProjectBundleCodec.requiredCapabilities(project),
                    optionalCapabilities = emptyList(),
                    payloads = payloads.map { it.first },
                    assets = assets,
                    previews =
                        listOf(
                            BundlePreview(
                                "thumbnail",
                                ProjectBundleFormat.THUMBNAIL,
                                thumbnailDigest.bytes,
                                thumbnailDigest.sha256,
                                thumbnailSize.first,
                                thumbnailSize.second,
                            ),
                            BundlePreview(
                                "merged",
                                ProjectBundleFormat.MERGED,
                                mergedDigest.bytes,
                                mergedDigest.sha256,
                                renderedSize.first,
                                renderedSize.second,
                            ),
                        ),
                    provenance = BundleProvenance(project.id, checkpoint.revision),
                )
            val manifestBytes = ProjectBundleCodec.encode(manifest).encodeToByteArray()
            val mimetype = ProjectBundleFormat.MIMETYPE.encodeToByteArray()
            val entries = buildList {
                add(
                    Triple(
                        "mimetype",
                        BundleSource.Bytes(mimetype),
                        ProjectBundleWriter.digest(BundleSource.Bytes(mimetype), isCancelled),
                    )
                )
                add(
                    Triple(
                        ProjectBundleFormat.MANIFEST,
                        BundleSource.Bytes(manifestBytes),
                        ProjectBundleWriter.digest(BundleSource.Bytes(manifestBytes), isCancelled),
                    )
                )
                add(
                    Triple(
                        ProjectBundleFormat.DOCUMENT,
                        BundleSource.Bytes(document),
                        documentDigest,
                    )
                )
                payloads.forEach { (payload, file) ->
                    add(Triple(payload.path, BundleSource.FromFile(file), digests.getValue(file)))
                }
                add(
                    Triple(
                        ProjectBundleFormat.THUMBNAIL,
                        BundleSource.Bytes(thumbnail),
                        thumbnailDigest,
                    )
                )
                add(Triple(ProjectBundleFormat.MERGED, BundleSource.Bytes(merged), mergedDigest))
            }
            val archive = File(work, "project.hearthproj")
            ProjectBundleWriter.write(archive, entries, isCancelled)
            // Re-read the finished bytes with the importer's own checks before publishing them.
            ProjectBundleReader.read(archive, File(work, "verify"), isCancelled = isCancelled)
            if (isCancelled())
                throw java.util.concurrent.CancellationException("Project export cancelled")
            checkNotNull(context.contentResolver.openOutputStream(destination, "w")) {
                    "Cannot open the destination"
                }
                .use { out ->
                    ProjectBundleWriter.copyToDestination(archive, out, isCancelled)
                    out.flush()
                }
            if (isCancelled())
                throw java.util.concurrent.CancellationException("Project export cancelled")
            return archive.length()
        } finally {
            work.deleteRecursively()
        }
    }

    private fun png(bitmap: Bitmap, isCancelled: () -> Boolean): ByteArray =
        ByteArrayOutputStream()
            .also {
                if (isCancelled())
                    throw java.util.concurrent.CancellationException("Project export cancelled")
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) {
                    "Preview encoding failed"
                }
                if (isCancelled())
                    throw java.util.concurrent.CancellationException("Project export cancelled")
            }
            .toByteArray()

    private fun pngDimensions(bytes: ByteArray): Pair<Int, Int>? =
        if (bytes.size < 24) null
        else java.nio.ByteBuffer.wrap(bytes, 16, 8).let { it.int to it.int }
}

/**
 * Imports a `.hearthproj` as a new photo project (section 11). Everything is staged under
 * `files/bundle-staging/`, outside the project library, and the finished project directory is
 * renamed into `projects/<new id>` only after every check passed.
 */
internal class ProjectBundleImport(
    context: Context,
    private val projectsRoot: File,
) {
    private val context = context.applicationContext
    private val stagingRoot = File(context.filesDir, "bundle-staging")

    /** Staging left by a process that died mid-import. Call once, before any import starts. */
    fun clearAbandonedStaging() {
        stagingRoot.deleteRecursively()
    }

    /** Cheap signature check: a ZIP whose first entry is named `mimetype`. */
    fun looksLikeBundle(uri: Uri): Boolean =
        runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val head = ByteArray(38)
                    var read = 0
                    while (read < head.size) {
                        val count = input.read(head, read, head.size - read)
                        if (count < 0) break
                        read += count
                    }
                    read == head.size &&
                        head[0] == 'P'.code.toByte() &&
                        head[1] == 'K'.code.toByte() &&
                        head[2] == 3.toByte() &&
                        head[3] == 4.toByte() &&
                        String(head, 30, 8, Charsets.US_ASCII) == "mimetype"
                } ?: false
            }
            .getOrDefault(false)

    fun import(uri: Uri, checkSpace: (File) -> Unit, progress: (Long) -> Unit = {}): EditorProject {
        val job = File(stagingRoot, UUID.randomUUID().toString())
        check(job.mkdirs()) { "Cannot create import storage" }
        try {
            val incoming = File(job, "incoming.hearthproj")
            checkNotNull(context.contentResolver.openInputStream(uri)) {
                    "Cannot open the selected file"
                }
                .use { input ->
                    incoming.outputStream().use { output ->
                        copyBoundedMedia(
                            input,
                            output,
                            ProjectBundleFormat.MAX_TOTAL_BYTES + 16L * 1024 * 1024,
                            { checkSpace(job) },
                            progress,
                        )
                    }
                }
            // The caller's progress callback is its cancellation point (it throws when cancelled),
            // so validation and extraction stay cancellable; `finally` removes all staging.
            val size = incoming.length()
            val staged =
                ProjectBundleReader.read(incoming, File(job, "extract")) {
                    progress(size)
                    false
                }
            check(incoming.delete()) { "Cannot finish the import" }
            val source = staged.checkpoint.project
            if (source.kind != ProjectKind.PHOTO)
                throw BundleFormatException("Only photo projects can be opened yet")
            staged.manifest.assets.forEach { asset ->
                val file = staged.payloads.getValue(asset.payload)
                val probed = probePhoto(file)
                if (probed != asset.media.copy(color = probed.color))
                    throw BundleFormatException("An asset does not match its description")
                if (probed.width.toLong() * probed.height > 12_000_000L)
                    throw BundleFormatException("A photo exceeds the current 12 MP limit")
                var sample = 1
                while (maxOf(probed.width, probed.height) / sample > 1024) sample *= 2
                val decoded =
                    BitmapFactory.decodeFile(
                        file.absolutePath,
                        BitmapFactory.Options().apply { inSampleSize = sample },
                    ) ?: throw BundleFormatException("An asset is not a decodable photo")
                decoded.recycle()
            }
            // Saved edits size the base photo (assets[0]); layer images are checked above.
            validateImportedPhotoEdits(
                source,
                staged.manifest.assets.single { it.assetId == source.assets.first().id }.media,
            )
            // A new identity: importing never overwrites or merges into an existing project.
            val project = source.copy(id = UUID.randomUUID().toString())
            ProjectCheckpoint(0, project)
            val directory = File(job, "project").canonicalFile
            val usage = staged.manifest.assets.groupingBy { it.payload }.eachCount()
            project.assets.forEach { asset ->
                val payloadPath = staged.manifest.assets.single { it.assetId == asset.id }.payload
                val payload = staged.payloads.getValue(payloadPath)
                val target = File(directory, asset.relativePath).canonicalFile
                check(target.toPath().startsWith(directory.toPath()) && target != directory) {
                    "An asset path escapes the project"
                }
                check(target.parentFile?.let { it.isDirectory || it.mkdirs() } == true) {
                    "Cannot create asset storage"
                }
                if (usage.getValue(payloadPath) == 1)
                    check(payload.renameTo(target)) { "Cannot place an imported asset" }
                else payload.copyTo(target)
            }
            AndroidAtomicFiles.write(
                File(directory, "project.json"),
                ProjectCodec.encode(project).encodeToByteArray(),
            )
            val destination = File(projectsRoot, project.id)
            check(!destination.exists() && directory.renameTo(destination)) {
                "Cannot add the imported project"
            }
            return project
        } finally {
            job.deleteRecursively()
        }
    }
}

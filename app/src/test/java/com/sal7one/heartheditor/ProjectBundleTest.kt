package com.sal7one.heartheditor

import dev.hearth.editor.core.AddPhotoLayer
import dev.hearth.editor.core.AssetKind
import dev.hearth.editor.core.BundleAsset
import dev.hearth.editor.core.BundleCapabilityException
import dev.hearth.editor.core.BundleDocument
import dev.hearth.editor.core.BundleFormatException
import dev.hearth.editor.core.BundleMedia
import dev.hearth.editor.core.BundlePayload
import dev.hearth.editor.core.BundlePreview
import dev.hearth.editor.core.BundleProject
import dev.hearth.editor.core.BundleWriter
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.PhotoEdit
import dev.hearth.editor.core.PhotoEditKind
import dev.hearth.editor.core.PhotoLayer
import dev.hearth.editor.core.PhotoResizePolicy
import dev.hearth.editor.core.ProjectAsset
import dev.hearth.editor.core.ProjectBundleCodec
import dev.hearth.editor.core.ProjectBundleFormat
import dev.hearth.editor.core.ProjectBundleManifest
import dev.hearth.editor.core.ProjectCheckpoint
import dev.hearth.editor.core.ProjectDocumentCodec
import dev.hearth.editor.core.ProjectKind
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CancellationException
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProjectBundleTest {
    @get:Rule val folder = TemporaryFolder()

    private val project =
        EditorProject(
                id = "0b5f3c9e-7d2a-4c1e-9f4b-2a6d8e1c3b70",
                title = "red-qa",
                kind = ProjectKind.PHOTO,
                assets =
                    listOf(ProjectAsset("source", AssetKind.PHOTO, "assets/original", "red.png")),
            )
            .addPhotoEdit(PhotoEdit(PhotoEditKind.CROP, 60, 0, 480, 600))
    private val checkpoint = ProjectCheckpoint(4, project)
    private val asset = png(600, 600, 0xFF0000)
    private val thumbnail = png(205, 256, 0xFF0000)
    private val merged = png(480, 600, 0xFF0000)
    private val document = ProjectDocumentCodec.encode(checkpoint).encodeToByteArray()

    /** Minimal RGB PNG (IHDR, one zlib IDAT, IEND); host tests have no image codec. */
    private fun png(width: Int, height: Int, rgb: Int): ByteArray {
        fun chunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
            val body = type.encodeToByteArray() + data
            out.write(ByteBuffer.allocate(4).putInt(data.size).array())
            out.write(body)
            out.write(
                ByteBuffer.allocate(4).putInt(CRC32().apply { update(body) }.value.toInt()).array()
            )
        }
        val row =
            ByteArray(1 + width * 3) { i ->
                if (i == 0) 0 else ((rgb ushr (16 - 8 * ((i - 1) % 3))) and 0xFF).toByte()
            }
        val raw = ByteArrayOutputStream().apply { repeat(height) { write(row) } }.toByteArray()
        val compressed =
            ByteArrayOutputStream()
                .also { DeflaterOutputStream(it).use { zip -> zip.write(raw) } }
                .toByteArray()
        val header =
            ByteBuffer.allocate(13)
                .putInt(width)
                .putInt(height)
                .put(8)
                .put(2)
                .put(0)
                .put(0)
                .put(0)
                .array()
        return ByteArrayOutputStream()
            .apply {
                write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
                chunk(this, "IHDR", header)
                chunk(this, "IDAT", compressed)
                chunk(this, "IEND", ByteArray(0))
            }
            .toByteArray()
    }

    private fun digest(bytes: ByteArray) = ProjectBundleWriter.digest(BundleSource.Bytes(bytes))

    private fun manifest(): ProjectBundleManifest {
        val assetDigest = digest(asset)
        val documentDigest = digest(document)
        return ProjectBundleManifest(
            format = ProjectBundleFormat.FORMAT,
            formatVersion = 1,
            minReaderVersion = 1,
            writer = BundleWriter("test", "0"),
            project = BundleProject(project.id, 4, ProjectKind.PHOTO),
            document =
                BundleDocument(
                    ProjectBundleFormat.DOCUMENT,
                    2,
                    documentDigest.bytes,
                    documentDigest.sha256,
                ),
            requiredCapabilities = ProjectBundleCodec.requiredCapabilities(project),
            optionalCapabilities = emptyList(),
            payloads =
                listOf(
                    BundlePayload(
                        "assets/${assetDigest.sha256}",
                        assetDigest.bytes,
                        assetDigest.sha256,
                        "image/png",
                    )
                ),
            assets =
                listOf(
                    BundleAsset(
                        "source",
                        AssetKind.PHOTO,
                        "assets/${assetDigest.sha256}",
                        BundleMedia(600, 600),
                    )
                ),
            previews =
                listOf(
                    BundlePreview(
                        "thumbnail",
                        ProjectBundleFormat.THUMBNAIL,
                        digest(thumbnail).bytes,
                        digest(thumbnail).sha256,
                        205,
                        256,
                    ),
                    BundlePreview(
                        "merged",
                        ProjectBundleFormat.MERGED,
                        digest(merged).bytes,
                        digest(merged).sha256,
                        480,
                        600,
                    ),
                ),
        )
    }

    private fun entries(
        manifest: ProjectBundleManifest = manifest()
    ): MutableList<Pair<String, ByteArray>> =
        mutableListOf(
            "mimetype" to ProjectBundleFormat.MIMETYPE.encodeToByteArray(),
            ProjectBundleFormat.MANIFEST to ProjectBundleCodec.encode(manifest).encodeToByteArray(),
            ProjectBundleFormat.DOCUMENT to document,
            manifest.payloads.single().path to asset,
            ProjectBundleFormat.THUMBNAIL to thumbnail,
            ProjectBundleFormat.MERGED to merged,
        )

    private fun write(entries: List<Pair<String, ByteArray>>): File =
        folder.newFile().also { file ->
            ProjectBundleWriter.write(
                file,
                entries.map { (name, bytes) ->
                    Triple(name, BundleSource.Bytes(bytes), digest(bytes))
                },
            )
        }

    private fun staging() = File(folder.root, "staging-${System.nanoTime()}")

    private fun rejects(bundle: File, fragment: String? = null): File {
        val staging = staging()
        val error =
            assertThrows(IllegalArgumentException::class.java) {
                ProjectBundleReader.read(bundle, staging)
            }
        if (fragment != null) assertTrue(error.message, error.message!!.contains(fragment))
        return staging
    }

    /** Overwrites a little-endian field in the central-directory record for [name]. */
    private fun patchCentral(bundle: File, name: String, field: Int, value: Long, width: Int = 4) {
        val bytes = bundle.readBytes()
        val target = name.encodeToByteArray()
        var at = 0
        while (at + 46 <= bytes.size) {
            val signature =
                (bytes[at].toInt() and 0xFF) or
                    ((bytes[at + 1].toInt() and 0xFF) shl 8) or
                    ((bytes[at + 2].toInt() and 0xFF) shl 16) or
                    ((bytes[at + 3].toInt() and 0xFF) shl 24)
            val nameLength =
                (bytes[at + 28].toInt() and 0xFF) or ((bytes[at + 29].toInt() and 0xFF) shl 8)
            if (
                signature == 0x02014b50 &&
                    bytes.copyOfRange(at + 46, at + 46 + nameLength).contentEquals(target)
            ) {
                for (i in 0 until width) bytes[at + field + i] = (value ushr (8 * i)).toByte()
                bundle.writeBytes(bytes)
                return
            }
            at++
        }
        error("No central entry $name")
    }

    @Test
    fun roundTripReturnsTheExactDocumentAssetAndPreviews() {
        val staging = staging()
        val staged = ProjectBundleReader.read(write(entries()), staging)
        assertEquals(checkpoint, staged.checkpoint)
        assertArrayEquals(asset, staged.payloads.values.single().readBytes())
        assertArrayEquals(merged, staged.previews.getValue(ProjectBundleFormat.MERGED).readBytes())
        assertEquals(
            setOf("payload-${digest(asset).sha256}", "preview-thumbnail.png", "preview-merged.png"),
            staging.list()!!.toSet(),
        )
    }

    @Test
    fun extractionChecksExpandedSpaceBeforeWritingAndWhileStreaming() {
        val bundle = write(entries())
        val required =
            asset.size.toLong() + thumbnail.size + merged.size + IMPORT_FREE_SPACE_RESERVE_BYTES
        val staging = staging()
        val error =
            assertThrows(BundleFormatException::class.java) {
                ProjectBundleReader.read(bundle, staging, usableBytes = { required - 1 })
            }
        assertTrue(error.message!!.contains("Not enough space"))
        assertTrue(staging.list().isNullOrEmpty())

        var checks = 0
        assertThrows(BundleFormatException::class.java) {
            ProjectBundleReader.read(
                bundle,
                staging(),
                usableBytes = {
                    if (++checks == 1) required else 0
                },
            )
        }
        assertTrue(checks > 1)
    }

    @Test
    fun importedPhotoHistoryMustFitItsOrientedSource() {
        val badCrop = PhotoEdit(PhotoEditKind.CROP, 590, 0, 480, 600)
        val invalid = project.copy(photoEdits = listOf(badCrop))
        val error =
            assertThrows(BundleFormatException::class.java) {
                validateImportedPhotoEdits(invalid, BundleMedia(600, 600))
            }
        assertTrue(error.message!!.contains("saved edits"))
        assertThrows(BundleFormatException::class.java) {
            validateImportedPhotoEdits(
                project.copy(photoEdits = emptyList(), redoEdits = listOf(badCrop)),
                BundleMedia(600, 600),
            )
        }
        validateImportedPhotoEdits(project, BundleMedia(600, 600))
        validateImportedPhotoEdits(
            project.copy(photoEdits = listOf(PhotoEdit(PhotoEditKind.CROP, 0, 0, 480, 600))),
            BundleMedia(600, 480, orientation = 6),
        )
    }

    @Test
    fun writerIsDeterministicAndRefusesAFileThatChangedAfterDigest() {
        assertArrayEquals(write(entries()).readBytes(), write(entries()).readBytes())
        val source = folder.newFile().also { it.writeBytes(asset) }
        val before = ProjectBundleWriter.digest(BundleSource.FromFile(source))
        source.writeBytes(
            asset.copyOf().also { it[it.size - 20] = (it[it.size - 20] + 1).toByte() }
        )
        assertThrows(IllegalStateException::class.java) {
            ProjectBundleWriter.write(
                folder.newFile(),
                listOf(
                    Triple(
                        "mimetype",
                        BundleSource.Bytes(ProjectBundleFormat.MIMETYPE.encodeToByteArray()),
                        digest(ProjectBundleFormat.MIMETYPE.encodeToByteArray()),
                    ),
                    Triple("assets/x", BundleSource.FromFile(source), before),
                ),
            )
        }
    }

    @Test
    fun unsafeOrDuplicateNamesAndUnlistedEntriesAreRejected() {
        listOf("../escape", "/absolute", "a\\b", "c:drive", "assets//x", "extra.bin").forEach { name
            ->
            rejects(write(entries().apply { add(name to byteArrayOf(1)) }))
        }
        rejects(write(entries().apply { add("MANIFEST.JSON" to byteArrayOf(1)) }), "duplicate")
    }

    @Test
    fun symlinkEncryptionAndZip64MarkersAreRejected() {
        val path = manifest().payloads.single().path
        rejects(write(entries()).also { patchCentral(it, path, 38, 0xA1FF_0000L) }, "link")
        rejects(write(entries()).also { patchCentral(it, path, 8, 0x0801, 2) }, "Encrypted")
        rejects(write(entries()).also { patchCentral(it, path, 20, 0xFFFF_FFFFL) }, "ZIP64")
    }

    @Test
    fun mimetypeMustBeFirstStoredAndExact() {
        rejects(
            write(entries().apply { set(0, "mimetype" to "application/zip".encodeToByteArray()) }),
            "not a Hearth",
        )
        val second = folder.newFile()
        ZipOutputStream(second.outputStream()).use { zip ->
            entries()
                .let { listOf(it[1], it[0]) + it.drop(2) }
                .forEach { (name, bytes) ->
                    val entry = ZipEntry(name)
                    entry.method = ZipEntry.STORED
                    entry.size = bytes.size.toLong()
                    entry.crc = CRC32().apply { update(bytes) }.value
                    zip.putNextEntry(entry)
                    zip.write(bytes)
                    zip.closeEntry()
                }
        }
        rejects(second, "not a Hearth")
        val deflated = folder.newFile()
        ZipOutputStream(deflated.outputStream()).use { zip ->
            entries().forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name).apply { method = ZipEntry.DEFLATED })
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        rejects(deflated, "not a Hearth")
    }

    @Test
    fun deflatedEntriesAfterAStoredMimetypeAreReadable() {
        val bundle = folder.newFile()
        ZipOutputStream(bundle.outputStream()).use { zip ->
            entries().forEachIndexed { index, (name, bytes) ->
                val entry = ZipEntry(name)
                if (index == 0) {
                    entry.method = ZipEntry.STORED
                    entry.size = bytes.size.toLong()
                    entry.crc = CRC32().apply { update(bytes) }.value
                } else entry.method = ZipEntry.DEFLATED
                zip.putNextEntry(entry)
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        assertEquals(checkpoint, ProjectBundleReader.read(bundle, staging()).checkpoint)
    }

    @Test
    fun missingModifiedOrMisdescribedPayloadsAreRejected() {
        val path = manifest().payloads.single().path
        rejects(write(entries().filterNot { it.first == path }), "missing")
        val modified = asset.copyOf().also { it[it.size - 20] = (it[it.size - 20] + 1).toByte() }
        rejects(write(entries().map { if (it.first == path) path to modified else it }), "modified")
        val wrongSize =
            manifest().let {
                it.copy(payloads = listOf(it.payloads.single().copy(bytes = asset.size + 1L)))
            }
        rejects(write(entries(wrongSize)))
        val wrongType =
            manifest().let {
                it.copy(payloads = listOf(it.payloads.single().copy(mediaType = "image/jpeg")))
            }
        rejects(write(entries(wrongType)), "image type")
    }

    @Test
    fun decompressionBombAndEntryFloodAreRejectedBeforeExtraction() {
        val zeros = ByteArray(24 * 1024 * 1024)
        val bomb =
            manifest().let { m ->
                m.copy(
                    previews =
                        listOf(
                            m.previews[0],
                            m.previews[1].copy(
                                bytes = zeros.size.toLong(),
                                sha256 = digest(zeros).sha256,
                            ),
                        )
                )
            }
        val bundle = folder.newFile()
        ZipOutputStream(bundle.outputStream()).use { zip ->
            entries(bomb)
                .map { if (it.first == ProjectBundleFormat.MERGED) it.first to zeros else it }
                .forEachIndexed { index, (name, bytes) ->
                    val entry = ZipEntry(name)
                    if (index == 0) {
                        entry.method = ZipEntry.STORED
                        entry.size = bytes.size.toLong()
                        entry.crc = CRC32().apply { update(bytes) }.value
                    } else entry.method = ZipEntry.DEFLATED
                    zip.putNextEntry(entry)
                    zip.write(bytes)
                    zip.closeEntry()
                }
        }
        rejects(bundle, "expands too much")
        rejects(
            write(
                entries().apply {
                    repeat(ProjectBundleFormat.MAX_ENTRIES) { add("x/$it" to byteArrayOf(1)) }
                }
            ),
            "directory",
        )
    }

    @Test
    fun unknownRequiredCapabilityStopsBeforeAnythingIsExtracted() {
        val needs =
            manifest().let { it.copy(requiredCapabilities = it.requiredCapabilities + "layers.v1") }
        val staging = staging()
        val error =
            assertThrows(BundleCapabilityException::class.java) {
                ProjectBundleReader.read(write(entries(needs)), staging)
            }
        assertEquals(setOf("layers.v1"), error.missing)
        assertFalse(staging.exists())
    }

    @Test
    fun suppliedReaderCapabilityIsHonoredThroughFullValidation() {
        val future = "photo.future.v1"
        val supported =
            manifest().let {
                it.copy(requiredCapabilities = it.requiredCapabilities + future)
            }
        val bundle = write(entries(supported))
        val staged =
            ProjectBundleReader.read(
                bundle,
                staging(),
                readableCapabilities = ProjectBundleFormat.READABLE_CAPABILITIES + future,
            )
        assertEquals(checkpoint, staged.checkpoint)
    }

    @Test
    fun resizeBundleRefusesAnOlderReaderBeforeExtractionAndOpensWithItsCapability() {
        val resized =
            project.copy(
                photoEdits =
                    listOf(
                        PhotoEdit(
                            PhotoEditKind.RESIZE,
                            width = 301,
                            height = 201,
                            resizePolicy = PhotoResizePolicy(),
                        )
                    )
            )
        val resizedCheckpoint = ProjectCheckpoint(4, resized)
        val resizedDocument = ProjectDocumentCodec.encode(resizedCheckpoint).encodeToByteArray()
        val resizedPreview = png(301, 201, 0xFF0000)
        val resizeManifest =
            manifest().let { original ->
                original.copy(
                    document =
                        original.document.copy(
                            bytes = resizedDocument.size.toLong(),
                            sha256 = digest(resizedDocument).sha256,
                        ),
                    requiredCapabilities = ProjectBundleCodec.requiredCapabilities(resized),
                    previews =
                        original.previews.map { preview ->
                            if (preview.role == "merged")
                                preview.copy(
                                    bytes = resizedPreview.size.toLong(),
                                    sha256 = digest(resizedPreview).sha256,
                                    width = 301,
                                    height = 201,
                                )
                            else preview
                        },
                )
            }
        val bundle =
            write(
                entries(resizeManifest).map { (name, bytes) ->
                    when (name) {
                        ProjectBundleFormat.DOCUMENT -> name to resizedDocument
                        ProjectBundleFormat.MERGED -> name to resizedPreview
                        else -> name to bytes
                    }
                }
            )
        val staging = staging()
        val olderCapabilities =
            ProjectBundleFormat.READABLE_CAPABILITIES - ProjectBundleFormat.CAPABILITY_PHOTO_RESIZE
        val refusal =
            assertThrows(BundleCapabilityException::class.java) {
                ProjectBundleReader.read(
                    bundle,
                    staging,
                    readableCapabilities = olderCapabilities,
                )
            }
        assertEquals(setOf(ProjectBundleFormat.CAPABILITY_PHOTO_RESIZE), refusal.missing)
        assertFalse(staging.exists())
        assertEquals(resizedCheckpoint, ProjectBundleReader.read(bundle, staging()).checkpoint)
    }

    @Test
    fun layeredBundleCarriesItsLayerImageAndRefusesAnOlderReaderBeforeExtraction() {
        val image = ProjectAsset("layer-a", AssetKind.PHOTO, "assets/layer-a", "sticker.png")
        val layered =
            AddPhotoLayer(image, PhotoLayer("l1", image.id, 100, 200, 40, true)).applyTo(project)
        val layeredCheckpoint = ProjectCheckpoint(5, layered)
        val layeredDocument = ProjectDocumentCodec.encode(layeredCheckpoint).encodeToByteArray()
        val layerPng = png(64, 32, 0x00FF00)
        val layerDigest = digest(layerPng)
        val layerPayload =
            BundlePayload(
                "assets/${layerDigest.sha256}",
                layerDigest.bytes,
                layerDigest.sha256,
                "image/png",
            )
        val base = manifest()
        val layeredManifest =
            base.copy(
                project = base.project.copy(revision = 5),
                document =
                    base.document.copy(
                        bytes = digest(layeredDocument).bytes,
                        sha256 = digest(layeredDocument).sha256,
                    ),
                requiredCapabilities = ProjectBundleCodec.requiredCapabilities(layered),
                payloads = base.payloads + layerPayload,
                assets =
                    base.assets +
                        BundleAsset(
                            image.id,
                            AssetKind.PHOTO,
                            layerPayload.path,
                            BundleMedia(64, 32),
                        ),
            )
        assertTrue(
            ProjectBundleFormat.CAPABILITY_PHOTO_LAYERS in layeredManifest.requiredCapabilities
        )
        val bundle =
            write(
                listOf(
                    "mimetype" to ProjectBundleFormat.MIMETYPE.encodeToByteArray(),
                    ProjectBundleFormat.MANIFEST to
                        ProjectBundleCodec.encode(layeredManifest).encodeToByteArray(),
                    ProjectBundleFormat.DOCUMENT to layeredDocument,
                    base.payloads.single().path to asset,
                    layerPayload.path to layerPng,
                    ProjectBundleFormat.THUMBNAIL to thumbnail,
                    ProjectBundleFormat.MERGED to merged,
                )
            )
        val refusedStaging = staging()
        val refusal =
            assertThrows(BundleCapabilityException::class.java) {
                ProjectBundleReader.read(
                    bundle,
                    refusedStaging,
                    readableCapabilities =
                        ProjectBundleFormat.READABLE_CAPABILITIES -
                            ProjectBundleFormat.CAPABILITY_PHOTO_LAYERS,
                )
            }
        assertEquals(setOf(ProjectBundleFormat.CAPABILITY_PHOTO_LAYERS), refusal.missing)
        assertFalse(refusedStaging.exists())

        val staged = ProjectBundleReader.read(bundle, staging())
        assertEquals(layeredCheckpoint, staged.checkpoint)
        assertArrayEquals(layerPng, staged.payloads.getValue(layerPayload.path).readBytes())
        // Saved edits are checked against the base photo's media, not the layer image's.
        validateImportedPhotoEdits(layered, BundleMedia(600, 600))
        // Leaving out the layer capability, or the layer image, is refused.
        rejects(
            write(
                listOf(
                    "mimetype" to ProjectBundleFormat.MIMETYPE.encodeToByteArray(),
                    ProjectBundleFormat.MANIFEST to
                        ProjectBundleCodec.encode(
                                layeredManifest.copy(
                                    requiredCapabilities =
                                        layeredManifest.requiredCapabilities -
                                            ProjectBundleFormat.CAPABILITY_PHOTO_LAYERS
                                )
                            )
                            .encodeToByteArray(),
                    ProjectBundleFormat.DOCUMENT to layeredDocument,
                    base.payloads.single().path to asset,
                    layerPayload.path to layerPng,
                    ProjectBundleFormat.THUMBNAIL to thumbnail,
                    ProjectBundleFormat.MERGED to merged,
                )
            ),
            "does not declare",
        )
    }

    @Test
    fun newerVersionsAndMismatchedDocumentsAreRejected() {
        rejects(write(entries(manifest().copy(formatVersion = 2, minReaderVersion = 2))), "newer")
        rejects(
            write(
                entries(manifest().copy(project = BundleProject(project.id, 5, ProjectKind.PHOTO)))
            ),
            "does not match",
        )
        val newer =
            String(document)
                .replace("\"schemaVersion\":2", "\"schemaVersion\":3")
                .encodeToByteArray()
        val newerDigest = digest(newer)
        val newerManifest =
            manifest()
                .copy(
                    document =
                        BundleDocument(
                            ProjectBundleFormat.DOCUMENT,
                            2,
                            newerDigest.bytes,
                            newerDigest.sha256,
                        )
                )
        rejects(
            write(
                entries(newerManifest).map {
                    if (it.first == ProjectBundleFormat.DOCUMENT) it.first to newer else it
                }
            ),
            "newer",
        )
    }

    /**
     * The adapters delete their staging/temporary directories in `finally`; here nothing completes.
     */
    @Test
    fun cancellationStopsImportExtractionAndLeavesNoUsableExport() {
        var checks = 0
        assertThrows(CancellationException::class.java) {
            ProjectBundleReader.read(write(entries()), staging()) { ++checks > 1 }
        }
        assertTrue(checks > 1)
        val target = folder.newFile()
        assertThrows(CancellationException::class.java) {
            ProjectBundleWriter.write(
                target,
                entries().map {
                    Triple(it.first, BundleSource.Bytes(it.second), digest(it.second))
                },
            ) {
                true
            }
        }
        rejects(target)
    }

    @Test
    fun cancellationDuringProviderCopyStopsBeforeTheArchiveIsPublished() {
        val archive = folder.newFile().apply { writeBytes(ByteArray(3 * 64 * 1024) { 7 }) }
        var cancelled = false
        val destination =
            object : ByteArrayOutputStream() {
                override fun write(bytes: ByteArray, offset: Int, length: Int) {
                    super.write(bytes, offset, length)
                    cancelled = true
                }
            }
        assertThrows(CancellationException::class.java) {
            ProjectBundleWriter.copyToDestination(archive, destination) { cancelled }
        }
        assertEquals(64 * 1024, destination.size())
        assertTrue(destination.size().toLong() < archive.length())
        val complete = ByteArrayOutputStream()
        assertEquals(
            archive.length(),
            ProjectBundleWriter.copyToDestination(archive, complete),
        )
        assertArrayEquals(archive.readBytes(), complete.toByteArray())
    }

    @Test
    fun truncatedOrNonUtf8BundlesAreRejected() {
        val bundle = write(entries())
        val truncated =
            folder.newFile().also {
                it.writeBytes(bundle.readBytes().copyOf(bundle.length().toInt() - 40))
            }
        rejects(truncated)
        val badManifest =
            entries().apply {
                set(
                    1,
                    ProjectBundleFormat.MANIFEST to
                        byteArrayOf('{'.code.toByte(), 0xC3.toByte(), 0x28, '}'.code.toByte()),
                )
            }
        rejects(write(badManifest), "UTF-8")
    }
}

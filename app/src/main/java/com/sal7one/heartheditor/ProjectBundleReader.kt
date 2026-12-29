package com.sal7one.heartheditor

import dev.hearth.editor.core.BundleFormatException
import dev.hearth.editor.core.DocumentRead
import dev.hearth.editor.core.ProjectBundleCodec
import dev.hearth.editor.core.ProjectBundleFormat
import dev.hearth.editor.core.ProjectBundleManifest
import dev.hearth.editor.core.ProjectCheckpoint
import dev.hearth.editor.core.ProjectDocumentCodec
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * Strict `.hearthproj` format-1 reader. It parses the ZIP central directory itself so it can refuse
 * symlinks, encryption, ZIP64, overlapping or unlisted entries, then extracts only the listed files
 * into [read]'s staging directory while checking length, CRC-32 and SHA-256. Nothing outside that
 * directory is written. Pure java.io, so host tests exercise it.
 */
internal object ProjectBundleReader {
    private const val SPACE_CHECK_INTERVAL_BYTES = 1024L * 1024

    class Staged(
        val manifest: ProjectBundleManifest,
        val checkpoint: ProjectCheckpoint,
        /** Extracted payload files keyed by bundle path, e.g. `assets/<sha256>`. */
        val payloads: Map<String, File>,
        val previews: Map<String, File>,
    )

    private class Entry(
        val name: String,
        val method: Int,
        val flags: Int,
        val crc: Long,
        val compressed: Long,
        val size: Long,
        val offset: Long,
        var dataStart: Long = 0,
    )

    fun read(
        bundle: File,
        staging: File,
        usableBytes: (File) -> Long = { it.usableSpace },
        readableCapabilities: Set<String> = ProjectBundleFormat.READABLE_CAPABILITIES,
        isCancelled: () -> Boolean = { false },
    ): Staged =
        RandomAccessFile(bundle, "r").use { file ->
            val entries = directory(file)
            val byName = entries.associateBy { it.name }
            val mimetype = entries.first()
            if (
                mimetype.name != "mimetype" ||
                    mimetype.offset != 0L ||
                    mimetype.method != 0 ||
                    String(bytes(file, mimetype, 64), Charsets.US_ASCII) !=
                        ProjectBundleFormat.MIMETYPE
            )
                reject("This is not a Hearth project file")
            val manifestEntry =
                byName[ProjectBundleFormat.MANIFEST] ?: reject("The project has no manifest")
            val manifest =
                ProjectBundleCodec.decode(
                    utf8(bytes(file, manifestEntry, ProjectBundleFormat.MAX_MANIFEST_BYTES))
                )
            // Version and capability refusals happen before any payload is extracted.
            ProjectBundleCodec.checkVersion(manifest)
            ProjectBundleCodec.checkCapabilities(manifest, readableCapabilities)
            val documentEntry =
                byName[manifest.document.path] ?: reject("The project is missing a listed file")
            val documentBytes =
                bytes(file, documentEntry, dev.hearth.editor.core.DocumentSchema.MAX_DOCUMENT_BYTES)
            if (
                documentBytes.size.toLong() != manifest.document.bytes ||
                    sha256(documentBytes) != manifest.document.sha256
            ) {
                reject("The project document does not match its manifest")
            }
            val checkpoint =
                when (val read = ProjectDocumentCodec.read(utf8(documentBytes))) {
                    is DocumentRead.Opened ->
                        if (read.migratedFrom == null) read.checkpoint
                        else reject("The project document is not schema 2")
                    is DocumentRead.Unsupported ->
                        reject("This project needs a newer version of Hearth")
                    is DocumentRead.MigrationRefused -> reject("The project document is not valid")
                    is DocumentRead.Invalid ->
                        reject("The project document is not valid: ${read.reason.take(160)}")
                }
            ProjectBundleCodec.validate(
                manifest,
                checkpoint,
                entries.map { it.name }.toSet(),
                readableCapabilities,
            )
            check(staging.isDirectory || staging.mkdirs()) { "Cannot create import storage" }
            val payloadSizes = manifest.payloads.associate { it.path to it.bytes }
            val duplicateCopies =
                manifest.assets
                    .groupingBy { it.payload }
                    .eachCount()
                    .entries
                    .sumOf { (path, count) ->
                        payloadSizes.getValue(path) * (count - 1)
                    }
            val requiredBytes =
                manifest.payloads.sumOf { it.bytes } +
                    manifest.previews.sumOf { it.bytes } +
                    duplicateCopies +
                    IMPORT_FREE_SPACE_RESERVE_BYTES
            if (usableBytes(staging) < requiredBytes)
                reject("Not enough space to open this project")
            val payloads =
                manifest.payloads.associate { payload ->
                    val target = File(staging, "payload-${payload.sha256}")
                    extract(
                        file,
                        byName.getValue(payload.path),
                        payload.bytes,
                        payload.sha256,
                        ProjectBundleFormat.MAX_PHOTO_BYTES,
                        target,
                        isCancelled,
                        usableBytes,
                    )
                    if (
                        sniff(target) != payload.mediaType ||
                            !payload.mediaType.startsWith("image/")
                    ) {
                        reject("An asset is not the image type its manifest declares")
                    }
                    payload.path to target
                }
            val previews =
                manifest.previews.associate { preview ->
                    val target = File(staging, "preview-${preview.role}.png")
                    extract(
                        file,
                        byName.getValue(preview.path),
                        preview.bytes,
                        preview.sha256,
                        ProjectBundleFormat.MAX_PREVIEW_BYTES,
                        target,
                        isCancelled,
                        usableBytes,
                    )
                    if (pngSize(target) != (preview.width to preview.height))
                        reject("A preview does not match its manifest")
                    preview.path to target
                }
            Staged(manifest, checkpoint, payloads, previews)
        }

    /** Central directory: exact EOCD placement, no ZIP64, no encryption, safe unique names. */
    private fun directory(file: RandomAccessFile): List<Entry> {
        val length = file.length()
        if (length < 22 || length > 0xFFFF_FFFEL) reject("This is not a Hearth project file")
        val tailSize = minOf(length, 22L + 0xFFFF).toInt()
        val tail =
            ByteArray(tailSize).also {
                file.seek(length - tailSize)
                file.readFully(it)
            }
        var eocd = -1
        for (index in tailSize - 22 downTo 0) {
            if (u32(tail, index) == 0x06054b50L && index + 22 + u16(tail, index + 20) == tailSize) {
                eocd = index
                break
            }
        }
        if (eocd < 0) reject("This is not a Hearth project file")
        if (eocd >= 20 && u32(tail, eocd - 20) == 0x07064b50L)
            reject("ZIP64 projects are not supported")
        val count = u16(tail, eocd + 10)
        val centralSize = u32(tail, eocd + 12)
        val centralOffset = u32(tail, eocd + 16)
        val eocdOffset = length - tailSize + eocd
        if (
            u16(tail, eocd + 4) != 0 ||
                u16(tail, eocd + 6) != 0 ||
                u16(tail, eocd + 8) != count ||
                count !in 2..ProjectBundleFormat.MAX_ENTRIES ||
                centralOffset + centralSize != eocdOffset ||
                centralSize > 4L * 1024 * 1024
        )
            reject("The project file's directory is not valid")
        val central =
            ByteArray(centralSize.toInt()).also {
                file.seek(centralOffset)
                file.readFully(it)
            }
        val entries = mutableListOf<Entry>()
        val folded = mutableSetOf<String>()
        var at = 0
        repeat(count) {
            if (at + 46 > central.size || u32(central, at) != 0x02014b50L)
                reject("The project file's directory is not valid")
            val madeBy = u16(central, at + 4)
            val flags = u16(central, at + 8)
            val method = u16(central, at + 10)
            val crc = u32(central, at + 16)
            val compressed = u32(central, at + 20)
            val size = u32(central, at + 24)
            val nameLength = u16(central, at + 28)
            val extraLength = u16(central, at + 30)
            val commentLength = u16(central, at + 32)
            val disk = u16(central, at + 34)
            val external = u32(central, at + 38)
            val offset = u32(central, at + 42)
            val end = at + 46 + nameLength + extraLength + commentLength
            if (end > central.size) reject("The project file's directory is not valid")
            if (flags and 0x41 != 0) reject("Encrypted projects are not supported")
            if (method != 0 && method != 8)
                reject("The project uses an unsupported compression method")
            if (
                disk != 0 ||
                    compressed == 0xFFFF_FFFFL ||
                    size == 0xFFFF_FFFFL ||
                    offset == 0xFFFF_FFFFL
            ) {
                reject("ZIP64 projects are not supported")
            }
            var extra = at + 46 + nameLength
            while (extra + 4 <= at + 46 + nameLength + extraLength) {
                val id = u16(central, extra)
                if (id == 0x0001 || id == 0x9901)
                    reject("ZIP64 or encrypted projects are not supported")
                extra += 4 + u16(central, extra + 2)
            }
            val type = (external ushr 16).toInt() and 0xF000
            if (madeBy ushr 8 == 3 && type != 0 && type != 0x8000 && type != 0x4000) {
                reject("The project contains a link or special file")
            }
            val raw = central.copyOfRange(at + 46, at + 46 + nameLength)
            if (flags and 0x0800 == 0 && raw.any { it < 0 })
                reject("The project contains an unsafe file name")
            val name = utf8(raw)
            if (!folded.add(ProjectBundleCodec.checkEntryName(name)))
                reject("The project contains a duplicate file name")
            if (name.endsWith('/')) {
                if (size != 0L || compressed != 0L)
                    reject("The project file's directory is not valid")
            } else {
                entries += Entry(name, method, flags, crc, compressed, size, offset)
            }
            at = end
        }
        if (at != central.size) reject("The project file's directory is not valid")
        // Local headers must agree with the directory and their data ranges must not overlap.
        var previousEnd = 0L
        for (entry in entries.sortedBy { it.offset }) {
            if (entry.offset < previousEnd || entry.offset + 30 > centralOffset)
                reject("The project file's entries overlap")
            val header =
                ByteArray(30).also {
                    file.seek(entry.offset)
                    file.readFully(it)
                }
            val nameLength = u16(header, 26)
            val start = entry.offset + 30 + nameLength + u16(header, 28)
            val localName =
                ByteArray(nameLength).also {
                    file.seek(entry.offset + 30)
                    file.readFully(it)
                }
            if (
                u32(header, 0) != 0x04034b50L ||
                    u16(header, 8) != entry.method ||
                    u16(header, 6) != entry.flags ||
                    utf8(localName) != entry.name ||
                    start + entry.compressed > centralOffset
            )
                reject("The project file's entries are not consistent")
            if (entry.method == 0 && entry.compressed != entry.size)
                reject("The project file's entries are not consistent")
            entry.dataStart = start
            previousEnd = start + entry.compressed
        }
        if (entries.isEmpty() || entries.minByOrNull { it.offset } !== entries.first()) {
            reject("This is not a Hearth project file")
        }
        return entries
    }

    private fun bytes(file: RandomAccessFile, entry: Entry, limit: Int): ByteArray {
        if (entry.size > limit) reject("A project entry is too large")
        val out = ByteArrayOutputStream(entry.size.toInt())
        stream(file, entry, entry.size, out, isCancelled = { false })
        return out.toByteArray()
    }

    private fun extract(
        file: RandomAccessFile,
        entry: Entry,
        declared: Long,
        expectedSha: String,
        limit: Long,
        target: File,
        isCancelled: () -> Boolean,
        usableBytes: (File) -> Long,
    ) {
        if (entry.size != declared || declared > limit)
            reject("A project file does not match its manifest")
        var nextSpaceCheck = 0L
        var copied = 0L
        val sha =
            FileOutputStream(target).use { out ->
                stream(file, entry, declared, out, isCancelled) { count ->
                        if (copied >= nextSpaceCheck) {
                            if (
                                usableBytes(target.parentFile ?: target) <
                                    IMPORT_FREE_SPACE_RESERVE_BYTES + count
                            )
                                reject("Not enough space to open this project")
                            nextSpaceCheck = copied + SPACE_CHECK_INTERVAL_BYTES
                        }
                        copied += count
                    }
                    .also { out.fd.sync() }
            }
        if (sha != expectedSha)
            reject("A project file was modified; its contents do not match the manifest")
    }

    /**
     * Streams one entry, enforcing its exact size, CRC-32 and compression ratio. Returns SHA-256.
     */
    private fun stream(
        file: RandomAccessFile,
        entry: Entry,
        size: Long,
        out: OutputStream,
        isCancelled: () -> Boolean,
        beforeWrite: (Int) -> Unit = {},
    ): String {
        if (
            entry.method == 8 &&
                entry.size > 1024 * 1024 &&
                entry.size > entry.compressed * ProjectBundleFormat.MAX_DEFLATE_RATIO
        ) {
            reject("A project file expands too much to be safe")
        }
        val sha = MessageDigest.getInstance("SHA-256")
        val crc = CRC32()
        var written = 0L
        fun emit(buffer: ByteArray, count: Int) {
            if (written + count > size) reject("A project file is larger than its manifest says")
            beforeWrite(count)
            out.write(buffer, 0, count)
            sha.update(buffer, 0, count)
            crc.update(buffer, 0, count)
            written += count
        }
        file.seek(entry.dataStart)
        val input = ByteArray(64 * 1024)
        var remaining = entry.compressed
        if (entry.method == 0) {
            while (remaining > 0) {
                if (isCancelled()) throw CancellationException("Project import cancelled")
                val read = file.read(input, 0, minOf(input.size.toLong(), remaining).toInt())
                if (read < 0) reject("The project file is truncated")
                emit(input, read)
                remaining -= read
            }
        } else {
            val inflater = Inflater(true)
            val output = ByteArray(64 * 1024)
            try {
                while (!inflater.finished()) {
                    if (isCancelled()) throw CancellationException("Project import cancelled")
                    if (inflater.needsInput()) {
                        if (remaining <= 0) reject("The project file is truncated")
                        val read =
                            file.read(input, 0, minOf(input.size.toLong(), remaining).toInt())
                        if (read < 0) reject("The project file is truncated")
                        inflater.setInput(input, 0, read)
                        remaining -= read
                    }
                    val count = inflater.inflate(output)
                    if (count > 0) emit(output, count)
                    else if (inflater.needsDictionary())
                        reject("The project file uses unsupported compression")
                }
            } catch (error: DataFormatException) {
                reject("A project file is damaged")
            } finally {
                inflater.end()
            }
        }
        if (written != size || crc.value != entry.crc)
            reject("A project file is damaged or truncated")
        return sha.digest().toHex()
    }

    /** Media type from leading bytes, never from a file name. */
    fun sniff(file: File): String? {
        val head = ByteArray(16)
        val read = file.inputStream().use { it.read(head) }
        if (read < 12) return null
        return when {
            head
                .copyOf(8)
                .contentEquals(
                    byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
                ) -> "image/png"
            head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() && head[2] == 0xFF.toByte() ->
                "image/jpeg"
            String(head, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                String(head, 8, 4, Charsets.US_ASCII) == "WEBP" -> "image/webp"
            String(head, 4, 4, Charsets.US_ASCII) == "ftyp" &&
                String(head, 8, 4, Charsets.US_ASCII) in
                    setOf("heic", "heix", "mif1", "msf1", "heif") -> "image/heif"
            else -> null
        }
    }

    /** PNG IHDR width and height, or null when the file is not a PNG. */
    fun pngSize(file: File): Pair<Int, Int>? {
        val head = ByteArray(24)
        if (file.inputStream().use { it.read(head) } < 24 || sniff(file) != "image/png") return null
        if (String(head, 12, 4, Charsets.US_ASCII) != "IHDR") return null
        val buffer = ByteBuffer.wrap(head).order(ByteOrder.BIG_ENDIAN)
        return buffer.getInt(16) to buffer.getInt(20)
    }

    private fun utf8(bytes: ByteArray): String =
        try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (error: CharacterCodingException) {
            reject("The project contains text that is not UTF-8")
        }

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    private fun u16(bytes: ByteArray, at: Int) =
        (bytes[at].toInt() and 0xFF) or ((bytes[at + 1].toInt() and 0xFF) shl 8)

    private fun u32(bytes: ByteArray, at: Int) =
        (u16(bytes, at).toLong()) or (u16(bytes, at + 2).toLong() shl 16)

    private fun reject(reason: String): Nothing = throw BundleFormatException(reason)
}

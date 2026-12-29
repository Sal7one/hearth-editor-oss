package com.sal7one.heartheditor

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.zip.CRC32

/** Bytes for one bundle entry. A file source is read twice: once to digest, once to copy. */
internal sealed interface BundleSource {
    fun open(): InputStream

    class Bytes(val data: ByteArray) : BundleSource {
        override fun open(): InputStream = data.inputStream()
    }

    class FromFile(val file: File) : BundleSource {
        override fun open(): InputStream = file.inputStream()
    }
}

internal data class BundleDigest(val bytes: Long, val sha256: String, val crc32: Long)

/**
 * Writes `.hearthproj` format 1: every entry STORED with a UTF-8 name, fixed timestamp, regular
 * file mode, no extra fields and no data descriptors. Pure java.io, so host tests exercise it.
 */
internal object ProjectBundleWriter {
    private const val MAX_ZIP32 = 0xFFFF_FFFEL
    private const val DOS_DATE = (1 shl 5) or 1 // 1980-01-01; the time field is zero

    fun digest(source: BundleSource, isCancelled: () -> Boolean = { false }): BundleDigest {
        val sha = MessageDigest.getInstance("SHA-256")
        val crc = CRC32()
        var total = 0L
        source.open().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                if (isCancelled()) throw CancellationException("Project export cancelled")
                val read = input.read(buffer)
                if (read < 0) break
                sha.update(buffer, 0, read)
                crc.update(buffer, 0, read)
                total += read
            }
        }
        return BundleDigest(total, sha.digest().toHex(), crc.value)
    }

    /** Copies the verified cache archive to a caller-owned provider stream with bounded checks. */
    fun copyToDestination(
        archive: File,
        destination: OutputStream,
        isCancelled: () -> Boolean = { false },
    ): Long {
        val expected = archive.length()
        var total = 0L
        archive.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                if (isCancelled()) throw CancellationException("Project export cancelled")
                val read = input.read(buffer)
                if (read < 0) break
                destination.write(buffer, 0, read)
                total += read
            }
        }
        if (isCancelled()) throw CancellationException("Project export cancelled")
        check(total == expected) { "The prepared project file changed during publication" }
        return total
    }

    /**
     * Writes [entries] in order (the first must be `mimetype`). Each source must still match its
     * [BundleDigest]; a file that changed after it was digested aborts the write.
     */
    fun write(
        target: File,
        entries: List<Triple<String, BundleSource, BundleDigest>>,
        isCancelled: () -> Boolean = { false },
    ) {
        require(entries.firstOrNull()?.first == "mimetype") { "mimetype must be the first entry" }
        val central = mutableListOf<Pair<ByteArray, Long>>()
        FileOutputStream(target).use { file ->
            val out = CountingOutput(file)
            for ((name, source, digest) in entries) {
                val nameBytes = name.encodeToByteArray()
                val offset = out.count
                out.write(localHeader(nameBytes, digest))
                val written = copyChecked(source, out, isCancelled)
                check(written == digest) { "A project file changed while it was being exported" }
                central += centralHeader(nameBytes, digest, offset) to offset
                check(out.count < MAX_ZIP32) { "The project is too large for format 1" }
            }
            val centralOffset = out.count
            central.forEach { out.write(it.first) }
            val centralSize = out.count - centralOffset
            check(out.count < MAX_ZIP32 && entries.size <= 0xFFFF) {
                "The project is too large for format 1"
            }
            out.write(
                le(22) {
                    putInt(0x06054b50)
                    putShort(0)
                    putShort(0)
                    putShort(entries.size.toShort())
                    putShort(entries.size.toShort())
                    putInt(centralSize.toInt())
                    putInt(centralOffset.toInt())
                    putShort(0)
                }
            )
            file.flush()
            file.fd.sync()
        }
    }

    private fun localHeader(name: ByteArray, digest: BundleDigest) =
        le(30 + name.size) {
            putInt(0x04034b50)
            putShort(20)
            putShort(0x0800)
            putShort(0)
            putShort(0)
            putShort(DOS_DATE.toShort())
            putInt(digest.crc32.toInt())
            putInt(digest.bytes.toInt())
            putInt(digest.bytes.toInt())
            putShort(name.size.toShort())
            putShort(0)
            put(name)
        }

    private fun centralHeader(name: ByteArray, digest: BundleDigest, offset: Long) =
        le(46 + name.size) {
            putInt(0x02014b50)
            putShort(0x0314) // Unix, spec 2.0
            putShort(20)
            putShort(0x0800)
            putShort(0)
            putShort(0)
            putShort(DOS_DATE.toShort())
            putInt(digest.crc32.toInt())
            putInt(digest.bytes.toInt())
            putInt(digest.bytes.toInt())
            putShort(name.size.toShort())
            putShort(0)
            putShort(0)
            putShort(0)
            putShort(0)
            putInt(0x81A4 shl 16) // regular file, 0644
            putInt(offset.toInt())
            put(name)
        }

    private fun copyChecked(
        source: BundleSource,
        out: OutputStream,
        isCancelled: () -> Boolean,
    ): BundleDigest {
        val sha = MessageDigest.getInstance("SHA-256")
        val crc = CRC32()
        var total = 0L
        source.open().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                if (isCancelled()) throw CancellationException("Project export cancelled")
                val read = input.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
                sha.update(buffer, 0, read)
                crc.update(buffer, 0, read)
                total += read
            }
        }
        return BundleDigest(total, sha.digest().toHex(), crc.value)
    }

    private inline fun le(size: Int, fill: ByteBuffer.() -> Unit): ByteArray =
        ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(fill).array()

    private class CountingOutput(private val out: OutputStream) : OutputStream() {
        var count = 0L
            private set

        override fun write(b: Int) {
            out.write(b)
            count++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            count += len
        }
    }
}

internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

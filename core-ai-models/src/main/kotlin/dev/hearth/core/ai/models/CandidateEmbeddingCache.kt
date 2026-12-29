package dev.hearth.core.ai.models

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.LinkedHashMap
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.CheckedOutputStream

/**
 * Process-memory + optional atomic binary disk cache for fixed app-supplied candidate descriptions.
 * Never stores user query text or preview image embeddings.
 *
 * HGE2 version 2 stores model/backend identity, hashed prompt keys, little-endian vectors
 * and a checksum. An incomplete or corrupt file is a cache miss for the entire batch.
 */
internal class CandidateEmbeddingCache(
    private val modelIdentity: String,
    private val capacity: Int = 256,
    private val backingFile: File? = null,
) {
    init {
        require(modelIdentity.isNotBlank() && modelIdentity.length <= 256 && capacity in 1..512)
    }

    private val entries = object : LinkedHashMap<String, FloatArray>(capacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FloatArray>?): Boolean =
            size > capacity
    }
    private var loadedFromDisk = false
    private var dirty = false

    val size: Int
        get() {
            ensureLoaded()
            return entries.size
        }

    // Access is serialized by Gemma2LocalDecisionBackend's process-wide inference mutex.
    fun get(text: String): FloatArray? {
        ensureLoaded()
        return entries[key(text)]?.copyOf()
    }

    /** Zero-copy read for internal read-only SIMD batch scoring under the backend mutex. */
    internal fun getReadOnly(text: String): FloatArray? {
        ensureLoaded()
        return entries[key(text)]
    }

    fun put(text: String, value: FloatArray) {
        ensureLoaded()
        require(value.size == EmbeddingSimilarity.DIMENSION && value.all { it.isFinite() })
        entries[key(text)] = value.copyOf()
        dirty = true
    }

    /** Batch unique misses only. Preserve order and ties between distinct IDs with the same text. */
    fun resolve(descriptions: List<String>, embedBatch: (List<String>) -> List<FloatArray>): List<FloatArray> {
        val resolved = mutableMapOf<String, FloatArray>()
        val missing = descriptions.distinct().filter { text ->
            val row = getReadOnly(text)?.takeIf(EmbeddingSimilarity::isUnitVector)
            if (row != null) resolved[text] = row
            row == null
        }
        if (missing.isNotEmpty()) {
            val rows = embedBatch(missing)
            require(rows.size == missing.size) { "Incomplete candidate embedding batch" }
            // Validate the complete batch before changing the cache.
            rows.forEach {
                EmbeddingSimilarity.normalizeInPlace(it)
                require(EmbeddingSimilarity.isUnitVector(it)) { "Invalid candidate embedding" }
            }
            missing.forEachIndexed { index, text ->
                resolved[text] = rows[index]
                put(text, rows[index])
            }
            persistIfDirty()
        }
        return descriptions.map { resolved.getValue(it) }
    }

    /** Atomically flushes dirty fixed-candidate entries to app-private cache storage. */
    fun persistIfDirty() {
        val target = backingFile ?: return
        if (!dirty) return
        runCatching {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, ".${target.name}.tmp")
            val idBytes = modelIdentity.toByteArray(Charsets.UTF_8)
            val rowBuf = ByteBuffer.allocate(EmbeddingSimilarity.DIMENSION * 4).order(ByteOrder.LITTLE_ENDIAN)
            val checksum = CRC32()
            val output = BufferedOutputStream(tmp.outputStream(), 64 * 1024)
            DataOutputStream(CheckedOutputStream(output, checksum)).use { out ->
                out.writeBytes(MAGIC)
                out.writeInt(FORMAT_VERSION)
                out.writeInt(EmbeddingSimilarity.DIMENSION)
                out.writeInt(idBytes.size)
                out.write(idBytes)
                out.writeInt(entries.size)
                for ((k, vec) in entries) {
                    val keyBytes = k.toByteArray(Charsets.UTF_8)
                    out.writeInt(keyBytes.size)
                    out.write(keyBytes)
                    rowBuf.clear()
                    for (i in 0 until EmbeddingSimilarity.DIMENSION) {
                        rowBuf.putFloat(vec[i])
                    }
                    out.write(rowBuf.array())
                }
                out.writeLong(checksum.value)
                out.flush()
            }
            Files.move(
                tmp.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
            dirty = false
        }
    }

    fun ensureLoaded() {
        if (loadedFromDisk) return
        loadedFromDisk = true
        val file = backingFile ?: return
        if (!file.isFile || file.length() < 24L || file.length() > 8L * 1024 * 1024) return
        runCatching {
            val checksum = CRC32()
            val source = BufferedInputStream(file.inputStream(), 64 * 1024)
            DataInputStream(CheckedInputStream(source, checksum)).use { input ->
                val magic = ByteArray(4)
                input.readFully(magic)
                if (String(magic, Charsets.US_ASCII) != MAGIC) return
                val version = input.readInt()
                val dim = input.readInt()
                if (version != FORMAT_VERSION || dim != EmbeddingSimilarity.DIMENSION) return
                val idLen = input.readInt()
                if (idLen <= 0 || idLen > 512) return
                val idBytes = ByteArray(idLen)
                input.readFully(idBytes)
                if (String(idBytes, Charsets.UTF_8) != modelIdentity) return
                val count = input.readInt()
                if (count <= 0 || count > capacity) return
                val rawRow = ByteArray(dim * 4)
                val rowBuf = ByteBuffer.wrap(rawRow).order(ByteOrder.LITTLE_ENDIAN)
                val restored = linkedMapOf<String, FloatArray>()
                repeat(count) {
                    val keyLen = input.readInt()
                    if (keyLen != 64) return
                    val keyBytes = ByteArray(keyLen)
                    input.readFully(keyBytes)
                    input.readFully(rawRow)
                    rowBuf.clear()
                    val vec = FloatArray(dim) { rowBuf.getFloat() }
                    val key = String(keyBytes, Charsets.UTF_8)
                    if (vec.any { !it.isFinite() } || restored.put(key, vec) != null) return
                }
                val expected = checksum.value
                if (input.readLong() != expected || input.read() != -1) return
                entries.putAll(restored)
            }
        }
    }

    private fun key(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(modelIdentity.toByteArray(Charsets.UTF_8))
        digest.update(0)
        digest.update(text.toByteArray(Charsets.UTF_8))
        val bytes = digest.digest()
        val chars = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val b = bytes[i].toInt() and 0xff
            chars[i * 2] = HEX[b ushr 4]
            chars[i * 2 + 1] = HEX[b and 0x0f]
        }
        return String(chars)
    }

    private companion object {
        const val MAGIC = "HGE2"
        const val FORMAT_VERSION = 2
        val HEX = "0123456789abcdef".toCharArray()
    }
}

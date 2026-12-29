package dev.hearth.editor.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

const val JOURNAL_VERSION = 1

/** One committed command after a checkpoint. [revision] is always [baseRevision] + 1. */
@Serializable
data class JournalEntry(
    val journalVersion: Int,
    val projectId: String,
    val baseRevision: Long,
    val revision: Long,
    val command: DocumentCommand,
) {
    init {
        require(journalVersion == JOURNAL_VERSION) { "Unsupported journal version $journalVersion" }
        require(DocumentSchema.isValidId(projectId)) { "Invalid project ID" }
        require(baseRevision in 0 until Long.MAX_VALUE && revision == baseRevision + 1) {
            "Journal revisions are not consecutive"
        }
    }
}

/**
 * Line framing: `<crc32 as 8 lowercase hex> <payload byte length> <compact JSON payload>\n`.
 * CRC-32 (IEEE) detects accidental damage such as a torn append. It is not authentication.
 */
internal object JournalRecord {
    const val MAX_PAYLOAD_BYTES: Int = 64 * 1024
    private const val LINE_FEED: Byte = 0x0A
    private const val SPACE: Byte = 0x20
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = false }

    fun encode(entry: JournalEntry): ByteArray {
        val payload = json.encodeToString(JournalEntry.serializer(), entry).encodeToByteArray()
        require(payload.size <= MAX_PAYLOAD_BYTES) { "Journal entry exceeds its size limit" }
        val crc = (Crc32.of(payload, 0, payload.size).toLong() and 0xFFFF_FFFFL).toString(16).padStart(8, '0')
        return "$crc ${payload.size} ".encodeToByteArray() + payload + LINE_FEED
    }

    /** A framing/CRC failure is [Frame.Damaged]; a checksummed payload that will not decode is [Frame.Undecodable]. */
    sealed interface Frame {
        val end: Int

        data class Valid(val entry: JournalEntry, override val end: Int) : Frame
        data class Damaged(val reason: String, override val end: Int) : Frame
        data class Undecodable(val reason: String, override val end: Int) : Frame
    }

    /** Reads the record starting at [start]. A missing line feed is damage that ends at the input end. */
    fun read(bytes: ByteArray, start: Int): Frame {
        var lineEnd = start
        while (lineEnd < bytes.size && bytes[lineEnd] != LINE_FEED) lineEnd++
        if (lineEnd == bytes.size) return Frame.Damaged("Record has no terminating line feed", bytes.size)
        val end = lineEnd + 1
        if (lineEnd - start < 11 || bytes[start + 8] != SPACE) return Frame.Damaged("Malformed record header", end)
        val crc = hexValue(bytes, start) ?: return Frame.Damaged("Malformed record checksum", end)
        var cursor = start + 9
        var length = 0L
        val digitsStart = cursor
        while (cursor < lineEnd && bytes[cursor].toInt() in '0'.code..'9'.code && cursor - digitsStart < 8) {
            length = length * 10 + (bytes[cursor].toInt() - '0'.code)
            cursor++
        }
        val canonicalLength = cursor > digitsStart && !(bytes[digitsStart].toInt() == '0'.code && cursor - digitsStart > 1)
        if (!canonicalLength || cursor >= lineEnd || bytes[cursor] != SPACE) return Frame.Damaged("Malformed record length", end)
        val payloadStart = cursor + 1
        if (length != (lineEnd - payloadStart).toLong() || length !in 1L..MAX_PAYLOAD_BYTES.toLong()) {
            return Frame.Damaged("Record length does not match its payload", end)
        }
        if (Crc32.of(bytes, payloadStart, lineEnd) != crc) return Frame.Damaged("Record checksum mismatch", end)
        return try {
            val text = bytes.decodeToString(payloadStart, lineEnd, throwOnInvalidSequence = true)
            Frame.Valid(json.decodeFromString(JournalEntry.serializer(), text), end)
        } catch (error: IllegalArgumentException) {
            Frame.Undecodable(error.message ?: "Checksummed record does not decode", end)
        } catch (error: CharacterCodingException) {
            Frame.Undecodable("Checksummed record is not UTF-8", end)
        }
    }

    private fun hexValue(bytes: ByteArray, start: Int): Int? {
        var value = 0L
        for (index in start until start + 8) {
            val digit = when (val byte = bytes[index].toInt()) {
                in '0'.code..'9'.code -> byte - '0'.code
                in 'a'.code..'f'.code -> byte - 'a'.code + 10
                else -> return null
            }
            value = value * 16 + digit
        }
        return value.toInt()
    }
}

/** CRC-32/ISO-HDLC, the zlib/PNG/ZIP checksum; "123456789" gives 0xcbf43926. */
internal object Crc32 {
    private val table = IntArray(256) { index ->
        var crc = index
        repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0xEDB88320.toInt() else crc ushr 1 }
        crc
    }

    fun of(bytes: ByteArray, from: Int, to: Int): Int {
        var crc = -1
        for (index in from until to) crc = table[(crc xor bytes[index].toInt()) and 0xFF] xor (crc ushr 8)
        return crc.inv()
    }
}

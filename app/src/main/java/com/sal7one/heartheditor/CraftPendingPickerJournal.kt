package com.sal7one.heartheditor

import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.util.UUID
import kotlinx.serialization.json.*

internal enum class CraftPendingPickerKind {
    OPEN_PHOTO, OPEN_VIDEO, OPEN_ANY, ADD_PHOTO, ADD_ANY, ADD_OVERLAY, ADD_SOUNDTRACK;

    val hasPlacement get() = this == ADD_OVERLAY || this == ADD_SOUNDTRACK
    val addsToProject get() = hasPlacement || this == ADD_PHOTO || this == ADD_ANY
}

internal enum class CraftPendingPickerPhase { WAITING, DELIVERED, PROCESSING }

/** OPEN kinds use a project ID allocated before launch; ADD kinds use the existing project ID. */
internal data class CraftPendingPickerRecord(
    val token: String,
    val kind: CraftPendingPickerKind,
    val projectId: String,
    val phase: CraftPendingPickerPhase,
    val uris: List<String> = emptyList(),
    /** ADD requests are bound to the native session active when the picker opened. */
    val sessionId: String? = null,
    val sequenceId: String? = null,
    val placementTick: Long? = null,
)

internal sealed interface CraftPendingPickerRecovery {
    data object None : CraftPendingPickerRecovery
    data class Waiting(val record: CraftPendingPickerRecord) : CraftPendingPickerRecovery
    data class Delivered(val record: CraftPendingPickerRecord) : CraftPendingPickerRecovery
    /** Import may already have committed. Reconcile the target; never blindly replay it. */
    data class Processing(val record: CraftPendingPickerRecord) : CraftPendingPickerRecovery
    data class Incident(val message: String) : CraftPendingPickerRecovery
}

internal enum class CraftPickerRejection { STALE, UNSAFE, RECOVERY_NEEDED, PERSISTENCE_FAILED }

internal sealed interface CraftPickerDelivery {
    data class Accepted(val record: CraftPendingPickerRecord) : CraftPickerDelivery
    data class Duplicate(val record: CraftPendingPickerRecord) : CraftPickerDelivery
    data class Cancelled(val record: CraftPendingPickerRecord) : CraftPickerDelivery
    /** The caller must visibly report this and retain or return the original URI(s) to the user. */
    data class Rejected(val reason: CraftPickerRejection, val uris: List<String>) : CraftPickerDelivery
}

/**
 * One system picker request. Use one serialized instance. No callback is imported automatically;
 * the Android adapter owns URI permissions, user-visible recovery, and reconciliation with Craft.
 * Its atomic writer is shared with the publication journal and owns no caller-provided media.
 */
internal class CraftPendingPickerJournal(
    private val manifest: File,
    private val writer: CraftPublicationAtomicWriter,
) {
    @Synchronized
    fun inspect(): CraftPendingPickerRecovery {
        val parent = manifest.parentFile ?: return incident("Picker storage is missing")
        if (Files.isSymbolicLink(parent.toPath()) || !Files.isDirectory(parent.toPath(), LinkOption.NOFOLLOW_LINKS))
            return incident("Picker storage is missing or unsafe")
        if (interrupted()) return incident("Picker request metadata needs recovery")
        if (!existsNoFollow(manifest)) return CraftPendingPickerRecovery.None
        if (Files.isSymbolicLink(manifest.toPath()) || !Files.isRegularFile(manifest.toPath(), LinkOption.NOFOLLOW_LINKS))
            return incident("Picker request metadata is not a regular file")
        val record = runCatching { decode(readBounded()) }.getOrNull()
            ?: return incident("Picker request metadata is invalid or unsupported")
        return when (record.phase) {
            CraftPendingPickerPhase.WAITING -> CraftPendingPickerRecovery.Waiting(record)
            CraftPendingPickerPhase.DELIVERED -> CraftPendingPickerRecovery.Delivered(record)
            CraftPendingPickerPhase.PROCESSING -> CraftPendingPickerRecovery.Processing(record)
        }
    }

    /** Record before launching. Another pending request is never overwritten. */
    @Synchronized
    fun begin(record: CraftPendingPickerRecord) {
        require(record.phase == CraftPendingPickerPhase.WAITING && record.uris.isEmpty())
        requireValid(record)
        check(inspect() == CraftPendingPickerRecovery.None) { "A picker request already needs attention" }
        writer.write(manifest, encode(record))
    }

    /** Persist matching results before consumption. Rejections return all original URIs to the caller. */
    @Synchronized
    fun deliver(token: String, uris: List<String>): CraftPickerDelivery {
        val returned = uris.toList()
        if (!canonicalUuid(token)) return CraftPickerDelivery.Rejected(CraftPickerRejection.STALE, returned)
        val record = when (val current = inspect()) {
            is CraftPendingPickerRecovery.Waiting -> current.record
            is CraftPendingPickerRecovery.Delivered -> current.record
            is CraftPendingPickerRecovery.Processing -> current.record
            CraftPendingPickerRecovery.None -> return CraftPickerDelivery.Rejected(CraftPickerRejection.STALE, returned)
            is CraftPendingPickerRecovery.Incident -> return CraftPickerDelivery.Rejected(CraftPickerRejection.RECOVERY_NEEDED, returned)
        }
        if (record.token != token) return CraftPickerDelivery.Rejected(CraftPickerRejection.STALE, returned)
        if (record.phase != CraftPendingPickerPhase.WAITING) {
            return if (returned == record.uris) CraftPickerDelivery.Duplicate(record)
            else CraftPickerDelivery.Rejected(CraftPickerRejection.STALE, returned)
        }
        if (returned.isEmpty()) return CraftPickerDelivery.Cancelled(record)
        val next = record.copy(phase = CraftPendingPickerPhase.DELIVERED, uris = returned)
        val encoded = runCatching {
            requireValid(next)
            encode(next).also { require(it.size <= 512 * 1024 - 256) }
        }.getOrNull() ?: return CraftPickerDelivery.Rejected(CraftPickerRejection.UNSAFE, returned)
        try {
            writer.write(manifest, encoded)
        } catch (_: Exception) {
            // The writer may have failed before or after publication. The adapter must retain the
            // callback URIs and inspect the journal before deciding what to do next.
            return CraftPickerDelivery.Rejected(CraftPickerRejection.PERSISTENCE_FAILED, returned)
        }
        return CraftPickerDelivery.Accepted(next)
    }

    /** Mark before any media copy or native mutation; a restart at this phase needs reconciliation. */
    @Synchronized
    fun markProcessing(expected: CraftPendingPickerRecord): CraftPendingPickerRecord {
        require(expected.phase == CraftPendingPickerPhase.DELIVERED)
        val actual = (inspect() as? CraftPendingPickerRecovery.Delivered)?.record
        check(actual == expected) { "The picker result changed or needs recovery" }
        val next = expected.copy(phase = CraftPendingPickerPhase.PROCESSING)
        writer.write(manifest, encode(next))
        return next
    }

    /** Only after the adapter has confirmed the intended project update succeeded. */
    @Synchronized
    fun finishProcessing(expected: CraftPendingPickerRecord) {
        require(expected.phase == CraftPendingPickerPhase.PROCESSING)
        val actual = (inspect() as? CraftPendingPickerRecovery.Processing)?.record
        check(actual == expected) { "The picker result changed or needs recovery" }
        Files.delete(manifest.toPath())
    }

    /** The system picker returned no URI and the user explicitly cancelled. */
    @Synchronized
    fun cancelWaiting(expected: CraftPendingPickerRecord) {
        require(expected.phase == CraftPendingPickerPhase.WAITING)
        val actual = (inspect() as? CraftPendingPickerRecovery.Waiting)?.record
        check(actual == expected) { "The picker request changed or needs recovery" }
        Files.delete(manifest.toPath())
    }

    /** Explicit user decision after a delivered URI cannot or should not be imported. */
    @Synchronized
    fun discardDelivered(expected: CraftPendingPickerRecord) {
        require(expected.phase == CraftPendingPickerPhase.DELIVERED)
        val actual = (inspect() as? CraftPendingPickerRecovery.Delivered)?.record
        check(actual == expected) { "The picker result changed or needs recovery" }
        Files.delete(manifest.toPath())
    }

    private fun requireValid(record: CraftPendingPickerRecord) {
        require(canonicalUuid(record.token) && canonicalUuid(record.projectId))
        if (record.kind.addsToProject)
            require(record.sessionId != null && canonicalUuid(record.sessionId))
        else require(record.sessionId == null)
        if (record.kind.hasPlacement) {
            require((record.sequenceId?.toLongOrNull() ?: 0L) > 0 && (record.placementTick ?: -1L) >= 0L)
        } else require(record.sequenceId == null && record.placementTick == null)
        if (record.phase == CraftPendingPickerPhase.WAITING) {
            require(record.uris.isEmpty())
            return
        }
        val max = if (record.kind == CraftPendingPickerKind.ADD_ANY) 64 else 1
        require(record.uris.size in 1..max)
        require(record.uris.distinct().size == record.uris.size)
        require(record.uris.sumOf { it.length.toLong() } <= 256 * 1024)
        record.uris.forEach { raw ->
            require(raw.length in 1..8192 && raw.none { it.code < 32 || it.code == 127 })
            val uri = URI(raw)
            require(uri.scheme.equals("content", ignoreCase = true) && !uri.rawAuthority.isNullOrBlank())
            require(uri.rawFragment == null)
        }
    }

    private fun encode(record: CraftPendingPickerRecord): ByteArray =
        buildJsonObject {
            put("version", 1)
            put("token", record.token)
            put("kind", record.kind.name)
            put("projectId", record.projectId)
            put("phase", record.phase.name)
            if (record.sessionId == null) put("sessionId", JsonNull) else put("sessionId", record.sessionId)
            if (record.kind.hasPlacement) {
                put("sequenceId", requireNotNull(record.sequenceId))
                put("placementTick", requireNotNull(record.placementTick))
            }
            put("uris", buildJsonArray { record.uris.forEach { add(JsonPrimitive(it)) } })
        }.toString().encodeToByteArray()

    private fun decode(bytes: ByteArray): CraftPendingPickerRecord {
        val text = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
        val obj = Json.parseToJsonElement(text) as? JsonObject ?: error("Expected an object")
        val kind = CraftPendingPickerKind.valueOf(obj.getValue("kind").jsonPrimitive.content)
        val fields = setOf("version", "token", "kind", "projectId", "phase", "uris", "sessionId")
        require(obj.keys == if (kind.hasPlacement) fields + setOf("sequenceId", "placementTick") else fields)
        val version = obj["version"] as? JsonPrimitive
        require(version?.isString == false && version.intOrNull == 1)
        fun value(key: String): String {
            val item = obj[key] as? JsonPrimitive ?: error("Missing field")
            require(item.isString)
            return item.content
        }
        val uris = (obj["uris"] as? JsonArray)?.map { entry ->
            val item = entry as? JsonPrimitive ?: error("Invalid URI")
            require(item.isString)
            item.content
        } ?: error("Missing URI list")
        return CraftPendingPickerRecord(
            value("token"),
            kind,
            value("projectId"),
            CraftPendingPickerPhase.valueOf(value("phase")),
            uris,
            obj["sessionId"]?.let { if (it is JsonNull) null else value("sessionId") },
            if (kind.hasPlacement) value("sequenceId") else null,
            (obj["placementTick"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull,
        ).also(::requireValid)
    }

    private fun readBounded(): ByteArray =
        Files.newInputStream(manifest.toPath(), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size() + count <= 512 * 1024)
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }

    private fun interrupted() =
        listOf(File(manifest.parentFile, "${manifest.name}.new"), File(manifest.parentFile, "${manifest.name}.bak"))
            .any(::existsNoFollow)

    private fun canonicalUuid(value: String) =
        runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false)

    private fun existsNoFollow(file: File) = Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)
    private fun incident(message: String) = CraftPendingPickerRecovery.Incident(message)
}

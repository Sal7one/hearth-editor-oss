package com.sal7one.heartheditor

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** The implementation must replace the manifest atomically or leave its prior bytes intact. */
internal fun interface CraftPublicationAtomicWriter {
    fun write(file: File, bytes: ByteArray)
}

internal enum class CraftPublicationPhase { READY, COPYING }

internal data class CraftPublicationRecord(
    val projectId: String,
    val stagedName: String,
    val mime: String,
    val displayName: String,
    val phase: CraftPublicationPhase,
)

internal sealed interface CraftPublicationRecovery {
    data object None : CraftPublicationRecovery
    data class Ready(val record: CraftPublicationRecord, val stagedFile: File) : CraftPublicationRecovery
    data class Copying(val record: CraftPublicationRecord, val stagedFile: File) : CraftPublicationRecovery
    /** All bytes remain untouched; report an incident instead of guessing whether a copy completed. */
    data class Incident(val message: String) : CraftPublicationRecovery
}

/**
 * One completed rendered export awaiting publication. This journal does not write a provider URI,
 * publish output, delete the staged file, or infer that an orphaned render is complete.
 *
 * Use a single instance per project while publishing. The caller obtains [exports] through the
 * guarded project store and serializes publication operations for that project. [inspect] never
 * repairs files. Interruption around a provider write is deliberately reported as uncertain.
 */
internal class CraftPublicationJournal(
    private val exports: File,
    private val writer: CraftPublicationAtomicWriter,
) {
    private val manifest = File(exports, "pending-publication.json")

    @Synchronized
    fun inspect(): CraftPublicationRecovery {
        if (!safeDirectories()) return incident("The export directory is missing or unsafe")
        if (metadataInterrupted()) return incident("Publication metadata needs recovery")
        if (!existsNoFollow(manifest)) return CraftPublicationRecovery.None
        if (Files.isSymbolicLink(manifest.toPath()) || !Files.isRegularFile(manifest.toPath(), LinkOption.NOFOLLOW_LINKS))
            return incident("Publication metadata is not a regular file")
        val record = runCatching { decode(readBounded(manifest)) }.getOrNull()
            ?: return incident("Publication metadata is invalid or unsupported")
        val staged = stagedFile(record)
            ?: return incident("The rendered export is missing, empty or unsafe")
        return when (record.phase) {
            CraftPublicationPhase.READY -> CraftPublicationRecovery.Ready(record, staged)
            CraftPublicationPhase.COPYING -> CraftPublicationRecovery.Copying(record, staged)
        }
    }

    /** Call only after the native engine reports a completed, verified single-file render. */
    @Synchronized
    fun prepare(record: CraftPublicationRecord) {
        require(record.phase == CraftPublicationPhase.READY)
        requireValid(record)
        check(inspect() == CraftPublicationRecovery.None) { "A publication already needs attention" }
        check(stagedFile(record) != null) { "The rendered export is missing, empty or unsafe" }
        writer.write(manifest, encode(record))
    }

    /** Call before opening or writing the selected destination. */
    @Synchronized
    fun markCopying(expected: CraftPublicationRecord): CraftPublicationRecord {
        require(expected.phase == CraftPublicationPhase.READY)
        val current = inspect() as? CraftPublicationRecovery.Ready
        check(current?.record == expected) { "The pending export changed or needs recovery" }
        val next = expected.copy(phase = CraftPublicationPhase.COPYING)
        writer.write(manifest, encode(next))
        return next
    }

    /** Explicit cancellation; the caller decides whether to retain or discard the staged render. */
    @Synchronized
    fun cancelReady(expected: CraftPublicationRecord) {
        require(expected.phase == CraftPublicationPhase.READY)
        val current = inspect() as? CraftPublicationRecovery.Ready
        check(current?.record == expected) { "The pending export changed or needs recovery" }
        Files.delete(manifest.toPath())
    }

    /** Only after the user acknowledges the earlier destination may be incomplete. */
    @Synchronized
    fun retryUncertain(expected: CraftPublicationRecord): CraftPublicationRecord {
        require(expected.phase == CraftPublicationPhase.COPYING)
        val current = inspect() as? CraftPublicationRecovery.Copying
        check(current?.record == expected) { "The pending export changed or needs recovery" }
        val next = expected.copy(phase = CraftPublicationPhase.READY)
        writer.write(manifest, encode(next))
        return next
    }

    /** Call only after the provider stream closes successfully. Never deletes the staged file. */
    @Synchronized
    fun clearAfterSuccessfulCopy(expected: CraftPublicationRecord) {
        require(expected.phase == CraftPublicationPhase.COPYING)
        val current = inspect() as? CraftPublicationRecovery.Copying
        check(current?.record == expected) { "The pending export changed or needs recovery" }
        Files.delete(manifest.toPath())
    }

    private fun safeDirectories(): Boolean {
        val project = exports.parentFile ?: return false
        val root = project.parentFile ?: return false
        return exports.name == "exports" && canonicalUuid(project.name) &&
            listOf(root, project, exports).all {
                !Files.isSymbolicLink(it.toPath()) && Files.isDirectory(it.toPath(), LinkOption.NOFOLLOW_LINKS)
            }
    }

    private fun metadataInterrupted() =
        listOf(File(exports, "${manifest.name}.new"), File(exports, "${manifest.name}.bak"))
            .any(::existsNoFollow)

    private fun stagedFile(record: CraftPublicationRecord): File? {
        if (!runCatching { requireValid(record) }.isSuccess) return null
        val file = File(exports, record.stagedName)
        return file.takeIf {
            !Files.isSymbolicLink(it.toPath()) &&
                Files.isRegularFile(it.toPath(), LinkOption.NOFOLLOW_LINKS) && it.length() > 0
        }
    }

    private fun requireValid(record: CraftPublicationRecord) {
        require(canonicalUuid(record.projectId) && exports.parentFile?.name == record.projectId)
        val stem = record.stagedName.substringBeforeLast('.', "")
        val extension = record.stagedName.substringAfterLast('.', "")
        require(canonicalUuid(stem) && extension.matches(Regex("[a-z0-9]{1,32}")))
        require(record.stagedName == "$stem.$extension")
        require(record.mime.length in 3..128 && record.mime.matches(Regex("[A-Za-z0-9!#$&^_.+-]+/[A-Za-z0-9!#$&^_.+-]+")))
        require(record.displayName.isNotBlank() && record.displayName.length <= 255)
        require(record.displayName.none { it.code < 32 || it.code == 127 })
    }

    private fun encode(record: CraftPublicationRecord): ByteArray =
        buildJsonObject {
            put("version", 1)
            put("projectId", record.projectId)
            put("stagedName", record.stagedName)
            put("mime", record.mime)
            put("displayName", record.displayName)
            put("phase", record.phase.name.lowercase())
        }.toString().encodeToByteArray()

    private fun decode(bytes: ByteArray): CraftPublicationRecord {
        val text = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
        val obj = Json.parseToJsonElement(text) as? JsonObject ?: error("Expected an object")
        require(obj.keys == setOf("version", "projectId", "stagedName", "mime", "displayName", "phase"))
        val version = obj["version"] as? JsonPrimitive
        require(version?.isString == false && version.intOrNull == 1)
        fun value(key: String): String {
            val item = obj[key] as? JsonPrimitive ?: error("Missing field")
            require(item.isString)
            return requireNotNull(item.contentOrNull)
        }
        val phase = when (value("phase")) {
            "ready" -> CraftPublicationPhase.READY
            "copying" -> CraftPublicationPhase.COPYING
            else -> error("Unsupported phase")
        }
        return CraftPublicationRecord(value("projectId"), value("stagedName"), value("mime"), value("displayName"), phase)
            .also(::requireValid)
    }

    private fun readBounded(file: File): ByteArray =
        Files.newInputStream(file.toPath(), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size() + count <= 16 * 1024)
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }

    private fun canonicalUuid(value: String) =
        runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false)

    private fun existsNoFollow(file: File) = Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)

    private fun incident(message: String) = CraftPublicationRecovery.Incident(message)
}

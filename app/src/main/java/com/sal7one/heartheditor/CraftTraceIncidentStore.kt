package com.sal7one.heartheditor

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.channels.FileChannel
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.UUID
import kotlinx.serialization.json.*

internal data class CraftTraceIncident(val id: String, val projectId: String, val timestampMs: Long, val message: String)

internal sealed interface CraftTraceIncidentWrite {
    data class Persisted(val incident: CraftTraceIncident) : CraftTraceIncidentWrite
    data class InMemory(val incident: CraftTraceIncident, val reason: String) : CraftTraceIncidentWrite
    /** Report immediately: the bounded in-process fallback is also full. */
    data class Unrecorded(val reason: String) : CraftTraceIncidentWrite
}

internal data class CraftTraceIncidentReport(
    val incidents: List<CraftTraceIncident>,
    val problems: List<String>,
    val moreOnDisk: Boolean,
)

internal fun interface CraftTraceIncidentAtomicWriter {
    fun write(directory: Path, name: String, bytes: ByteArray)
}

private object CraftTraceIncidentFileWriter : CraftTraceIncidentAtomicWriter {
    override fun write(directory: Path, name: String, bytes: ByteArray) {
        val temporary = directory.resolve(".$name.${UUID.randomUUID()}.partial")
        val destination = directory.resolve(name)
        try {
            FileChannel.open(temporary, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE,
                LinkOption.NOFOLLOW_LINKS).use { channel ->
                val data = ByteBuffer.wrap(bytes)
                while (data.hasRemaining()) check(channel.write(data) > 0) { "Incident write stopped" }
                channel.force(true)
            }
            // A hard-link publication is atomic and fails if the name already exists. Unlike
            // ATOMIC_MOVE, it cannot replace another incident if the destination races us.
            Files.createLink(destination, temporary)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }
}

/** Append-only trace-failure notices. Inspection never repairs, rewrites or clears evidence. */
internal class CraftTraceIncidentStore internal constructor(
    private val writer: CraftTraceIncidentAtomicWriter = CraftTraceIncidentFileWriter,
    private val maxIncidentFiles: Int = MAX_INCIDENT_FILES,
) {
    init { require(maxIncidentFiles in 1..MAX_INCIDENT_FILES) }
    private val lock = Any()
    private val fallback = linkedMapOf<String, MutableList<CraftTraceIncident>>()

    fun record(projectId: String, directory: File, rawMessage: String): CraftTraceIncidentWrite {
        if (!validId(projectId)) return CraftTraceIncidentWrite.Unrecorded("Invalid project ID")
        val incident = CraftTraceIncident(UUID.randomUUID().toString(), projectId, System.currentTimeMillis(),
            rawMessage.take(256).map { if (it.code < 32 || it.code == 127) ' ' else it }.joinToString("")
                .trim().ifBlank { "The local editing record could not be saved" })
        val stored = runCatching {
            val folder = incidentDirectory(projectId, directory, create = true) ?: error("Incident directory unavailable")
            // File locks also coordinate cooperating app processes. The JVM monitor avoids
            // OverlappingFileLockException when independent store instances run concurrently.
            synchronized(incidentWriterLock) {
                val lockPath = folder.resolve(".writer.lock")
                require(!Files.isSymbolicLink(lockPath) &&
                    (!Files.exists(lockPath, LinkOption.NOFOLLOW_LINKS) || Files.isRegularFile(lockPath, LinkOption.NOFOLLOW_LINKS))) {
                    "Incident lock is unsafe"
                }
                FileChannel.open(lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS).use { channel ->
                    channel.lock().use {
                        var count = 0
                        Files.newDirectoryStream(folder, "*.json").use { entries ->
                            for (ignored in entries) {
                                count++
                                if (count >= maxIncidentFiles) throw IncidentLimitReached()
                            }
                        }
                        writer.write(folder, "${incident.id}.json", encode(incident))
                    }
                }
            }
        }
        if (stored.isSuccess) return CraftTraceIncidentWrite.Persisted(incident)
        if (stored.exceptionOrNull() is IncidentLimitReached)
            return CraftTraceIncidentWrite.Unrecorded("Trace incident limit reached; existing records were preserved")
        val reason = stored.exceptionOrNull()?.message?.take(256) ?: "Incident storage unavailable"
        val accepted = synchronized(lock) {
            if (projectId !in fallback && fallback.size >= MAX_FALLBACK_PROJECTS) false
            else {
                val list = fallback.getOrPut(projectId) { mutableListOf() }
                if (list.size >= MAX_FALLBACK_PER_PROJECT) false else { list.add(incident); true }
            }
        }
        return if (accepted) CraftTraceIncidentWrite.InMemory(incident, reason)
        else CraftTraceIncidentWrite.Unrecorded("Incident storage and in-process fallback are full: $reason")
    }

    fun inspect(projectId: String, directory: File): CraftTraceIncidentReport {
        if (!validId(projectId)) return CraftTraceIncidentReport(emptyList(), listOf("Invalid project ID"), false)
        val memory = synchronized(lock) { fallback[projectId]?.toList().orEmpty() }
        val records = mutableListOf<CraftTraceIncident>()
        val problems = mutableListOf<String>()
        var more = false
        runCatching {
            val folder = incidentDirectory(projectId, directory, create = false) ?: return@runCatching
            Files.newDirectoryStream(folder).use { entries ->
                for (path in entries) {
                    val name = path.fileName.toString()
                    if (!name.endsWith(".json") || !validId(name.removeSuffix(".json"))) continue
                    if (records.size + problems.size >= MAX_INSPECT) { more = true; break }
                    val parsed = runCatching { decode(readBounded(path), projectId, name.removeSuffix(".json")) }
                    parsed.onSuccess { records.add(it) }.onFailure { problems.add("An incident record is unreadable or unsafe") }
                }
            }
        }.onFailure { problems.add("Trace incident storage is unavailable: ${it.message?.take(256) ?: "I/O failure"}") }
        return CraftTraceIncidentReport((records + memory).distinctBy { it.id }.sortedWith(compareBy({ it.timestampMs }, { it.id })),
            problems.distinct(), more)
    }

    private fun incidentDirectory(projectId: String, directory: File, create: Boolean): Path? {
        val project = directory.toPath()
        val root = project.parent ?: error("Project root is unavailable")
        require(directory.name == projectId && !Files.isSymbolicLink(project) &&
            Files.isDirectory(project, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(root) &&
            Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) { "Project directory is unavailable or unsafe" }
        val folder = project.resolve("trace-incidents")
        if (!Files.exists(folder, LinkOption.NOFOLLOW_LINKS)) {
            if (!create) return null
            try { Files.createDirectory(folder) } catch (_: FileAlreadyExistsException) { }
        }
        require(!Files.isSymbolicLink(folder) && Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) {
            "Incident directory is unsafe"
        }
        return folder
    }

    private fun encode(incident: CraftTraceIncident): ByteArray = buildJsonObject {
        put("version", 1); put("id", incident.id); put("projectId", incident.projectId)
        put("timestampMs", incident.timestampMs); put("message", incident.message)
    }.toString().toByteArray(Charsets.UTF_8)

    private fun decode(bytes: ByteArray, projectId: String, id: String): CraftTraceIncident {
        val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        val obj = Json.parseToJsonElement(text).jsonObject
        require(obj.keys == setOf("version", "id", "projectId", "timestampMs", "message"))
        val version = obj["version"] as? JsonPrimitive ?: error("Invalid version")
        require(!version.isString && version.intOrNull == 1)
        fun text(key: String): String {
            val value = obj[key] as? JsonPrimitive ?: error("Missing field")
            require(value.isString)
            return value.content
        }
        val savedId = text("id")
        val savedProject = text("projectId")
        val time = obj["timestampMs"] as? JsonPrimitive ?: error("Missing time")
        val message = text("message")
        require(savedId == id && savedProject == projectId && !time.isString &&
            time.longOrNull?.let { it >= 0 } == true && message.isNotBlank() && message.length <= 256 &&
            message.none { it.code < 32 || it.code == 127 })
        return CraftTraceIncident(savedId, savedProject, requireNotNull(time.longOrNull), message)
    }

    private fun readBounded(path: Path): ByteArray {
        require(!Files.isSymbolicLink(path) && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
        return Files.newInputStream(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(1024)
            while (true) {
                val size = input.read(buffer)
                if (size < 0) break
                require(out.size() + size <= 4096)
                if (size > 0) out.write(buffer, 0, size)
            }
            out.toByteArray()
        }
    }

    private fun validId(value: String): Boolean = runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false)

    companion object {
        private class IncidentLimitReached : Exception()
        private val incidentWriterLock = Any()
        private const val MAX_INCIDENT_FILES = 256
        private const val MAX_INSPECT = 256
        private const val MAX_FALLBACK_PER_PROJECT = 64
        private const val MAX_FALLBACK_PROJECTS = 128
        val shared = CraftTraceIncidentStore()
    }
}

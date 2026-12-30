package com.sal7one.heartheditor

import android.content.Context
import dev.hearth.feature.craft.CraftSavedSvgOverlay
import dev.hearth.feature.craft.CraftSvgSwatch
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

@Serializable
private data class SavedSvgOverlayMeta(
    val id: String,
    val name: String,
    val fileName: String,
    val elementCount: Int,
    val updatedAtEpochMs: Long,
)

/**
 * Lightweight local store for reusable SVG overlays saved from Photo Studio so Video Studio
 * can rasterize them via Rust (`photocraft_io::svg::rasterize_rgba8`) and drop them onto `V2+`.
 */
internal class CraftSvgOverlayStore(
    private val dir: File,
    private val writer: CraftPublicationAtomicWriter = CraftPublicationAtomicWriter(::writeOverlayFile),
) {
    constructor(context: Context) : this(File(context.filesDir, "hearth-svg-overlays"))

    private val indexFile = File(dir, "index.json")
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun list(): List<CraftSavedSvgOverlay> =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                readMeta()
                    .filter { File(dir, it.fileName).isFile }
                    .sortedByDescending { it.updatedAtEpochMs }
                    .map { meta ->
                        CraftSavedSvgOverlay(
                            id = meta.id,
                            name = meta.name,
                            path = File(dir, meta.fileName).absolutePath,
                            elementCount = meta.elementCount,
                        )
                    }
            }
        }

    suspend fun save(name: String, svg: String, elementCount: Int): CraftSavedSvgOverlay =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                require(svg.isNotBlank()) { "Cannot save an empty SVG overlay." }
                check(dir.isDirectory || dir.mkdirs()) { "Cannot create the SVG overlay folder." }
                val existing = readMeta(forSave = true).filter { File(dir, it.fileName).isFile }
                val id = UUID.randomUUID().toString()
                val cleanName =
                    name.trim()
                        .map { if (it.code < 32 || it.code == 127) ' ' else it }
                        .joinToString("")
                        .trim()
                        .take(48)
                        .ifBlank { "Vector Overlay" }
                val fileName = "$id.svg"
                val file = File(dir, fileName)
                val entry =
                    SavedSvgOverlayMeta(
                        id = id,
                        name = cleanName,
                        fileName = fileName,
                        elementCount = elementCount,
                        updatedAtEpochMs = System.currentTimeMillis(),
                    )
                val updated = listOf(entry) + existing
                // Publish the index only after the new SVG is durable. Keep the previous
                // 32 files intact if the device fills up between the two writes.
                try {
                    writer.write(file, svg.toByteArray(Charsets.UTF_8))
                    writer.write(indexFile, json.encodeToString(updated.take(32)).toByteArray(Charsets.UTF_8))
                } catch (failure: Throwable) {
                    file.delete()
                    throw failure
                }
                updated.drop(32).forEach { File(dir, it.fileName).delete() }
                CraftSavedSvgOverlay(
                    id = entry.id,
                    name = entry.name,
                    path = file.absolutePath,
                    elementCount = entry.elementCount,
                )
            }
        }

    suspend fun readSvg(id: String): Pair<String, String>? =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                val entry = readMeta().firstOrNull { it.id == id } ?: return@synchronized null
                val file = File(dir, entry.fileName)
                if (!file.isFile) return@synchronized null
                entry.name to file.readText(Charsets.UTF_8)
            }
        }

    private fun readMeta(forSave: Boolean = false): List<SavedSvgOverlayMeta> {
        if (!indexFile.isFile) return emptyList()
        val meta = runCatching {
            json.decodeFromString<List<SavedSvgOverlayMeta>>(indexFile.readText(Charsets.UTF_8))
                .onEach { require(it.fileName == "${UUID.fromString(it.id)}.svg") }
        }
        // An unreadable cache can be hidden while browsing, but must never be overwritten.
        return if (forSave) meta.getOrThrow() else meta.getOrDefault(emptyList())
    }

    private companion object {
        private val lock = Any()
    }
}

private fun writeOverlayFile(file: File, bytes: ByteArray) {
    val temporary = File.createTempFile("overlay-", ".tmp", file.parentFile)
    try {
        temporary.outputStream().use { stream ->
            stream.write(bytes)
            stream.fd.sync()
        }
        Files.move(
            temporary.toPath(), file.toPath(),
            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
        )
    } finally {
        temporary.delete()
    }
}

internal fun parseSvgPaletteJson(raw: String): List<CraftSvgSwatch> =
    runCatching {
            val arr = Json.parseToJsonElement(raw) as? JsonArray ?: return emptyList()
            arr.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val hex = (obj["hex"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                val count = (obj["count"] as? JsonPrimitive)?.intOrNull ?: 1
                CraftSvgSwatch(hex, count)
            }
        }
        .getOrDefault(emptyList())

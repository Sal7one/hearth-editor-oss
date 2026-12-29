package com.sal7one.heartheditor

import android.content.Context
import dev.hearth.feature.craft.CraftSavedSvgOverlay
import dev.hearth.feature.craft.CraftSvgSwatch
import java.io.File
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
internal class CraftSvgOverlayStore(context: Context) {
    private val dir = File(context.filesDir, "hearth-svg-overlays")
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
                if (!dir.exists()) dir.mkdirs()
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
                file.writeText(svg, Charsets.UTF_8)
                val existing = readMeta().filter { File(dir, it.fileName).isFile }.toMutableList()
                val entry =
                    SavedSvgOverlayMeta(
                        id = id,
                        name = cleanName,
                        fileName = fileName,
                        elementCount = elementCount,
                        updatedAtEpochMs = System.currentTimeMillis(),
                    )
                existing.add(0, entry)
                // Keep up to 32 most recent saved vector overlays.
                if (existing.size > 32) {
                    val dropped = existing.subList(32, existing.size).toList()
                    dropped.forEach { File(dir, it.fileName).delete() }
                    existing.subList(32, existing.size).clear()
                }
                indexFile.writeText(json.encodeToString(existing), Charsets.UTF_8)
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

    private fun readMeta(): List<SavedSvgOverlayMeta> {
        if (!indexFile.isFile) return emptyList()
        return runCatching {
                json.decodeFromString<List<SavedSvgOverlayMeta>>(indexFile.readText(Charsets.UTF_8))
            }
            .getOrDefault(emptyList())
    }

    private companion object {
        private val lock = Any()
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

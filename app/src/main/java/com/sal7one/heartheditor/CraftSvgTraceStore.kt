package com.sal7one.heartheditor

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

internal data class CraftSvgTraceCheckpointMeta(
    val version: Int = 1,
    val layerId: String? = null,
    val layerName: String = "Vectorized SVG",
    val modeId: String = "logo",
    val scopeId: String = "canvas",
    val budgetId: String = "standard",
    val temperature: Float = 0.0f,
    val stripBackground: Boolean = true,
    val simplifyPaths: Boolean = true,
    val geometryJson: String = "",
    val streamedTokens: Int = 0,
    val elementCount: Int = 0,
    val byteCount: Int = 0,
    val complete: Boolean = false,
    val stopReason: String? = null,
    val canContinue: Boolean = false,
    val contextUsed: Int = 0,
    val contextMax: Int = 16_384,
    val updatedAtEpochMs: Long = 0L,
)

internal data class CraftSvgTraceCheckpoint(
    val meta: CraftSvgTraceCheckpointMeta,
    val rawSvg: String,
    val processedSvg: String?,
    val inputPngBytes: ByteArray?,
)

/**
 * Atomic per-project & per-layer persistent storage for Unlimited-SVG traces under
 * `<projectDir>/svg-traces/`.
 *
 * - `draft/` stores crash-recovery checkpoints while a trace is streaming so an app kill or
 *   background eviction never loses minutes of tracing.
 * - `layers/<layerId>/` binds the exact raw SVG output, source padded PNG (`input.png`),
 *   geometry JSON, and continuation metadata directly to a real SVG Smart Layer saved in
 *   `document.pcraft` so the user can leave the project, come back days later, select that layer,
 *   and resume tracing in-place.
 */
internal object CraftSvgTraceStore {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()

    private fun rootDir(projectDir: File): File = File(projectDir, "svg-traces")
    private fun draftDir(projectDir: File): File = File(rootDir(projectDir), "draft")
    private fun layersRoot(projectDir: File): File = File(rootDir(projectDir), "layers")
    private fun layerDir(projectDir: File, layerId: String): File =
        File(layersRoot(projectDir), sanitizeKey(layerId))

    fun saveDraft(
        projectDir: File,
        meta: CraftSvgTraceCheckpointMeta,
        rawSvg: String,
        processedSvg: String? = null,
        inputPngBytes: ByteArray? = null,
    ) {
        synchronized(lock) {
            writeBundle(
                dir = draftDir(projectDir),
                meta = meta.copy(updatedAtEpochMs = System.currentTimeMillis()),
                rawSvg = rawSvg,
                processedSvg = processedSvg,
                inputPngBytes = inputPngBytes,
            )
        }
    }

    fun loadDraft(projectDir: File): CraftSvgTraceCheckpoint? =
        synchronized(lock) { readBundle(draftDir(projectDir), includePng = true) }

    fun clearDraft(projectDir: File) {
        synchronized(lock) {
            draftDir(projectDir).deleteRecursively()
        }
    }

    fun saveLayerCheckpoint(
        projectDir: File,
        layerId: String,
        meta: CraftSvgTraceCheckpointMeta,
        rawSvg: String,
        processedSvg: String?,
        inputPngBytes: ByteArray? = null,
    ) {
        if (layerId.isBlank()) return
        synchronized(lock) {
            writeBundle(
                dir = layerDir(projectDir, layerId),
                meta = meta.copy(layerId = layerId, updatedAtEpochMs = System.currentTimeMillis()),
                rawSvg = rawSvg,
                processedSvg = processedSvg,
                inputPngBytes = inputPngBytes,
            )
        }
    }

    fun loadLayerMeta(projectDir: File, layerId: String): CraftSvgTraceCheckpointMeta? {
        if (layerId.isBlank()) return null
        return synchronized(lock) { readMeta(layerDir(projectDir, layerId)) }
    }

    fun loadLayerCheckpoint(projectDir: File, layerId: String): CraftSvgTraceCheckpoint? {
        if (layerId.isBlank()) return null
        return synchronized(lock) { readBundle(layerDir(projectDir, layerId), includePng = true) }
    }

    fun deleteLayerCheckpoint(projectDir: File, layerId: String) {
        if (layerId.isBlank()) return
        synchronized(lock) {
            layerDir(projectDir, layerId).deleteRecursively()
        }
    }

    fun listLayerMetas(projectDir: File): List<CraftSvgTraceCheckpointMeta> =
        synchronized(lock) {
            val dirs = layersRoot(projectDir).listFiles()?.filter { it.isDirectory }.orEmpty()
            dirs.mapNotNull { readMeta(it) }.sortedByDescending { it.updatedAtEpochMs }
        }

    private fun writeBundle(
        dir: File,
        meta: CraftSvgTraceCheckpointMeta,
        rawSvg: String,
        processedSvg: String?,
        inputPngBytes: ByteArray?,
    ) {
        if (!dir.exists()) dir.mkdirs()
        if (inputPngBytes != null && inputPngBytes.isNotEmpty()) {
            val pngFile = File(dir, "input.png")
            if (!pngFile.isFile || pngFile.length() != inputPngBytes.size.toLong()) {
                atomicWriteBytes(pngFile, inputPngBytes)
            }
        }
        atomicWriteText(File(dir, "raw.svg"), rawSvg)
        if (!processedSvg.isNullOrBlank()) {
            atomicWriteText(File(dir, "processed.svg"), processedSvg)
        }
        atomicWriteText(File(dir, "meta.json"), encodeMeta(meta).toString())
    }

    private fun encodeMeta(meta: CraftSvgTraceCheckpointMeta): JsonObject =
        buildJsonObject {
            put("version", meta.version)
            meta.layerId?.let { put("layerId", it) }
            put("layerName", meta.layerName)
            put("modeId", meta.modeId)
            put("scopeId", meta.scopeId)
            put("budgetId", meta.budgetId)
            put("temperature", meta.temperature.toDouble())
            put("stripBackground", meta.stripBackground)
            put("simplifyPaths", meta.simplifyPaths)
            put("geometryJson", meta.geometryJson)
            put("streamedTokens", meta.streamedTokens)
            put("elementCount", meta.elementCount)
            put("byteCount", meta.byteCount)
            put("complete", meta.complete)
            meta.stopReason?.let { put("stopReason", it) }
            put("canContinue", meta.canContinue)
            put("contextUsed", meta.contextUsed)
            put("contextMax", meta.contextMax)
            put("updatedAtEpochMs", meta.updatedAtEpochMs)
        }

    private fun decodeMeta(obj: JsonObject): CraftSvgTraceCheckpointMeta =
        CraftSvgTraceCheckpointMeta(
            version = obj["version"]?.jsonPrimitive?.intOrNull ?: 1,
            layerId = obj["layerId"]?.jsonPrimitive?.contentOrNull,
            layerName = obj["layerName"]?.jsonPrimitive?.contentOrNull ?: "Vectorized SVG",
            modeId = obj["modeId"]?.jsonPrimitive?.contentOrNull ?: "logo",
            scopeId = obj["scopeId"]?.jsonPrimitive?.contentOrNull ?: "canvas",
            budgetId = obj["budgetId"]?.jsonPrimitive?.contentOrNull ?: "standard",
            temperature = obj["temperature"]?.jsonPrimitive?.doubleOrNull?.toFloat() ?: 0.0f,
            stripBackground = obj["stripBackground"]?.jsonPrimitive?.booleanOrNull ?: true,
            simplifyPaths = obj["simplifyPaths"]?.jsonPrimitive?.booleanOrNull ?: true,
            geometryJson = obj["geometryJson"]?.jsonPrimitive?.contentOrNull ?: "",
            streamedTokens = obj["streamedTokens"]?.jsonPrimitive?.intOrNull ?: 0,
            elementCount = obj["elementCount"]?.jsonPrimitive?.intOrNull ?: 0,
            byteCount = obj["byteCount"]?.jsonPrimitive?.intOrNull ?: 0,
            complete = obj["complete"]?.jsonPrimitive?.booleanOrNull ?: false,
            stopReason = obj["stopReason"]?.jsonPrimitive?.contentOrNull,
            canContinue = obj["canContinue"]?.jsonPrimitive?.booleanOrNull ?: false,
            contextUsed = obj["contextUsed"]?.jsonPrimitive?.intOrNull ?: 0,
            contextMax = obj["contextMax"]?.jsonPrimitive?.intOrNull ?: 16_384,
            updatedAtEpochMs = obj["updatedAtEpochMs"]?.jsonPrimitive?.longOrNull ?: 0L,
        )

    private fun readMeta(dir: File): CraftSvgTraceCheckpointMeta? {
        val metaFile = File(dir, "meta.json")
        if (!metaFile.isFile) return null
        return runCatching {
            val obj = json.parseToJsonElement(metaFile.readText(Charsets.UTF_8)).jsonObject
            decodeMeta(obj)
        }.getOrNull()
    }

    private fun readBundle(dir: File, includePng: Boolean): CraftSvgTraceCheckpoint? {
        val meta = readMeta(dir) ?: return null
        val rawFile = File(dir, "raw.svg")
        if (!rawFile.isFile) return null
        val rawSvg = runCatching { rawFile.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
        if (rawSvg.isBlank()) return null
        val processedFile = File(dir, "processed.svg")
        val processedSvg =
            if (processedFile.isFile) {
                runCatching { processedFile.readText(Charsets.UTF_8) }.getOrNull()
            } else null
        val pngFile = File(dir, "input.png")
        val pngBytes =
            if (includePng && pngFile.isFile) {
                runCatching { pngFile.readBytes() }.getOrNull()
            } else null
        return CraftSvgTraceCheckpoint(
            meta = meta,
            rawSvg = rawSvg,
            processedSvg = processedSvg,
            inputPngBytes = pngBytes,
        )
    }

    private fun atomicWriteText(target: File, text: String) {
        atomicWriteBytes(target, text.toByteArray(Charsets.UTF_8))
    }

    private fun atomicWriteBytes(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeBytes(bytes)
        try {
            Files.move(
                tmp.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: Exception) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun sanitizeKey(raw: String): String {
        val cleaned = raw.trim().replace(Regex("[^A-Za-z0-9._-]"), "_")
        return cleaned.take(64).ifBlank { "layer" }
    }
}

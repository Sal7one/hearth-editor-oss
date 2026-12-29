package com.sal7one.heartheditor

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

internal data class LayerGenHealthResult(
    val device: String,
    val memoryProfile: String,
    val speeds: List<String>,
    val latencyMs: Long,
) {
    val supportsFast: Boolean get() = speeds.any { it.equals("fast", ignoreCase = true) }
}

internal data class LayerGenLayerAsset(
    val name: String,
    val url: String,
)

internal data class LayerGenJobResponse(
    val id: String,
    val state: String,
    val layers: Int,
    val width: Int,
    val height: Int,
    val seed: Long? = null,
    val speed: String? = null,
    val names: List<String> = emptyList(),
    val images: List<LayerGenLayerAsset> = emptyList(),
    val zipUrl: String? = null,
    val error: String? = null,
    val warning: String? = null,
)

internal data class LayerGenSplitRequest(
    val layers: Int = 6,
    val resolution: Int = 512,
    val speed: String = "exact",
    val prompt: String = "",
    val planLines: List<String> = emptyList(),
    val seed: Long? = null,
)

private val layerGenJson = Json { ignoreUnknownKeys = true }

internal fun parseLayerGenHealthJson(raw: String, latencyMs: Long): LayerGenHealthResult {
    val obj = layerGenJson.parseToJsonElement(raw).jsonObject
    val device = obj["device"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "LayerGen"
    val memoryProfile = obj["memory_profile"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "auto"
    val speeds = (obj["speeds"] as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.lowercase() }
        ?.filter { it == "exact" || it == "fast" }
        .orEmpty()
        .ifEmpty { listOf("exact") }
    return LayerGenHealthResult(
        device = device,
        memoryProfile = memoryProfile,
        speeds = speeds,
        latencyMs = latencyMs.coerceAtLeast(1L),
    )
}

internal fun parseLayerGenJobJson(raw: String): LayerGenJobResponse {
    val obj = layerGenJson.parseToJsonElement(raw).jsonObject
    val id = obj["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
    val state = obj["state"]?.jsonPrimitive?.contentOrNull?.lowercase() ?: "unknown"
    val layers = obj["layers"]?.jsonPrimitive?.intOrNull ?: 0
    val width = obj["width"]?.jsonPrimitive?.intOrNull ?: 0
    val height = obj["height"]?.jsonPrimitive?.intOrNull ?: 0
    val seed = obj["seed"]?.jsonPrimitive?.longOrNull
    val speed = obj["speed"]?.jsonPrimitive?.contentOrNull
    val names = (obj["names"] as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        .orEmpty()
    val images = (obj["images"] as? JsonArray)
        ?.mapIndexedNotNull { idx, elem ->
            val item = elem as? JsonObject ?: return@mapIndexedNotNull null
            val url = item["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
            val name = item["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: names.getOrNull(idx)
                ?: "Layer ${(idx + 1).toString().padStart(2, '0')}"
            LayerGenLayerAsset(name = name, url = url)
        }
        .orEmpty()
    return LayerGenJobResponse(
        id = id,
        state = state,
        layers = layers,
        width = width,
        height = height,
        seed = seed,
        speed = speed,
        names = names,
        images = images,
        zipUrl = obj["zip"]?.jsonPrimitive?.contentOrNull,
        error = obj["error"]?.jsonPrimitive?.contentOrNull,
        warning = obj["warning"]?.jsonPrimitive?.contentOrNull,
    )
}

/**
 * Derive clean, readable PhotoCraft layer names from either the user's explicit per-layer plan
 * or LayerGen's returned names (labeling the final bottom layer as Background when generic).
 */
internal fun deriveLayerGenLabels(
    planLines: List<String>,
    images: List<LayerGenLayerAsset>,
): List<String> {
    val cleanedPlan = planLines.map { line ->
        line.replace(Regex("[\\r\\n\\t]+"), " ").trim().take(48)
    }.filter { it.isNotEmpty() }
    return images.mapIndexed { idx, asset ->
        val fromPlan = cleanedPlan.takeIf { it.size == images.size }?.getOrNull(idx)
        val raw = fromPlan?.ifBlank { asset.name } ?: asset.name
        val sanitized = raw.map { if (it.code < 0x20 || it.code == 0x7f) ' ' else it }.joinToString("").trim().take(64)
        val fallback = "Layer ${(idx + 1).toString().padStart(2, '0')}"
        val base = sanitized.ifBlank { fallback }
        if (fromPlan == null && images.size > 1 && idx == images.lastIndex && base.startsWith("Layer ", ignoreCase = true)) {
            "$base (BG)"
        } else {
            base
        }
    }
}

/**
 * Compute PhotoCraft `file.placeEmbedded` scale percentage so a LayerGen bucket PNG
 * (`layerW × layerH`) aligns cleanly onto the full PhotoCraft canvas (`canvasW × canvasH`).
 */
internal fun computeLayerGenPlaceScalePercent(
    canvasW: Int,
    canvasH: Int,
    layerW: Int,
    layerH: Int,
): Double {
    if (canvasW <= 0 || canvasH <= 0 || layerW <= 0 || layerH <= 0) return 100.0
    val sx = canvasW.toDouble() / layerW.toDouble()
    val sy = canvasH.toDouble() / layerH.toDouble()
    return (max(sx, sy) * 100.0).coerceIn(1.0, 10_000.0)
}

/**
 * Pure-HTTP client for `cocktailpeanut/layergen` (Ming-Image 0.2 Design-Layer on ComfyUI / MLX):
 *  - `GET  /studio/health`
 *  - `POST /studio/jobs` (multipart/form-data)
 *  - `GET  /studio/jobs/{id}`
 *  - `GET  /view?filename=...&subfolder=ming/{id}&type=output`
 *  - `POST /api/jobs/{id}/cancel` (with fallback `POST /interrupt`)
 */
internal class LayerGenClient(
    private val credentials: WorkshopProviderCredentials,
) {
    suspend fun testHealth(
        overrideConfig: LayerGenConfig? = null,
        overrideKey: String? = null,
    ): LayerGenHealthResult {
        val cfg = overrideConfig ?: credentials.layerGen.value
        require(cfg.configured) { "Configure a LayerGen server URL first." }
        val apiKey = overrideKey ?: credentials.readLayerGenKey(cfg.baseUrl)
        val endpoint = resolveLayerGenUrl(cfg.baseUrl, "/studio/health")
        val started = System.nanoTime()
        return withContext(Dispatchers.IO) {
            val (status, body) = executeGetText(endpoint, apiKey, connectMs = 8_000, readMs = 15_000, hostLabel = cfg.hostLabel)
            check(status in 200..299) { formatLayerGenHttpError(status, body) }
            val elapsedMs = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
            parseLayerGenHealthJson(body, elapsedMs)
        }
    }

    suspend fun submitSplitJob(
        imagePngBytes: ByteArray,
        request: LayerGenSplitRequest,
        clientId: String = UUID.randomUUID().toString(),
    ): LayerGenJobResponse {
        val cfg = credentials.layerGen.value
        require(cfg.configured) { "Configure a LayerGen server URL in Settings → AI models first." }
        require(imagePngBytes.isNotEmpty()) { "Source image is empty." }
        val apiKey = credentials.readLayerGenKey(cfg.baseUrl)
        val endpoint = resolveLayerGenUrl(cfg.baseUrl, "/studio/jobs")
        val boundary = "----HearthLayerGen${UUID.randomUUID().toString().replace("-", "")}"
        val bodyBytes = buildMultipartBody(boundary, imagePngBytes, request, clientId)
        return withContext(Dispatchers.IO) {
            suspendCancellableCoroutine { continuation ->
                val connection = openRemoteServerConnection(endpoint)
                continuation.invokeOnCancellation { connection.disconnect() }
                try {
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.connectTimeout = 15_000
                    connection.readTimeout = 90_000
                    connection.setRequestProperty("Accept", "application/json")
                    connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                    connection.setFixedLengthStreamingMode(bodyBytes.size)
                    if (!apiKey.isNullOrBlank()) {
                        connection.setRequestProperty("Authorization", "Bearer $apiKey")
                    }
                    connection.outputStream.use { it.write(bodyBytes) }
                    val status = connection.responseCode
                    val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                    val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText().take(262_144) }.orEmpty()
                    check(status in 200..299) { formatLayerGenHttpError(status, body) }
                    val parsed = parseLayerGenJobJson(body)
                    check(parsed.id.isNotBlank()) { "LayerGen did not return a job ID." }
                    if (continuation.isActive) continuation.resume(parsed)
                } catch (e: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(mapNetworkFailure(e, cfg.hostLabel))
                } finally {
                    connection.disconnect()
                }
            }
        }
    }

    suspend fun pollJob(jobId: String): LayerGenJobResponse {
        val cfg = credentials.layerGen.value
        require(cfg.configured) { "LayerGen server URL is not configured." }
        val apiKey = credentials.readLayerGenKey(cfg.baseUrl)
        val endpoint = resolveLayerGenUrl(cfg.baseUrl, "/studio/jobs/$jobId")
        return withContext(Dispatchers.IO) {
            val (status, body) = executeGetText(endpoint, apiKey, connectMs = 10_000, readMs = 20_000, hostLabel = cfg.hostLabel)
            check(status in 200..299) { formatLayerGenHttpError(status, body) }
            parseLayerGenJobJson(body)
        }
    }

    suspend fun downloadLayerPng(relativeOrAbsoluteUrl: String): ByteArray {
        val cfg = credentials.layerGen.value
        require(cfg.configured) { "LayerGen server URL is not configured." }
        val apiKey = credentials.readLayerGenKey(cfg.baseUrl)
        val endpoint = resolveLayerGenUrl(cfg.baseUrl, relativeOrAbsoluteUrl)
        return withContext(Dispatchers.IO) {
            suspendCancellableCoroutine { continuation ->
                val connection = openRemoteServerConnection(endpoint)
                continuation.invokeOnCancellation { connection.disconnect() }
                try {
                    connection.requestMethod = "GET"
                    connection.connectTimeout = 12_000
                    connection.readTimeout = 60_000
                    if (!apiKey.isNullOrBlank()) {
                        connection.setRequestProperty("Authorization", "Bearer $apiKey")
                    }
                    val status = connection.responseCode
                    if (status !in 200..299) {
                        val err = connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText().take(4096) }.orEmpty()
                        error(formatLayerGenHttpError(status, err))
                    }
                    val out = ByteArrayOutputStream()
                    connection.inputStream.use { input ->
                        val buf = ByteArray(16_384)
                        var total = 0
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            total += n
                            check(total <= MAX_LAYER_PNG_BYTES) { "Layer PNG exceeded 64 MB limit." }
                            out.write(buf, 0, n)
                        }
                    }
                    val bytes = out.toByteArray()
                    check(
                        bytes.size >= 8 &&
                            bytes[0] == 0x89.toByte() &&
                            bytes[1] == 0x50.toByte() &&
                            bytes[2] == 0x4E.toByte() &&
                            bytes[3] == 0x47.toByte()
                    ) { "LayerGen returned non-PNG image bytes." }
                    if (continuation.isActive) continuation.resume(bytes)
                } catch (e: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(mapNetworkFailure(e, cfg.hostLabel))
                } finally {
                    connection.disconnect()
                }
            }
        }
    }

    suspend fun cancelJob(jobId: String) {
        val cfg = credentials.layerGen.value
        if (!cfg.configured || jobId.isBlank()) return
        val apiKey = credentials.readLayerGenKey(cfg.baseUrl)
        withContext(Dispatchers.IO) {
            val primary = resolveLayerGenUrl(cfg.baseUrl, "/api/jobs/$jobId/cancel")
            val ok = runCatching { postEmpty(primary, apiKey) }.getOrDefault(false)
            if (!ok) {
                val fallback = resolveLayerGenUrl(cfg.baseUrl, "/interrupt")
                runCatching { postEmpty(fallback, apiKey) }
            }
        }
    }

    private suspend fun executeGetText(
        endpoint: String,
        apiKey: String?,
        connectMs: Int,
        readMs: Int,
        hostLabel: String,
    ): Pair<Int, String> =
        suspendCancellableCoroutine { continuation ->
            val connection = openRemoteServerConnection(endpoint)
            continuation.invokeOnCancellation { connection.disconnect() }
            try {
                connection.requestMethod = "GET"
                connection.connectTimeout = connectMs
                connection.readTimeout = readMs
                connection.setRequestProperty("Accept", "application/json")
                if (!apiKey.isNullOrBlank()) {
                    connection.setRequestProperty("Authorization", "Bearer $apiKey")
                }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText().take(262_144) }.orEmpty()
                if (continuation.isActive) continuation.resume(status to body)
            } catch (e: Exception) {
                if (continuation.isActive) continuation.resumeWithException(mapNetworkFailure(e, hostLabel))
            } finally {
                connection.disconnect()
            }
        }

    private fun postEmpty(endpoint: String, apiKey: String?): Boolean {
        val connection = openRemoteServerConnection(endpoint)
        return try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.connectTimeout = 6_000
            connection.readTimeout = 8_000
            connection.setFixedLengthStreamingMode(0)
            if (!apiKey.isNullOrBlank()) {
                connection.setRequestProperty("Authorization", "Bearer $apiKey")
            }
            connection.outputStream.use {}
            connection.responseCode in 200..299
        } finally {
            connection.disconnect()
        }
    }

    private fun buildMultipartBody(
        boundary: String,
        imagePngBytes: ByteArray,
        request: LayerGenSplitRequest,
        clientId: String,
    ): ByteArray {
        val out = ByteArrayOutputStream(imagePngBytes.size + 2048)
        fun writeAscii(s: String) = out.write(s.toByteArray(Charsets.UTF_8))
        fun addField(name: String, value: String) {
            writeAscii("--$boundary\r\n")
            writeAscii("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
            writeAscii(value)
            writeAscii("\r\n")
        }

        val cleanedPlan = request.planLines.map { it.trim() }.filter { it.isNotEmpty() }
        val layerCount = if (cleanedPlan.isNotEmpty()) cleanedPlan.size.coerceIn(1, 32) else request.layers.coerceIn(1, 32)
        val res = if (request.resolution == 1024) 1024 else 512
        val speed = if (request.speed.equals("fast", ignoreCase = true)) "fast" else "exact"

        addField("client_id", clientId.take(128))
        addField("layers", layerCount.toString())
        addField("resolution", res.toString())
        addField("speed", speed)
        request.seed?.takeIf { it in 0L..9_007_199_254_740_991L }?.let {
            addField("seed", it.toString())
        }
        if (cleanedPlan.isNotEmpty()) {
            addField("plan", cleanedPlan.joinToString("\n").take(32_000))
        } else if (request.prompt.isNotBlank()) {
            addField("prompt", request.prompt.trim().take(32_000))
        }

        writeAscii("--$boundary\r\n")
        writeAscii("Content-Disposition: form-data; name=\"image\"; filename=\"canvas-image.png\"\r\n")
        writeAscii("Content-Type: image/png\r\n\r\n")
        out.write(imagePngBytes)
        writeAscii("\r\n--$boundary--\r\n")
        return out.toByteArray()
    }

    private fun formatLayerGenHttpError(status: Int, body: String): String {
        val parsedMsg = runCatching {
            layerGenJson.parseToJsonElement(body).jsonObject["error"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()
        val detail = parsedMsg?.takeIf { it.isNotBlank() } ?: body.trim().take(240)
        return if (detail.isNotBlank()) "LayerGen HTTP $status: $detail" else "LayerGen HTTP $status"
    }

    private fun mapNetworkFailure(e: Exception, hostLabel: String): Exception =
        if (e is IOException) {
            IllegalStateException("Could not reach LayerGen at $hostLabel (${e.message ?: "network error"}).", e)
        } else {
            e
        }

    private companion object {
        const val MAX_LAYER_PNG_BYTES = 64 * 1024 * 1024
    }
}

package com.sal7one.heartheditor

import android.content.Context
import android.util.Base64
import dev.hearth.core.ai.models.UnlimitedSvgLocalRuntime
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

internal data class UnlimitedSvgHealthResult(
    val models: List<String>,
    val latencyMs: Long,
    val matchedModel: Boolean,
)

internal data class UnlimitedSvgProgress(
    val tokens: Int,
    val elements: Int,
    val bytes: Int,
    val complete: Boolean,
    val tokPerSec: Double = 0.0,
)

internal data class UnlimitedSvgStreamResult(
    val rawText: String,
    val tokens: Int,
    val stoppedEarly: Boolean,
    val tokPerSec: Double = 0.0,
    val encodeMs: Double = 0.0,
    val cpuVariant: String? = null,
    val backend: String? = null,
    val tier: String? = null,
    val visionCacheHit: Boolean = false,
    val loopGuarded: Boolean = false,
    val complete: Boolean = !stoppedEarly,
    val stopReason: String = if (stoppedEarly) "token_limit" else "complete",
    val canContinue: Boolean = false,
    val contextUsed: Int = tokens,
    val contextMax: Int = UnlimitedSvgLocalRuntime.DEFAULT_CONTEXT_TOKENS,
    val kvResumed: Boolean = false,
    val passTokens: Int = tokens,
)

/**
 * Unified streaming client for `baidu/Unlimited-SVG`:
 * - **Primary mode (`LOCAL_JNI`)**: runs on-device in native C++ JNI (`libhearth_d3.so` via
 *   `llama.cpp` + `libmtmd` `deepseek2-ocr`), streaming UTF-8 SVG tokens directly with zero network.
 * - **Optional mode (`REMOTE_VLLM`)**: connects to an OpenAI-compatible local/LAN vLLM server.
 */
internal class UnlimitedSvgClient(
    private val context: Context,
    private val credentials: WorkshopProviderCredentials,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun testConnection(
        overrideConfig: UnlimitedSvgConfig? = null,
        overrideKey: String? = null,
    ): UnlimitedSvgHealthResult {
        val cfg = overrideConfig ?: credentials.unlimitedSvg.value
        require(cfg.configured) { "Configure an Unlimited-SVG server URL first." }
        val apiKey = overrideKey ?: credentials.readUnlimitedSvgKey(cfg.baseUrl)
        val endpoint = buildUrl(cfg.baseUrl, "/models")
        val started = System.nanoTime()
        return withContext(Dispatchers.IO) {
            suspendCancellableCoroutine { continuation ->
                val connection = openRemoteServerConnection(endpoint)
                continuation.invokeOnCancellation { connection.disconnect() }
                try {
                    connection.requestMethod = "GET"
                    connection.connectTimeout = 8_000
                    connection.readTimeout = 15_000
                    connection.setRequestProperty("Accept", "application/json")
                    if (!apiKey.isNullOrBlank()) {
                        connection.setRequestProperty("Authorization", "Bearer $apiKey")
                    }
                    val status = connection.responseCode
                    val bodyStream =
                        if (status in 200..299) connection.inputStream else connection.errorStream
                    val body =
                        bodyStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText().take(262_144) }
                            ?: ""
                    check(status in 200..299) {
                        httpError(status, body)
                    }
                    val elapsedMs = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
                    val models = parseModelIds(body)
                    val matched =
                        models.isEmpty() ||
                            models.any { it.equals(cfg.model, ignoreCase = true) }
                    if (continuation.isActive) {
                        continuation.resume(
                            UnlimitedSvgHealthResult(
                                models = models,
                                latencyMs = elapsedMs,
                                matchedModel = matched,
                            )
                        )
                    }
                } catch (failure: Exception) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(mapNetworkFailure(failure, cfg.hostLabel))
                    }
                } finally {
                    connection.disconnect()
                }
            }
        }
    }

    suspend fun streamVectorize(
        paddedPngBytes: ByteArray,
        temperature: Float,
        maxTokens: Int = 8_192,
        stopKeepFlag: AtomicBoolean = AtomicBoolean(false),
        onProgress: (UnlimitedSvgProgress) -> Unit = {},
        onRawSnapshot: (String, UnlimitedSvgProgress) -> Unit = { _, _ -> },
    ): UnlimitedSvgStreamResult {
        val cfg = credentials.unlimitedSvg.value
        if (cfg.mode == UnlimitedSvgBackendMode.LOCAL_JNI) {
            check(UnlimitedSvgLocalRuntime.available()) {
                UnlimitedSvgLocalRuntime.unavailableReason()
                    ?: "On-device Unlimited-SVG JNI runtime is unavailable on this device."
            }
            val bundle =
                UnlimitedSvgLocalStore.currentInstalled(context)
                    ?: error(
                        "Download or import Unlimited-SVG GGUF + mmproj in Settings → AI models first."
                    )
            val localResult =
                UnlimitedSvgLocalRuntime.streamVectorize(
                    bundle = bundle,
                    paddedPngBytes = paddedPngBytes,
                    temperature = temperature,
                    maxTokens = maxTokens.coerceIn(512, UnlimitedSvgLocalRuntime.MAX_GENERATION_TOKENS),
                    visionSide = cfg.visionQuality.side,
                    computeMode = cfg.computeMode,
                    cacheDir = context.applicationContext.cacheDir,
                    stopKeepFlag = stopKeepFlag,
                    onProgress = { p ->
                        onProgress(
                            UnlimitedSvgProgress(
                                tokens = p.tokens,
                                elements = p.elements,
                                bytes = p.bytes,
                                complete = p.complete,
                                tokPerSec = p.tokPerSec,
                            )
                        )
                    },
                    onRawSnapshot = { raw, p ->
                        onRawSnapshot(
                            raw,
                            UnlimitedSvgProgress(
                                tokens = p.tokens,
                                elements = p.elements,
                                bytes = p.bytes,
                                complete = p.complete,
                                tokPerSec = p.tokPerSec,
                            ),
                        )
                    },
                )
            return localResult.toStreamResult()
        }

        return streamRemoteVectorize(
            cfg = cfg,
            paddedPngBytes = paddedPngBytes,
            existingPrefix = null,
            priorTokens = 0,
            temperature = temperature,
            maxTokens = maxTokens,
            stopKeepFlag = stopKeepFlag,
            onProgress = onProgress,
            onRawSnapshot = onRawSnapshot,
        )
    }

    suspend fun streamContinueVectorize(
        paddedPngBytes: ByteArray,
        existingRawSvg: String,
        priorTokens: Int,
        temperature: Float,
        additionalTokens: Int = 6_144,
        breakRepetition: Boolean = false,
        stopKeepFlag: AtomicBoolean = AtomicBoolean(false),
        onProgress: (UnlimitedSvgProgress) -> Unit = {},
        onRawSnapshot: (String, UnlimitedSvgProgress) -> Unit = { _, _ -> },
    ): UnlimitedSvgStreamResult {
        val cfg = credentials.unlimitedSvg.value
        if (cfg.mode == UnlimitedSvgBackendMode.LOCAL_JNI) {
            check(UnlimitedSvgLocalRuntime.available()) {
                UnlimitedSvgLocalRuntime.unavailableReason()
                    ?: "On-device Unlimited-SVG JNI runtime is unavailable on this device."
            }
            val bundle =
                UnlimitedSvgLocalStore.currentInstalled(context)
                    ?: error(
                        "Download or import Unlimited-SVG GGUF + mmproj in Settings → AI models first."
                    )
            val localResult =
                UnlimitedSvgLocalRuntime.streamContinueVectorize(
                    bundle = bundle,
                    paddedPngBytes = paddedPngBytes,
                    existingRawSvg = existingRawSvg,
                    priorTokens = priorTokens,
                    temperature = temperature,
                    additionalTokens = additionalTokens.coerceIn(512, UnlimitedSvgLocalRuntime.MAX_GENERATION_TOKENS),
                    visionSide = cfg.visionQuality.side,
                    breakRepetition = breakRepetition,
                    computeMode = cfg.computeMode,
                    cacheDir = context.applicationContext.cacheDir,
                    stopKeepFlag = stopKeepFlag,
                    onProgress = { p ->
                        onProgress(
                            UnlimitedSvgProgress(
                                tokens = p.tokens,
                                elements = p.elements,
                                bytes = p.bytes,
                                complete = p.complete,
                                tokPerSec = p.tokPerSec,
                            )
                        )
                    },
                    onRawSnapshot = { raw, p ->
                        onRawSnapshot(
                            raw,
                            UnlimitedSvgProgress(
                                tokens = p.tokens,
                                elements = p.elements,
                                bytes = p.bytes,
                                complete = p.complete,
                                tokPerSec = p.tokPerSec,
                            ),
                        )
                    },
                )
            return localResult.toStreamResult()
        }

        val cleanPrefix = trimSvgPrefixForContinue(existingRawSvg)
        return streamRemoteVectorize(
            cfg = cfg,
            paddedPngBytes = paddedPngBytes,
            existingPrefix = cleanPrefix,
            priorTokens = priorTokens,
            temperature = if (breakRepetition) maxOf(temperature + 0.15f, 0.35f) else temperature,
            maxTokens = additionalTokens,
            stopKeepFlag = stopKeepFlag,
            onProgress = onProgress,
            onRawSnapshot = onRawSnapshot,
        )
    }

    private fun dev.hearth.core.ai.models.UnlimitedSvgLocalResult.toStreamResult(): UnlimitedSvgStreamResult =
        UnlimitedSvgStreamResult(
            rawText = rawText,
            tokens = tokens,
            stoppedEarly = stoppedEarly,
            tokPerSec = tokPerSec,
            encodeMs = encodeMs,
            cpuVariant = cpuVariant,
            backend = backend,
            tier = tier,
            visionCacheHit = visionCacheHit,
            loopGuarded = loopGuarded,
            complete = complete,
            stopReason = stopReason,
            canContinue = canContinue,
            contextUsed = contextUsed,
            contextMax = contextMax,
            kvResumed = kvResumed,
            passTokens = passTokens,
        )

    private suspend fun streamRemoteVectorize(
        cfg: UnlimitedSvgConfig,
        paddedPngBytes: ByteArray,
        existingPrefix: String?,
        priorTokens: Int,
        temperature: Float,
        maxTokens: Int,
        stopKeepFlag: AtomicBoolean,
        onProgress: (UnlimitedSvgProgress) -> Unit,
        onRawSnapshot: (String, UnlimitedSvgProgress) -> Unit,
    ): UnlimitedSvgStreamResult {
        require(cfg.remoteConfigured) {
            "Configure your Unlimited-SVG remote server (or switch to On-Device JNI) in Settings → AI models."
        }
        val apiKey = credentials.readUnlimitedSvgKey(cfg.baseUrl)
        val endpoint = buildUrl(cfg.baseUrl, "/chat/completions")
        val dataUrl =
            "data:image/png;base64," + Base64.encodeToString(paddedPngBytes, Base64.NO_WRAP)
        val clampedTemp = temperature.coerceIn(0f, 1.0f)
        val isContinuation = !existingPrefix.isNullOrEmpty()
        val payload = buildJsonObject {
            put("model", cfg.model.ifBlank { UnlimitedSvgConfig.DEFAULT_MODEL })
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("content") {
                        addJsonObject {
                            put("type", "image_url")
                            putJsonObject("image_url") { put("url", dataUrl) }
                        }
                        addJsonObject {
                            put("type", "text")
                            put("text", "<image> SVG:")
                        }
                    }
                }
                if (isContinuation) {
                    addJsonObject {
                        put("role", "assistant")
                        put("content", existingPrefix!!)
                    }
                }
            }
            if (isContinuation) {
                put("continue_final_message", true)
                put("add_generation_prompt", false)
            }
            put("temperature", clampedTemp.toDouble())
            put("top_p", 1)
            put("max_tokens", maxTokens.coerceIn(1024, 30_000))
            put("stream", true)
            put("top_k", 0)
            put("repetition_penalty", 1)
        }
        val requestBytes = payload.toString().encodeToByteArray()

        return withContext(Dispatchers.IO) {
            suspendCancellableCoroutine { continuation ->
                val connection = openRemoteServerConnection(endpoint)
                continuation.invokeOnCancellation { connection.disconnect() }
                try {
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.connectTimeout = 15_000
                    // Long-horizon 10k-30k token SVG decoding can take several minutes on consumer GPUs.
                    connection.readTimeout = 600_000
                    connection.setRequestProperty("Content-Type", "application/json")
                    connection.setRequestProperty("Accept", "text/event-stream, application/json")
                    if (!apiKey.isNullOrBlank()) {
                        connection.setRequestProperty("Authorization", "Bearer $apiKey")
                    }
                    connection.setFixedLengthStreamingMode(requestBytes.size)
                    connection.outputStream.use { it.write(requestBytes) }

                    val status = connection.responseCode
                    if (status !in 200..299) {
                        val errBody =
                            connection.errorStream
                                ?.bufferedReader(Charsets.UTF_8)
                                ?.use { it.readText().take(4096) }
                                ?: ""
                        error(httpError(status, errBody))
                    }

                    val contentType = connection.contentType.orEmpty().lowercase()
                    val acc = StringBuilder((existingPrefix?.length ?: 0) + 32_768)
                    if (isContinuation) acc.append(existingPrefix)
                    var passTokens = 0
                    var elementCount = if (isContinuation) countSvgElements(existingPrefix!!) else 0
                    var lastSnapshotElements = elementCount
                    var userPaused = false
                    var hitCharLimit = false
                    var lastSnapshotNs = 0L
                    var lastProgressNs = 0L
                    var firstTokenNs = 0L

                    if (contentType.contains("application/json") &&
                        !contentType.contains("text/event-stream")
                    ) {
                        // Non-streaming fallback if a gateway returned full JSON.
                        val body =
                            connection.inputStream.bufferedReader(Charsets.UTF_8).use {
                                it.readText()
                            }
                        val text = extractNonStreamContent(body)
                        acc.append(text)
                        passTokens = (text.length / 4).coerceAtLeast(1)
                        elementCount = countSvgElements(acc.toString())
                        val progress =
                            UnlimitedSvgProgress(
                                tokens = priorTokens + passTokens,
                                elements = elementCount,
                                bytes = acc.length,
                                complete = acc.contains("</svg>", ignoreCase = true),
                            )
                        onProgress(progress)
                        onRawSnapshot(acc.toString(), progress)
                    } else {
                        BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8))
                            .use { reader ->
                                while (continuation.isActive) {
                                    if (stopKeepFlag.get()) {
                                        userPaused = true
                                        break
                                    }
                                    val line = reader.readLine() ?: break
                                    val trimmed = line.trim()
                                    if (trimmed.isEmpty() || trimmed.startsWith(":")) continue
                                    val data =
                                        when {
                                            trimmed.startsWith("data:") ->
                                                trimmed.removePrefix("data:").trim()
                                            trimmed.startsWith("{") -> trimmed
                                            else -> continue
                                        }
                                    if (data == "[DONE]") break
                                    val delta = extractStreamDelta(data)
                                    if (delta.isNullOrEmpty()) continue
                                    val now = System.nanoTime()
                                    if (firstTokenNs == 0L) firstTokenNs = now
                                    acc.append(delta)
                                    passTokens += 1
                                    elementCount += countSvgElements(delta)
                                    val complete = acc.contains("</svg>", ignoreCase = true)
                                    if (now - lastProgressNs >= 140_000_000L || complete) {
                                        lastProgressNs = now
                                        val elapsedSec = (now - firstTokenNs) / 1_000_000_000.0
                                        val liveTps = if (elapsedSec >= 0.35 && passTokens > 4) passTokens / elapsedSec else 0.0
                                        val progress =
                                            UnlimitedSvgProgress(
                                                tokens = priorTokens + passTokens,
                                                elements = elementCount,
                                                bytes = acc.length,
                                                complete = complete,
                                                tokPerSec = liveTps,
                                            )
                                        onProgress(progress)
                                        val snapshotIntervalNs =
                                            when {
                                                elementCount < 15 -> 1_200_000_000L
                                                elementCount < 40 -> 2_200_000_000L
                                                else -> 3_500_000_000L
                                            }
                                        if (
                                            acc.indexOf("<svg", ignoreCase = true) >= 0 &&
                                                (complete ||
                                                    (elementCount > lastSnapshotElements &&
                                                        now - lastSnapshotNs >= snapshotIntervalNs))
                                        ) {
                                            lastSnapshotNs = now
                                            lastSnapshotElements = elementCount
                                            onRawSnapshot(acc.toString(), progress)
                                        }
                                    }
                                    if (complete) break
                                    if (acc.length > MAX_RAW_CHARS) {
                                        hitCharLimit = true
                                        break
                                    }
                                }
                            }
                    }

                    val finalText = acc.toString()
                    check(finalText.isNotBlank()) {
                        "Unlimited-SVG returned an empty response. Check the server logs."
                    }
                    val totalTokens = priorTokens + passTokens
                    val isComplete = finalText.contains("</svg>", ignoreCase = true)
                    val stopReason =
                        when {
                            isComplete -> "complete"
                            userPaused -> "user_paused"
                            hitCharLimit -> "max_chars"
                            else -> "token_limit"
                        }
                    val elapsedSec =
                        if (firstTokenNs > 0L) (System.nanoTime() - firstTokenNs) / 1_000_000_000.0 else 0.0
                    val finalTps = if (elapsedSec > 0.1 && passTokens > 0) passTokens / elapsedSec else 0.0
                    if (continuation.isActive) {
                        continuation.resume(
                            UnlimitedSvgStreamResult(
                                rawText = finalText,
                                tokens = totalTokens,
                                stoppedEarly = !isComplete,
                                tokPerSec = finalTps,
                                complete = isComplete,
                                stopReason = stopReason,
                                canContinue = !isComplete && !hitCharLimit && totalTokens < 30_000,
                                contextUsed = totalTokens,
                                contextMax = 32_768,
                                kvResumed = false,
                                passTokens = passTokens,
                            )
                        )
                    }
                } catch (failure: Exception) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(mapNetworkFailure(failure, cfg.hostLabel))
                    }
                } finally {
                    connection.disconnect()
                }
            }
        }
    }

    private fun trimSvgPrefixForContinue(raw: String): String {
        var out = raw
        val closeIdx = out.lastIndexOf("</svg>", ignoreCase = true)
        if (closeIdx >= 0) out = out.substring(0, closeIdx)
        val lastGt = out.lastIndexOf('>')
        if (lastGt >= 0) out = out.substring(0, lastGt + 1)
        return out
    }

    private fun buildUrl(baseUrl: String, suffix: String): String {
        val cleanBase = baseUrl.trim().trimEnd('/')
        return if (cleanBase.endsWith(suffix)) cleanBase else "$cleanBase$suffix"
    }

    private fun parseModelIds(body: String): List<String> {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
            ?: return emptyList()
        val data = root["data"] as? JsonArray ?: return emptyList()
        return data.mapNotNull { item ->
            ((item as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull
        }
    }

    private fun extractStreamDelta(dataJson: String): String? {
        val root = runCatching { json.parseToJsonElement(dataJson) as? JsonObject }.getOrNull()
            ?: return null
        val choices = root["choices"] as? JsonArray ?: return null
        val first = choices.firstOrNull() as? JsonObject ?: return null
        val delta = first["delta"] as? JsonObject
        val content = (delta?.get("content") as? JsonPrimitive)?.contentOrNull
        if (content != null) return content
        val message = first["message"] as? JsonObject
        return (message?.get("content") as? JsonPrimitive)?.contentOrNull
    }

    private fun extractNonStreamContent(body: String): String {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
            ?: return body
        val choices = root["choices"] as? JsonArray ?: return body
        val first = choices.firstOrNull() as? JsonObject ?: return body
        val message = first["message"] as? JsonObject ?: return body
        return (message["content"] as? JsonPrimitive)?.contentOrNull ?: body
    }

    private fun countSvgElements(chunk: String): Int {
        var count = 0
        var idx = chunk.indexOf('<')
        while (idx >= 0 && idx + 2 < chunk.length) {
            val next = chunk[idx + 1]
            if (next.isLetter()) {
                val end = chunk.indexOfAny(charArrayOf(' ', '>', '/', '\n', '\r', '\t'), idx + 1)
                val tag = if (end > idx + 1) chunk.substring(idx + 1, end).lowercase() else ""
                if (tag in SVG_DRAW_TAGS) count += 1
            }
            idx = chunk.indexOf('<', idx + 1)
        }
        return count
    }

    private fun httpError(status: Int, body: String): String {
        val detail =
            runCatching {
                    val obj = json.parseToJsonElement(body) as? JsonObject
                    val err = obj?.get("error")
                    when (err) {
                        is JsonObject -> (err["message"] as? JsonPrimitive)?.contentOrNull
                        is JsonPrimitive -> err.contentOrNull
                        else -> null
                    }
                }
                .getOrNull()
                ?.take(140)
        return when (status) {
            401, 403 -> "Unlimited-SVG server refused credentials (HTTP $status)."
            404 -> "Unlimited-SVG endpoint not found (HTTP 404). Make sure the URL ends with /v1."
            422 -> detail?.let { "Unlimited-SVG rejected the request: $it" }
                ?: "Unlimited-SVG rejected the image payload (HTTP 422)."
            in 500..599 -> detail?.let { "Unlimited-SVG server error ($status): $it" }
                ?: "Unlimited-SVG server returned HTTP $status."
            else -> detail?.let { "Unlimited-SVG error ($status): $it" }
                ?: "Unlimited-SVG request failed (HTTP $status)."
        }
    }

    private fun mapNetworkFailure(failure: Exception, hostLabel: String): Exception =
        if (failure is IOException) {
            IllegalStateException(
                "Couldn't reach Unlimited-SVG at $hostLabel. Check that vLLM is running and reachable on your network."
            )
        } else {
            failure
        }

    private companion object {
        const val MAX_RAW_CHARS = 6 * 1024 * 1024
        val SVG_DRAW_TAGS =
            setOf("path", "rect", "circle", "ellipse", "line", "polyline", "polygon", "text")
    }
}

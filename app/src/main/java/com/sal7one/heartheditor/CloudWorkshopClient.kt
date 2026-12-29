package com.sal7one.heartheditor

import dev.hearth.core.automation.WorkshopCloudModel
import dev.hearth.core.automation.WorkshopMessage
import dev.hearth.core.automation.WorkshopProvider
import dev.hearth.core.automation.WorkshopReply
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

/** Both providers share the chat wire format. Provider selection fixes the endpoint and key. */
internal class CloudWorkshopClient(private val credentials: WorkshopProviderCredentials) {
    suspend fun verifyKey(provider: WorkshopProvider) {
        request(provider, if (provider == WorkshopProvider.DEEPSEEK) "/models" else "/key")
    }

    suspend fun models(provider: WorkshopProvider): List<WorkshopCloudModel> {
        val router = provider == WorkshopProvider.OPENROUTER
        val path =
            if (router) "/models?limit=1000&output_modalities=text&input_modalities=text"
            else "/models"
        val raw = request(provider, path, requiresKey = !router, maxBytes = 8 * 1024 * 1024)
        return withContext(Dispatchers.Default) {
            WorkshopCloudModel.readCatalog(provider, raw).also {
                check(it.isNotEmpty()) { "No chat models were returned." }
            }
        }
    }

    suspend fun reply(
        messages: List<WorkshopMessage>,
        model: WorkshopCloudModel,
        photo: Boolean,
        context: JsonObject,
        focus: suspend (String) -> JsonObject,
        onTools: (List<String>) -> Unit = {},
    ): WorkshopReply = withContext(Dispatchers.Default) {
        // Keep discovery, selection and the resulting offer bound to the same
        // configured model, even if settings change while a response is in flight.
        fun checkSelection() {
            check(model == credentials.selectedModel()) {
                "The selected model changed. Send the request again."
            }
        }
        CloudWorkshopTurn(model, photo, context, { ref ->
            withContext(Dispatchers.Main.immediate) {
                checkSelection()
                focus(ref)
            }
        }, onTools).reply(messages) { payload ->
            checkSelection()
            request(model.provider, "/chat/completions", payload).also { checkSelection() }
        }
    }

    /** One consented comparison, isolated from project chat, tool calls and automatic retries. */
    suspend fun comparePreviews(
        model: WorkshopCloudModel,
        before: ByteArray,
        after: ByteArray,
        question: String,
        language: dev.hearth.core.model.AppLanguage,
        photo: Boolean,
    ): String = withContext(Dispatchers.Default) {
        WorkshopVisualReviewTurn.compare(model, before, after, question, language, photo) { payload ->
            check(model == credentials.selectedModel())
            request(WorkshopProvider.DEEPSEEK, "/chat/completions", payload, maxBytes = 64 * 1024)
        }
    }

    /** Explicit visual opt-in only. No thread, names of assets, original recordings or audio. */
    suspend fun productDemo(
        model: WorkshopCloudModel, product: String, notes: String, movies: List<Boolean>, sheet: ByteArray,
    ): dev.hearth.core.automation.BragDemo = withContext(Dispatchers.Default) {
        require(model.provider == WorkshopProvider.OPENROUTER && model == credentials.selectedModel())
        require(sheet.size in 1..(6 * 1024 * 1024))
        val payload = buildJsonObject {
            put("model", model.id)
            put("max_tokens", 800)
            putJsonObject("response_format") { put("type", "json_object") }
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("content") {
                        addJsonObject {
                            put("type", "text")
                            put("text", dev.hearth.core.automation.BragDemo.prompt(product, notes, movies))
                        }
                        addJsonObject {
                            put("type", "image_url")
                            putJsonObject("image_url") {
                                put("url", "data:image/png;base64," + android.util.Base64.encodeToString(sheet, android.util.Base64.NO_WRAP))
                            }
                        }
                    }
                }
            }
        }
        val raw = request(model.provider, "/chat/completions", payload)
        val choice = Json.parseToJsonElement(raw).jsonObject["choices"]?.jsonArray?.singleOrNull()?.jsonObject
        check(choice?.get("finish_reason")?.jsonPrimitive?.content == "stop") { "The visual director did not finish." }
        val text = choice?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content.orEmpty()
        dev.hearth.core.automation.BragDemo.parse(text, movies.size)
            ?: error("No usable product flow returned. Check the brief and use a vision model or try offline.")
    }

    private suspend fun request(
        provider: WorkshopProvider,
        path: String,
        payload: JsonObject? = null,
        requiresKey: Boolean = true,
        maxBytes: Int = 1024 * 1024,
    ): String {
        val base =
            when (provider) {
                WorkshopProvider.DEEPSEEK -> "https://api.deepseek.com"
                WorkshopProvider.OPENROUTER -> "https://openrouter.ai/api/v1"
                WorkshopProvider.LOCAL -> error("Local models do not use HTTP.")
            }
        val key =
            if (requiresKey)
                credentials.read(provider)
                    ?: error("Add an API key for ${provider.label} in AI models.")
            else null
        return withContext(Dispatchers.IO) {
            suspendCancellableCoroutine { continuation ->
                val connection = URL("$base$path").openConnection() as HttpsURLConnection
                continuation.invokeOnCancellation { connection.disconnect() }
                try {
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = 12_000
                    connection.readTimeout = 65_000
                    if (key != null) connection.setRequestProperty("Authorization", "Bearer $key")
                    connection.setRequestProperty("Accept", "application/json")
                    if (provider == WorkshopProvider.OPENROUTER)
                        connection.setRequestProperty("X-Title", "Hearth Editor")
                    if (payload != null) {
                        val bytes = payload.toString().encodeToByteArray()
                        connection.requestMethod = "POST"
                        connection.doOutput = true
                        connection.setRequestProperty("Content-Type", "application/json")
                        connection.setFixedLengthStreamingMode(bytes.size)
                        connection.outputStream.use { it.write(bytes) }
                    }
                    val status = connection.responseCode
                    check(status == 200) { httpError(status, provider.label) }
                    val body =
                        connection.inputStream.use { stream ->
                            val output = ByteArrayOutputStream()
                            val buffer = ByteArray(8192)
                            while (continuation.isActive) {
                                val read = stream.read(buffer)
                                if (read == -1) break
                                check(output.size() + read <= maxBytes) {
                                    "The ${provider.label} reply is too large."
                                }
                                output.write(buffer, 0, read)
                            }
                            output.toString(Charsets.UTF_8.name())
                        }
                    if (continuation.isActive) continuation.resume(body)
                } catch (failure: Exception) {
                    if (continuation.isActive)
                        continuation.resumeWithException(
                            if (failure is IOException)
                                IllegalStateException(
                                    "Couldn't reach ${provider.label}. Check the connection and try again."
                                )
                            else failure
                        )
                } finally {
                    connection.disconnect()
                }
            }
        }
    }

    private fun httpError(status: Int, provider: String) =
        when (status) {
            401,
            403 -> "$provider refused the request. Check the key and model access in AI models."
            402 -> "$provider reports insufficient balance for this key."
            429 -> "$provider is limiting requests. Try again shortly."
            in 500..599 -> "$provider is temporarily unavailable. Try again."
            else -> "$provider rejected the request (HTTP $status)."
        }
}

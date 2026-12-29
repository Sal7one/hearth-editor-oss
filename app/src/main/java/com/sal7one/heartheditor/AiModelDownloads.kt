package com.sal7one.heartheditor

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.hearth.core.ai.models.D3DownloadCancellation
import dev.hearth.core.ai.models.D3EdgeDownload
import dev.hearth.core.ai.models.PinnedModelDownload
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

internal sealed interface AiModelInput {
    data object Download : AiModelInput
    data object Verify : AiModelInput
    data class GemmaDocument(val uri: Uri) : AiModelInput
    data class D3Documents(val model: Uri, val projector: Uri) : AiModelInput
}

internal class AiModelTransfer(val backend: CraftAssistantBackend, val input: AiModelInput) {
    val id: String = UUID.randomUUID().toString()
    val network = D3DownloadCancellation()
    val documents = D3DocumentCancellation()

    fun isCancelled() = network.isCancelled() || documents.isCancelled()

    fun cancel() {
        network.cancel()
        documents.cancel()
    }
}

internal data class AiModelProgress(
    val backend: CraftAssistantBackend,
    val verb: String,
    val percent: Int? = null,
    val doneBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val statusNote: String? = null,
    val cancelling: Boolean = false,
)

internal data class AiModelSetupState(
    val preferred: CraftAssistantBackend? = null,
    val models: Map<CraftAssistantBackend, CraftAssistantModelStatus> = emptyMap(),
    val partialBytes: Map<CraftAssistantBackend, Long> = emptyMap(),
    val progress: AiModelProgress? = null,
    val message: String? = null,
    val failed: Boolean = false,
) {
    fun status(backend: CraftAssistantBackend) = models[backend] ?: CraftAssistantModelStatus.MISSING
    fun savedPartialBytes(backend: CraftAssistantBackend) = partialBytes[backend] ?: 0L
}

/** Main-thread admission and process-wide state. The service owns the worker and its lifetime. */
internal object AiModelDownloads {
    private val mutable = MutableStateFlow(AiModelSetupState())
    val state = mutable.asStateFlow()
    var active: AiModelTransfer? = null
        private set

    private const val PENDING = "pending_model_operation"
    private fun prefs(context: Context) = context.getSharedPreferences("ai_models", Context.MODE_PRIVATE)

    fun select(context: Context, backend: CraftAssistantBackend) {
        prefs(context).edit().putString("preferred", backend.name).apply()
        mutable.update { it.copy(preferred = backend) }
    }

    suspend fun discover(context: Context) {
        val (found, partials) = withContext(Dispatchers.IO) { presence(context) to partialDownloads(context) }
        val saved = prefs(context)
        val preferred = saved.getString("preferred", null)
        val interrupted = active == null && saved.contains(PENDING)
        if (interrupted) saved.edit().remove(PENDING).apply()
        // Discard presence sampled during a conflicting installation.
        if (active != null) return
        mutable.update { current ->
            current.copy(
                preferred = CraftAssistantBackend.entries.firstOrNull { it.name == preferred },
                models = found.mapValues { (backend, status) ->
                    if (status == CraftAssistantModelStatus.PRESENT_UNVERIFIED &&
                        current.status(backend) == CraftAssistantModelStatus.VERIFIED)
                        CraftAssistantModelStatus.VERIFIED
                    else status
                },
                partialBytes = partials,
                message = if (interrupted) "The previous download was paused — tap Resume to continue from saved progress." else current.message,
                failed = interrupted || current.failed,
            )
        }
    }

    internal fun partialDownloads(context: Context): Map<CraftAssistantBackend, Long> =
        mapOf(
            CraftAssistantBackend.EMBEDDING_GEMMA to
                runCatching { PinnedModelDownload.partialBytes(File(context.filesDir, "decision-models")) }.getOrDefault(0L),
            CraftAssistantBackend.D3_EDGE to
                runCatching { D3EdgeDownload.partialBytes(File(context.filesDir, "d3-models")) }.getOrDefault(0L),
        )

    internal fun presence(context: Context): Map<CraftAssistantBackend, CraftAssistantModelStatus> {
        val decision = CraftAssistantDecision(context)
        return CraftAssistantBackend.entries.associateWith {
            if (runCatching { decision.modelPresent(it) }.getOrDefault(false))
                CraftAssistantModelStatus.PRESENT_UNVERIFIED
            else CraftAssistantModelStatus.MISSING
        }
    }

    fun start(context: Context, backend: CraftAssistantBackend, input: AiModelInput) {
        if (active != null) return
        val valid = when (input) {
            AiModelInput.Download, AiModelInput.Verify -> true
            is AiModelInput.GemmaDocument -> backend == CraftAssistantBackend.EMBEDDING_GEMMA &&
                input.uri.scheme == ContentResolver.SCHEME_CONTENT
            is AiModelInput.D3Documents -> backend == CraftAssistantBackend.D3_EDGE &&
                input.model.scheme == ContentResolver.SCHEME_CONTENT &&
                input.projector.scheme == ContentResolver.SCHEME_CONTENT && input.model != input.projector
        }
        if (!valid) {
            mutable.update { it.copy(message = "Choose the model files again from your device.", failed = true) }
            return
        }
        val transfer = AiModelTransfer(backend, input)
        active = transfer
        prefs(context).edit().putString(PENDING, transfer.id).apply()
        val verb = when (input) {
            AiModelInput.Download -> "Downloading"
            AiModelInput.Verify -> "Verifying"
            else -> "Importing"
        }
        mutable.update { it.copy(progress = AiModelProgress(backend, verb), message = null, failed = false) }
        try {
            context.startForegroundService(
                Intent(context, AiModelDownloadService::class.java).putExtra(AiModelDownloadService.TRANSFER_ID, transfer.id)
            )
        } catch (_: RuntimeException) {
            finish(context, transfer, null, "Couldn't start the model operation. Open AI models and try again.")
        }
    }

    /** Updates can arrive from the installer thread, always for the admitted transfer. */
    fun progress(
        percent: Int?,
        doneBytes: Long = 0L,
        totalBytes: Long = 0L,
        speedBytesPerSec: Long = 0L,
        statusNote: String? = null,
    ) {
        mutable.update { current ->
            val progress = current.progress
            if (progress == null || progress.cancelling) current
            else if (progress.percent == percent &&
                progress.doneBytes == doneBytes &&
                progress.speedBytesPerSec == speedBytesPerSec &&
                progress.statusNote == statusNote
            ) current
            else current.copy(
                progress = progress.copy(
                    percent = percent,
                    doneBytes = doneBytes,
                    totalBytes = totalBytes,
                    speedBytesPerSec = speedBytesPerSec,
                    statusNote = statusNote,
                )
            )
        }
    }

    fun cancel(id: String? = active?.id) {
        val transfer = active?.takeIf { it.id == id } ?: return
        mutable.update { it.copy(progress = it.progress?.copy(cancelling = true)) }
        transfer.cancel()
    }

    fun finish(
        context: Context,
        transfer: AiModelTransfer,
        found: Map<CraftAssistantBackend, CraftAssistantModelStatus>?,
        error: String?,
        partials: Map<CraftAssistantBackend, Long> = partialDownloads(context),
    ) {
        if (active !== transfer) return
        active = null
        prefs(context).edit().remove(PENDING).apply()
        mutable.update { current ->
            val status = found.orEmpty().mapValues { (backend, result) ->
                when {
                    backend == transfer.backend && error == null -> CraftAssistantModelStatus.VERIFIED
                    backend != transfer.backend && result == CraftAssistantModelStatus.PRESENT_UNVERIFIED &&
                        current.status(backend) == CraftAssistantModelStatus.VERIFIED -> CraftAssistantModelStatus.VERIFIED
                    else -> result
                }
            }
            current.copy(
                progress = null,
                models = if (found != null) status else current.models,
                partialBytes = partials,
                message = error ?: "${transfer.backend.label} is installed and verified.",
                failed = error != null,
            )
        }
    }
}

package com.sal7one.heartheditor

import dev.hearth.editor.core.DocumentCommand
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.SetStillDuration
import dev.hearth.editor.core.TrimSequenceClip
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** An exact saved base and a supported temporary edit. Null prepares the saved document. */
internal data class VideoPreviewRequest(val base: EditorProject, val command: DocumentCommand?) {
    init {
        require(
            command == null ||
                command is DocumentCommand.TrimVideo ||
                command is TrimSequenceClip ||
                command is SetStillDuration
        ) {
            "This edit has no video draft preview"
        }
    }

    val candidate: EditorProject = command?.applyTo(base) ?: base
}

internal sealed interface VideoPreviewState {
    data object Idle : VideoPreviewState

    data class Rendering(val request: VideoPreviewRequest, val progress: Double) : VideoPreviewState

    data class Ready(val request: VideoPreviewRequest, val rendered: RenderedVideoTrim) :
        VideoPreviewState

    data class Failed(val request: VideoPreviewRequest?, val message: String) : VideoPreviewState
}

/**
 * One coalesced render and one published temporary file. This class has no storage writer: only the
 * caller's explicit Save may journal an edit. A cancelled native call retains the mutex until it
 * exits, and any output completed during a cancelled dispatcher handoff is removed.
 */
internal class VideoDraftPreview(
    private val scope: CoroutineScope,
    private val isCurrent: (EditorProject) -> Boolean,
    private val render:
        suspend (EditorProject, () -> Boolean, (Double) -> Unit) -> RenderedVideoTrim,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val coalesceMs: Long = 300,
) {
    private val mutableState = MutableStateFlow<VideoPreviewState>(VideoPreviewState.Idle)
    val state: StateFlow<VideoPreviewState> = mutableState.asStateFlow()
    private val mutableDisplayed = MutableStateFlow<VideoPreviewState.Ready?>(null)
    /** The last same-base render remains playable while its replacement is pending or failed. */
    val displayed: StateFlow<VideoPreviewState.Ready?> = mutableDisplayed.asStateFlow()
    private val renderLock = Mutex()
    private val generation = AtomicLong()
    private var job: Job? = null
    private var token: AtomicBoolean? = null

    fun request(base: EditorProject, command: DocumentCommand?) {
        val existing = mutableState.value
        val previousRequest =
            when (existing) {
                is VideoPreviewState.Rendering -> existing.request
                is VideoPreviewState.Ready -> existing.request
                else -> null
            }
        if (previousRequest?.base == base && previousRequest.command == command) return
        cancelActive()
        if (mutableDisplayed.value?.request?.base != base) {
            mutableDisplayed.value?.rendered?.discard()
            mutableDisplayed.value = null
        }
        val request =
            try {
                VideoPreviewRequest(base, command)
            } catch (failure: IllegalArgumentException) {
                mutableState.value =
                    VideoPreviewState.Failed(null, failure.message ?: "Invalid video draft")
                return
            }
        val requestGeneration = generation.get()
        val cancel = AtomicBoolean(false)
        token = cancel
        mutableState.value = VideoPreviewState.Rendering(request, 0.0)
        job = scope.launch {
            var completed: RenderedVideoTrim? = null
            var accepted = false
            try {
                delay(coalesceMs)
                renderLock.withLock {
                    ensureActive()
                    if (!isCurrent(base)) throw CancellationException("Video project changed")
                    withContext(dispatcher) {
                        completed =
                            render(request.candidate, cancel::get) { fraction ->
                                if (
                                    generation.get() == requestGeneration &&
                                        !cancel.get() &&
                                        isCurrent(base)
                                )
                                    mutableState.update { value ->
                                        if (
                                            value is VideoPreviewState.Rendering &&
                                                value.request == request
                                        )
                                            value.copy(progress = fraction.coerceIn(0.0, 1.0))
                                        else value
                                    }
                            }
                    }
                    ensureActive()
                    if (cancel.get() || generation.get() != requestGeneration || !isCurrent(base))
                        throw CancellationException("Video draft changed")
                    val rendered = checkNotNull(completed)
                    check(rendered.project == request.candidate && rendered.file.isFile) {
                        "The video draft renderer returned a different document"
                    }
                    val previous = mutableDisplayed.value
                    val ready = VideoPreviewState.Ready(request, rendered)
                    mutableDisplayed.value = ready
                    mutableState.value = ready
                    accepted = true
                    previous?.rendered?.discard()
                }
            } catch (_: CancellationException) {
                if (generation.get() == requestGeneration)
                    mutableState.value = VideoPreviewState.Idle
            } catch (failure: Exception) {
                if (generation.get() == requestGeneration && isCurrent(base))
                    mutableState.value =
                        VideoPreviewState.Failed(
                            request,
                            failure.message ?: "Video preview failed",
                        )
            } finally {
                if (!accepted) completed?.discard()
            }
        }
    }

    /** Transfers a ready file only for the exact base and edit; this never commits anything. */
    fun take(base: EditorProject, command: DocumentCommand?): RenderedVideoTrim? {
        val ready = mutableState.value as? VideoPreviewState.Ready ?: return null
        if (
            !isCurrent(base) ||
                ready.request.base != base ||
                ready.request.command != command ||
                !ready.rendered.file.isFile
        )
            return null
        generation.incrementAndGet()
        token?.set(true)
        job?.cancel()
        token = null
        job = null
        mutableState.value = VideoPreviewState.Idle
        mutableDisplayed.value = null
        return ready.rendered
    }

    private fun cancelActive() {
        generation.incrementAndGet()
        token?.set(true)
        job?.cancel()
        token = null
        job = null
    }

    fun clear() {
        cancelActive()
        mutableDisplayed.value?.rendered?.discard()
        mutableDisplayed.value = null
        mutableState.value = VideoPreviewState.Idle
    }
}

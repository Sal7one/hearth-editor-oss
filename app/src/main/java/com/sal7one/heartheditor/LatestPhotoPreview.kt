package com.sal7one.heartheditor

import dev.hearth.editor.core.EditorProject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class PhotoDraftFrame<T>(
    val base: EditorProject? = null,
    val requested: EditorProject? = null,
    val rendered: EditorProject? = null,
    val image: T? = null,
    val pending: Boolean = false,
    val error: String? = null,
) {
    val ready: Boolean
        get() = image != null && requested == rendered && !pending && error == null
}

/**
 * Main-thread owned, one worker and one replaceable queued request. Continuous slider motion does
 * not restart a debounce forever or allocate concurrent full-resolution renders. A produced older
 * frame may remain visible, but it can never authorize Apply.
 */
internal class LatestPhotoPreview<T : Any>(
    private val scope: CoroutineScope,
    private val isCurrent: (EditorProject) -> Boolean,
    private val render: (EditorProject, () -> Boolean) -> T,
    private val dispose: (T) -> Unit,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val coalesceMs: Long = 32,
) {
    private data class Request(
        val base: EditorProject,
        val document: EditorProject,
        val serial: Long,
    )

    private val mutable = MutableStateFlow(PhotoDraftFrame<T>())
    val state: StateFlow<PhotoDraftFrame<T>> = mutable.asStateFlow()
    private var worker: Job? = null
    private var queued: Request? = null
    private var serial = 0L
    private var epoch = 0L
    private val renderMutex = Mutex()

    fun clear() {
        stop()
        // Published output can still be referenced by a UI frame. Its lifetime belongs to that UI.
        mutable.value = PhotoDraftFrame()
    }

    /** Stop unfinished work, retaining the already reviewed frame during an explicit save. */
    fun stop() {
        epoch++
        queued = null
        worker?.cancel()
        worker = null
    }

    fun reject(reason: String) {
        stop()
        mutable.value = mutable.value.copy(pending = false, error = reason)
    }

    fun request(base: EditorProject, document: EditorProject?) {
        if (document == null || document == base) {
            clear()
            return
        }
        if (!isCurrent(base)) return
        val invalid = runCatching { PhotoDraftContract.validate(base, document) }.exceptionOrNull()
        if (invalid != null) {
            reject(invalid.message ?: "Invalid photo preview")
            return
        }
        val old = mutable.value
        if (old.base == base && old.requested == document && (old.pending || old.ready)) return
        if (old.base != base) clear()
        val request = Request(base, document, ++serial)
        queued = request
        mutable.value =
            mutable.value.copy(base = base, requested = document, pending = true, error = null)
        if (worker?.isActive == true) return
        val ownerEpoch = epoch
        worker = scope.launch {
            try {
                while (true) {
                    delay(coalesceMs)
                    val next = queued ?: break
                    queued = null
                    var unpublished: T? = null
                    try {
                        withContext(dispatcher) {
                            renderMutex.withLock {
                                val active = currentCoroutineContext()
                                active.ensureActive()
                                unpublished = render(next.document) { !active.isActive }
                            }
                        }
                        ensureActive()
                        if (ownerEpoch == epoch && isCurrent(next.base)) {
                            val latest = next.serial == serial
                            mutable.value =
                                mutable.value.copy(
                                    rendered = next.document,
                                    image = checkNotNull(unpublished),
                                    pending = !latest,
                                    error = null,
                                )
                            unpublished = null
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        if (ownerEpoch == epoch && next.serial == serial && isCurrent(next.base))
                            mutable.value =
                                mutable.value.copy(
                                    pending = false,
                                    error = failure.message ?: "Cannot preview this edit",
                                )
                    } finally {
                        unpublished?.let(dispose)
                    }
                }
            } finally {
                if (worker == currentCoroutineContext()[Job]) worker = null
            }
        }
    }
}

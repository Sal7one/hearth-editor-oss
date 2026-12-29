package com.sal7one.heartheditor

import android.content.Context
import android.graphics.Bitmap
import dev.hearth.core.ai.models.EmbeddingGemma2Model
import dev.hearth.core.ai.models.Gemma2LocalDecisionBackend
import dev.hearth.core.automation.*
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.ProjectKind
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.*

internal data class LocalEditReview(
    val base: EditorProject,
    val candidate: LocalEditCandidate,
    val document: EditorProject,
    val photo: Bitmap? = null,
    val video: RenderedVideoTrim? = null,
)

internal data class LocalAssistantState(
    val busy: Boolean = false,
    val applying: Boolean = false,
    val status: String = "",
    val error: String? = null,
    val review: LocalEditReview? = null,
    val decision: DecisionResult? = null,
)

/** Ephemeral review artifacts never enter project storage until an explicit Apply. */
internal class LocalEditCoordinator(
    private val context: Context,
    private val scope: CoroutineScope,
    private val store: ProjectStore,
    private val current: (EditorProject) -> Boolean,
    private val busyChanged: (Boolean) -> Unit,
    private val saved: (EditorProject, EditorProject, Bitmap?) -> Unit,
) {
    private val photo = PhotoPipeline(store)
    private val video = VideoSequenceRenderer(context, store)
    private val credentials = WorkshopProviderCredentials(context.applicationContext)
    private val modelDirectory = File(context.filesDir, "decision-models")
    private val modelFile = File(modelDirectory, EmbeddingGemma2Model.fileName)
    // One backend instance keeps its inference mutex across Cancel/retry. Native kernels finish
    // before the next request can allocate another engine.
    private val modelBackend =
        Gemma2LocalDecisionBackend(modelFile, File(context.cacheDir, "decision-models"))
    private val mutable = MutableStateFlow(LocalAssistantState())
    val state = mutable.asStateFlow()
    private var job: Job? = null
    private var generation = 0L

    fun candidates(
        project: EditorProject,
        frame: PhotoFrame?,
        clipId: String?,
    ): List<LocalEditCandidate> =
        if (project.kind == ProjectKind.PHOTO)
            LocalEditPlanner.photo(project, ProjectRevision.of(project), checkNotNull(frame))
        else if (BuildConfig.VIDEO_TRIM_AVAILABLE && clipId != null)
            LocalEditPlanner.video(project, ProjectRevision.of(project), clipId)
        else emptyList()

    fun clearReview() {
        if (mutable.value.busy) return
        mutable.value.review?.video?.discard()
        // Compose may still reference a displayed photo. Published bitmaps are GC-owned.
        mutable.value =
            mutable.value.copy(review = null, decision = null, error = null, status = "")
    }

    fun cancel() {
        // An entered journal transaction is atomic. Closing the review cannot revoke a save
        // already being committed; the VM still publishes its actual saved result.
        if (mutable.value.applying) return
        val ownedBusy = mutable.value.busy
        generation++
        job?.cancel()
        job = null
        mutable.value.review?.video?.discard()
        mutable.value =
            mutable.value.copy(
                busy = false,
                review = null,
                decision = null,
                status = "Cancelled",
                error = null,
            )
        if (ownedBusy) busyChanged(false)
    }

    fun review(base: EditorProject, candidate: LocalEditCandidate) {
        if (mutable.value.busy || !current(base)) return
        clearReview()
        launchWork("Preparing a real preview") { cancelled ->
            val next = candidate.evaluate(base, ProjectRevision.of(base))
            val renderedPhoto =
                if (base.kind == ProjectKind.PHOTO) photo.render(next, cancelled) else null
            var renderedVideo: RenderedVideoTrim? = null
            try {
                if (base.kind == ProjectKind.VIDEO) renderedVideo = video.render(next, cancelled)
                coroutineContext.ensureActive()
                check(current(base)) { "Project changed; review again" }
                withContext(Dispatchers.Main) {
                    mutable.value =
                        mutable.value.copy(
                            review =
                                LocalEditReview(
                                    base,
                                    candidate,
                                    next,
                                    renderedPhoto,
                                    renderedVideo,
                                ),
                            status = "Preview only · project unchanged",
                        )
                }
            } catch (error: Throwable) {
                renderedVideo?.discard()
                renderedPhoto?.recycle()
                throw error
            }
        }
    }

    fun apply() {
        val review = mutable.value.review ?: return
        if (mutable.value.busy || !current(review.base)) return
        mutable.value = mutable.value.copy(applying = true)
        launchWork("Saving reviewed edit") { _ ->
            val next = review.candidate.evaluate(review.base, ProjectRevision.of(review.base))
            check(next == review.document && current(review.base)) {
                "Preview changed; review again"
            }
            coroutineContext.ensureActive()
            val committed = store.commit(review.base, review.candidate.command).project
            withContext(NonCancellable + Dispatchers.Main) {
                saved(review.base, committed, review.photo)
                review.video?.discard()
                mutable.value =
                    mutable.value.copy(
                        review = null,
                        decision = null,
                        status = "Saved · Undo reverses this request",
                    )
            }
        }
    }

    fun rank(
        base: EditorProject,
        candidates: List<LocalEditCandidate>,
        instruction: String,
        useImage: Boolean,
    ) {
        if (mutable.value.busy || !current(base)) return
        clearReview()
        launchWork("Ranking locally with EmbeddingGemma 2") { cancelled ->
            val contextData = buildJsonObject {
                put("kind", base.kind.name.lowercase())
                put("clipCount", base.tracks.sumOf { it.clips.size })
                put("photoEdits", base.photoEdits.size)
            }
            val request =
                DecisionRequest(
                    requestId = UUID.randomUUID().toString(),
                    projectId = base.id,
                    baseRevision = ProjectRevision.of(base),
                    instruction = instruction,
                    context = contextData,
                    candidates =
                        candidates.map { DecisionCandidate(it.id, it.description) } +
                            DecisionCandidate(
                                "keep_current",
                                "Keep the current document; abstain if the requested edit is unavailable or unclear",
                            ),
                )
            var image: File? = null
            try {
                if (useImage && base.kind == ProjectKind.PHOTO) {
                    val bitmap = photo.render(base, cancelled)
                    try {
                        val factor = minOf(1.0, 1024.0 / maxOf(bitmap.width, bitmap.height))
                        val resized =
                            Bitmap.createScaledBitmap(
                                bitmap,
                                maxOf(1, (bitmap.width * factor).toInt()),
                                maxOf(1, (bitmap.height * factor).toInt()),
                                true,
                            )
                        try {
                            image =
                                File.createTempFile("assistant-vision-", ".png", context.cacheDir)
                            image!!.outputStream().use {
                                check(resized.compress(Bitmap.CompressFormat.PNG, 100, it))
                            }
                        } finally {
                            if (resized !== bitmap) resized.recycle()
                        }
                    } finally {
                        bitmap.recycle()
                    }
                }
                val result = modelBackend.decide(request, image, credentials.currentGemma2ComputeMode())
                DecisionProtocol.validate(result, request)
                check(current(base)) { "Project changed; request a new suggestion" }
                withContext(Dispatchers.Main) {
                    mutable.value =
                        mutable.value.copy(
                            decision = result,
                            status =
                                result.abstentionReason
                                    ?: "Suggestion ready · review before applying",
                        )
                }
            } finally {
                image?.delete()
            }
        }
    }

    private fun launchWork(status: String, work: suspend CoroutineScope.(() -> Boolean) -> Unit) {
        val token = ++generation
        mutable.value = mutable.value.copy(busy = true, error = null, status = status)
        busyChanged(true)
        job = scope.launch {
            try {
                withContext(Dispatchers.Default) { work { !isActive || generation != token } }
            } catch (error: CancellationException) {
                throw error
            } catch (error: OutOfMemoryError) {
                if (generation == token)
                    mutable.value =
                        mutable.value.copy(
                            error =
                                "Not enough memory for this local operation. Close other apps or use a smaller preview.",
                            status = "",
                        )
            } catch (error: Exception) {
                if (generation == token)
                    mutable.value =
                        mutable.value.copy(
                            error = error.message ?: "Local operation failed",
                            status = "",
                        )
            } finally {
                if (generation == token) {
                    mutable.value = mutable.value.copy(busy = false, applying = false)
                    busyChanged(false)
                }
            }
        }
    }
}

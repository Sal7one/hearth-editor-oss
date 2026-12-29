package com.sal7one.heartheditor

import dev.hearth.core.automation.*
import dev.hearth.core.model.CraftEditRecipe
import dev.hearth.core.model.MediaProjectKind
import dev.hearth.feature.craft.CraftWorkspaceState
import dev.hearth.feature.workshop.WorkshopUiState
import dev.hearth.feature.workshop.isPairedOffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/** Owns transcript and request identity. Native review remains owned by CraftViewModel. */
internal class WorkshopSession(
    private val scope: CoroutineScope,
    private val store: WorkshopThreadStore,
    private val client: CloudWorkshopClient,
    private val preferences: WorkshopProviderCredentials,
    private val onOffer: (Long, WorkshopCard) -> Unit,
) {
    private val initialModel = preferences.selectedModel()
    private val _state =
        MutableStateFlow(
            WorkshopUiState(
                provider = initialModel?.provider ?: WorkshopProvider.LOCAL,
                cloudModel = initialModel,
            )
        )
    val state = _state.asStateFlow()
    private var load: Job? = null
    private var cloud: Job? = null
    private var write: Job? = null
    private var pending: LocalTurn? = null
    private var canPersist = true

    private data class LocalTurn(
        val message: Long,
        val cardIndex: Int?,
        val modelName: String?,
        val recipe: CraftEditRecipe?,
    )

    fun open(projectId: String, photo: Boolean) {
        if (_state.value.projectId == projectId) return
        close()
        load?.cancel()
        canPersist = true
        val selected = _state.value.cloudModel
        _state.value =
            WorkshopUiState(
                projectId = projectId,
                loading = true,
                provider = selected?.provider ?: WorkshopProvider.LOCAL,
                cloudModel = selected,
            )
        val previousWrite = write
        load = scope.launch {
            previousWrite?.join()
            try {
                val messages = store.read(projectId, photo)
                if (_state.value.projectId == projectId)
                    _state.update { it.copy(messages = messages, loading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (_state.value.projectId == projectId) {
                    canPersist = false
                    _state.update {
                        it.copy(
                            loading = false,
                            storageError =
                                "The saved chat couldn't be read. This session stays in memory.",
                        )
                    }
                }
            }
        }
    }

    suspend fun awaitOpen(projectId: String): Boolean {
        load?.join()
        return _state.value.projectId == projectId && canStart()
    }

    fun select(model: WorkshopCloudModel?) {
        if (_state.value.cloudWorking) return
        preferences.rememberModel(model)
        _state.update {
            it.copy(
                provider = model?.provider ?: WorkshopProvider.LOCAL,
                cloudModel = model,
                cloudError = null,
            )
        }
    }

    fun sendCloud(text: String, photo: Boolean, context: suspend (String?) -> JsonObject): Boolean {
        val model = _state.value.cloudModel ?: return false
        if (!canStart()) return false
        append(WorkshopAuthor.USER, text, model.provider, modelName = model.name)
        requestCloud(model, photo, context)
        return true
    }

    fun retryCloud(photo: Boolean, context: suspend (String?) -> JsonObject) {
        val ui = _state.value
        val model = ui.cloudModel ?: return
        if (
            !canStart() ||
                ui.cloudError == null ||
                ui.messages.lastOrNull { it.provider == model.provider }?.author !=
                    WorkshopAuthor.USER
        )
            return
        requestCloud(model, photo, context)
    }

    private fun requestCloud(model: WorkshopCloudModel, photo: Boolean, context: suspend (String?) -> JsonObject) {
        val chat = _state.value
        _state.update { it.copy(cloudWorking = true, cloudError = null, cloudTools = emptyList()) }
        val job =
            scope.launch(start = CoroutineStart.LAZY) {
                var offer: Pair<Long, WorkshopCard>? = null
                try {
                    val jobId = coroutineContext[Job]
                    val reply = client.reply(chat.messages, model, photo, context(null), context) { names ->
                        _state.update { current ->
                            if (current.projectId == chat.projectId && current.cloudWorking && jobId?.isActive == true)
                                current.copy(cloudTools = (current.cloudTools + names).distinct().take(12))
                            else current
                        }
                    }
                    if (
                        _state.value.projectId == chat.projectId && cloud === coroutineContext[Job]
                    ) {
                        val author =
                            if (model.provider == WorkshopProvider.OPENROUTER)
                                WorkshopAuthor.OPENROUTER
                            else WorkshopAuthor.DEEPSEEK
                        val message =
                            append(author, reply.text, model.provider, reply.cards, model.name)
                        if (model.genUi && chat.liveReviewId == null) {
                            reply.cards.initialOffer()?.let { offer = message to it }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (cloud === coroutineContext[Job]) {
                        _state.update {
                            it.copy(cloudError = e.message ?: "${model.name} couldn't answer.")
                        }
                    }
                } finally {
                    if (cloud === coroutineContext[Job]) {
                        cloud = null
                        _state.update { it.copy(cloudWorking = false) }
                        offer?.let { (id, card) -> onOffer(id, card) }
                    }
                }
            }
        cloud = job
        job.start()
    }

    fun stopCloud() {
        cloud?.cancel()
        cloud = null
        if (_state.value.cloudWorking)
            _state.update { it.copy(cloudWorking = false, cloudError = "Reply stopped.") }
    }

    /**
     * Button taps reference an existing card. Only typed user instructions become user messages.
     */
    fun startLocal(
        text: String?,
        modelName: String?,
        anchor: Pair<Long, Int>?,
        recipe: CraftEditRecipe?,
    ): Boolean {
        if (!canStart()) return false
        val id =
            anchor?.first
                ?: append(WorkshopAuthor.USER, requireNotNull(text), WorkshopProvider.LOCAL)
        pending = LocalTurn(id, anchor?.second, modelName, recipe)
        if (_state.value.liveReviewId != id || _state.value.liveCardIndex != anchor?.second)
            clearReview(keepPair = anchor?.first)
        return true
    }

    fun finishLocal(
        text: String,
        review: Boolean,
        generated: CraftEditRecipe? = null,
        title: String = "Edit preview",
    ) {
        val turn = pending ?: return
        pending = null
        if (review && generated != null && turn.modelName != null) {
            val label = title.take(100).ifBlank { "Edit preview" }
            val card =
                WorkshopCard.Workflow(label, generated.kind == MediaProjectKind.PHOTO, generated)
            val id =
                append(
                    WorkshopAuthor.LOCAL_MODEL,
                    "",
                    WorkshopProvider.LOCAL,
                    listOf(card),
                    turn.modelName,
                )
            _state.update { it.copy(liveReviewId = id, liveCardIndex = 0, liveRecipe = generated) }
        } else if (review)
            _state.update {
                it.copy(
                    liveReviewId = turn.message,
                    liveCardIndex = turn.cardIndex,
                    liveRecipe = turn.recipe,
                )
            }
        else {
            clearReview()
            // A failed card preview keeps the error beside the controls, in the editor banner.
            if (turn.cardIndex == null)
                append(
                    WorkshopAuthor.LOCAL_MODEL,
                    text,
                    WorkshopProvider.LOCAL,
                    modelName = turn.modelName,
                )
        }
    }

    /** Offline requests use the same review path and card order as provider tool calls. */
    fun offers(cards: List<WorkshopCard>, text: String? = null): Long? {
        if (!canStart() || _state.value.liveReviewId != null ||
            (cards.size != 1 && !cards.isPairedOffer())) return null
        if (!text.isNullOrBlank())
            append(WorkshopAuthor.USER, text.trim().take(WorkshopCards.MAX_PROMPT), WorkshopProvider.LOCAL)
        val message = append(WorkshopAuthor.HEARTH, "", cards = cards)
        cards.initialOffer()?.let { onOffer(message, it) }
        return message
    }

    fun addRecipe(card: WorkshopCard): Long? {
        if (!canStart()) return null
        return append(WorkshopAuthor.HEARTH, "", cards = listOf(card))
    }

    suspend fun attachWhenOpen(projectId: String, card: WorkshopCard): Long? {
        load?.join()
        return if (_state.value.projectId == projectId) addRecipe(card) else null
    }

    fun card(message: Long, index: Int): WorkshopCard? =
        _state.value.offeredCard(message, index)

    fun reviewHandoff(workspace: CraftWorkspaceState, target: String): WorkshopCard? =
        _state.value.reviewHandoff(workspace, target)

    fun copyHandoff(message: Long, index: Int, workspace: CraftWorkspaceState, target: String): WorkshopCard? =
        _state.value.copyHandoff(message, index, workspace, target)

    /** Called only after publishing a fresh project. Chat storage failure cannot undo the edit. */
    suspend fun recordEditedCopy(copyId: String, messageId: Long): Boolean {
        val current = _state.value
        if (current.projectId == null || copyId == current.projectId) return false
        val history = current.messages.editedCopyHistory(messageId, System.currentTimeMillis()) ?: return false
        return try {
            store.write(copyId, history)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    fun recipeForPreview(): CraftEditRecipe? = pending?.recipe ?: _state.value.liveRecipe

    /** A manual visual retry may change the live preview after a model recipe was offered. */
    fun refreshLocalRecipe(recipe: CraftEditRecipe?) {
        _state.update { state ->
            val owner = state.messages.firstOrNull { it.id == state.liveReviewId }
            if (owner?.author == WorkshopAuthor.LOCAL_MODEL && state.liveRecipe != null)
                state.copy(liveRecipe = recipe)
            else state
        }
    }

    suspend fun applied(edit: WorkshopAppliedEdit, notice: String?) {
        val current = _state.value
        val anchor = current.liveReviewId
        val index = current.liveCardIndex
        val recorded =
            if (anchor != null && index != null)
                edit.copy(cardMessageId = anchor, cardIndex = index)
            else edit
        append(WorkshopAuthor.HEARTH, notice.orEmpty(), applied = recorded)
        clearReview()
        write?.join()
    }

    fun clearReview(keepPair: Long? = null) {
        _state.update {
            it.copy(
                liveReviewId = null,
                liveCardIndex = null,
                liveRecipe = null,
                pairedMessageId = it.pairedMessageId?.takeIf { id -> id == keepPair },
            )
        }
    }

    fun close() {
        stopCloud()
        pending = null
        clearReview()
    }

    private fun canStart() =
        _state.value.let {
            it.projectId != null && !it.loading && !it.cloudWorking && pending == null
        }

    private fun append(
        author: WorkshopAuthor,
        text: String,
        provider: WorkshopProvider? = null,
        cards: List<WorkshopCard> = emptyList(),
        modelName: String? = null,
        applied: WorkshopAppliedEdit? = null,
    ): Long {
        val existing = _state.value
        val id = (existing.messages.lastOrNull()?.id ?: 0) + 1
        val message =
            WorkshopMessage(
                id,
                author,
                text.take(WorkshopCards.MAX_REPLY),
                provider,
                modelName = modelName,
                applied = applied,
            ).withOffers(cards)
        val messages = (existing.messages + message).takeLast(WorkshopCards.MAX_MESSAGES)
        _state.value = existing.copy(
            messages = messages,
            pairedMessageId = id.takeIf { existing.liveReviewId == null && cards.isPairedOffer() },
        )
        val projectId = existing.projectId
        if (projectId != null && canPersist) {
            val previous = write
            write = scope.launch {
                previous?.join()
                try {
                    store.write(projectId, messages)
                    _state.update {
                        if (it.projectId == projectId) it.copy(storageError = null) else it
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    _state.update {
                        if (it.projectId == projectId)
                            it.copy(storageError = "Chat history couldn't be saved.")
                        else it
                    }
                }
            }
        }
        return id
    }
}

package dev.hearth.core.automation

import kotlinx.serialization.json.*

/** Discovery only: presence here does not mean a tool is approved for model use or works in UI. */
enum class CraftBackend {
    PHOTO,
    VIDEO,
}

data class CraftCapability(
    val id: String,
    val label: String,
    val menu: List<String>,
    /** Human-oriented engine help, not a machine-readable schema. */
    val parameters: String,
    val enabled: Boolean,
    val disabledReason: String?,
    val journal: Boolean,
    val previewable: Boolean,
)

/** Snapshot identity must come from the active native session, never from a model. */
data class CraftCatalog(
    val backend: CraftBackend,
    val engineBuild: String,
    val projectId: String,
    /** Fresh app-generated identity for each native session, never reused after reopen. */
    val sessionId: String,
    val revision: String,
    /** Changes when target selection or other non-revision state changes. */
    val contextToken: String,
    val capabilities: List<CraftCapability>,
) {
    fun validate(): CraftCatalog {
        require(engineBuild.isNotBlank() && engineBuild.length <= 256)
        require(projectId.isNotBlank() && projectId.length <= 128)
        require(sessionId.isNotBlank() && sessionId.length <= 128)
        require(revision.isNotBlank() && revision.length <= 128)
        require(contextToken.isNotBlank() && contextToken.length <= 512)
        require(
            capabilities.size <= 4096 &&
                capabilities.map { it.id }.distinct().size == capabilities.size
        )
        require(
            capabilities.all {
                it.id.matches(COMMAND_ID) &&
                    it.label.length <= 512 &&
                    it.parameters.length <= 16384 &&
                    it.menu.size <= 16
            }
        )
        return this
    }

    companion object {
        /**
         * Decode the native registry without treating its parameter descriptions as JSON Schema.
         */
        fun read(
            backend: CraftBackend,
            engineBuild: String,
            projectId: String,
            sessionId: String,
            revision: String,
            contextToken: String,
            raw: String,
        ): CraftCatalog {
            require(raw.encodeToByteArray().size <= 4 * 1024 * 1024) {
                "Craft catalog is too large"
            }
            val entries =
                Json.parseToJsonElement(raw).jsonArray.map { item ->
                    val obj = item.jsonObject
                    fun string(key: String) = obj.getValue(key).jsonPrimitive.content
                    fun flag(key: String) = obj[key]?.jsonPrimitive?.booleanOrNull == true
                    CraftCapability(
                        string("id"),
                        string("label"),
                        (obj["menu"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty(),
                        string("params"),
                        flag("enabled"),
                        obj["disabledReason"]
                            ?.takeUnless { it is JsonNull }
                            ?.jsonPrimitive
                            ?.content,
                        flag("journal"),
                        flag("previewable"),
                    )
                }
            return CraftCatalog(
                    backend,
                    engineBuild,
                    projectId,
                    sessionId,
                    revision,
                    contextToken,
                    entries,
                )
                .validate()
        }
    }
}

private val COMMAND_ID = Regex("[A-Za-z0-9._:-]{1,256}")
private val CANDIDATE_ID = Regex("[A-Za-z0-9._:-]{1,128}")
private val SIDE_EFFECT_PREFIXES =
    listOf(
        "file.",
        "jobs.",
        "prefs.",
        "updates.",
        "actions.",
        "tts.",
        "speech.",
        "print.",
        "history.",
    )

/**
 * These are constructed by a trusted app planner, not decoded from model output. A model may
 * pick among them and set a level between app-defined bounds; it never writes a command.
 * [label] is what a person reads in the review, for example "Brightness +38".
 */
data class CraftProposedEdit(
    val commandId: String,
    val parameters: JsonObject,
    val label: String? = null,
    /** A set-up command several steps of one plan may need, such as adding an effect; it runs once. */
    val shared: Boolean = false,
)

data class CraftCandidate(
    val id: String,
    val description: String,
    val edits: List<CraftProposedEdit>,
)

/** App policy must enumerate each command it has validated for this workflow. */
data class CraftAutomationPolicy(val allowedCommandIds: Set<String>)

/** Created by an offer after its caller has rendered the complete candidate. */
class CraftPreviewReceipt internal constructor(
    internal val offerIdentity: Any,
    internal val candidate: CraftCandidate,
    internal val stepIndices: List<Int>,
    val renderedPreviewId: String,
)

/** The candidate is kept outside the model request; it receives descriptions and IDs only. */
class CraftOffer
private constructor(
    private val boundRequest: DecisionRequest,
    private val catalog: CraftCatalog,
    private val policy: CraftAutomationPolicy,
    private val candidates: Map<String, CraftCandidate>,
) {
    private val identity = Any()

    /** A detached view; callers cannot mutate the request used to validate a model result. */
    val request: DecisionRequest
        get() =
            boundRequest.copy(
                context = freezeJsonObject(boundRequest.context),
                candidates = boundRequest.candidates.toList(),
            )

    fun select(result: DecisionResult): CraftCandidate? {
        val checked = DecisionProtocol.validate(result, boundRequest)
        return checked.selectedCandidateId?.let { freeze(candidates.getValue(it)) }
    }

    /** Call only after this exact candidate has been rendered for the user. */
    fun renderedPreview(
        candidate: CraftCandidate,
        current: CraftCatalog,
        renderedPreviewId: String,
        enabledSteps: Set<Int> = candidate.edits.indices.toSet(),
    ): CraftPreviewReceipt {
        previewEdits(candidate, current, enabledSteps)
        require(renderedPreviewId.isNotBlank() && renderedPreviewId.length <= 256)
        return CraftPreviewReceipt(identity, freeze(candidate), enabledSteps.sorted(), renderedPreviewId)
    }

    /** The exact, app-owned subsequence passed to native preview. */
    fun previewEdits(
        candidate: CraftCandidate,
        current: CraftCatalog,
        enabledSteps: Set<Int>,
    ): List<CraftProposedEdit> {
        requireCurrent(current)
        require(candidates[candidate.id] == candidate) { "Candidate changed after it was offered" }
        require(enabledSteps.isNotEmpty() && enabledSteps.all { it in candidate.edits.indices }) {
            "Enable at least one offered edit"
        }
        val filtered = candidate.copy(edits = enabledSteps.sorted().map(candidate.edits::get))
        validateCandidate(filtered, current, policy)
        return freeze(filtered).edits
    }

    /**
     * Call after explicit user Apply, then have the native session revalidate and commit
     * atomically.
     */
    fun reviewedEdits(
        candidate: CraftCandidate,
        receipt: CraftPreviewReceipt,
        current: CraftCatalog,
        policy: CraftAutomationPolicy,
        enabledSteps: Set<Int> = candidate.edits.indices.toSet(),
    ): List<CraftProposedEdit> {
        require(receipt.offerIdentity === identity && receipt.candidate == candidate &&
            receipt.stepIndices == enabledSteps.sorted()) {
            "Render and review this candidate first"
        }
        val edits = previewEdits(candidate, current, enabledSteps)
        validateCandidate(candidate.copy(edits = edits), current, policy)
        return edits
    }

    /** Rebind a trusted app edit to a new offer, so earlier receipts cannot authorize it. */
    internal fun reviseCandidate(
        requestId: String,
        current: CraftCatalog,
        previous: CraftCandidate?,
        replacement: CraftCandidate,
    ): RevisedOffer {
        requireCurrent(current)
        if (previous != null) {
            require(previous.id == replacement.id && candidates[previous.id] == previous) {
                "Candidate changed after it was offered"
            }
        } else {
            require(replacement.id !in candidates) { "Select the reviewed crop before changing it" }
        }
        val revised = listOf(replacement) + candidates.values.filterNot { it.id == replacement.id }.take(18)
        val next = prepare(requestId, boundRequest.instruction, boundRequest.context, current, policy, revised)
        return RevisedOffer(next, revised.map(::freeze), CraftAutomationPolicy(policy.allowedCommandIds.toSet()))
    }

    internal data class RevisedOffer(
        val offer: CraftOffer,
        val candidates: List<CraftCandidate>,
        val policy: CraftAutomationPolicy,
    )

    private fun requireCurrent(current: CraftCatalog) {
        current.validate()
        require(
            current.backend == catalog.backend &&
                current.engineBuild == catalog.engineBuild &&
                current.projectId == catalog.projectId &&
                current.sessionId == catalog.sessionId &&
                current.revision == catalog.revision &&
                current.contextToken == catalog.contextToken
        ) {
            "Project, selection or engine changed; review again"
        }
    }

    companion object {
        fun prepare(
            requestId: String,
            instruction: String,
            context: JsonObject,
            catalog: CraftCatalog,
            policy: CraftAutomationPolicy,
            candidates: List<CraftCandidate>,
        ): CraftOffer {
            catalog.validate()
            require(context.toString().length <= 2048) { "Decision context is too large" }
            require(
                candidates.size in 1..19 &&
                    candidates.map { it.id }.distinct().size == candidates.size
            )
            candidates.forEach { validateCandidate(it, catalog, policy) }
            // Snapshot parameters so later mutation of a caller's mutable JSON map cannot alter the
            // offer.
            val frozen = candidates.map(::freeze)
            val request =
                DecisionRequest(
                        requestId = requestId,
                        projectId = catalog.projectId,
                        baseRevision = catalog.revision,
                        instruction = instruction,
                        context = freezeJsonObject(context),
                        candidates =
                            listOf(
                                DecisionCandidate(
                                    "keep_current",
                                    "Keep the current project unchanged",
                                )
                            ) + frozen.map { DecisionCandidate(it.id, it.description) },
                    )
                    .validate()
            return CraftOffer(
                request,
                catalog.copy(capabilities = catalog.capabilities.toList()),
                CraftAutomationPolicy(policy.allowedCommandIds.toSet()),
                frozen.associateBy { it.id },
            )
        }
    }
}

private fun freeze(candidate: CraftCandidate) =
    candidate.copy(
        edits =
            candidate.edits.map {
                it.copy(parameters = freezeJsonObject(it.parameters))
            }
    )

private fun freezeJsonObject(value: JsonObject) = Json.parseToJsonElement(value.toString()).jsonObject

private fun validateCandidate(
    candidate: CraftCandidate,
    catalog: CraftCatalog,
    policy: CraftAutomationPolicy,
) {
    require(candidate.id.matches(CANDIDATE_ID) && candidate.id != "keep_current")
    require(
        candidate.description.isNotBlank() && candidate.description.encodeToByteArray().size <= 384
    )
    require(candidate.edits.size in 1..32)
    val registry = catalog.capabilities.associateBy { it.id }
    candidate.edits.forEach { edit ->
        require(edit.commandId in policy.allowedCommandIds) {
            "Command is not approved for this workflow"
        }
        require(
            SIDE_EFFECT_PREFIXES.none(edit.commandId::startsWith) &&
                edit.commandId !in setOf("edit.undo", "edit.redo")
        ) {
            "Side effects cannot be proposed as canvas edits"
        }
        val capability = requireNotNull(registry[edit.commandId]) { "Unknown native command" }
        require(capability.enabled && capability.journal && capability.previewable) {
            "Native command is not currently available for preview"
        }
        require(edit.parameters.toString().encodeToByteArray().size <= 16384) {
            "Command parameters are too large"
        }
    }
}

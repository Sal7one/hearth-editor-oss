package com.sal7one.heartheditor

import dev.hearth.core.automation.*
import dev.hearth.craft.CraftCommand
import kotlinx.serialization.json.JsonObject
import java.util.UUID

/** Must be the same gate used by every editor/session mutation, not an assistant-only lock. */
internal interface CraftVideoAssistantEditorGate {
    suspend fun <T> exclusive(block: suspend () -> T): T
}

internal data class CraftVideoAssistantIdentity(
    val engineBuild: String,
    val projectId: String,
    val sessionId: String,
)

internal interface CraftVideoAssistantPort<Frame> {
    val identity: CraftVideoAssistantIdentity
    /** False when this port's native session is no longer the app's active session. */
    fun isCurrent(): Boolean
    suspend fun inspect(): String
    suspend fun commands(): List<CraftCommand>
    suspend fun frame(time: Long): Frame
    suspend fun preview(edits: List<CraftProposedEdit>, revision: ULong, time: Long): Frame
    suspend fun apply(edits: List<CraftProposedEdit>, revision: ULong): String
}

internal class CraftVideoAssistantOffer<Frame> internal constructor(
    internal val plan: CraftVideoAgentPlan.Ready,
    internal val expected: CraftVideoAssistantContext,
    val before: Frame,
) {
    val decisionOffer: CraftOffer get() = plan.offer
    val candidates: List<CraftCandidate> get() = plan.candidates.toList()
    val target: String get() = plan.context.clipId
}

internal class CraftVideoAssistantReview<Frame> internal constructor(
    internal val owner: CraftVideoAssistantOffer<Frame>,
    internal val candidate: CraftCandidate,
    internal val receipt: CraftPreviewReceipt,
    internal val enabledSteps: Set<Int>,
    val before: Frame,
    val after: Frame,
    /** Proposed timing; the native preview is only a frame, not a rendered draft timeline. */
    val impact: CraftVideoAgentReview,
) {
    // A failed or cancelled native apply can have an uncertain outcome: require a new review.
    internal var consumed: Boolean = false
}

/**
 * Connects app-owned candidates to a real port. No inference, Apply or publishing happens
 * automatically. The caller must pass the app-wide editor gate and close/invalidate this
 * coordinator when its project or native session changes.
 */
internal class CraftVideoAssistantCoordinator<Frame>(
    private val gate: CraftVideoAssistantEditorGate,
    private val port: CraftVideoAssistantPort<Frame>,
) {
    private data class Capture(val context: CraftVideoAssistantContext, val inspection: String)
    private val policy = CraftVideoAgent.policy

    private fun requireActive() {
        check(port.isCurrent()) { "The video session changed; request a new suggestion." }
    }

    /** Called only while holding the editor-wide gate. */
    private suspend fun capture(): Capture {
        requireActive()
        val before = port.inspect()
        val commands = port.commands()
        val after = port.inspect()
        requireActive()
        val identity = port.identity
        return when (val captured = CraftVideoAssistantContextAdapter.capture(
            identity.engineBuild, identity.projectId, identity.sessionId, before, commands, after,
        )) {
            is CraftVideoContextCapture.Ready -> Capture(captured.context, after)
            is CraftVideoContextCapture.Blocked -> error(captured.reason)
        }
    }

    suspend fun prepare(instruction: String, requestId: String = UUID.randomUUID().toString(), uiContext: JsonObject? = null): CraftVideoAssistantOffer<Frame> =
        gate.exclusive {
            val initial = capture()
            val planned = CraftVideoAgent.prepare(requestId, instruction, initial.context.catalog, initial.inspection, uiContext)
            val plan = planned as? CraftVideoAgentPlan.Ready ?: error((planned as CraftVideoAgentPlan.Blocked).reason)
            val before = port.frame(plan.context.reviewFrame)
            val after = capture()
            CraftVideoAssistantContextAdapter.requireCurrent(initial.context, after.context)
            require(CraftVideoAgent.contextIsCurrent(plan, after.inspection, after.context.catalog))
            CraftVideoAssistantOffer(plan, after.context, before)
        }

    /** User selects any offered ID (including a model's suggestion); render before review. */
    suspend fun preview(
        offer: CraftVideoAssistantOffer<Frame>,
        candidateId: String,
        enabledSteps: Set<Int>? = null,
    ): CraftVideoAssistantReview<Frame> =
        gate.exclusive {
            val candidate = offer.plan.candidates.singleOrNull { it.id == candidateId }
                ?: error("Choose an offered edit")
            val before = capture()
            CraftVideoAssistantContextAdapter.requireCurrent(offer.expected, before.context)
            require(CraftVideoAgent.contextIsCurrent(offer.plan, before.inspection, before.context.catalog))
            val included = enabledSteps?.toSet() ?: candidate.edits.indices.toSet()
            val edits = offer.plan.offer.previewEdits(candidate, before.context.catalog, included)
            val impact = requireNotNull(CraftVideoAgent.review(offer.plan, candidate.id, included))
            val afterFrame = port.preview(edits, before.context.catalog.revision.toULong(), offer.plan.context.reviewFrame)
            val after = capture()
            CraftVideoAssistantContextAdapter.requireCurrent(offer.expected, after.context)
            require(CraftVideoAgent.contextIsCurrent(offer.plan, after.inspection, after.context.catalog))
            val receipt = offer.plan.offer.renderedPreview(candidate, after.context.catalog, UUID.randomUUID().toString(), included)
            CraftVideoAssistantReview(offer, candidate, receipt, included, offer.before, afterFrame, impact)
        }

    /** Call with true only from the user's explicit Apply action after showing this exact review. */
    suspend fun apply(
        offer: CraftVideoAssistantOffer<Frame>,
        review: CraftVideoAssistantReview<Frame>,
        userConfirmed: Boolean,
    ): String = gate.exclusive {
        require(userConfirmed) { "Review and apply the edit explicitly." }
        require(review.owner === offer) { "Review this offer again." }
        require(!review.consumed) { "This review has already been used; review the edit again." }
        val current = capture()
        CraftVideoAssistantContextAdapter.requireCurrent(offer.expected, current.context)
        require(CraftVideoAgent.contextIsCurrent(offer.plan, current.inspection, current.context.catalog))
        val edits = offer.plan.offer.reviewedEdits(
            review.candidate, review.receipt, current.context.catalog, policy, review.enabledSteps,
        )
        requireActive()
        review.consumed = true
        port.apply(edits, current.context.catalog.revision.toULong())
    }
}

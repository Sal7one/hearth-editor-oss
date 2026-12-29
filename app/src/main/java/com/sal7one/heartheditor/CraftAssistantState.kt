package com.sal7one.heartheditor

import androidx.compose.ui.graphics.ImageBitmap
import dev.hearth.core.automation.CraftVideoAgentReview
import dev.hearth.core.automation.CraftCandidate
import dev.hearth.core.automation.CraftFilmLook
import dev.hearth.core.automation.CraftFilmLookChoice
import dev.hearth.core.automation.CraftTimelineReviewRange
import dev.hearth.core.model.AppLanguage
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

internal enum class CraftAssistantModelStatus { MISSING, PRESENT_UNVERIFIED, VERIFIED }
internal enum class CraftAssistantOperation { IDLE, PREPARING, RANKING, PREVIEWING, APPLYING }
internal data class CraftAssistantOption(val id: String, val description: String)
internal data class CraftAssistantStep(
    val index: Int, val label: String, val enabled: Boolean,
    val film: CraftFilmLookChoice? = null,
)

/** Presentation only: proposals and preview receipts remain private to the coordinator. */
internal data class CraftAssistantUiState(
    val language: AppLanguage = AppLanguage.EN,
    val photo: Boolean = true,
    val instruction: String = "",
    val useImage: Boolean = false,
    val reviewingResult: Boolean = false,
    val hasVisualTarget: Boolean = false,
    val visualReview: LocalPreviewReport? = null,
    val backend: CraftAssistantBackend = CraftAssistantBackend.EMBEDDING_GEMMA,
    val d3Available: Boolean = false,
    val model: CraftAssistantModelStatus = CraftAssistantModelStatus.MISSING,
    val operation: CraftAssistantOperation = CraftAssistantOperation.IDLE,
    val status: String? = null,
    val planNotes: List<String> = emptyList(),
    val error: String? = null,
    val candidates: List<CraftAssistantOption> = emptyList(),
    val suggestedId: String? = null,
    /** The model answered but proposed no edit; the sheet says so and opens the manual choices. */
    val abstained: Boolean = false,
    val selectedId: String? = null,
    val before: ImageBitmap? = null,
    val after: ImageBitmap? = null,
    val previewCandidateId: String? = null,
    val contextCurrent: Boolean = false,
    val videoTarget: String? = null,
    val videoTargets: List<CraftAssistantOption> = emptyList(),
    val timelineReview: CraftVideoAgentReview? = null,
    val timelineRanges: Map<Int, CraftTimelineReviewRange> = emptyMap(),
    val timelinePreviewTick: Long? = null,
    val launch: CraftLaunchReview? = null,
    val steps: List<CraftAssistantStep> = emptyList(),
    val photoReview: CraftAssistantPhotoReview? = null,
    val hasSavedDraft: Boolean = false,
    val staleDraft: List<CraftAssistantStep> = emptyList(),
    val lastApplied: List<CraftAssistantStep> = emptyList(),
)

/** One visible preset step owns every native command, including its setup. */
internal fun CraftCandidate.reviewCommandIndices(steps: List<CraftAssistantStep>): Set<Int> =
    if (CraftFilmLook.candidate(id) == null) steps.filter { it.enabled }.map { it.index }.toSet()
    else if (steps.singleOrNull()?.let { it.index == 0 && it.enabled } == true) edits.indices.toSet()
    else emptySet()

internal fun CraftCandidate.reviewSteps(enabled: Set<Int> = edits.indices.toSet()): List<CraftAssistantStep> {
    CraftFilmLook.candidate(id)?.let { look ->
        return listOf(CraftAssistantStep(0, look.label, enabled == edits.indices.toSet()))
    }
    return edits.mapIndexed { index, edit ->
        fun parameter(key: String) = edit.parameters[key]?.jsonPrimitive?.contentOrNull
        // A planned edit carries its own label, with the value the model chose.
        val label = edit.label ?: when (edit.commandId) {
            "image.adjustments.desaturate" -> "Black and white"
            "image.adjustments.brightnessContrast" ->
                if (parameter("brightness") == "0") "Contrast ${parameter("contrast")}"
                else "Brightness ${parameter("brightness")}"
            "image.crop" -> "Crop · keep ${id.substringAfterLast('.')} half"
            "image.imageRotation.90cw" -> "Rotate 90° clockwise"
            "image.imageRotation.90ccw" -> "Rotate 90° counterclockwise"
            "image.imageRotation.180" -> "Rotate 180°"
            "effects.apply" -> if (parameter("effect") == "invert") "Invert colors" else "Black and white"
            "timeline.razor" -> "Split at playhead"
            "timeline.trim" -> if (parameter("edge") == "in") "Trim first frame" else "Trim last frame"
            "clip.speedDuration" -> if (parameter("speed") == "50") "Speed 0.5×" else "Speed 2×"
            else -> description
        }
        CraftAssistantStep(index, label, index in enabled)
    }
}

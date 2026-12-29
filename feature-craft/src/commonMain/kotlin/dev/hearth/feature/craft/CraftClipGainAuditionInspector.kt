package dev.hearth.feature.craft

import androidx.compose.runtime.Composable

/**
 * Thin UI adapter for the experimental audition. The host owns transport, lifecycle and
 * fresh-inspection checks. Availability does not imply device or output validation.
 */
@Composable
internal fun CraftClipGainAuditionInspector(
    state: CraftWorkspaceState,
    clip: CraftClip,
    snapshot: CraftClipGainSnapshot?,
    sessionId: String,
    draftGeneration: Long,
    experimentalAvailable: Boolean,
    auditioning: Boolean,
    onStart: (CraftGainAuditionPlan) -> Unit,
    onStop: () -> Unit,
    onAction: (CraftAction) -> Unit,
) {
    val plan = craftGainAuditionPlan(experimentalAvailable, state, clip, snapshot, sessionId, draftGeneration)
    CraftClipGainControl(
        state = state,
        clip = clip,
        snapshot = snapshot,
        draftAudioAuditionAvailable = experimentalAvailable,
        auditionReady = plan != null,
        auditioning = auditioning,
        onAudition = { if (auditioning) onStop() else plan?.let(onStart) },
        onAction = onAction,
    )
}

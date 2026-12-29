package dev.hearth.feature.craft

import kotlinx.serialization.json.*

const val CRAFT_AUDIO_TRACK_COMMAND = "timeline.setTrack"
private const val MAX_TRACK_AUDITION_TICKS = 10L * 254_016_000_000L

/** Both actions share a native command. Bind the exact setting and its inspection to the draft. */
sealed interface CraftAudioTrackDraft {
    data class Mute(val context: CraftAudioTrackMuteContext) : CraftAudioTrackDraft
    data class Solo(val context: CraftAudioTrackSoloContext) : CraftAudioTrackDraft
}

fun craftAudioTrackDraft(state: CraftWorkspaceState, params: JsonObject): CraftAudioTrackDraft? {
    if (state.photo) return null
    return when (params.keys) {
        setOf("track", "muted") -> state.audioTrackMuteContext?.takeIf {
            craftAudioTrackMuteValid(it, state.revision, state.clips, state.time, params.toString())
        }?.let { CraftAudioTrackDraft.Mute(it) }
        setOf("track", "solo") -> state.audioTrackSoloContext?.takeIf {
            it.sequenceId == state.activeVideoSequenceId &&
                craftAudioTrackSoloValid(it, state.revision, state.clips, state.time, params.toString())
        }?.let { CraftAudioTrackDraft.Solo(it) }
        else -> null
    }
}

fun craftAudioTrackAuditionPlan(
    experimentalAvailable: Boolean,
    state: CraftWorkspaceState,
    sessionId: String,
    draftGeneration: Long,
): CraftAudioTrackAuditionPlan<*>? {
    val params = state.parameters[CRAFT_AUDIO_TRACK_COMMAND]?.let(::parseCraftParameters) ?: return null
    return when (val draft = craftAudioTrackDraft(state, params)) {
        is CraftAudioTrackDraft.Mute -> craftAudioTrackMuteAuditionPlan(
            experimentalAvailable, state, draft.context, sessionId, draftGeneration)
        is CraftAudioTrackDraft.Solo -> craftAudioTrackSoloAuditionPlan(
            experimentalAvailable, state, draft.context, sessionId, draftGeneration)
        null -> null
    }
}

/** Full-mix audition bound to the exact project, selected clip, track, revision and draft. */
data class CraftAudioTrackAuditionPlan<out C>(
    val projectId: String,
    val sessionId: String,
    val revision: String,
    val context: C,
    val draftGeneration: Long,
    val draftJson: String,
    val startTick: Long,
    val endTick: Long,
    val startSample: Long,
    val endSample: Long,
    val sampleRate: Int,
)

internal fun <C> trackAuditionPlan(
    experimentalAvailable: Boolean,
    state: CraftWorkspaceState,
    context: C,
    c: CraftAudioTrackMuteContext,
    sessionId: String,
    draftGeneration: Long,
    valid: (String) -> Boolean,
): CraftAudioTrackAuditionPlan<C>? {
    if (!experimentalAvailable || state.photo || state.projectId.isBlank() || state.projectId.length > 128 ||
        sessionId.isBlank() || sessionId.length > 128 || draftGeneration < 0 ||
        state.revision.toULongOrNull() == null || state.busy || state.previewBusy || state.playing ||
        !state.timelineSeekReady || !state.previewReady || state.sampleRate !in 8_000..192_000 ||
        state.draftCount != 1 || state.stagedTools != setOf(CRAFT_AUDIO_TRACK_COMMAND)) return null
    if (state.tools.firstOrNull { it.id == CRAFT_AUDIO_TRACK_COMMAND }
            ?.let { it.enabled && it.previewable } != true) return null
    val raw = state.parameters[CRAFT_AUDIO_TRACK_COMMAND] ?: return null
    if (!valid(raw)) return null
    val end = c.clipStart + c.clipDuration
    if (state.duration <= 0 || end > state.duration) return null
    val limit = if (state.time > Long.MAX_VALUE - MAX_TRACK_AUDITION_TICKS) Long.MAX_VALUE
        else state.time + MAX_TRACK_AUDITION_TICKS
    val reviewEnd = minOf(end, limit)
    val first = craftGainSampleAtTick(state.time, state.sampleRate) ?: return null
    val last = craftGainSampleAtTick(reviewEnd, state.sampleRate) ?: return null
    if (last <= first || last - first > state.sampleRate.toLong() * 10) return null
    val params = parseCraftParameters(raw) ?: return null
    val request = buildJsonArray {
        add(buildJsonObject { put("id", CRAFT_AUDIO_TRACK_COMMAND); put("params", params) })
    }.toString()
    return CraftAudioTrackAuditionPlan(state.projectId, sessionId, state.revision, context,
        draftGeneration, request, state.time, reviewEnd, first, last, state.sampleRate)
}

package dev.hearth.feature.craft

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val GAIN_TICKS_PER_SECOND = 254_016_000_000L
private const val MAX_GAIN_AUDITION_TICKS = 10L * GAIN_TICKS_PER_SECOND

/** Frozen app-owned request; this is a local preview, never an Apply or saved edit. */
data class CraftGainAuditionPlan(
    val projectId: String,
    val sessionId: String,
    val revision: String,
    val clipId: String,
    val draftGeneration: Long,
    val snapshot: CraftClipGainSnapshot,
    val draftJson: String,
    val startTick: Long,
    val endTick: Long,
    val startSample: Long,
    val endSample: Long,
    val sampleRate: Int,
)

/** Exact floor conversion; null means invalid or overflowing FilmCraft sample time. */
fun craftGainSampleAtTick(tick: Long, sampleRate: Int): Long? {
    if (tick < 0 || sampleRate !in 8_000..192_000) return null
    val whole = tick / GAIN_TICKS_PER_SECOND
    val rate = sampleRate.toLong()
    if (whole > Long.MAX_VALUE / rate) return null
    val first = whole * rate
    val remainder = (tick % GAIN_TICKS_PER_SECOND) * rate / GAIN_TICKS_PER_SECOND
    if (first > Long.MAX_VALUE - remainder) return null
    return first + remainder
}

/**
 * Require an available experimental audition. The snapshot must come from a fresh FilmCraft
 * inspection under the editor gate, not a remembered UI guess. Availability is not verification.
 * Host playback must stop on any session, target, revision, time, gain or generation change.
 */
fun craftGainAuditionPlan(
    experimentalAvailable: Boolean,
    state: CraftWorkspaceState,
    clip: CraftClip,
    snapshot: CraftClipGainSnapshot?,
    sessionId: String,
    draftGeneration: Long,
): CraftGainAuditionPlan? {
    if (!experimentalAvailable || state.projectId.isBlank() || state.projectId.length > 128 ||
        sessionId.isBlank() || sessionId.length > 128 || draftGeneration < 0 ||
        state.revision.toULongOrNull() == null || state.photo || state.busy || state.previewBusy ||
        state.playing || !state.timelineSeekReady || !state.previewReady ||
        state.clips.singleOrNull { it.selected } != clip || !clip.selected ||
        !clip.track.startsWith("A") || clip.enabled != true || clip.trackLocked != false ||
        clip.trackEnabled != true || snapshot == null || snapshot.clipId != clip.id || snapshot.trackMuted ||
        state.sampleRate !in 8_000..192_000 || clip.start < 0 || clip.duration <= 0 ||
        clip.start > Long.MAX_VALUE - clip.duration) return null
    val end = clip.start + clip.duration
    if (state.duration <= 0 || end > state.duration || state.time !in clip.start until end) return null
    if (state.tools.firstOrNull { it.id == CRAFT_CLIP_GAIN_COMMAND }?.let { it.enabled && it.previewable } != true)
        return null
    val raw = state.parameters[CRAFT_CLIP_GAIN_COMMAND] ?: return null
    val draft = craftClipGainDraft(snapshot, state.draftCount, state.stagedTools, raw) ?: return null
    val staged = draft.stagedDb ?: return null
    if (staged == draft.committedDb) return null
    val reviewEnd = minOf(end, if (state.time > Long.MAX_VALUE - MAX_GAIN_AUDITION_TICKS)
        Long.MAX_VALUE else state.time + MAX_GAIN_AUDITION_TICKS)
    val first = craftGainSampleAtTick(state.time, state.sampleRate) ?: return null
    val last = craftGainSampleAtTick(reviewEnd, state.sampleRate) ?: return null
    if (last <= first || last - first > state.sampleRate.toLong() * 10) return null
    val params = runCatching { Json.parseToJsonElement(draft.parameters(staged)) }.getOrNull() ?: return null
    val request = buildJsonArray { add(buildJsonObject { put("id", CRAFT_CLIP_GAIN_COMMAND); put("params", params) }) }.toString()
    return CraftGainAuditionPlan(state.projectId, sessionId, state.revision, clip.id, draftGeneration,
        snapshot, request, state.time, reviewEnd, first, last, state.sampleRate)
}

/** The host must re-inspect under its session gate and cancel playback as soon as this is false. */
fun craftGainAuditionStillCurrent(
    expected: CraftGainAuditionPlan,
    experimentalAvailable: Boolean,
    state: CraftWorkspaceState,
    clip: CraftClip,
    snapshot: CraftClipGainSnapshot?,
    sessionId: String,
    draftGeneration: Long,
): Boolean = craftGainAuditionPlan(experimentalAvailable, state, clip, snapshot, sessionId, draftGeneration) == expected

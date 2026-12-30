package dev.hearth.feature.craft

import kotlinx.serialization.json.*

/** One-sided FilmCraft audio transitions only. Adjacent clips need a separate crossfade flow. */
const val CRAFT_AUDIO_FADE_COMMAND = "sequence.applyAudioTransition"
private const val AUDIO_FADE_LIMIT = Long.MAX_VALUE / 4
private const val AUDIO_FADE_TICKS_PER_SECOND = 254_016_000_000L

enum class CraftAudioFadeEdge(val nativeId: String) { IN("in"), OUT("out") }

data class CraftAudioFadeContext(
    val track: CraftAudioTrackMuteContext,
    val ticksPerFrame: Long,
)

enum class CraftAudioFadeCurve(val nativeId: String) {
    POWER("constant_power"), GAIN("constant_gain"), EXPONENTIAL("exponential_fade")
}

data class CraftAudioFadeDraft(
    val clipId: String,
    val edge: CraftAudioFadeEdge,
    val frames: Int,
    val curve: CraftAudioFadeCurve = CraftAudioFadeCurve.POWER,
)

fun craftAudioFadeContext(sequence: JsonObject?, revision: String): CraftAudioFadeContext? {
    val track = craftAudioTrackMuteContext(sequence, revision) ?: return null
    if (track.muted) return null
    // Native audition rejects groups containing more than one linked audio clip.
    // Refuse the same target before offering a draft, rather than failing on Listen.
    if (sequence == null || craftClipGainSnapshot(sequence, track.clipId) == null) return null
    val timing = craftVideoTransitionContext(sequence, revision) ?: return null
    return CraftAudioFadeContext(track, timing.ticksPerFrame)
}

private fun JsonObject.fadeLong(key: String): Long? =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull

/** Returns the exact half-open transition range only if FilmCraft will make a one-sided fade. */
fun craftAudioFadeRange(context: CraftAudioFadeContext?, draft: CraftAudioFadeDraft): LongRange? {
    val c = context ?: return null
    val track = c.track
    if (draft.clipId != track.clipId || draft.frames !in 1..120 || c.ticksPerFrame <= 0 ||
        c.ticksPerFrame > AUDIO_FADE_LIMIT / draft.frames) return null
    val duration = c.ticksPerFrame * draft.frames
    if (duration > track.clipDuration || duration > 10L * AUDIO_FADE_TICKS_PER_SECOND ||
        track.clipStart > AUDIO_FADE_LIMIT - track.clipDuration) return null
    val clipEnd = track.clipStart + track.clipDuration
    val start = if (draft.edge == CraftAudioFadeEdge.IN) track.clipStart else clipEnd - duration
    val end = start + duration
    if (start < 0 || start % c.ticksPerFrame != 0L) return null
    val items = track.inspectedTrack["items"] as? JsonArray ?: return null
    // A stale or reordered inspection must not turn a shared cut into a one-sided fade.
    var found = false
    for (item in items) {
        val obj = item as? JsonObject ?: return null
        val id = obj.fadeLong("clip")?.takeIf { it > 0 } ?: return null
        val itemStart = obj.fadeLong("start")?.takeIf { it >= 0 } ?: return null
        val itemDuration = obj.fadeLong("duration")?.takeIf { it > 0 && itemStart <= AUDIO_FADE_LIMIT - it } ?: return null
        if (id.toString() == track.clipId) {
            if (found || itemStart != track.clipStart || itemDuration != track.clipDuration) return null
            found = true
            continue
        }
        val itemEnd = itemStart + itemDuration
        if (itemStart < clipEnd && itemEnd > track.clipStart) return null
        if (draft.edge == CraftAudioFadeEdge.IN && itemEnd == track.clipStart ||
            draft.edge == CraftAudioFadeEdge.OUT && itemStart == clipEnd) return null
    }
    if (!found) return null
    val transitions = track.inspectedTrack["transitions"] as? JsonArray ?: return null
    for (item in transitions) {
        val transition = item as? JsonObject ?: return null
        val t0 = transition.fadeLong("start")?.takeIf { it >= 0 } ?: return null
        val d = transition.fadeLong("duration")?.takeIf { it > 0 && t0 <= AUDIO_FADE_LIMIT - it } ?: return null
        if (t0 < end && start < t0 + d) return null
    }
    return start until end
}

fun craftAudioFadeParams(draft: CraftAudioFadeDraft): String? {
    val id = draft.clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    if (draft.frames !in 1..120) return null
    return buildJsonObject {
        put("clip", id); put("edge", draft.edge.nativeId); put("effect", draft.curve.nativeId); put("frames", draft.frames)
    }.toString()
}

fun craftAudioFadeDraft(raw: String?, clipId: String): CraftAudioFadeDraft? {
    val params = raw?.let(::parseCraftParameters) ?: return null
    if (params.keys != setOf("clip", "edge", "effect", "frames") ||
        params.fadeLong("clip")?.toString() != clipId) return null
    val edge = (params["edge"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    val effect = (params["effect"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    val frames = params.fadeLong("frames")?.takeIf { it in 1L..120L }?.toInt() ?: return null
    val curve = CraftAudioFadeCurve.entries.singleOrNull { it.nativeId == effect } ?: return null
    return CraftAudioFadeDraft(clipId, CraftAudioFadeEdge.entries.singleOrNull { it.nativeId == edge } ?: return null, frames, curve)
}

fun craftAudioFadeValid(context: CraftAudioFadeContext?, revision: String, clips: List<CraftClip>, time: Long, raw: String): Boolean {
    val c = context ?: return false
    val draft = craftAudioFadeDraft(raw, c.track.clipId) ?: return false
    // Reuse the existing track/selection validation; this parameter is never sent to FilmCraft.
    val validation = craftAudioTrackMuteParameters(c.track)
    return craftAudioTrackMuteValid(c.track, revision, clips, time, validation) && craftAudioFadeRange(c, draft) != null
}

data class CraftAudioFadeAuditionPlan(
    val projectId: String, val sessionId: String, val revision: String, val context: CraftAudioFadeContext,
    val draftGeneration: Long, val draftJson: String, val startTick: Long, val endTick: Long,
    val startSample: Long, val endSample: Long, val sampleRate: Int,
)

/** Listens to the actual fade edge, not an unrelated part of the selected clip. */
fun craftAudioFadeAuditionPlan(experimentalAvailable: Boolean, state: CraftWorkspaceState,
    context: CraftAudioFadeContext?, sessionId: String, draftGeneration: Long): CraftAudioFadeAuditionPlan? {
    val c = context ?: return null
    if (!experimentalAvailable || state.photo || state.projectId.isBlank() || state.projectId.length > 128 ||
        sessionId.isBlank() || sessionId.length > 128 || draftGeneration < 0 || state.busy || state.previewBusy || state.playing ||
        !state.timelineSeekReady || !state.previewReady || state.sampleRate !in 8_000..192_000 ||
        state.draftCount != 1 || state.stagedTools != setOf(CRAFT_AUDIO_FADE_COMMAND)) return null
    if (state.tools.firstOrNull { it.id == CRAFT_AUDIO_FADE_COMMAND }?.let { it.enabled && it.previewable } != true) return null
    val raw = state.parameters[CRAFT_AUDIO_FADE_COMMAND] ?: return null
    if (!craftAudioFadeValid(c, state.revision, state.clips, state.time, raw)) return null
    val draft = craftAudioFadeDraft(raw, c.track.clipId) ?: return null
    val range = craftAudioFadeRange(c, draft) ?: return null
    val start = range.first
    val end = range.last + 1
    if (end > state.duration || end - start > 10L * AUDIO_FADE_TICKS_PER_SECOND) return null
    val first = craftGainSampleAtTick(start, state.sampleRate) ?: return null
    val last = craftGainSampleAtTick(end, state.sampleRate) ?: return null
    if (last <= first || last - first > state.sampleRate.toLong() * 10) return null
    val params = parseCraftParameters(raw) ?: return null
    val request = buildJsonArray { add(buildJsonObject { put("id", CRAFT_AUDIO_FADE_COMMAND); put("params", params) }) }.toString()
    return CraftAudioFadeAuditionPlan(state.projectId, sessionId, state.revision, c, draftGeneration, request, start, end, first, last, state.sampleRate)
}

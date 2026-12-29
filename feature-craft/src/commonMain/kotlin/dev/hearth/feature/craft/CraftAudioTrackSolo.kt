package dev.hearth.feature.craft

import kotlinx.serialization.json.*

/** FilmCraft shares this command ID with mute; dispatch must inspect the exact parameter keys. */
const val CRAFT_AUDIO_TRACK_SOLO_COMMAND = CRAFT_AUDIO_TRACK_COMMAND

data class CraftAudioTrackSoloContext(
    val track: CraftAudioTrackMuteContext,
    val solo: Boolean,
    /** Bind the review to all inspected audio tracks, not only the changed strip. */
    val inspectedAudio: JsonArray,
    val sequenceId: String,
)

fun craftAudioTrackSoloContext(sequence: JsonObject?, revision: String): CraftAudioTrackSoloContext? {
    val track = craftAudioTrackMuteContext(sequence, revision) ?: return null
    if (track.muted) return null
    val solo = (track.inspectedTrack["solo"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null
    val audio = sequence?.get("audio") as? JsonArray ?: return null
    val sequenceId = (sequence["id"] as? JsonPrimitive)?.takeUnless { it.isString }
        ?.longOrNull?.takeIf { it > 0 }?.toString() ?: return null
    if (audio.size > 128) return null
    for (entry in audio) {
        val candidate = entry as? JsonObject ?: return null
        if ((candidate["solo"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == null) return null
    }
    return CraftAudioTrackSoloContext(track, solo, audio, sequenceId)
}

fun craftAudioTrackSoloParameters(context: CraftAudioTrackSoloContext): String = buildJsonObject {
    put("track", context.track.trackId)
    put("solo", !context.solo)
}.toString()

/** Reject a mute, pan, extra key, blind toggle, stale selection or changed playhead. */
fun craftAudioTrackSoloValid(context: CraftAudioTrackSoloContext?, revision: String,
    clips: List<CraftClip>, time: Long, raw: String): Boolean {
    val c = context ?: return false
    val params = parseCraftParameters(raw) ?: return false
    val id = (params["track"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
    val solo = (params["solo"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
    if (params.keys != setOf("track", "solo") || id != c.track.trackId || solo != !c.solo) return false
    return !c.track.muted && craftAudioTrackTargetValid(c.track, revision, clips, time)
}

typealias CraftAudioTrackSoloAuditionPlan = CraftAudioTrackAuditionPlan<CraftAudioTrackSoloContext>

fun craftAudioTrackSoloAuditionPlan(
    experimentalAvailable: Boolean,
    state: CraftWorkspaceState,
    context: CraftAudioTrackSoloContext?,
    sessionId: String,
    draftGeneration: Long,
): CraftAudioTrackSoloAuditionPlan? {
    val c = context?.takeIf { it.sequenceId == state.activeVideoSequenceId } ?: return null
    return trackAuditionPlan(experimentalAvailable, state, c, c.track, sessionId, draftGeneration) { raw ->
        craftAudioTrackSoloValid(c, state.revision, state.clips, state.time, raw)
    }
}

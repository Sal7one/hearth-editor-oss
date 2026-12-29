package dev.hearth.feature.craft

import kotlinx.serialization.json.*

/** The command changes one whole audio track, not just the selected clip. */
const val CRAFT_AUDIO_TRACK_MUTE_COMMAND = CRAFT_AUDIO_TRACK_COMMAND

/** Snapshot the exact track so the host can reject changed targets before preview and Apply. */
data class CraftAudioTrackMuteContext(
    val revision: String,
    val trackId: Long,
    val trackLabel: String,
    val trackName: String,
    val clipId: String,
    val clipStart: Long,
    val clipDuration: Long,
    val muted: Boolean,
    val inspectedTrack: JsonObject,
)

fun craftAudioTrackMuteContext(sequence: JsonObject?, revision: String): CraftAudioTrackMuteContext? {
    if (sequence == null || revision.toULongOrNull() == null) return null
    fun number(element: JsonElement?): Long? =
        (element as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
    fun flag(obj: JsonObject, key: String): Boolean? =
        (obj[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
    val selected = (sequence["selection"] as? JsonArray)?.singleOrNull()?.let(::number)
        ?.takeIf { it > 0 } ?: return null
    if ((sequence["transitionSelection"] as? JsonArray)?.isEmpty() != true ||
        sequence["gapSelection"] !is JsonNull) return null
    val audio = sequence["audio"] as? JsonArray ?: return null
    var match: CraftAudioTrackMuteContext? = null
    val trackIds = mutableSetOf<Long>()
    val clipIds = mutableSetOf<Long>()
    audio.forEachIndexed { index, element ->
        val track = element as? JsonObject ?: return null
        val trackId = number(track["id"])?.takeIf { it > 0 && trackIds.add(it) } ?: return null
        val locked = flag(track, "locked") ?: return null
        val enabled = flag(track, "enabled") ?: return null
        val muted = flag(track, "muted") ?: return null
        val items = track["items"] as? JsonArray ?: return null
        for (value in items) {
            val item = value as? JsonObject ?: return null
            val id = number(item["clip"])?.takeIf { it > 0 && clipIds.add(it) } ?: return null
            if (id != selected) continue
            if (locked || !enabled || flag(item, "enabled") != true) return null
            val start = number(item["start"])?.takeIf { it >= 0 } ?: return null
            val duration = number(item["duration"])?.takeIf { it > 0 && start <= Long.MAX_VALUE - it }
                ?: return null
            val name = (track["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
            match = CraftAudioTrackMuteContext(revision, trackId, "A${index + 1}", name, id.toString(),
                start, duration, muted, track)
        }
    }
    return match
}

/** This is an absolute desired state, never a blind toggle in the native command. */
fun craftAudioTrackMuteParameters(context: CraftAudioTrackMuteContext): String = buildJsonObject {
    put("track", context.trackId)
    put("muted", !context.muted)
}.toString()

fun craftAudioTrackMuteValid(
    context: CraftAudioTrackMuteContext?,
    revision: String,
    clips: List<CraftClip>,
    time: Long,
    raw: String,
): Boolean {
    val c = context ?: return false
    val params = parseCraftParameters(raw) ?: return false
    val id = (params["track"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
    val muted = (params["muted"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
    return params.keys == setOf("track", "muted") && id == c.trackId && muted == !c.muted &&
        craftAudioTrackTargetValid(c, revision, clips, time)
}

internal fun craftAudioTrackTargetValid(
    c: CraftAudioTrackMuteContext,
    revision: String,
    clips: List<CraftClip>,
    time: Long,
): Boolean {
    val clip = clips.singleOrNull { it.selected } ?: return false
    if (revision != c.revision || clip.id != c.clipId || clip.track != c.trackLabel ||
        clip.start != c.clipStart || clip.duration != c.clipDuration || !clip.selected ||
        clip.enabled != true || clip.trackLocked != false || clip.trackEnabled != true ||
        c.clipStart < 0 || c.clipDuration <= 0 || c.clipStart > Long.MAX_VALUE - c.clipDuration) return false
    return time >= c.clipStart && time < c.clipStart + c.clipDuration
}

typealias CraftAudioTrackMuteAuditionPlan = CraftAudioTrackAuditionPlan<CraftAudioTrackMuteContext>

fun craftAudioTrackMuteAuditionPlan(
    experimentalAvailable: Boolean,
    state: CraftWorkspaceState,
    context: CraftAudioTrackMuteContext?,
    sessionId: String,
    draftGeneration: Long,
): CraftAudioTrackMuteAuditionPlan? {
    val c = context ?: return null
    return trackAuditionPlan(experimentalAvailable, state, c, c, sessionId, draftGeneration) { raw ->
        craftAudioTrackMuteValid(c, state.revision, state.clips, state.time, raw)
    }
}

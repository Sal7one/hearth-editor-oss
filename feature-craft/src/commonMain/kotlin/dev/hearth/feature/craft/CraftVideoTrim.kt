package dev.hearth.feature.craft

import kotlinx.serialization.json.*

const val CRAFT_VIDEO_TRIM_COMMAND = "timeline.trim"
enum class CraftVideoTrimEdge(val nativeId: String) { START("in"), END("out") }

data class CraftVideoTrimContext(
    val revision: String,
    val clipId: String,
    val track: String,
    val start: Long,
    val duration: Long,
    val ticksPerFrame: Long,
    val audioPartnerId: String? = null,
)
data class CraftVideoTrimDraft(val clipId: String, val edge: CraftVideoTrimEdge, val frames: Int)
data class CraftVideoTrimPlan(
    val draft: CraftVideoTrimDraft,
    val resultStart: Long,
    val resultDuration: Long,
    /** Committed old edge, then draft's new edge; neither is necessarily the playhead. */
    val beforeTime: Long,
    val reviewTime: Long,
)

private fun JsonObject.trimLong(key: String): Long? =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
private fun JsonObject.trimFlag(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/**
 * Tools that support native linked edits opt into a verified pair. Roll and
 * other single-target commands still require an unlinked clip.
 */
fun craftVideoTrimContext(sequence: JsonObject?, revision: String, allowAudioPair: Boolean = false): CraftVideoTrimContext? {
    if (sequence == null || revision.toULongOrNull() == null) return null
    val selection = sequence["selection"] as? JsonArray ?: return null
    val selected = selection.singleOrNull() as? JsonPrimitive ?: return null
    val id = selected.takeUnless { it.isString }?.longOrNull?.takeIf { it > 0 } ?: return null
    if ((sequence["transitionSelection"] as? JsonArray)?.isNotEmpty() != false || sequence["gapSelection"] !is JsonNull) return null
    val timing = craftVideoTransitionContext(sequence, revision) ?: return null
    val tracks = sequence["video"] as? JsonArray ?: return null
    val audioTracks = sequence["audio"] as? JsonArray ?: return null
    for (audio in audioTracks) {
        val items = (audio as? JsonObject)?.get("items") as? JsonArray ?: return null
        for (entry in items) {
            val otherId = (entry as? JsonObject)?.trimLong("clip")?.takeIf { it > 0 } ?: return null
            if (otherId == id) return null
        }
    }
    val found = mutableListOf<CraftVideoTrimContext>()
    tracks.forEachIndexed { index, element ->
        val track = element as? JsonObject ?: return null
        val items = track["items"] as? JsonArray ?: return null
        for (elementItem in items) {
            val item = elementItem as? JsonObject ?: return null
            if (item.trimLong("clip") != id) continue
            val partner = if (item["link"] is JsonNull) null else {
                if (!allowAudioPair) return null
                val pair = sequence["hearthTrimPair"] as? JsonObject ?: return null
                if (pair.trimLong("video") != id) return null
                val audio = pair.trimLong("audio")?.takeIf { it > 0 && it != id } ?: return null
                val group = craftClipUnlinkContext(sequence, revision) ?: return null
                if (group.members.size != 2 || group.members.none {
                        it.track.startsWith("A") && it.clipId == audio.toString()
                    }) return null
                audio.toString()
            }
            val name = "V${index + 1}"
            if (track.trimFlag("locked") != false || track.trimFlag("enabled") != true ||
                item.trimFlag("enabled") != true ||
                item.trimFlag("reverse") != false ||
                (item["speed"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull != 1.0 ||
                timing.tracks[name]?.isNotEmpty() != false) return null
            val start = item.trimLong("start")?.takeIf { it >= 0 } ?: return null
            val duration = item.trimLong("duration")?.takeIf { it > 0 } ?: return null
            val frame = timing.ticksPerFrame
            if (start > Long.MAX_VALUE - duration || frame <= 0 || start % frame != 0L || duration % frame != 0L) return null
            found += CraftVideoTrimContext(revision, id.toString(), name, start, duration, frame, partner)
        }
    }
    return found.singleOrNull()
}

/** Inward-only regular trim leaves a minimum of one complete sequence frame. */
fun craftVideoTrimPlan(
    context: CraftVideoTrimContext?, revision: String, clips: List<CraftClip>, draft: CraftVideoTrimDraft,
): CraftVideoTrimPlan? {
    if (context == null || context.revision != revision || context.clipId != draft.clipId || draft.frames !in 1..300) return null
    val clip = clips.singleOrNull { it.selected && it.id == draft.clipId } ?: return null
    if (clips.count { it.selected } != 1 || clip.track != context.track || clip.start != context.start ||
        clip.duration != context.duration || clip.enabled != true || clip.trackLocked != false || clip.trackEnabled != true ||
        clip.speed != 1.0 || clip.reverse != false || context.ticksPerFrame <= 0) return null
    context.audioPartnerId?.let { partner ->
        val audio = clips.singleOrNull { it.id == partner } ?: return null
        if (!audio.track.startsWith("A") || audio.start != context.start || audio.duration != context.duration ||
            audio.trackLocked != false || audio.trackEnabled != true || audio.enabled != true) return null
    }
    val frame = context.ticksPerFrame
    if (context.start < 0 || context.duration <= 0 || context.start > Long.MAX_VALUE - context.duration ||
        context.start % frame != 0L || context.duration % frame != 0L || frame > Long.MAX_VALUE / draft.frames) return null
    val change = frame * draft.frames
    if (change > context.duration - frame) return null
    val resultStart = if (draft.edge == CraftVideoTrimEdge.START) context.start + change else context.start
    val resultDuration = context.duration - change
    val beforeTime = if (draft.edge == CraftVideoTrimEdge.START) context.start else context.start + context.duration - frame
    val reviewTime = if (draft.edge == CraftVideoTrimEdge.START) resultStart else resultStart + resultDuration - frame
    return CraftVideoTrimPlan(draft, resultStart, resultDuration, beforeTime, reviewTime)
}

/** A shortcut must land exactly on the requested boundary. The out point is exclusive. */
internal fun craftVideoTrimAt(
    context: CraftVideoTrimContext?, revision: String, clips: List<CraftClip>, edge: CraftVideoTrimEdge, tick: Long,
): CraftVideoTrimDraft? {
    if (context == null || context.start < 0 || context.duration <= 0 || context.ticksPerFrame <= 0 ||
        context.start > Long.MAX_VALUE - context.duration || tick <= context.start) return null
    val end = context.start + context.duration
    if (tick >= end || tick % context.ticksPerFrame != 0L) return null
    val removed = if (edge == CraftVideoTrimEdge.START) tick - context.start else end - tick
    val frames = (removed / context.ticksPerFrame).takeIf { it in 1..300 } ?: return null
    val draft = CraftVideoTrimDraft(context.clipId, edge, frames.toInt())
    return craftVideoTrimPlan(context, revision, clips, draft)?.draft
}

/** Follow the V1 clip under the overlay's first frame, even if the playhead has moved. */
internal fun craftVideoTrimToBaseCut(
    context: CraftVideoTrimContext?, revision: String, clips: List<CraftClip>,
): CraftVideoTrimDraft? {
    if (context == null || !context.track.startsWith("V") ||
        (context.track.drop(1).toIntOrNull() ?: 0) < 2) return null
    val base = clips.singleOrNull {
        it.track == "V1" && it.start >= 0 && it.duration in 1..Long.MAX_VALUE - it.start &&
            craftVideoClipContains(it.start, it.duration, context.start)
    } ?: return null
    if (base.enabled != true || base.trackEnabled != true) return null
    return craftVideoTrimAt(context, revision, clips, CraftVideoTrimEdge.END, base.start + base.duration)
}

fun craftVideoTrimParams(draft: CraftVideoTrimDraft, audioPartnerId: String? = null): String? {
    val clip = draft.clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    if (draft.frames !in 1..300) return null
    return buildJsonObject {
        put("clip", clip); put("edge", draft.edge.nativeId); put("mode", "regular")
        put("deltaFrames", if (draft.edge == CraftVideoTrimEdge.START) draft.frames else -draft.frames)
        put("linked", audioPartnerId != null)
    }.toString()
}

fun craftVideoTrimDraft(raw: String?, clipId: String, audioPartnerId: String? = null): CraftVideoTrimDraft? {
    val id = clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    val params = raw?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } as? JsonObject ?: return null
    if (params.keys != setOf("clip", "edge", "mode", "deltaFrames", "linked") || params.trimLong("clip") != id ||
        params.trimFlag("linked") != (audioPartnerId != null) || (params["mode"] as? JsonPrimitive)?.let { it.isString && it.content == "regular" } != true) return null
    val edgeValue = params["edge"] as? JsonPrimitive ?: return null
    if (!edgeValue.isString) return null
    val edge = CraftVideoTrimEdge.entries.singleOrNull { it.nativeId == edgeValue.content } ?: return null
    val delta = params.trimLong("deltaFrames") ?: return null
    val amount = if (edge == CraftVideoTrimEdge.START) delta else if (delta == Long.MIN_VALUE) return null else -delta
    return CraftVideoTrimDraft(clipId, edge, amount.takeIf { it in 1..300 }?.toInt() ?: return null)
}

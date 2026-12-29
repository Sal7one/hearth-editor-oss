package dev.hearth.feature.craft

import kotlinx.serialization.json.*

const val CRAFT_VIDEO_SLIP_COMMAND = "timeline.slip"

/** Only ordinary movie sources have a proven zero lower media bound in FilmCraft. */
data class CraftVideoSlipContext(
    val trim: CraftVideoTrimContext,
    val itemId: Long,
    val sourceIn: Long,
    val sourceDuration: Long,
    val audioTrack: String? = null,
    val linkId: Long? = null,
)

/** Negative frames move the source window earlier; positive frames move it later. */
data class CraftVideoSlipDraft(val clipId: String, val deltaFrames: Int)

private fun JsonObject.slipLong(key: String): Long? =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull

/**
 * FilmCraft timeline.slip expands its single target with the same with_links call as
 * hearthTrimPair. It can silently clamp or skip a locked partner. Only offer the edit
 * if the snapshot also proves both clips have the exact same source window and bounds.
 */
fun craftVideoSlipContext(snapshot: JsonObject?, revision: String): CraftVideoSlipContext? {
    val source = craftVideoAnimationSource(snapshot, revision) ?: return null
    val trim = source.trim
    val partner = trim.audioPartnerId ?: return source
    val sequence = snapshot?.get("sequence") as? JsonObject ?: return null
    val tracks = sequence["audio"] as? JsonArray ?: return null
    // craftVideoTrimContext already matched one unique link group and checked both track locks.
    tracks.forEachIndexed { index, entry ->
        val track = entry as? JsonObject ?: return null
        val items = track["items"] as? JsonArray ?: return null
        val item = items.singleOrNull { (it as? JsonObject)?.slipLong("clip")?.toString() == partner }
            as? JsonObject ?: return@forEachIndexed
        val link = item.slipLong("link")?.takeIf { it > 0 } ?: return null
        if ((track["transitions"] as? JsonArray)?.isEmpty() != true ||
            item.slipLong("item") != source.itemId || item.slipLong("sourceIn") != source.sourceIn ||
            item.slipLong("sourceOut") != source.sourceIn + trim.duration ||
            item.slipLong("start") != trim.start || item.slipLong("duration") != trim.duration ||
            item["enabled"] != JsonPrimitive(true) || item["reverse"] != JsonPrimitive(false) ||
            (item["speed"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull != 1.0) return null
        return source.copy(audioTrack = "A${index + 1}", linkId = link)
    }
    return null
}

/** Video-only keyframes do not alter linked audio timing. Require a native-verified pair. */
fun craftVideoAnimationSource(snapshot: JsonObject?, revision: String): CraftVideoSlipContext? {
    val view = snapshot ?: return null
    val sequence = view["sequence"] as? JsonObject ?: return null
    val trim = craftVideoTrimContext(sequence, revision, allowAudioPair = true) ?: return null
    val tracks = sequence["video"] as? JsonArray ?: return null
    val items = tracks.flatMap { track ->
        ((track as? JsonObject)?.get("items") as? JsonArray)?.mapNotNull { it as? JsonObject } ?: return null
    }
    val item = items.singleOrNull { it.slipLong("clip")?.toString() == trim.clipId } ?: return null
    if ((item["frameHold"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull != false) return null
    val itemId = item.slipLong("item")?.takeIf { it > 0 } ?: return null
    val sourceIn = item.slipLong("sourceIn")?.takeIf { it >= 0 } ?: return null
    val sourceOut = item.slipLong("sourceOut") ?: return null
    if (sourceIn > Long.MAX_VALUE - trim.duration || sourceOut != sourceIn + trim.duration ||
        sourceIn % trim.ticksPerFrame != 0L) return null
    fun entries(bin: JsonObject, depth: Int): List<JsonObject>? {
        if (depth > 32) return null
        val children = bin["children"] as? JsonArray ?: return null
        if (children.size > 10_000) return null
        val result = mutableListOf<JsonObject>()
        for (child in children) {
            val obj = child as? JsonObject ?: return null
            if ("item" in obj) result += obj
            else result += entries(obj, depth + 1) ?: return null
            if (result.size > 10_000) return null
        }
        return result
    }
    val candidates = entries(view["root"] as? JsonObject ?: return null, 0) ?: return null
    val source = candidates.singleOrNull { it.slipLong("item") == itemId } ?: return null
    if ((source["type"] as? JsonPrimitive)?.takeIf { it.isString }?.content != "Movie") return null
    val duration = source.slipLong("duration")?.takeIf { it > 0 && it >= sourceOut } ?: return null
    return CraftVideoSlipContext(trim, itemId, sourceIn, duration)
}

/** Slip keeps the timeline location/duration and stays within the inspected Movie source. */
fun craftVideoSlipPlan(context: CraftVideoSlipContext?, revision: String, clips: List<CraftClip>, time: Long, draft: CraftVideoSlipDraft): Boolean {
    if (context == null || context.trim.revision != revision || draft.clipId != context.trim.clipId ||
        draft.deltaFrames !in -300..300 || draft.deltaFrames == 0) return false
    val trim = context.trim
    val clip = clips.singleOrNull { it.id == trim.clipId } ?: return false
    if (!clip.selected || clips.count { it.selected } != 1 || clip.linkId != context.linkId ||
        clip.track != trim.track || clip.start != trim.start ||
        clip.duration != trim.duration || clip.speed != 1.0 || clip.reverse != false ||
        clip.enabled != true || clip.trackLocked != false || clip.trackEnabled != true ||
        trim.ticksPerFrame <= 0 || trim.start < 0 || trim.duration <= 0 || trim.start > Long.MAX_VALUE - trim.duration ||
        time !in trim.start until trim.start + trim.duration) return false
    if (trim.audioPartnerId != null) {
        val link = context.linkId ?: return false
        val audio = clips.singleOrNull { it.id == trim.audioPartnerId } ?: return false
        if (audio.track != context.audioTrack || !audio.track.startsWith("A") ||
            audio.linkId != link || clips.count { it.linkId == link } != 2 ||
            audio.start != trim.start || audio.duration != trim.duration ||
            audio.speed != 1.0 || audio.reverse != false || audio.enabled != true ||
            audio.trackLocked != false || audio.trackEnabled != true) return false
    } else if (context.linkId != null || context.audioTrack != null) return false
    val frames = kotlin.math.abs(draft.deltaFrames).toLong()
    if (context.sourceIn < 0 || context.sourceIn % trim.ticksPerFrame != 0L ||
        context.sourceIn > Long.MAX_VALUE - trim.duration || context.sourceDuration < context.sourceIn + trim.duration ||
        trim.ticksPerFrame > Long.MAX_VALUE / frames) return false
    val shift = trim.ticksPerFrame * frames
    return if (draft.deltaFrames < 0) context.sourceIn >= shift
        else context.sourceDuration - context.sourceIn - trim.duration >= shift
}

fun craftVideoSlipParams(draft: CraftVideoSlipDraft): String? {
    val clip = draft.clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    if (draft.deltaFrames !in -300..300 || draft.deltaFrames == 0) return null
    return buildJsonObject { put("clip", clip); put("deltaFrames", draft.deltaFrames) }.toString()
}

fun craftVideoSlipDraft(raw: String?, clipId: String): CraftVideoSlipDraft? {
    val id = clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    val params = raw?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } as? JsonObject ?: return null
    if (params.keys != setOf("clip", "deltaFrames") || params.slipLong("clip") != id) return null
    val delta = params.slipLong("deltaFrames") ?: return null
    if (delta !in -300L..300L || delta == 0L) return null
    return CraftVideoSlipDraft(clipId, delta.toInt())
}

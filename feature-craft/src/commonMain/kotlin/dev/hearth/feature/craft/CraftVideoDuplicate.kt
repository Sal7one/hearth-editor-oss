package dev.hearth.feature.craft

import kotlinx.serialization.json.*

data class CraftVideoDuplicatePlan(val start: Long, val duration: Long, val reviewTime: Long)

/** Copy immediately after the original only when the entire destination is empty. */
fun craftVideoDuplicatePlan(context: CraftVideoMoveContext?, revision: String, clips: List<CraftClip>, time: Long): CraftVideoDuplicatePlan? {
    val trim = context?.trim ?: return null
    if (trim.audioPartnerId != null) return null
    val limit = Long.MAX_VALUE / 4 // FilmCraft Tick::MAX
    val clip = clips.singleOrNull { it.selected && it.id == trim.clipId } ?: return null
    if (trim.revision != revision || clips.count { it.selected } != 1 || clip.track != trim.track ||
        clip.start != trim.start || clip.duration != trim.duration || clip.enabled != true ||
        clip.trackLocked != false || clip.trackEnabled != true || clip.speed != 1.0 || clip.reverse != false ||
        trim.ticksPerFrame <= 0 || trim.duration <= 0 || trim.start < 0 || trim.start > limit ||
        trim.duration > limit - trim.start || trim.start % trim.ticksPerFrame != 0L || trim.duration % trim.ticksPerFrame != 0L ||
        time !in trim.start until trim.start + trim.duration) return null
    val start = trim.start + trim.duration
    if (trim.duration > limit - start || time > limit - trim.duration ||
        context.neighbors.any { it.id <= 0 || it.start < 0 || it.duration <= 0 ||
            it.start > limit || it.duration > limit - it.start }) return null
    val end = start + trim.duration
    if (context.neighbors.any { it.start < end && start < it.start + it.duration }) return null
    return CraftVideoDuplicatePlan(start, trim.duration, time + trim.duration)
}

fun craftVideoDuplicateParams(context: CraftVideoMoveContext, plan: CraftVideoDuplicatePlan): JsonObject = buildJsonObject {
    put("moves", buildJsonArray { add(buildJsonObject {
        put("clip", context.trim.clipId.toLong()); put("track", context.trim.track); put("time", plan.start)
    }) })
    put("insert", false); put("linked", false); put("copy", true)
}

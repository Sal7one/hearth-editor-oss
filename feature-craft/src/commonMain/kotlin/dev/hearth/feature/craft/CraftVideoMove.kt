package dev.hearth.feature.craft

import kotlinx.serialization.json.*

const val CRAFT_VIDEO_MOVE_COMMAND = "timeline.move"
private const val FILMCRAFT_TICK_MAX = Long.MAX_VALUE / 4
data class CraftVideoMoveNeighbor(val id: Long, val start: Long, val duration: Long)
data class CraftVideoMoveContext(val trim: CraftVideoTrimContext, val neighbors: List<CraftVideoMoveNeighbor>, val audioTrack: String? = null)
data class CraftVideoMoveDraft(val clipId: String, val frames: Int)
data class CraftVideoMovePlan(val start: Long, val end: Long, val reviewTime: Long)

private fun JsonObject.moveLong(key: String): Long? =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull

/** A synchronized pair occupies the same interval on both lanes. Check each lane independently. */
fun craftVideoMoveContext(sequence: JsonObject?, revision: String): CraftVideoMoveContext? {
    val trim = craftVideoTrimContext(sequence, revision, allowAudioPair = true) ?: return null
    val video = sequence?.get("video") as? JsonArray ?: return null
    val index = trim.track.removePrefix("V").toIntOrNull()?.minus(1) ?: return null
    val track = video.getOrNull(index) as? JsonObject ?: return null
    val neighbors = track.moveNeighbors(trim.clipId, trim) ?: return null
    val partner = trim.audioPartnerId ?: return CraftVideoMoveContext(trim, neighbors)
    val audio = sequence["audio"] as? JsonArray ?: return null
    val lane = audio.indexOfFirst { entry ->
        ((entry as? JsonObject)?.get("items") as? JsonArray)?.any {
            (it as? JsonObject)?.moveLong("clip")?.toString() == partner
        } == true
    }
    val sound = audio.getOrNull(lane) as? JsonObject ?: return null
    if ((sound["transitions"] as? JsonArray)?.isEmpty() != true) return null
    val audioNeighbors = sound.moveNeighbors(partner, trim) ?: return null
    return CraftVideoMoveContext(trim, neighbors + audioNeighbors, "A${lane + 1}")
}

private fun JsonObject.moveNeighbors(target: String, trim: CraftVideoTrimContext): List<CraftVideoMoveNeighbor>? {
    val items = this["items"] as? JsonArray ?: return null
    if (items.size > 10_000) return null
    val spans = items.map { entry ->
        val obj = entry as? JsonObject ?: return null
        val id = obj.moveLong("clip")?.takeIf { it > 0 } ?: return null
        val start = obj.moveLong("start")?.takeIf { it >= 0 } ?: return null
        val duration = obj.moveLong("duration")?.takeIf { it > 0 } ?: return null
        if (start > FILMCRAFT_TICK_MAX || duration > FILMCRAFT_TICK_MAX - start) return null
        CraftVideoMoveNeighbor(id, start, duration)
    }
    if (spans.map { it.id }.toSet().size != spans.size ||
        spans.count { it.id.toString() == target && it.start == trim.start && it.duration == trim.duration } != 1 ||
        spans.sortedBy { it.start }.zipWithNext().any { (a, b) -> a.start + a.duration > b.start }) return null
    return spans.filter { it.id.toString() != target }
}

/** A move is allowed only when the destination is empty; overwrite cannot touch another clip. */
fun craftVideoMovePlan(context: CraftVideoMoveContext?, revision: String, clips: List<CraftClip>, time: Long, draft: CraftVideoMoveDraft): CraftVideoMovePlan? {
    val trim = context?.trim ?: return null
    if (trim.revision != revision || trim.clipId != draft.clipId || draft.frames !in -300..300 || draft.frames == 0) return null
    val clip = clips.singleOrNull { it.selected && it.id == trim.clipId } ?: return null
    if (clips.count { it.selected } != 1 || clip.track != trim.track || clip.start != trim.start || clip.duration != trim.duration ||
        clip.enabled != true || clip.trackLocked != false || clip.trackEnabled != true || clip.speed != 1.0 || clip.reverse != false ||
        trim.ticksPerFrame <= 0 || trim.start < 0 || trim.duration <= 0 || trim.start > Long.MAX_VALUE - trim.duration ||
        time !in trim.start until trim.start + trim.duration) return null
    trim.audioPartnerId?.let { id ->
        val audio = clips.singleOrNull { it.id == id } ?: return null
        if (audio.track != context.audioTrack || audio.start != trim.start || audio.duration != trim.duration ||
            audio.enabled != true || audio.trackLocked != false || audio.trackEnabled != true) return null
    }
    val count = kotlin.math.abs(draft.frames).toLong()
    if (trim.ticksPerFrame > Long.MAX_VALUE / count) return null
    val delta = trim.ticksPerFrame * count * (if (draft.frames < 0) -1L else 1L)
    if (delta < 0 && trim.start < -delta || delta > 0 && trim.start > Long.MAX_VALUE - delta) return null
    val start = trim.start + delta
    if (start > FILMCRAFT_TICK_MAX || trim.duration > FILMCRAFT_TICK_MAX - start) return null
    val end = start + trim.duration
    if (context.neighbors.any { it.id <= 0 || it.start < 0 || it.duration <= 0 || it.start > FILMCRAFT_TICK_MAX || it.duration > FILMCRAFT_TICK_MAX - it.start }) return null
    if (context.neighbors.any { it.start < end && start < it.start + it.duration }) return null
    if (delta > 0 && time > Long.MAX_VALUE - delta || delta < 0 && time < -delta) return null
    return CraftVideoMovePlan(start, end, time + delta)
}

fun craftVideoMoveParams(context: CraftVideoMoveContext, plan: CraftVideoMovePlan): String = buildJsonObject {
    put("moves", buildJsonArray { add(buildJsonObject {
        put("clip", context.trim.clipId.toLong()); put("track", context.trim.track); put("time", plan.start)
    }) })
    put("insert", false); put("linked", context.trim.audioPartnerId != null); put("copy", false)
}.toString()

fun craftVideoMoveDraft(raw: String?, context: CraftVideoMoveContext): CraftVideoMoveDraft? {
    val p = raw?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } as? JsonObject ?: return null
    if (p.keys != setOf("moves", "insert", "linked", "copy")) return null
    for (key in listOf("insert", "copy"))
        if ((p[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull != false) return null
    val linked = (p["linked"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
    if (linked != (context.trim.audioPartnerId != null)) return null
    val m = (p["moves"] as? JsonArray)?.singleOrNull() as? JsonObject ?: return null
    if (m.keys != setOf("clip", "track", "time") || m.moveLong("clip")?.toString() != context.trim.clipId ||
        (m["track"] as? JsonPrimitive)?.takeIf { it.isString }?.content != context.trim.track) return null
    val at = m.moveLong("time")?.takeIf { it >= 0 } ?: return null
    val old = context.trim.start
    val frame = context.trim.ticksPerFrame.takeIf { it > 0 } ?: return null
    val delta = at - old
    if (delta % frame != 0L) return null
    val count = delta / frame
    if (count !in -300L..300L || count == 0L) return null
    return CraftVideoMoveDraft(context.trim.clipId, count.toInt())
}

/** Index empty destinations once per snapshot. Adjacent clips may block ±1 but leave a gap farther away. */
internal fun CraftVideoMoveContext.moveOffsets(): List<Int> {
    val frame = trim.ticksPerFrame
    if (frame <= 0 || trim.start !in 0..FILMCRAFT_TICK_MAX || trim.duration !in 1..FILMCRAFT_TICK_MAX - trim.start) return emptyList()
    val first = -minOf(300L, trim.start / frame).toInt()
    val last = minOf(300L, (FILMCRAFT_TICK_MAX - trim.start - trim.duration) / frame).toInt()
    val spans = neighbors.sortedBy { it.start }
    var index = 0
    return (first..last).filter { offset ->
        val start = trim.start + frame * offset
        while (index < spans.size && spans[index].start + spans[index].duration <= start) index++
        index == spans.size || spans[index].start >= start + trim.duration
    }
}

/**
 * Close one neighboring gap with a normal move. The nearest edge on either
 * participating lane wins, so a short audio gap never overwrites a later clip.
 * Do not round subframe edges or turn a long gap into a partial close.
 */
internal fun CraftVideoMoveContext.gapOffsets(): List<Int> {
    val frame = trim.ticksPerFrame
    if (frame <= 0 || trim.start !in 0..FILMCRAFT_TICK_MAX ||
        trim.duration !in 1..FILMCRAFT_TICK_MAX - trim.start) return emptyList()
    val end = trim.start + trim.duration
    var before = 0L
    var after: Long? = null
    for (other in neighbors) {
        if (other.start !in 0..FILMCRAFT_TICK_MAX ||
            other.duration !in 1..FILMCRAFT_TICK_MAX - other.start) return emptyList()
        val otherEnd = other.start + other.duration
        when {
            otherEnd <= trim.start -> before = maxOf(before, otherEnd)
            other.start >= end -> after = minOf(after ?: other.start, other.start)
            else -> return emptyList()
        }
    }
    fun exact(delta: Long): Int? {
        if (delta == 0L || delta % frame != 0L) return null
        return (delta / frame).takeIf { it in -300..300 }?.toInt()
    }
    return listOfNotNull(exact(before - trim.start), after?.let { exact(it - end) })
}

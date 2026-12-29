package dev.hearth.feature.craft

import kotlinx.serialization.json.*

const val CRAFT_EDIT_VIDEO_TRANSITION = "sequence.setTransition"

data class CraftTransitionDurationPlan(val id: Long, val frames: Int, val beforeStart: Long, val beforeDuration: Long, val start: Long, val duration: Long)

/** Shorten a transition using FilmCraft's alignment-specific frame snap. */
fun craftTransitionDurationPlan(context: CraftTransitionRemovalContext?, revision: String, clips: List<CraftClip>, time: Long, id: Long, frames: Int): CraftTransitionDurationPlan? {
    if (!craftTransitionRemoveValid(context, revision, clips, time, id) || frames !in 1..10_000) return null
    val c = context ?: return null
    val tr = c.transitions.singleOrNull { it.id == id } ?: return null
    if (c.frame <= 0 || tr.duration % c.frame != 0L || c.frame > Long.MAX_VALUE / frames) return null
    val oldEnd = tr.start + tr.duration
    if (oldEnd > Long.MAX_VALUE / 4 || tr.cut !in tr.start..oldEnd || tr.cut % c.frame != 0L) return null
    val duration = c.frame * frames
    if (duration >= tr.duration) return null
    val align = (tr.native["align"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    val start = when (align) {
        "start" -> if (tr.start == tr.cut) tr.start else return null
        "end" -> if (tr.start + tr.duration == tr.cut) tr.cut - duration else return null
        "center", "custom" -> {
            if (tr.native["from"] is JsonNull || tr.native["to"] is JsonNull || tr.start == tr.cut || oldEnd == tr.cut) return null
            val left = tr.cut - tr.start
            val right = tr.duration - left
            val difference = kotlin.math.abs(left - right)
            if ((align == "center") != (difference <= c.frame)) return null
            val center = if (align == "center") tr.cut else tr.start + tr.duration / 2
            val half = duration / 2
            if (center < half) return null
            ((center - half) / c.frame) * c.frame
        }
        else -> return null
    }
    if (start < tr.start || start > Long.MAX_VALUE - duration || start + duration > oldEnd ||
        tr.cut !in start..(start + duration) || time !in start until start + duration) return null
    return CraftTransitionDurationPlan(id, frames, tr.start, tr.duration, start, duration)
}

fun craftTransitionDurationParams(id: Long, frames: Int): String? {
    if (id <= 0 || frames !in 1..10_000) return null
    return buildJsonObject { put("transition", id); put("frames", frames) }.toString()
}

fun craftTransitionDurationDraft(raw: String): Pair<Long, Int>? {
    val params = parseCraftParameters(raw) ?: return null
    if (params.keys != setOf("transition", "frames")) return null
    val id = (params["transition"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull?.takeIf { it > 0 } ?: return null
    val frames = (params["frames"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.takeIf { it in 1..10_000 } ?: return null
    return id to frames
}

package dev.hearth.feature.craft

import kotlinx.serialization.json.*

/** FilmCraft rolls the boundary between two clips, without moving their outer boundaries. */
const val CRAFT_VIDEO_ROLL_COMMAND = "timeline.roll"
private const val CRAFT_ROLL_TICK_LIMIT = Long.MAX_VALUE / 4

data class CraftVideoRollContext(
    val trim: CraftVideoTrimContext,
    val rightClip: CraftClip,
    val leftSourceIn: Long,
    val leftSourceDuration: Long,
    val rightSourceIn: Long,
    /** Exact inspected track: integration must re-inspect before preview and commit. */
    val inspectedTrack: JsonObject,
)

data class CraftVideoRollDraft(val left: String, val right: String, val deltaFrames: Int)
data class CraftVideoRollPlan(val beforeCut: Long, val afterCut: Long, val leftDuration: Long, val rightDuration: Long)

private fun JsonObject.rollLong(key: String): Long? =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
private fun JsonObject.rollFlag(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/** Only two unlinked, unit-speed movies on an enabled, transition-free track are planned. */
fun craftVideoRollContext(snapshot: JsonObject?, revision: String, clips: List<CraftClip>): CraftVideoRollContext? {
    val view = snapshot ?: return null
    val sequence = view["sequence"] as? JsonObject ?: return null
    val trim = craftVideoTrimContext(sequence, revision) ?: return null
    val tracks = sequence["video"] as? JsonArray ?: return null
    val index = trim.track.removePrefix("V").toIntOrNull()?.minus(1) ?: return null
    val track = tracks.getOrNull(index) as? JsonObject ?: return null
    val items = track["items"] as? JsonArray ?: return null
    val leftIndex = items.indexOfFirst { (it as? JsonObject)?.rollLong("clip")?.toString() == trim.clipId }
    if (leftIndex < 0) return null
    val left = items[leftIndex] as? JsonObject ?: return null
    val right = items.getOrNull(leftIndex + 1) as? JsonObject ?: return null
    val rightId = right.rollLong("clip")?.takeIf { it > 0 && it.toString() != trim.clipId } ?: return null
    val rightClip = clips.singleOrNull { it.id == rightId.toString() && it.track == trim.track } ?: return null
    if (clips.count { it.id == trim.clipId } != 1 || clips.count { it.id == rightClip.id } != 1 ||
        rightClip.selected || rightClip.enabled != true || rightClip.trackLocked != false || rightClip.trackEnabled != true ||
        rightClip.speed != 1.0 || rightClip.reverse != false || right.rollFlag("enabled") != true ||
        right.rollFlag("reverse") != false || right["link"] !is JsonNull || left["link"] !is JsonNull ||
        left.rollFlag("frameHold") != false || right.rollFlag("frameHold") != false) return null
    val speed = (right["speed"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: return null
    if (speed != 1.0 || trim.start > CRAFT_ROLL_TICK_LIMIT - trim.duration ||
        rightClip.start != trim.start + trim.duration || rightClip.start != right.rollLong("start") ||
        rightClip.duration != right.rollLong("duration") || rightClip.duration <= 0 ||
        rightClip.start > CRAFT_ROLL_TICK_LIMIT - rightClip.duration || rightClip.duration % trim.ticksPerFrame != 0L) return null
    val leftIn = left.rollLong("sourceIn")?.takeIf { it >= 0 } ?: return null
    val rightIn = right.rollLong("sourceIn")?.takeIf { it >= 0 } ?: return null
    if (leftIn % trim.ticksPerFrame != 0L || rightIn % trim.ticksPerFrame != 0L ||
        leftIn > Long.MAX_VALUE - trim.duration || rightIn > Long.MAX_VALUE - rightClip.duration ||
        left.rollLong("sourceOut") != leftIn + trim.duration || right.rollLong("sourceOut") != rightIn + rightClip.duration) return null
    fun entries(bin: JsonObject, depth: Int): List<JsonObject>? {
        if (depth > 32) return null
        val children = bin["children"] as? JsonArray ?: return null
        if (children.size > 10_000) return null
        val result = mutableListOf<JsonObject>()
        for (value in children) {
            val child = value as? JsonObject ?: return null
            if ("item" in child) result += child else result += entries(child, depth + 1) ?: return null
            if (result.size > 10_000) return null
        }
        return result
    }
    val sources = entries(view["root"] as? JsonObject ?: return null, 0) ?: return null
    fun movie(item: JsonObject): JsonObject? {
        val id = item.rollLong("item")?.takeIf { it > 0 } ?: return null
        val source = sources.singleOrNull { it.rollLong("item") == id } ?: return null
        return source.takeIf { (it["type"] as? JsonPrimitive)?.let { type -> type.isString && type.content == "Movie" } == true }
    }
    val leftSource = movie(left) ?: return null
    val rightSource = movie(right) ?: return null
    val leftDuration = leftSource.rollLong("duration")?.takeIf { it >= leftIn + trim.duration } ?: return null
    val rightDuration = rightSource.rollLong("duration")?.takeIf { it >= rightIn + rightClip.duration } ?: return null
    if (rightDuration <= 0) return null
    return CraftVideoRollContext(trim, rightClip, leftIn, leftDuration, rightIn, track)
}

/** Reject native clamping: the displayed and applied frame delta must be identical. */
fun craftVideoRollPlan(context: CraftVideoRollContext?, revision: String, clips: List<CraftClip>, time: Long,
    draft: CraftVideoRollDraft): CraftVideoRollPlan? {
    val c = context ?: return null
    val t = c.trim
    if (revision != t.revision || draft.left != t.clipId || draft.right != c.rightClip.id ||
        draft.deltaFrames !in -300..300 || draft.deltaFrames == 0 || t.ticksPerFrame <= 0) return null
    val left = clips.singleOrNull { it.selected && it.id == t.clipId } ?: return null
    val right = clips.singleOrNull { it.id == c.rightClip.id } ?: return null
    if (clips.count { it.selected } != 1 || left.track != t.track || left.start != t.start || left.duration != t.duration ||
        left.enabled != true || left.trackLocked != false || left.trackEnabled != true || left.speed != 1.0 || left.reverse != false ||
        right != c.rightClip || t.start < 0 || t.duration <= 0 || t.start > Long.MAX_VALUE - t.duration) return null
    val cut = t.start + t.duration
    if (time !in t.start until cut || right.start != cut || right.duration <= 0 || right.start > Long.MAX_VALUE - right.duration) return null
    val count = kotlin.math.abs(draft.deltaFrames).toLong()
    if (t.ticksPerFrame > Long.MAX_VALUE / count) return null
    val shift = t.ticksPerFrame * count
    if (c.leftSourceIn < 0 || c.rightSourceIn < 0 || c.leftSourceIn > Long.MAX_VALUE - t.duration) return null
    val leftOut = c.leftSourceIn + t.duration
    if (leftOut > c.leftSourceDuration) return null
    if (draft.deltaFrames < 0) {
        if (shift > t.duration - t.ticksPerFrame || shift > c.rightSourceIn) return null
        return CraftVideoRollPlan(cut, cut - shift, t.duration - shift, right.duration + shift)
    }
    if (shift > right.duration - t.ticksPerFrame || shift > c.leftSourceDuration - leftOut || cut > Long.MAX_VALUE - shift) return null
    return CraftVideoRollPlan(cut, cut + shift, t.duration + shift, right.duration - shift)
}

fun craftVideoRollParams(draft: CraftVideoRollDraft): String? {
    val left = draft.left.toLongOrNull()?.takeIf { it > 0 } ?: return null
    val right = draft.right.toLongOrNull()?.takeIf { it > 0 && it != left } ?: return null
    if (draft.deltaFrames !in -300..300 || draft.deltaFrames == 0) return null
    return buildJsonObject { put("left", left); put("right", right); put("deltaFrames", draft.deltaFrames); put("followLinks", false) }.toString()
}

fun craftVideoRollDraft(raw: String?, left: String, right: String): CraftVideoRollDraft? {
    val params = raw?.let(::parseCraftParameters) ?: return null
    if (params.keys != setOf("left", "right", "deltaFrames", "followLinks") ||
        params.rollLong("left")?.toString() != left || params.rollLong("right")?.toString() != right ||
        params.rollFlag("followLinks") != false) return null
    val frames = params.rollLong("deltaFrames")?.takeIf { it in -300L..300L && it != 0L } ?: return null
    return CraftVideoRollDraft(left, right, frames.toInt())
}

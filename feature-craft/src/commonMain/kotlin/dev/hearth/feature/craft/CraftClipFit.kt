package dev.hearth.feature.craft

import kotlinx.serialization.json.*

/** FilmCraft toggles the current selection; inspection must bind it to one explicit clip. */
const val CRAFT_CLIP_FIT_COMMAND = "clip.scaleToFrameSize"

data class CraftClipFitContext(
    val revision: String,
    val clipId: String,
    val track: String,
    val start: Long,
    val duration: Long,
    val fitted: Boolean,
    val frame: Long,
    val inspectedItem: JsonObject,
)

fun craftClipFitContext(sequence: JsonObject?, revision: String): CraftClipFitContext? {
    if (sequence == null || revision.toULongOrNull() == null) return null
    fun JsonObject.num(key: String) = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
    fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
    val selected = (sequence["selection"] as? JsonArray)?.singleOrNull() as? JsonPrimitive ?: return null
    val id = selected.takeUnless { it.isString }?.longOrNull?.takeIf { it > 0 } ?: return null
    if ((sequence["transitionSelection"] as? JsonArray)?.isNotEmpty() != false || sequence["gapSelection"] !is JsonNull) return null
    val timing = craftVideoTransitionContext(sequence, revision) ?: return null
    val video = sequence["video"] as? JsonArray ?: return null
    val audio = sequence["audio"] as? JsonArray ?: return null
    var count = 0
    var result: CraftClipFitContext? = null
    (video.mapIndexed { index, obj -> Triple(true, index, obj) } +
        audio.mapIndexed { index, obj -> Triple(false, index, obj) }).forEach { (isVideo, index, entry) ->
        val track = entry as? JsonObject ?: return null
        val items = track["items"] as? JsonArray ?: return null
        for (value in items) {
            val item = value as? JsonObject ?: return null
            val itemId = item.num("clip")?.takeIf { it > 0 } ?: return null
            if (itemId != id) continue
            count++
            if (!isVideo || track.flag("locked") != false || track.flag("enabled") != true || item.flag("enabled") != true) return null
            val start = item.num("start")?.takeIf { it >= 0 } ?: return null
            val duration = item.num("duration")?.takeIf { it > 0 && start <= Long.MAX_VALUE / 4 - it } ?: return null
            val fitted = item.flag("scaleToFrame") ?: return null
            result = CraftClipFitContext(revision, id.toString(), "V${index + 1}", start, duration, fitted, timing.ticksPerFrame, item)
        }
    }
    return result?.takeIf { count == 1 }
}

fun craftClipFitValid(context: CraftClipFitContext?, revision: String, clips: List<CraftClip>, time: Long, raw: String): Boolean {
    val c = context ?: return false
    val clip = clips.singleOrNull { it.selected } ?: return false
    val params = parseCraftParameters(raw) ?: return false
    return params.isEmpty() && revision == c.revision && clip.id == c.clipId && clip.track == c.track &&
        clip.start == c.start && clip.duration == c.duration && clip.enabled == true &&
        clip.trackLocked == false && clip.trackEnabled == true && c.frame > 0 && time >= 0 &&
        time % c.frame == 0L && time >= c.start && time < c.start + c.duration
}

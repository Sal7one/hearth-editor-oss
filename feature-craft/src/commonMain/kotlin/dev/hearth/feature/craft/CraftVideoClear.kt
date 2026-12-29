package dev.hearth.feature.craft

import kotlinx.serialization.json.*

const val CRAFT_VIDEO_CLEAR_COMMAND = "edit.clear"

/** Explicit single clip; the inspected trim context also rules out links and transitions. */
fun craftVideoClearValid(context: CraftVideoMoveContext?, revision: String, clips: List<CraftClip>, time: Long): Boolean {
    val trim = context?.trim ?: return false
    if (trim.audioPartnerId != null) return false
    if (trim.revision != revision || trim.start < 0 || trim.duration <= 0 || trim.start > Long.MAX_VALUE - trim.duration ||
        time !in trim.start until trim.start + trim.duration) return false
    val clip = clips.singleOrNull { it.selected } ?: return false
    return clip.id == trim.clipId && clip.track == trim.track && clip.start == trim.start && clip.duration == trim.duration &&
        clip.enabled == true && clip.trackLocked == false && clip.trackEnabled == true && clip.speed == 1.0 && clip.reverse == false
}

fun craftVideoClearParams(clipId: String): String? {
    val id = clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    return buildJsonObject { put("clips", buildJsonArray { add(id) }) }.toString()
}

fun craftVideoClearParamsValid(clipId: String, raw: String): Boolean {
    val id = clipId.toLongOrNull()?.takeIf { it > 0 } ?: return false
    val params = parseCraftParameters(raw) ?: return false
    if (params.keys != setOf("clips")) return false
    val target = (params["clips"] as? JsonArray)?.singleOrNull() as? JsonPrimitive ?: return false
    return !target.isString && target.longOrNull == id
}

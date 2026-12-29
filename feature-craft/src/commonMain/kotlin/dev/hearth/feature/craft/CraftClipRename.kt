package dev.hearth.feature.craft

import kotlinx.serialization.json.*

const val CRAFT_CLIP_RENAME_COMMAND = "clip.rename"

/** A single explicit timeline clip and its inspected state, never a project-bin item. */
data class CraftClipRenameContext(
    val revision: String,
    val clipId: String,
    val track: String,
    val name: String,
    val inspectedItem: JsonObject,
)

/** Refuse ambiguous selection, IDs or track state before proposing a rename. */
fun craftClipRenameContext(sequence: JsonObject?, revision: String): CraftClipRenameContext? {
    if (sequence == null || revision.toULongOrNull() == null) return null
    fun number(value: JsonElement?): Long? =
        (value as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
    fun flag(value: JsonElement?): Boolean? =
        (value as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
    val selected = number((sequence["selection"] as? JsonArray)?.singleOrNull())
        ?.takeIf { it > 0 } ?: return null
    if ((sequence["transitionSelection"] as? JsonArray)?.isNotEmpty() != false ||
        sequence["gapSelection"] !is JsonNull) return null
    val video = sequence["video"] as? JsonArray ?: return null
    val audio = sequence["audio"] as? JsonArray ?: return null
    val seen = mutableSetOf<Long>()
    var result: CraftClipRenameContext? = null
    for ((prefix, tracks) in listOf("V" to video, "A" to audio)) {
        tracks.forEachIndexed { index, element ->
            val track = element as? JsonObject ?: return null
            val entries = track["items"] as? JsonArray ?: return null
            entries.forEach { value ->
                val item = value as? JsonObject ?: return null
                val id = number(item["clip"])?.takeIf { it > 0 && seen.add(it) } ?: return null
                if (id == selected) {
                    if (flag(track["locked"]) != false || flag(track["enabled"]) != true) return null
                    val name = (item["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
                    result = CraftClipRenameContext(revision, id.toString(), "$prefix${index + 1}", name, item)
                }
            }
        }
    }
    return result
}

/** Blank is permitted during input but cannot be applied. */
fun craftClipRenameName(context: CraftClipRenameContext, params: JsonObject): String? {
    if (params.keys != setOf("clip", "name")) return null
    val id = (params["clip"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: return null
    if (id <= 0 || id.toString() != context.clipId) return null
    val name = (params["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    if (name.encodeToByteArray().size > 256 || name.any { it.code < 0x20 || it.code == 0x7f }) return null
    return name
}

fun craftClipRenameParameters(context: CraftClipRenameContext, name: String): JsonObject? {
    val id = context.clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    val params = buildJsonObject { put("clip", id); put("name", name) }
    return params.takeIf { craftClipRenameName(context, it) != null }
}

fun craftClipRenameValid(context: CraftClipRenameContext?, revision: String, clips: List<CraftClip>, raw: String): Boolean {
    val target = context ?: return false
    val selected = clips.singleOrNull { it.selected } ?: return false
    val params = parseCraftParameters(raw) ?: return false
    val name = craftClipRenameName(target, params) ?: return false
    return name.isNotBlank() && revision == target.revision && selected.id == target.clipId &&
        selected.track == target.track && selected.name == target.name &&
        selected.trackLocked == false && selected.trackEnabled == true
}

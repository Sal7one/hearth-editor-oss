package dev.hearth.feature.craft

import kotlinx.serialization.json.*

const val CRAFT_CLIP_UNLINK_COMMAND = "clip.link"

/** A native link group, inspected before a one-clip unlink is staged. */
data class CraftClipLinkMember(
    val clipId: String,
    val name: String,
    val track: String,
    val inspectedItem: JsonObject,
)

data class CraftClipUnlinkContext(
    val revision: String,
    val selectedId: String,
    val linkId: Long,
    val members: List<CraftClipLinkMember>,
)

/** Unknown targets or track locks are rejected; FilmCraft can unlink a remaining singleton. */
fun craftClipUnlinkContext(sequence: JsonObject?, revision: String): CraftClipUnlinkContext? {
    if (sequence == null || revision.toULongOrNull() == null) return null
    fun number(value: JsonElement?): Long? =
        (value as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
    fun flag(value: JsonElement?): Boolean? =
        (value as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
    val selection = sequence["selection"] as? JsonArray ?: return null
    val selectedId = number(selection.singleOrNull())?.takeIf { it > 0 } ?: return null
    if ((sequence["transitionSelection"] as? JsonArray)?.isNotEmpty() != false ||
        sequence["gapSelection"] !is JsonNull) return null
    val video = sequence["video"] as? JsonArray ?: return null
    val audio = sequence["audio"] as? JsonArray ?: return null
    val seen = mutableSetOf<Long>()
    val items = mutableListOf<Triple<Long?, Boolean, CraftClipLinkMember>>()
    for ((prefix, tracks) in listOf("V" to video, "A" to audio)) {
        tracks.forEachIndexed { index, element ->
            val track = element as? JsonObject ?: return null
            val locked = flag(track["locked"]) ?: return null
            val enabled = flag(track["enabled"]) ?: return null
            val entries = track["items"] as? JsonArray ?: return null
            entries.forEach { value ->
                val item = value as? JsonObject ?: return null
                val id = number(item["clip"])?.takeIf { it > 0 && seen.add(it) } ?: return null
                if (!item.containsKey("link")) return null
                val link = if (item["link"] is JsonNull) null else number(item["link"])?.takeIf { it > 0 } ?: return null
                val name = (item["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
                items += Triple(link, !locked && enabled, CraftClipLinkMember(id.toString(), name, "$prefix${index + 1}", item))
            }
        }
    }
    val target = items.singleOrNull { it.third.clipId == selectedId.toString() } ?: return null
    val link = target.first ?: return null
    val group = items.filter { it.first == link }
    if (group.size !in 2..32 || group.any { !it.second }) return null
    return CraftClipUnlinkContext(revision, selectedId.toString(), link, group.map { it.third })
}

fun craftClipUnlinkParameters(context: CraftClipUnlinkContext): String = buildJsonObject {
    put("clips", JsonArray(listOf(JsonPrimitive(context.selectedId.toLong()))))
}.toString()

fun craftClipUnlinkValid(context: CraftClipUnlinkContext?, revision: String, clips: List<CraftClip>, raw: String): Boolean {
    val c = context ?: return false
    val selected = clips.singleOrNull { it.selected } ?: return false
    val target = c.members.singleOrNull { it.clipId == c.selectedId } ?: return false
    val params = parseCraftParameters(raw) ?: return false
    val id = ((params["clips"] as? JsonArray)?.singleOrNull() as? JsonPrimitive)
        ?.takeUnless { it.isString }?.longOrNull
    return params.keys == setOf("clips") && id?.toString() == c.selectedId && revision == c.revision &&
        selected.id == c.selectedId && selected.track == target.track &&
        selected.trackLocked == false && selected.trackEnabled == true
}

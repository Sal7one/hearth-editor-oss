package dev.hearth.feature.craft

import kotlinx.serialization.json.*

const val CRAFT_CLIP_GAIN_COMMAND = "clip.audioGain"

/** One explicitly selected, enabled audio clip with no other linked audio targets. */
data class CraftClipGainSnapshot(val clipId: String, val gainDb: Float, val trackMuted: Boolean)

/** Parse the live FilmCraft sequence inspection; unknown or ambiguous targets stay unavailable. */
fun craftClipGainSnapshot(sequence: JsonObject, clipId: String): CraftClipGainSnapshot? {
    return runCatching {
    val id = clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    fun number(value: JsonElement?): Long? =
        (value as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
    fun boolean(obj: JsonObject, key: String): Boolean? =
        (obj[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
    val selection = sequence["selection"] as? JsonArray ?: return null
    if (selection.size != 1 || number(selection.single()) != id) return null
    val tracks = sequence["audio"] as? JsonArray ?: return null
    val items = mutableListOf<Pair<JsonObject, JsonObject>>()
    tracks.forEach { value ->
        val track = value as? JsonObject ?: return null
        val entries = track["items"] as? JsonArray ?: return null
        entries.forEach { entry ->
            val item = entry as? JsonObject ?: return null
            if (number(item["clip"]) == null) return null
            items += track to item
        }
    }
    val selected = items.filter { (_, item) -> number(item["clip"]) == id }.singleOrNull() ?: return null
    val (track, item) = selected
    if (boolean(track, "locked") != false || boolean(track, "enabled") != true || boolean(item, "enabled") != true)
        return null
    val muted = boolean(track, "muted") ?: return null
    val gain = (item["gainDb"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: return null
    if (!gain.isFinite() || gain !in -96.0..96.0) return null
    if (!item.containsKey("link")) return null
    val link = if (item["link"] is JsonNull) null else number(item["link"]) ?: return null
    if (link != null && items.any { (_, other) ->
            if (!other.containsKey("link")) return null
            val otherLink = if (other["link"] is JsonNull) null else number(other["link"]) ?: return null
            number(other["clip"]) != id && otherLink == link
        }) return null
    CraftClipGainSnapshot(clipId, gain.toFloat(), muted)
    }.getOrNull()
}

data class CraftClipGainDraft(
    val clipId: Long,
    val committedDb: Float,
    val stagedDb: Float?,
) {
    fun parameters(gainDb: Float): String {
        require(gainDb.isFinite() && gainDb in -96f..96f)
        return buildJsonObject {
            put("clips", JsonArray(listOf(JsonPrimitive(clipId))))
            put("mode", "set")
            put("db", gainDb)
        }.toString()
    }
}

/** No other timeline draft may change the identity represented by the committed snapshot. */
fun craftClipGainDraft(
    snapshot: CraftClipGainSnapshot?,
    draftCount: Int,
    stagedTools: Set<String>,
    rawDraft: String?,
): CraftClipGainDraft? {
    val base = snapshot ?: return null
    val id = base.clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    if (!base.gainDb.isFinite() || base.gainDb !in -96f..96f) return null
    if (draftCount == 0 && stagedTools.isEmpty() && rawDraft == null)
        return CraftClipGainDraft(id, base.gainDb, null)
    if (draftCount != 1 || stagedTools != setOf(CRAFT_CLIP_GAIN_COMMAND) || rawDraft == null) return null
    val parsed = parseCraftParameters(rawDraft) ?: return null
    if (parsed.keys != setOf("clips", "mode", "db")) return null
    val target = (parsed["clips"] as? JsonArray)?.singleOrNull() as? JsonPrimitive ?: return null
    if (target.isString || target.longOrNull != id) return null
    val mode = parsed["mode"] as? JsonPrimitive ?: return null
    if (!mode.isString || mode.content != "set") return null
    val db = (parsed["db"] as? JsonPrimitive)?.takeUnless { it.isString }?.floatOrNull ?: return null
    if (!db.isFinite() || db !in -96f..96f) return null
    return CraftClipGainDraft(id, base.gainDb, db)
}

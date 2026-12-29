package dev.hearth.feature.craft

import kotlinx.serialization.json.*

const val CRAFT_VIDEO_CROP_EFFECT = "crop"
data class CraftVideoCropContext(
    val revision: String,
    val clipId: String,
    val track: String,
    val start: Long,
    val duration: Long,
    /** Ordered existing effect IDs; the newly added crop must be the only crop. */
    val effectIds: List<String>,
)
data class CraftVideoCropDraft(
    val clipId: String,
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0,
)
data class CraftVideoCropEdit(val command: String, val parameters: JsonObject)

private fun JsonObject.cropLong(key: String): Long? =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
private fun JsonObject.cropFlag(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/** Strict native FilmCraft snapshot projection; never infer missing effect/selection data. */
fun craftVideoCropContext(sequence: JsonObject?, revision: String): CraftVideoCropContext? {
    if (sequence == null || revision.toULongOrNull() == null) return null
    val selection = sequence["selection"] as? JsonArray ?: return null
    val selected = selection.singleOrNull() as? JsonPrimitive ?: return null
    val clipId = selected.takeUnless { it.isString }?.longOrNull?.takeIf { it > 0 } ?: return null
    if ((sequence["transitionSelection"] as? JsonArray)?.isNotEmpty() != false || sequence["gapSelection"] !is JsonNull) return null
    val video = sequence["video"] as? JsonArray ?: return null
    val audio = sequence["audio"] as? JsonArray ?: return null
    for (track in audio) {
        val items = (track as? JsonObject)?.get("items") as? JsonArray ?: return null
        for (entry in items) {
            val id = (entry as? JsonObject)?.cropLong("clip")?.takeIf { it > 0 } ?: return null
            if (id == clipId) return null
        }
    }
    val matches = mutableListOf<CraftVideoCropContext>()
    video.forEachIndexed { index, trackEntry ->
        val track = trackEntry as? JsonObject ?: return null
        val items = track["items"] as? JsonArray ?: return null
        for (entry in items) {
            val item = entry as? JsonObject ?: return null
            if (item.cropLong("clip") != clipId) continue
            if (track.cropFlag("locked") != false || track.cropFlag("enabled") != true || item.cropFlag("enabled") != true) return null
            val start = item.cropLong("start")?.takeIf { it >= 0 } ?: return null
            val duration = item.cropLong("duration")?.takeIf { it > 0 } ?: return null
            if (start > Long.MAX_VALUE - duration) return null
            val effects = item["effects"] as? JsonArray ?: return null
            if (effects.size > 256) return null
            val ids = effects.map { effect ->
                val id = ((effect as? JsonObject)?.get("effect") as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
                if (id.isBlank() || id.length > 256) return null
                id
            }
            if (CRAFT_VIDEO_CROP_EFFECT in ids) return null
            matches += CraftVideoCropContext(revision, clipId.toString(), "V${index + 1}", start, duration, ids)
        }
    }
    return matches.singleOrNull()
}

/** One addition and ordered static parameters; the app must preview and apply them as one group. */
fun craftVideoCropPlan(
    context: CraftVideoCropContext?, revision: String, clips: List<CraftClip>, playhead: Long, draft: CraftVideoCropDraft,
): List<CraftVideoCropEdit>? {
    if (context == null || context.revision != revision || context.clipId != draft.clipId ||
        CRAFT_VIDEO_CROP_EFFECT in context.effectIds || context.effectIds.size > 256) return null
    val clip = clips.singleOrNull { it.selected && it.id == draft.clipId } ?: return null
    if (clips.count { it.selected } != 1 || clip.track != context.track || clip.start != context.start ||
        clip.duration != context.duration || clip.enabled != true || clip.trackLocked != false || clip.trackEnabled != true ||
        context.start < 0 || context.duration <= 0 || context.start > Long.MAX_VALUE - context.duration ||
        playhead !in context.start until context.start + context.duration) return null
    val values = listOf(draft.left, draft.top, draft.right, draft.bottom)
    if (values.any { it !in 0..99 } || draft.left + draft.right >= 100 || draft.top + draft.bottom >= 100 || values.all { it == 0 }) return null
    val id = draft.clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    return listOf(CraftVideoCropEdit("effects.apply", buildJsonObject {
        put("clips", buildJsonArray { add(id) }); put("effect", CRAFT_VIDEO_CROP_EFFECT)
    })) + listOf("left" to draft.left, "top" to draft.top, "right" to draft.right, "bottom" to draft.bottom).map { (name, value) ->
        CraftVideoCropEdit("effects.setParam", buildJsonObject {
            put("clip", id); put("effect", CRAFT_VIDEO_CROP_EFFECT); put("param", name); put("value", value)
        })
    }
}

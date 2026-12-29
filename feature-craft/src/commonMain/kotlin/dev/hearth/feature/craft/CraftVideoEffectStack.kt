package dev.hearth.feature.craft

import kotlinx.serialization.json.*

const val CRAFT_VIDEO_REMOVE_EFFECT = "effects.remove"
const val CRAFT_VIDEO_TOGGLE_EFFECT = "effects.toggleEnabled"
const val CRAFT_VIDEO_RESET_EFFECT = "effects.reset"
val craftVideoEffectStackCommands = setOf(CRAFT_VIDEO_REMOVE_EFFECT, CRAFT_VIDEO_TOGGLE_EFFECT, CRAFT_VIDEO_RESET_EFFECT)

/** Only known non-intrinsic FilmCraft video effect types currently supported by Hearth. */
val craftRemovableVideoEffects = setOf(
    "horizontal_flip", "vertical_flip", "brightness_contrast", "proc_amp",
    "gaussian_blur", "sharpen", "black_white", "invert", "vignette", "noise", "lumetri", "levels",
    "light_leaks", "rgb_split", "posterize", "lens_flare", "edge_glow", "wonder_glow", "echo_glow", "glint",
    "brush_strokes", "emboss", "color_emboss", "roughen_edges", "replicate", "wave_warp", "turbulent_displace",
    "color_pass", "twirl", "lens_distortion",
)

data class CraftVideoEffectStackContext(
    val revision: String, val clipId: String, val track: String,
    val start: Long, val duration: Long, val effects: JsonArray,
)

fun craftVideoEffectStackContext(sequence: JsonObject?, revision: String): CraftVideoEffectStackContext? {
    if (sequence == null || revision.toULongOrNull() == null) return null
    fun JsonObject.number(key: String) = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
    fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
    val selected = (sequence["selection"] as? JsonArray)?.singleOrNull() as? JsonPrimitive ?: return null
    val id = selected.takeUnless { it.isString }?.longOrNull?.takeIf { it > 0 } ?: return null
    if ((sequence["transitionSelection"] as? JsonArray)?.isNotEmpty() != false || sequence["gapSelection"] !is JsonNull) return null
    val tracks = sequence["video"] as? JsonArray ?: return null
    val audio = sequence["audio"] as? JsonArray ?: return null
    for (entry in audio) {
        val items = (entry as? JsonObject)?.get("items") as? JsonArray ?: return null
        for (item in items) {
            val audioId = (item as? JsonObject)?.number("clip")?.takeIf { it > 0 } ?: return null
            if (audioId == id) return null
        }
    }
    val matches = mutableListOf<CraftVideoEffectStackContext>()
    tracks.forEachIndexed { index, value ->
        val track = value as? JsonObject ?: return null
        val items = track["items"] as? JsonArray ?: return null
        for (entry in items) {
            val item = entry as? JsonObject ?: return null
            val itemId = item.number("clip")?.takeIf { it > 0 } ?: return null
            if (itemId != id) continue
            if (track.flag("locked") != false || track.flag("enabled") != true || item.flag("enabled") != true) return null
            val start = item.number("start")?.takeIf { it >= 0 } ?: return null
            val duration = item.number("duration")?.takeIf { it > 0 && start <= Long.MAX_VALUE - it } ?: return null
            val effects = (item["effects"] as? JsonArray)?.takeIf { it.size <= 256 } ?: return null
            for (effect in effects) {
                val obj = effect as? JsonObject ?: return null
                if ((obj["effect"] as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() } == null || obj.flag("enabled") == null) return null
            }
            matches += CraftVideoEffectStackContext(revision, id.toString(), "V${index + 1}", start, duration, effects)
        }
    }
    return matches.singleOrNull()
}

fun craftVideoEffectRemoveValid(context: CraftVideoEffectStackContext?, revision: String, clips: List<CraftClip>, time: Long, index: Int): Boolean {
    if (context == null || context.revision != revision || index !in context.effects.indices ||
        context.start < 0 || context.duration <= 0 || context.start > Long.MAX_VALUE - context.duration) return false
    val effect = (context.effects[index] as? JsonObject)?.get("effect") as? JsonPrimitive ?: return false
    if (!effect.isString || effect.content !in craftRemovableVideoEffects) return false
    val clip = clips.singleOrNull { it.selected } ?: return false
    return clip.id == context.clipId && clip.track == context.track && clip.start == context.start && clip.duration == context.duration &&
        clip.enabled == true && clip.trackEnabled == true && clip.trackLocked == false &&
        time >= context.start && time - context.start < context.duration
}

/** FilmCraft reset writes a keyframe on animated parameters; this control only resets static values. */
fun craftVideoEffectResetValid(context: CraftVideoEffectStackContext?, revision: String, clips: List<CraftClip>, time: Long, index: Int): Boolean {
    if (!craftVideoEffectRemoveValid(context, revision, clips, time, index)) return false
    val effect = context?.effects?.get(index) as? JsonObject ?: return false
    if ((effect["enabled"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull != true) return false
    val params = (effect["params"] as? JsonObject)?.takeIf { it.isNotEmpty() } ?: return false
    return params.values.all { value ->
        val parameter = value as? JsonObject ?: return@all false
        (parameter["keyframes"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull == 0
    }
}

fun craftVideoEffectRemoveParameters(clipId: String, index: Int): String? {
    val id = clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    if (index !in 0..255) return null
    return buildJsonObject { put("clip", id); put("index", index) }.toString()
}

fun craftVideoEffectRemoveIndex(clipId: String, raw: String): Int? {
    val id = clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    val params = parseCraftParameters(raw) ?: return null
    if (params.keys != setOf("clip", "index")) return null
    val target = (params["clip"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: return null
    val index = (params["index"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: return null
    return index.takeIf { target == id && it in 0..255 }
}

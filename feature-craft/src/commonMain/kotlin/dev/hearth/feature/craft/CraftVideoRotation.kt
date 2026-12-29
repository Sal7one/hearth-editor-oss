package dev.hearth.feature.craft

import kotlinx.serialization.json.*

private const val ROTATION_LIMIT = 180f
internal const val CRAFT_VIDEO_ROTATION_COMMAND = "effects.setParam"

data class CraftVideoRotationSnapshot(val degrees: Float, val animated: Boolean)

/** FilmCraft's `sequence.inspect` exposes each parameter's value as Rust Debug text. */
fun craftVideoRotationSnapshot(effects: JsonArray?): CraftVideoRotationSnapshot? {
    val motion = effects?.mapNotNull { it as? JsonObject }
        ?.filter { (it["effect"] as? JsonPrimitive)?.contentOrNull == "motion" }
        ?.singleOrNull() ?: return null
    val enabled = motion["enabled"] as? JsonPrimitive ?: return null
    if (enabled.isString || enabled.booleanOrNull != true) return null
    val parameter = (motion["params"] as? JsonObject)?.get("rotation") as? JsonObject ?: return null
    val nativeValue = parameter["value"] as? JsonPrimitive ?: return null
    if (!nativeValue.isString) return null
    val debug = nativeValue.contentOrNull ?: return null
    val match = Regex("""^Float\((-?(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?)\)$""").matchEntire(debug)
        ?: return null
    val value = match.groupValues[1].toFloatOrNull()
        ?.takeIf { it.isFinite() && it in -ROTATION_LIMIT..ROTATION_LIMIT } ?: return null
    val keyframes = parameter["keyframes"] as? JsonPrimitive ?: return null
    if (keyframes.isString) return null
    val count = keyframes.intOrNull?.takeIf { it >= 0 } ?: return null
    return CraftVideoRotationSnapshot(value, count > 0)
}

/** Exact native command for a static Motion rotation in degrees. */
internal fun craftVideoRotationParameters(clipId: String, degrees: Float): String? {
    val id = clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    if (!degrees.isFinite() || degrees !in -ROTATION_LIMIT..ROTATION_LIMIT) return null
    return buildJsonObject {
        put("clip", id)
        put("effect", "motion")
        put("param", "rotation")
        put("value", degrees)
    }.toString()
}

/** Recognize only this exact replaceable draft, never other effect or keyframe operations. */
internal fun craftVideoRotationDraft(raw: String?, clipId: String): Float? {
    val id = clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    val value = raw?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } as? JsonObject
        ?: return null
    if (value.keys != setOf("clip", "effect", "param", "value")) return null
    val target = value["clip"] as? JsonPrimitive ?: return null
    val effect = value["effect"] as? JsonPrimitive ?: return null
    val parameter = value["param"] as? JsonPrimitive ?: return null
    val amount = value["value"] as? JsonPrimitive ?: return null
    if (target.isString || target.longOrNull != id || !effect.isString ||
        effect.contentOrNull != "motion" || !parameter.isString ||
        parameter.contentOrNull != "rotation" || amount.isString) return null
    return amount.floatOrNull?.takeIf { it.isFinite() && it in -ROTATION_LIMIT..ROTATION_LIMIT }
}

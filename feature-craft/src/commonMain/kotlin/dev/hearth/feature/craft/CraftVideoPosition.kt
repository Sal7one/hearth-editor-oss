package dev.hearth.feature.craft

import kotlinx.serialization.json.*

internal const val CRAFT_VIDEO_POSITION_COMMAND = "effects.setParam"
// Native Motion has no documented point limit; this UI deliberately bounds entry to keep
// positions finite and manageable. Unknown/out-of-range native coordinates stay read-only.
internal const val CRAFT_VIDEO_POSITION_LIMIT = 1_000_000.0

data class CraftVideoPosition(val x: Double, val y: Double)
data class CraftVideoPositionSnapshot(val point: CraftVideoPosition, val animated: Boolean)

internal fun validPosition(point: CraftVideoPosition): Boolean =
    point.x.isFinite() && point.y.isFinite() &&
        point.x in -CRAFT_VIDEO_POSITION_LIMIT..CRAFT_VIDEO_POSITION_LIMIT &&
        point.y in -CRAFT_VIDEO_POSITION_LIMIT..CRAFT_VIDEO_POSITION_LIMIT

/** Native Motion position is the anchor location in sequence-frame pixels. */
fun craftVideoPositionSnapshot(effects: JsonArray?): CraftVideoPositionSnapshot? {
    val motion = effects?.mapNotNull { it as? JsonObject }
        ?.filter { (it["effect"] as? JsonPrimitive)?.contentOrNull == "motion" }
        ?.singleOrNull() ?: return null
    val enabled = motion["enabled"] as? JsonPrimitive ?: return null
    if (enabled.isString || enabled.booleanOrNull != true) return null
    val position = (motion["params"] as? JsonObject)?.get("position") as? JsonObject ?: return null
    val nativeValue = position["value"] as? JsonPrimitive ?: return null
    if (!nativeValue.isString) return null
    val number = """-?(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?"""
    val pattern = Regex("""^Vec2\(Vec2 \{ x: ($number), y: ($number) \}\)$""")
    val match = pattern.matchEntire(nativeValue.contentOrNull ?: return null) ?: return null
    val x = match.groupValues[1].toDoubleOrNull() ?: return null
    val y = match.groupValues[2].toDoubleOrNull() ?: return null
    val point = CraftVideoPosition(x, y)
    if (!validPosition(point)) return null
    val keyframes = position["keyframes"] as? JsonPrimitive ?: return null
    if (keyframes.isString) return null
    val count = keyframes.intOrNull?.takeIf { it >= 0 } ?: return null
    return CraftVideoPositionSnapshot(point, count > 0)
}

internal fun craftVideoPositionParameters(clipId: String, point: CraftVideoPosition): String? {
    val id = clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    if (!validPosition(point)) return null
    return buildJsonObject {
        put("clip", id)
        put("effect", "motion")
        put("param", "position")
        put("value", buildJsonArray { add(point.x); add(point.y) })
    }.toString()
}

/** Recognize the exact staged position edit; other effect/keyframe edits stay untouched. */
internal fun craftVideoPositionDraft(raw: String?, clipId: String): CraftVideoPosition? {
    val id = clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    val value = raw?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } as? JsonObject
        ?: return null
    if (value.keys != setOf("clip", "effect", "param", "value")) return null
    val target = value["clip"] as? JsonPrimitive ?: return null
    val effect = value["effect"] as? JsonPrimitive ?: return null
    val parameter = value["param"] as? JsonPrimitive ?: return null
    if (target.isString || target.longOrNull != id || !effect.isString ||
        effect.contentOrNull != "motion" || !parameter.isString ||
        parameter.contentOrNull != "position") return null
    val values = value["value"] as? JsonArray ?: return null
    if (values.size != 2) return null
    val x = values[0] as? JsonPrimitive ?: return null
    val y = values[1] as? JsonPrimitive ?: return null
    if (x.isString || y.isString) return null
    val point = CraftVideoPosition(x.doubleOrNull ?: return null, y.doubleOrNull ?: return null)
    return point.takeIf(::validPosition)
}

internal fun craftVideoPositionMove(point: CraftVideoPosition, dx: Double, dy: Double): CraftVideoPosition? {
    val next = CraftVideoPosition(point.x + dx, point.y + dy)
    return next.takeIf(::validPosition)
}

/** The monitor and steppers must use the same editable target and the latest staged anchor. */
internal fun craftEditableVideoPosition(state: CraftWorkspaceState, clipId: String): CraftVideoPosition? {
    if (state.photo || state.busy || state.playing || state.exportActive || state.gainAuditionActive ||
        !state.timelineSeekReady) return null
    val clip = state.clips.singleOrNull { it.selected } ?: return null
    if (!craftVideoClipContains(clip.start, clip.duration, state.time) ||
        state.tools.firstOrNull { it.id == CRAFT_VIDEO_POSITION_COMMAND }?.let { it.enabled && it.previewable } != true ||
        !craftVideoParameterDraftsCompatible(clipId, state.draftCount, state.videoParameterDrafts)) return null
    val key = CraftVideoParameterKey(clipId, CraftVideoProperty.POSITION)
    val base = craftVideoParameterBase(key, clip) as? CraftVideoParameterValue.Position ?: return null
    return (state.videoParameterDrafts[key] as? CraftVideoParameterValue.Position ?: base).point
}

package dev.hearth.feature.craft

import kotlinx.serialization.json.*

/** FilmCraft reports only a static value upstream; Hearth's adapter adds animation counts. */
fun craftTransitionDirectionCurrent(context: CraftTransitionRemovalContext?, id: Long): Int? {
    val transition = context?.transitions?.singleOrNull { it.id == id } ?: return null
    if (transition.effect !in setOf("push", "slide")) return null
    val keyframes = (transition.native["hearthParamKeyframes"] as? JsonObject)?.get("direction") as? JsonPrimitive ?: return null
    if (keyframes.isString || keyframes.intOrNull != 0) return null
    val params = transition.native["params"] as? JsonObject ?: return null
    val choice = (params["direction"] as? JsonObject)?.get("Choice") as? JsonPrimitive ?: return null
    return choice.takeUnless { it.isString }?.intOrNull?.takeIf { it in 0..3 }
}

fun craftTransitionDirectionValid(context: CraftTransitionRemovalContext?, revision: String, clips: List<CraftClip>, time: Long, id: Long, direction: Int): Boolean =
    direction in 0..3 && craftTransitionRemoveValid(context, revision, clips, time, id) &&
        craftTransitionDirectionCurrent(context, id)?.let { it != direction } == true

fun craftTransitionDirectionParams(id: Long, direction: Int): String? {
    if (id <= 0 || direction !in 0..3) return null
    return buildJsonObject {
        put("transition", id)
        put("params", buildJsonObject { put("direction", direction) })
    }.toString()
}

fun craftTransitionDirectionDraft(raw: String): Pair<Long, Int>? {
    val root = parseCraftParameters(raw) ?: return null
    if (root.keys != setOf("transition", "params")) return null
    val id = (root["transition"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull?.takeIf { it > 0 } ?: return null
    val params = root["params"] as? JsonObject ?: return null
    if (params.keys != setOf("direction")) return null
    val direction = (params["direction"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.takeIf { it in 0..3 } ?: return null
    return id to direction
}

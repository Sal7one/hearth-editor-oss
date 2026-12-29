package dev.hearth.feature.craft

import kotlinx.serialization.json.*

const val CRAFT_VIDEO_FLIP_COMMAND = "effects.apply"

enum class CraftVideoFlipAxis(val effectId: String) {
    HORIZONTAL("horizontal_flip"),
    VERTICAL("vertical_flip"),
}

/** Presence, not enabled state: never add a second instance that could cancel an existing flip. */
data class CraftVideoFlipSnapshot(val horizontalPresent: Boolean, val verticalPresent: Boolean) {
    fun contains(axis: CraftVideoFlipAxis): Boolean = when (axis) {
        CraftVideoFlipAxis.HORIZONTAL -> horizontalPresent
        CraftVideoFlipAxis.VERTICAL -> verticalPresent
    }
}

/** Inspection is ordered, but the quick action only needs to prove whether an instance exists. */
fun craftVideoFlipSnapshot(effects: JsonArray?): CraftVideoFlipSnapshot? {
    effects ?: return null
    var horizontal = false
    var vertical = false
    for (entry in effects) {
        val obj = entry as? JsonObject ?: return null
        val id = obj["effect"] as? JsonPrimitive ?: return null
        if (!id.isString || id.content.isBlank()) return null
        val enabled = obj["enabled"] as? JsonPrimitive ?: return null
        if (enabled.isString || enabled.booleanOrNull == null) return null
        when (id.content) {
            CraftVideoFlipAxis.HORIZONTAL.effectId -> horizontal = true
            CraftVideoFlipAxis.VERTICAL.effectId -> vertical = true
        }
    }
    return CraftVideoFlipSnapshot(horizontal, vertical)
}

fun craftVideoFlipParameters(clipId: String, axis: CraftVideoFlipAxis): String? {
    val id = clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    return buildJsonObject {
        put("clips", JsonArray(listOf(JsonPrimitive(id))))
        put("effect", axis.effectId)
    }.toString()
}

/** Recognize only the two app-owned additions with an exact explicit single clip. */
fun craftVideoFlipDraft(clipId: String, raw: String): CraftVideoFlipAxis? {
    val id = clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    val obj = parseCraftParameters(raw) ?: return null
    if (obj.keys != setOf("clips", "effect")) return null
    val target = (obj["clips"] as? JsonArray)?.singleOrNull() as? JsonPrimitive ?: return null
    if (target.isString || target.longOrNull != id) return null
    val effect = obj["effect"] as? JsonPrimitive ?: return null
    if (!effect.isString) return null
    return CraftVideoFlipAxis.entries.singleOrNull { it.effectId == effect.content }
}

/** Other timeline drafts can invalidate the committed clip/effect projection. */
fun craftVideoFlipDraftsSafe(clipId: String, draftCount: Int, stagedTools: Set<String>, raw: String?): Boolean =
    if (draftCount == 0 && stagedTools.isEmpty()) raw == null
    else draftCount == 1 && stagedTools == setOf(CRAFT_VIDEO_FLIP_COMMAND) &&
        raw != null && craftVideoFlipDraft(clipId, raw) != null

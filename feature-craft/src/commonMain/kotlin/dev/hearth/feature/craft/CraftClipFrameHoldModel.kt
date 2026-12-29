package dev.hearth.feature.craft

import kotlinx.serialization.json.*

const val CRAFT_FRAME_HOLD_COMMAND = "clip.frameHoldOptions"

sealed interface CraftFrameHoldDraft {
    val clipId: Long
    data class Hold(override val clipId: Long, val sequenceTime: Long) : CraftFrameHoldDraft
    data class Remove(override val clipId: Long) : CraftFrameHoldDraft
}

/** These are the only forms this control owns; unknown native options must remain untouched. */
internal fun craftFrameHoldParameters(draft: CraftFrameHoldDraft): String = buildJsonObject {
    put("clips", JsonArray(listOf(JsonPrimitive(draft.clipId))))
    when (draft) {
        is CraftFrameHoldDraft.Hold -> {
            put("enabled", true)
            put("holdOn", "sequenceTime")
            put("time", draft.sequenceTime)
            put("holdFilters", false)
        }
        is CraftFrameHoldDraft.Remove -> put("enabled", false)
    }
}.toString()

fun craftFrameHoldDraft(clipId: String, raw: String): CraftFrameHoldDraft? {
    val id = clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    val json = parseCraftParameters(raw) ?: return null
    val target = (json["clips"] as? JsonArray)?.singleOrNull() as? JsonPrimitive ?: return null
    if (target.isString || target.longOrNull != id) return null
    val enabled = (json["enabled"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: return null
    if (!enabled) {
        if (json.keys != setOf("clips", "enabled")) return null
        return CraftFrameHoldDraft.Remove(id)
    }
    if (json.keys != setOf("clips", "enabled", "holdOn", "time", "holdFilters")) return null
    val mode = json["holdOn"] as? JsonPrimitive ?: return null
    val time = (json["time"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull ?: return null
    val filters = (json["holdFilters"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: return null
    if (!mode.isString || mode.content != "sequenceTime" || time < 0 || filters) return null
    return CraftFrameHoldDraft.Hold(id, time)
}

/** Other drafts can change the committed clip list, so never reuse their displayed target. */
internal fun craftFrameHoldCanEdit(draftCount: Int, stagedTools: Set<String>, raw: String?, clipId: String): Boolean =
    if (draftCount == 0 && stagedTools.isEmpty()) raw == null
    else draftCount == 1 && stagedTools == setOf(CRAFT_FRAME_HOLD_COMMAND) &&
        raw != null && craftFrameHoldDraft(clipId, raw) != null

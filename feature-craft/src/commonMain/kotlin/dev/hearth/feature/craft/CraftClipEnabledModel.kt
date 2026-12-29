package dev.hearth.feature.craft

import kotlinx.serialization.json.*

const val CRAFT_CLIP_ENABLED_COMMAND = "clip.enable"

internal data class CraftClipEnabledDraft(
    val clipId: Long,
    val committedEnabled: Boolean,
    val staged: Boolean,
) {
    val previewEnabled: Boolean get() = if (staged) !committedEnabled else committedEnabled

    fun parameters(): String = buildJsonObject {
        put("clips", JsonArray(listOf(JsonPrimitive(clipId))))
    }.toString()
}

/** Refuse a committed target made ambiguous by other drafts or unscoped native parameters. */
internal fun craftClipEnabledDraft(
    clipId: String,
    committedEnabled: Boolean?,
    draftCount: Int,
    stagedTools: Set<String>,
    rawDraft: String?,
): CraftClipEnabledDraft? {
    val id = clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    val enabled = committedEnabled ?: return null
    val staged = stagedTools == setOf(CRAFT_CLIP_ENABLED_COMMAND) && draftCount == 1
    if (draftCount == 0 && stagedTools.isEmpty() && rawDraft == null)
        return CraftClipEnabledDraft(id, enabled, false)
    if (!staged || rawDraft == null) return null
    val parsed = parseCraftParameters(rawDraft) ?: return null
    if (parsed.keys != setOf("clips")) return null
    val target = (parsed["clips"] as? JsonArray)?.singleOrNull() as? JsonPrimitive ?: return null
    if (target.isString || target.longOrNull != id) return null
    return CraftClipEnabledDraft(id, enabled, true)
}

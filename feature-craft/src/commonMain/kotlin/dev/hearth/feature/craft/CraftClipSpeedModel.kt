package dev.hearth.feature.craft

import kotlinx.serialization.json.*

const val CRAFT_CLIP_SPEED_COMMAND = "clip.speedDuration"
internal const val CRAFT_MIN_QUICK_SPEED = 25f
internal const val CRAFT_MAX_QUICK_SPEED = 400f

/** Only the active speed preview may be replaced while rendering, including during a slider drag. */
internal fun craftClipSpeedCanEditDrafts(
    draftCount: Int,
    stagedTools: Set<String>,
    rawSpeedDraft: String?,
    previewBusy: Boolean = false,
): Boolean =
    (!previewBusy && draftCount == 0 && stagedTools.isEmpty()) ||
        (draftCount == 1 && stagedTools == setOf(CRAFT_CLIP_SPEED_COMMAND) && rawSpeedDraft != null)

data class CraftClipSpeedDraft(
    val clipId: Long,
    val speedPercent: Float,
    val reverse: Boolean,
    val ripple: Boolean,
    val originalParameters: JsonObject,
    val audioPartnerId: Long? = null,
) {
    /** Preserve other explicitly supplied native options instead of resetting them. */
    fun parameters(
        speedPercent: Float = this.speedPercent,
        reverse: Boolean = this.reverse,
        ripple: Boolean = this.ripple,
    ): String {
        require(speedPercent.isFinite() && speedPercent in CRAFT_MIN_QUICK_SPEED..CRAFT_MAX_QUICK_SPEED)
        return JsonObject(
            originalParameters +
                mapOf(
                    "clips" to buildJsonArray {
                        add(clipId)
                        audioPartnerId?.let { add(it) }
                    },
                    "speed" to JsonPrimitive(speedPercent),
                    "reverse" to JsonPrimitive(reverse),
                    "ripple" to JsonPrimitive(ripple),
                )
        ).toString()
    }
}

/** Returns null for missing/ambiguous target or invalid native/draft values; never invents a base. */
fun craftClipSpeedDraft(
    clipId: String,
    committedSpeed: Double?,
    committedReverse: Boolean?,
    rawDraft: String?,
    audioPartnerId: Long? = null,
): CraftClipSpeedDraft? {
    val id = clipId.toLongOrNull()?.takeIf { it >= 0 } ?: return null
    if (audioPartnerId != null && (audioPartnerId <= 0L || audioPartnerId == id)) return null
    val existing = if (rawDraft == null) JsonObject(emptyMap()) else parseCraftParameters(rawDraft) ?: return null
    if (rawDraft != null) {
        if (existing.keys != setOf("clips", "speed", "reverse", "ripple")) return null
        val clips = existing["clips"] as? JsonArray ?: return null
        val targets = clips.map { (it as? JsonPrimitive)?.takeUnless { value -> value.isString }?.longOrNull ?: return null }
        if (targets != listOfNotNull(id, audioPartnerId)) return null
    }
    fun boolean(key: String, fallback: Boolean): Boolean? {
        val value = existing[key] ?: return fallback
        val primitive = value as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        return primitive.booleanOrNull
    }
    val nativePercent = committedSpeed?.takeIf { it.isFinite() && it > 0 }?.times(100) ?: return null
    val percent =
        if (rawDraft == null) nativePercent
        else (existing["speed"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: return null
    if (!percent.isFinite() || percent < CRAFT_MIN_QUICK_SPEED || percent > CRAFT_MAX_QUICK_SPEED) return null
    val reversed = boolean("reverse", committedReverse ?: return null) ?: return null
    val ripple = boolean("ripple", false) ?: return null
    if (ripple) return null
    return CraftClipSpeedDraft(id, percent.toFloat(), reversed, ripple, existing, audioPartnerId)
}

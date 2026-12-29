package dev.hearth.feature.craft

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One reviewed move. Both positions are absolute FilmCraft indices, including hidden intrinsics. */
data class CraftVideoEffectReorder(
    val projectId: String,
    val sequenceId: String,
    val context: CraftVideoEffectStackContext,
    val time: Long,
    val from: Int,
    val to: Int,
) : CraftAction {
    private fun effectKey(index: Int): String? {
        val row = context.effects.getOrNull(index) as? JsonObject ?: return null
        val enabled = row["enabled"] as? JsonPrimitive ?: return null
        if (enabled.isString || enabled.booleanOrNull == null) return null
        return (row["effect"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?.takeIf { it in craftRemovableVideoEffects }
    }

    internal fun available(state: CraftWorkspaceState): Boolean {
        if (state.photo || projectId.isBlank() || state.projectId != projectId ||
            state.activeVideoSequenceId != sequenceId || state.videoEffectStackContext != context ||
            state.time != time || context.revision.toULongOrNull() == null ||
            state.busy || state.playing || state.previewBusy || !state.timelineSeekReady ||
            state.exportActive || state.gainAuditionActive || state.draftCount != 0 ||
            state.stagedTools.isNotEmpty() || state.videoParameterDrafts.isNotEmpty() ||
            state.videoGradeDraft != null || state.videoCropDraft != null || state.videoTitleDraft != null
        ) return false
        if (sequenceId.toLongOrNull()?.let { it > 0 } != true || context.clipId.toLongOrNull()?.let { it > 0 } != true)
            return false
        if (context.effects.size !in 2..256 || from == to || to !in context.effects.indices ||
            !craftVideoEffectRemoveValid(context, state.revision, state.clips, time, from)
        ) return false
        // Never hop over a hidden fixed effect. Animated and disabled effects move intact.
        return (minOf(from, to)..maxOf(from, to)).all { effectKey(it) != null }
    }

    /** Recheck against the latest inspected stack before handing the operation to Rust. */
    fun parameters(state: CraftWorkspaceState): JsonObject? {
        if (!available(state)) return null
        return buildJsonObject {
            put("sequence", sequenceId.toLong())
            put("clip", context.clipId.toLong())
            put("from", from)
            put("to", to)
            put("fromEffect", effectKey(from))
            put("toEffect", effectKey(to))
        }
    }

    /** Project the proposed chip positions only. Rendering and document changes belong to FilmCraft. */
    internal fun displayIndex(nativeIndex: Int): Int = when {
        nativeIndex == from -> to
        from < to && nativeIndex in (from + 1)..to -> nativeIndex - 1
        from > to && nativeIndex in to until from -> nativeIndex + 1
        else -> nativeIndex
    }
}

internal fun craftVideoEffectReorder(state: CraftWorkspaceState, from: Int, to: Int): CraftVideoEffectReorder? {
    val context = state.videoEffectStackContext ?: return null
    val sequence = state.activeVideoSequenceId ?: return null
    return CraftVideoEffectReorder(state.projectId, sequence, context, state.time, from, to)
        .takeIf { it.available(state) }
}

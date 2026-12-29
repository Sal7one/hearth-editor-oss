package dev.hearth.core.automation

import kotlinx.serialization.json.*

internal val workshopCurves = mapOf(
    "slow_fast" to "Slow to fast",
    "fast_slow" to "Fast to slow",
    "pulse" to "Slow to fast to slow",
    "dip" to "Fast to slow to fast",
)

private const val MAX_EFFECTS = 256
private val effectKind = Regex("[a-z][a-z0-9_]{0,63}")

internal fun WorkshopCard.TimelineOp.validOperation() =
    target.validHandoffTarget() && when (kind) {
        "retime" -> curve in workshopCurves && strength != null && strength in 1..95 &&
            from == null && to == null && fromEffect == null && toEffect == null
        "reorder" -> curve == null && strength == null && from != null && to != null &&
            from in 0 until MAX_EFFECTS && to in 0 until MAX_EFFECTS && from != to &&
            fromEffect?.matches(effectKind) == true && toEffect?.matches(effectKind) == true
        else -> false
    }

/**
 * The model sees numbered editable rows. Fixed intrinsics keep their native slots and can
 * neither be addressed nor crossed. Compare the entire locally rebuilt card again on tap.
 */
internal class WorkshopTimelineOps private constructor(
    private val target: String,
    val curveEligible: Boolean,
    private val effects: List<Effect>,
) {
    private data class Effect(val index: Int, val kind: String, val label: String)

    val effectCount get() = effects.size
    val canReorder = effects.zipWithNext().any { (first, second) -> first.index + 1 == second.index }

    fun publicEffects() = buildJsonArray {
        effects.forEachIndexed { index, effect ->
            addJsonObject {
                put("position", index + 1)
                put("label", effect.label)
            }
        }
    }

    fun ramp(curve: String?, strength: Int?): WorkshopCard.TimelineOp? {
        if (!curveEligible || strength == null || strength !in 1..95) return null
        val name = workshopCurves[curve] ?: return null
        return WorkshopCard.TimelineOp("$name · $strength%", target, "retime", curve, strength)
    }

    fun move(from: Int?, to: Int?): WorkshopCard.TimelineOp? {
        if (from == null || to == null || from == to || from !in 1..effects.size || to !in 1..effects.size) return null
        val source = effects[from - 1]
        val destination = effects[to - 1]
        if (source.index - destination.index != from - to) return null
        return WorkshopCard.TimelineOp(
            "Move ${source.label} · $from → $to", target, "reorder",
            from = source.index, to = destination.index, fromEffect = source.kind, toEffect = destination.kind,
        )
    }

    fun matches(card: WorkshopCard.TimelineOp): Boolean {
        if (card.target != target) return false
        return when (card.kind) {
            "retime" -> ramp(card.curve, card.strength) == card
            "reorder" -> move(
                effects.indexOfFirst { it.index == card.from } + 1,
                effects.indexOfFirst { it.index == card.to } + 1,
            ) == card
            else -> false
        }
    }

    companion object {
        fun from(photo: Boolean, context: JsonObject): WorkshopTimelineOps? {
            if (photo) return null
            val handoff = WorkshopHandoff.from(false, context) ?: return null
            val snapshot = context["_tools"] as? JsonObject ?: return null
            if (snapshot["handoffTarget"] != JsonPrimitive(handoff.target)) return null
            val eligible = snapshot["curveEligible"] == JsonPrimitive(true)
            return WorkshopTimelineOps(handoff.target, eligible, readEffects(snapshot["effects"] as? JsonArray))
        }

        private fun readEffects(rows: JsonArray?): List<Effect> {
            if (rows == null || rows.size !in 2..MAX_EFFECTS) return emptyList()
            return rows.mapIndexedNotNull { index, value ->
                if (value is JsonNull) return@mapIndexedNotNull null
                val row = value as? JsonObject ?: return emptyList()
                if (row["movable"] == JsonPrimitive(false)) return@mapIndexedNotNull null
                val kind = (row["kind"] as? JsonPrimitive)?.takeIf { it.isString }
                    ?.content?.takeIf { it.matches(effectKind) } ?: return emptyList()
                val label = (row["label"] as? JsonPrimitive)?.takeIf { it.isString }
                    ?.content?.takeIf { it.isNotBlank() && it.length <= 72 && it.none(Char::isISOControl) }
                    ?: return emptyList()
                Effect(index, kind, label)
            }
        }
    }
}

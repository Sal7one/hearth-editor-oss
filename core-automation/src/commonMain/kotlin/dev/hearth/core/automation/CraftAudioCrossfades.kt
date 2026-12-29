package dev.hearth.core.automation

import kotlinx.serialization.json.*

/**
 * A FilmCraft audio transition is two-sided only at an exact shared cut. The renderer
 * draws on source audio outside the trim, returning silence when a handle is absent.
 * Offer centered fades with two handles and offset fades with one. Never move a clip.
 */
internal object CraftAudioCrossfades {
    data class Choice(val id: String, val label: String, val edit: CraftProposedEdit)

    const val TOOL = "audio_crossfade"
    private const val COMMAND = "sequence.applyAudioTransition"
    private const val LIMIT = Long.MAX_VALUE / 4
    private const val SECOND = 254_016_000_000L

    private fun JsonObject.number(key: String) = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }
    private fun JsonObject.ticks(key: String) = number(key)?.longOrNull?.takeIf { it in 0..LIMIT }

    private data class Source(val length: Long, val before: Long, val after: Long)

    private fun source(clip: JsonObject, root: JsonObject): Source? {
        if (clip["enabled"] != JsonPrimitive(true) || clip["reverse"] != JsonPrimitive(false) ||
            clip.number("speed")?.doubleOrNull != 1.0) return null
        val db = clip.number("gainDb")?.doubleOrNull ?: return null
        if (db !in -96.0..96.0 || db == -96.0) return null
        val id = clip.ticks("item")?.takeIf { it > 0 } ?: return null
        val length = clip.ticks("duration")?.takeIf { it > 0 } ?: return null
        val before = clip.ticks("sourceIn") ?: return null
        val out = clip.ticks("sourceOut")?.takeIf { it == before + length } ?: return null
        var total: Long? = null
        fun visit(bin: JsonObject, depth: Int): Boolean {
            if (depth > 32) return false
            for (value in bin["children"] as? JsonArray ?: return false) {
                val row = value as? JsonObject ?: return false
                if ("item" !in row) {
                    if (!visit(row, depth + 1)) return false
                } else if (row.ticks("item") == id) {
                    if (total != null || (row["type"] != JsonPrimitive("Movie") &&
                            row["type"] != JsonPrimitive("Audio"))) return false
                    total = row.ticks("duration")?.takeIf { it >= out } ?: return false
                }
            }
            return true
        }
        if (!visit(root, 0)) return null
        return Source(length, before, (total ?: return null) - out)
    }

    /** Input lane is already checked for ordering, overlap, unique clip IDs and valid spans. */
    fun choices(
        root: JsonObject?, lane: List<JsonObject>, selected: Int, target: CraftAudioTarget,
        frame: Long, occupied: List<LongRange>,
    ): List<Choice> {
        if (root == null || frame !in 1..SECOND || SECOND.toDouble() / frame > 240 ||
            target.gainDb == -96.0 || target.start % frame != 0L || target.end % frame != 0L) return emptyList()
        val result = mutableListOf<Choice>()
        fun offer(incoming: Boolean) {
            val index = if (incoming) selected else selected + 1
            val left = lane.getOrNull(index - 1) ?: return
            val right = lane.getOrNull(index) ?: return
            val cut = if (incoming) target.start else target.end
            if (right.ticks("start") != cut ||
                (left.ticks("start") ?: return) + (left.ticks("duration") ?: return) != cut) return
            val a = source(left, root) ?: return
            val b = source(right, root) ?: return
            if (a.length % frame != 0L || b.length % frame != 0L) return
            var before = minOf(a.length, b.before)
            var after = minOf(b.length, a.after)
            for (busy in occupied) {
                when {
                    // An end-aligned transition still owns this cut even though its range is half-open.
                    busy.last + 1 < cut -> before = minOf(before, cut - busy.last - 1)
                    busy.first > cut -> after = minOf(after, busy.first - cut)
                    else -> return
                }
            }
            val beforeFrames = before / frame
            val afterFrames = after / frame
            val limit = minOf(120L, 10L * SECOND / frame, minOf(a.length, b.length) / frame)
            val edge = if (incoming) "in" else "out"
            val location = if (incoming) "from previous clip" else "to next clip"
            for ((style, ticks) in listOf("quick" to SECOND / 4, "gentle" to SECOND)) {
                val desired = ((ticks + frame / 2) / frame).coerceAtLeast(2)
                val frames = minOf(desired, limit, maxOf(2 * minOf(beforeFrames, afterFrames), beforeFrames, afterFrames))
                if (frames < 2) continue
                // An even length gives a centered transition an exact number of frames per side.
                val align = when {
                    minOf(beforeFrames, afterFrames) >= frames / 2 -> "center"
                    afterFrames >= frames -> "start"
                    else -> "end"
                }
                val count = if (align == "center") frames / 2 * 2 else frames
                val params = buildJsonObject {
                    put("clip", target.clipId)
                    put("edge", edge)
                    put("align", align)
                    put("effect", "constant_power")
                    put("frames", count)
                }
                if (result.any { it.edit.parameters == params }) continue
                val name = if (style == "quick") "Quick" else "Gentle"
                val label = "$name audio crossfade $location · $count frames"
                result += Choice("${style}_$edge", label,
                    CraftProposedEdit(COMMAND, params, "${target.lane} · $label"))
            }
        }
        offer(true)
        offer(false)
        return result
    }

    fun tool(choices: List<Choice>): CraftAgentTool? {
        val options = choices.map { CraftAgentOption(it.id, it.label, listOf(it.edit)) }
        val only = options.singleOrNull()
        if (options.isEmpty()) return null
        return CraftAgentTool(TOOL, "video",
            only?.description ?: "Crossfade neighboring sound clips with a constant-power blend at their shared cut",
            setOf(COMMAND), if (only != null) null else CraftAgentParameter.Choice("Which audio crossfade?", options),
            edits = only?.edits.orEmpty(), span = "never", standalone = true)
    }
}

package dev.hearth.core.automation

import kotlin.math.floor
import kotlin.math.min
import kotlinx.serialization.json.*

/** A named alternative of a tool, with the exact edits it stands for. */
class CraftAgentOption(val id: String, val description: String, val edits: List<CraftProposedEdit>)

/** One ordered level of an amount. The model's answer interpolates between neighbouring values. */
class CraftAgentLevel(val description: String, val value: Double)

/** The one setting a decision model chooses for a tool. */
sealed interface CraftAgentParameter {
    val question: String

    class Choice(override val question: String, val options: List<CraftAgentOption>) : CraftAgentParameter

    class Amount(
        override val question: String,
        val levels: List<CraftAgentLevel>,
        /** "seconds" when the value is a length of time: a length stated in the request is then used as it stands. */
        val unit: String? = null,
        /** Builds the edits for a value between the first and last level; empty means no visible change. */
        val edits: (Double) -> List<CraftProposedEdit>,
    ) : CraftAgentParameter
}

/**
 * One kind of edit a model may add to a plan. The app builds these from the live engine
 * catalog, so a tool exists only while its native command is enabled, journaled and previewable.
 */
class CraftAgentTool(
    val id: String,
    val group: String,
    /** What the model reads. */
    val description: String,
    val commandIds: Set<String>,
    val parameter: CraftAgentParameter? = null,
    /** The edits of a tool that has no parameter. */
    val edits: List<CraftProposedEdit> = emptyList(),
    /** Tools of one family are different ways to do the same job; a plan takes one of them. */
    val family: String = id,
    /** A whole request by itself, such as "fix it automatically"; only offered as the first edit. */
    val standalone: Boolean = false,
    /** Asked when the tool can act in more than one place, such as "Which clip does the request name?". */
    val targetQuestion: String? = null,
    /** The places, each holding this tool bound to it. Their parameters must have this tool's shape. */
    val targets: List<CraftAgentTarget> = emptyList(),
    /**
     * How the tool relates to a stretch of time named in the request: "also" when it can act on
     * one, "only" when it exists just for that, "never" when a stretch tool does its job.
     */
    val span: String? = null,
    /** This tool bound to a stretch of time; null when the stretch is empty in this document. */
    val ranged: ((CraftAgentSpan) -> CraftAgentTool?)? = null,
    /**
     * The tool shows words from the request, given there in quotes. The native planner reads them;
     * its edits carry the placeholder [TEXT] wherever the words go.
     */
    val text: Boolean = false,
)

/**
 * A stretch of time read from the request's own words, in seconds from the start. A null [end]
 * runs to the end; [last] means the final seconds instead; with [fraction] start and end are
 * shares of the whole length.
 */
class CraftAgentSpan(
    val start: Double,
    val end: Double?,
    val last: Double?,
    val fraction: Boolean,
    internal val absoluteTicks: Pair<Long, Long>? = null,
)

/** One place a tool can act, such as one clip or every clip. */
class CraftAgentTarget(val id: String, val description: String, val tool: CraftAgentTool)

/** A kind of edit. With many tools the planner routes to a kind before it picks a tool. */
class CraftAgentGroup(val id: String, val description: String)

class CraftAgentStep(
    val toolId: String,
    val label: String,
    val probability: Double,
    /** False for an edit the model rated but would not add itself; it is offered switched off. */
    val confident: Boolean,
    /** The engine commands of this step alone, so a review can switch whole steps on and off. */
    val edits: List<CraftProposedEdit> = emptyList(),
)

class CraftAgentPlan(
    /** Null when the model kept the document unchanged or every chosen amount was negligible. */
    val candidate: CraftCandidate?,
    val steps: List<CraftAgentStep>,
    /** Indices into the candidate's edits that belong to confident steps. */
    val enabledEdits: Set<Int>,
    val passes: Int,
    val elapsedMs: Long,
    /** Parts of the request that led to no step, said plainly so nothing is dropped in silence. */
    val notes: List<String> = emptyList(),
) {
    val planned: Int get() = steps.count { it.confident }
    val suggested: Int get() = steps.count { !it.confident }
}

/**
 * The tools offered for one request. Only ids, descriptions and questions cross to the model;
 * the edits stay here and are looked up again from the model's answer, so a model can combine
 * and tune what is offered but cannot invent a command or a parameter.
 */
class CraftAgentToolbox(
    groups: List<CraftAgentGroup>,
    tools: List<CraftAgentTool>,
    internal val registry: List<CraftRegistryChoice> = emptyList(),
) {
    /** In the order their edits are applied, whatever order the model names them in. */
    val tools: List<CraftAgentTool> = tools.toList()
    private val groups = groups.filter { group -> tools.any { it.group == group.id } }
    val policy = CraftAutomationPolicy(tools.flatMap { it.commandIds }.toSet() + registry.flatMap { it.commandIds })

    init {
        require(this.tools.isNotEmpty() && this.tools.size <= MAX_TOOLS) { "Offer 1 to $MAX_TOOLS tools" }
        require(this.tools.map { it.id }.distinct().size == this.tools.size) { "Duplicate tool" }
    }

    /** The native planner's request; its shape is documented beside `Session::plan`. */
    fun planRequest(
        instruction: String,
        state: JsonObject,
        maxSteps: Int = 4,
        /** Plan each part of the request on its own; measured far better for several edits at once. */
        byPart: Boolean = false,
    ): JsonObject = buildJsonObject {
        put("instruction", instruction)
        put("state", state)
        put("maxSteps", maxSteps)
        if (byPart) put("clauses", true)
        // A router question over kinds keeps every prompt short once the list is long.
        val grouped = tools.size > FLAT_LIMIT && groups.size >= 2
        if (grouped) putJsonArray("groups") {
            groups.forEach { group -> addJsonObject { put("id", group.id); put("description", group.description) } }
        }
        putJsonArray("tools") {
            tools.forEach { tool ->
                addJsonObject {
                    put("id", tool.id)
                    put("description", tool.description)
                    if (grouped) put("group", tool.group)
                    if (tool.family != tool.id) put("family", tool.family)
                    if (tool.standalone) put("standalone", true)
                    if (tool.span != null) put("span", tool.span)
                    if (tool.text) put("text", true)
                    if (tool.targetQuestion != null && tool.targets.size >= 2) putJsonObject("target") {
                        put("question", tool.targetQuestion)
                        putJsonObject("criteria") { tool.targets.forEach { put(it.id, it.description) } }
                    }
                    when (val parameter = tool.parameter) {
                        is CraftAgentParameter.Choice -> putJsonObject("parameter") {
                            put("type", "choice")
                            put("question", parameter.question)
                            putJsonObject("criteria") { parameter.options.forEach { put(it.id, it.description) } }
                        }
                        is CraftAgentParameter.Amount -> putJsonObject("parameter") {
                            put("type", "score")
                            put("question", parameter.question)
                            putJsonArray("criteria") { parameter.levels.forEach { add(it.description) } }
                            if (parameter.unit != null) put("unit", parameter.unit)
                        }
                        null -> Unit
                    }
                }
            }
        }
    }

    /** Turns the planner's answer into one reviewable candidate. Unknown tools or options are errors. */
    fun compose(raw: String): CraftAgentPlan {
        require(raw.encodeToByteArray().size <= 262_144) { "Plan response is too large" }
        val root = Json.parseToJsonElement(raw) as? JsonObject ?: error("Invalid plan response")
        val listed = root["steps"] as? JsonArray ?: error("Missing plan steps")
        require(listed.size <= 8) { "Plan has too many steps" }
        val chosen = LinkedHashMap<String, Pair<CraftAgentStep, List<CraftProposedEdit>>>()
        val notes = mutableListOf<String>()
        for (item in listed) {
            val step = item as? JsonObject ?: error("Invalid plan step")
            val toolId = (step["tool"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: error("Invalid plan step")
            val offered = tools.firstOrNull { it.id == toolId } ?: error("The model chose an edit that was not offered")
            // A stretch of time named in the request comes back as numbers read from its words.
            val stretch = (step["span"] as? JsonObject)?.let { span ->
                fun number(key: String) = (span[key] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.takeIf { it.isFinite() && it >= 0 }
                CraftAgentSpan(number("start") ?: 0.0, number("end"), number("last"),
                    (span["fraction"] as? JsonPrimitive)?.booleanOrNull == true)
            }
            if (stretch != null) {
                val bound = offered.ranged?.invoke(stretch)
                if (bound == null) {
                    notes += "${offered.description}: that part of the video is empty or too short."
                    continue
                }
                val probability = (step["probability"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: 0.0
                val confident = (step["confident"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: true
                val edits = withText(editsOf(bound, step), step) ?: continue
                if (edits.isEmpty()) continue
                val key = "$toolId@${step["span"]}"
                if (key in chosen) continue
                chosen[key] = CraftAgentStep(toolId, labelOf(bound, edits), probability, confident, edits) to edits
                continue
            }
            // A tool with places is looked up again as the same tool bound to the chosen place.
            val place = when {
                offered.targets.isEmpty() -> null
                offered.targets.size == 1 -> offered.targets.single()
                else -> {
                    val answer = step["target"] as? JsonObject ?: error("Missing plan target")
                    val id = (answer["choice"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                    offered.targets.firstOrNull { it.id == id } ?: error("The model chose a place that was not offered")
                }
            }
            val tool = place?.tool ?: offered
            val key = if (place == null) toolId else "$toolId@${place.id}"
            require(key !in chosen) { "The model chose the same edit twice" }
            val probability = (step["probability"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
                ?.takeIf { it.isFinite() && it in 0.0..1.0 } ?: error("Invalid plan probability")
            val confident = (step["confident"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: true
            val edits = withText(editsOf(tool, step), step) ?: continue
            // An amount the model could not place either way changes nothing worth reviewing; a
            // chosen option with no edits means the document already is that way, which is said.
            if (edits.isEmpty()) {
                val chosenOption = (tool.parameter as? CraftAgentParameter.Choice)?.options?.firstOrNull {
                    it.id == ((step["parameter"] as? JsonObject)?.get("choice") as? JsonPrimitive)?.content
                }
                if (chosenOption != null) notes += "${tool.description}: nothing to change, it already is ${chosenOption.description}."
                continue
            }
            chosen[key] = CraftAgentStep(toolId, labelOf(tool, edits), probability, confident, edits) to edits
        }
        // Say which parts of the request led to nothing, and why when it is known.
        (root["parts"] as? JsonArray)?.forEach { item ->
            val part = item as? JsonObject ?: return@forEach
            val text = (part["text"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.take(80) ?: return@forEach
            val named = (part["tool"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            if ((part["unsupported"] as? JsonPrimitive)?.booleanOrNull == true) {
                val what = tools.firstOrNull { it.id == named }?.description ?: "that edit"
                notes += "Not possible yet on only part of the video: $what (“$text”)."
            }
        }
        val ordered = tools.flatMap { tool -> chosen.values.filter { it.first.toolId == tool.id } }
        val edits = ordered.flatMap { it.second }
        val enabled = mutableSetOf<Int>()
        var offset = 0
        for ((step, stepEdits) in ordered) {
            if (step.confident) enabled += offset until offset + stepEdits.size
            offset += stepEdits.size
        }
        // The title names what Apply will do as offered: the steps that start switched on.
        val named = ordered.filter { it.first.confident }.ifEmpty { ordered }
        val candidate = if (edits.isEmpty()) null else CraftCandidate(
            PLAN_ID,
            bounded(named.joinToString(", then ") { it.first.label }),
            edits,
        )
        return CraftAgentPlan(
            candidate,
            ordered.map { it.first },
            enabled,
            (root["passes"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: 0,
            (root["elapsedMs"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toLong() ?: 0L,
            notes.toList(),
        )
    }

    /** The edits a step stands for: the tool's own, or built from the option or amount in the answer. */
    private fun editsOf(tool: CraftAgentTool, step: JsonObject): List<CraftProposedEdit> =
        when (val parameter = tool.parameter) {
            null -> tool.edits
            is CraftAgentParameter.Choice -> {
                val answer = step["parameter"] as? JsonObject ?: error("Missing plan parameter")
                val choice = (answer["choice"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                parameter.options.firstOrNull { it.id == choice }?.edits
                    ?: error("The model chose an option that was not offered")
            }
            is CraftAgentParameter.Amount -> {
                val answer = step["parameter"] as? JsonObject ?: error("Missing plan parameter")
                val exact = (answer["value"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
                    ?.takeIf { (answer["type"] as? JsonPrimitive)?.content == "exact" && it.isFinite() && it > 0 }
                if (exact != null && parameter.unit != null) parameter.edits(exact)
                else {
                    val score = (answer["score"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
                        ?.takeIf { it.isFinite() } ?: error("Invalid plan amount")
                    parameter.edits(amount(parameter.levels, score, answer["probabilities"] as? JsonObject))
                }
            }
        }

    /**
     * Puts the request's quoted words where an edit carries [TEXT]. Null when the edits need words
     * and the step has none, or they are not plain text of at most 200 characters.
     */
    internal fun withText(edits: List<CraftProposedEdit>, step: JsonObject): List<CraftProposedEdit>? {
        fun uses(element: JsonElement): Boolean = when (element) {
            is JsonPrimitive -> element.isString && element.content == TEXT
            is JsonArray -> element.any(::uses)
            is JsonObject -> element.values.any(::uses)
        }
        if (edits.none { uses(it.parameters) }) return edits
        val words = (step["text"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
            ?.takeIf { it.isNotEmpty() && it.length <= 200 && it.none { c -> c.code < 32 || c.code == 127 } } ?: return null
        fun put(element: JsonElement): JsonElement = when (element) {
            is JsonPrimitive -> if (element.isString && element.content == TEXT) JsonPrimitive(words) else element
            is JsonArray -> JsonArray(element.map(::put))
            is JsonObject -> JsonObject(element.mapValues { put(it.value) })
        }
        return edits.map { it.copy(parameters = put(it.parameters) as JsonObject, label = it.label?.replace(TEXT, words)) }
    }

    private fun labelOf(tool: CraftAgentTool, edits: List<CraftProposedEdit>): String =
        edits.filterNot { it.shared }.ifEmpty { edits }.mapNotNull { it.label }.distinct()
            .joinToString(" + ").ifBlank { tool.description }

    companion object {
        const val PLAN_ID = "plan.model"
        /** Where a text tool's edits take the request's quoted words. */
        const val TEXT = "\u0000text"
        private const val MAX_TOOLS = 96
        // Measured with the real model on 31 photo tools: one flat question per round found the
        // right edits more often than routing through groups first, at fewer passes.
        private const val FLAT_LIMIT = 48

        /** A candidate description may hold 384 UTF-8 bytes; engine labels are not always ASCII. */
        private fun bounded(text: String): String {
            var out = text
            while (out.encodeToByteArray().size > 320) out = out.dropLast(8)
            return out.ifBlank { "Model plan" }
        }

        /**
         * The value for a score answer. On a two-sided scale such as darker to brighter the
         * expected level mixes both directions and shrinks towards the middle, so the direction
         * is decided by where most of the probability lies and the level is taken on that side.
         */
        private fun amount(levels: List<CraftAgentLevel>, score: Double, probabilities: JsonObject?): Double {
            val pivot = levels.indexOfFirst { it.value > 0 }
            val twoSided = pivot > 0 && levels.first().value < 0
            val weights = probabilities?.let { map ->
                levels.indices.map { index ->
                    (map[index.toString()] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
                        ?.takeIf { it.isFinite() && it >= 0.0 }
                }
            }
            if (weights == null || weights.any { it == null }) return interpolate(levels, score)
            val known = weights.map { it ?: 0.0 }
            if (!twoSided) {
                // The expected level drifts towards a long tail: "half a second" came out as 0.8 s.
                // Stay with the most likely level and only lean towards its two neighbours.
                val peak = known.indices.maxByOrNull { known[it] } ?: return interpolate(levels, score)
                val near = (peak - 1).coerceAtLeast(0)..(peak + 1).coerceAtMost(levels.size - 1)
                val weight = near.sumOf { known[it] }
                return if (weight <= 0.0) interpolate(levels, score) else interpolate(levels, near.sumOf { it * known[it] } / weight)
            }
            val side = if (known.drop(pivot).sum() >= known.take(pivot).sum()) pivot until levels.size else 0 until pivot
            val mass = side.sumOf { known[it] }
            if (mass <= 0.0) return interpolate(levels, score)
            return interpolate(levels, side.sumOf { it * known[it] } / mass)
        }

        private fun interpolate(levels: List<CraftAgentLevel>, score: Double): Double {
            val position = score.coerceIn(0.0, (levels.size - 1).toDouble())
            val low = floor(position).toInt()
            val high = min(low + 1, levels.size - 1)
            return levels[low].value + (levels[high].value - levels[low].value) * (position - low)
        }
    }
}

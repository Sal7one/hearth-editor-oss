package dev.hearth.core.automation

import dev.hearth.core.model.*
import kotlinx.serialization.json.*

/** Information is safe to send back to the provider. A proposed card stays in the local session. */
internal data class WorkshopToolResult(val output: JsonObject, val card: WorkshopCard? = null)

/** A per-turn snapshot. No broad filesystem, networking, arbitrary commands or write access. */
internal class WorkshopToolset(private val photo: Boolean, context: JsonObject) {
    private val snapshot = context["_tools"] as? JsonObject
    private val catalog = snapshot?.get("catalog") as? JsonObject
    private val timeline = WorkshopTimelineOps.from(photo, context)
    private val project = buildJsonObject {
        publicWorkshopContext(context).forEach { (key, value) -> put(key, value) }
        if (timeline?.canReorder == true) put("effects", timeline.publicEffects())
    }
    private val handoff = WorkshopHandoff.from(photo, context)
    private val clips = (project["clips"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
    private val choices = (snapshot?.get("choices") as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
    private val allowed = (snapshot?.get("recipes") as? JsonArray)?.map { it.jsonPrimitive.content }?.toSet()
    private val recipes = WorkshopSystemPrompt.tools(photo).filter { allowed == null || it.wireId in allowed }
    private fun options(tool: CraftRecipeTool): List<String> {
        val actual = (snapshot?.get("options") as? JsonObject)?.get(tool.wireId) as? JsonArray ?: return tool.options
        return tool.options.filter { JsonPrimitive(it) in actual }
    }

    private fun available(step: CraftRecipeStep) =
        step.tool in recipes && (step.option == null || step.option in options(step.tool))

    private val starters = CraftStarterTemplate.entries.filter { it.recipe.steps.all(::available) }

    private val ui = WorkshopSystemPrompt.tool(photo).getValue("function").jsonObject
    private val fields = ui.getValue("parameters").jsonObject.getValue("properties").jsonObject
        .getValue("data").jsonObject.getValue("properties").jsonObject
    private val recipe = parameters(fields.filterKeys { it in setOf("title", "steps") }, "title", "steps")

    val descriptors = buildJsonArray {
        fun tool(name: String, description: String, schema: JsonObject = parameters(emptyMap())) {
            addJsonObject {
                put("name", name)
                put("description", description)
                put("inputSchema", schema)
            }
        }
        tool("inspect_project", "Check canvas, selection, playhead and editable ranges. No pixels or file names.")
        if (!catalog.isNullOrEmpty()) {
            tool("find_editor_tools", "Read-only search of All tools, including utilities and unavailable items. For edits use list_presets or list_edits. Search results cannot be executed.",
                parameters(mapOf("query" to string(80), "offset" to buildJsonObject {
                    put("type", "integer")
                    put("minimum", 0)
                }), "query"))
        }
        if (timeline?.curveEligible == true) {
            tool(
                "continuous_speed_ramp",
                "Preview a smooth speed ramp on the selected clip in an editable copy. The duration stays the same.",
                parameters(
                    mapOf(
                        "curve" to buildJsonObject {
                            put("type", "string")
                            putJsonArray("enum") { workshopCurves.keys.forEach { add(it) } }
                            put("description", workshopCurves.entries.joinToString { (id, name) -> "$id = $name" })
                        },
                        "strength" to buildJsonObject {
                            put("type", "integer")
                            put("minimum", 1)
                            put("maximum", 95)
                            put("default", 75)
                            put("description", "Speed variation in percent. 50 gives a range of 0.5× to 1.5×.")
                        },
                    ),
                    "curve",
                ),
            )
        }
        if (timeline?.canReorder == true) {
            val position = buildJsonObject {
                put("type", "integer")
                put("minimum", 1)
                put("maximum", timeline.effectCount)
            }
            tool(
                "reorder_effect",
                "Preview moving an existing effect in an editable copy. Use the 1-based positions in inspect_project.effects. " +
                    "Move from the original position to the final position. Other effects retain their relative order.",
                parameters(mapOf("from" to position, "to" to position), "from", "to"),
            )
        }
        handoff?.let { live ->
            live.duration?.let { duration ->
                tool(
                    "review_playback",
                    "Offer to jump to an absolute sequence time. Use play=true to play from there or false to pause there. Requires approval. May follow one requested edit in the same response.",
                    parameters(
                        mapOf(
                            "seconds" to buildJsonObject {
                                put("type", "number")
                                put("minimum", 0)
                                put("exclusiveMaximum", duration)
                            },
                            "play" to buildJsonObject { put("type", "boolean") },
                        ),
                        "seconds", "play",
                    ),
                )
            }
            val formats = workshopExportOptions(photo)
            tool(
                "prepare_export",
                "Offer export settings for the committed project. The user reviews format and chooses a destination. No file is written. May follow one requested edit in the same response.",
                parameters(
                    mapOf("format" to buildJsonObject {
                        put("type", "string")
                        putJsonArray("enum") { formats.keys.forEach { add(it) } }
                        put("description", formats.entries.joinToString { (id, label) -> "$id = $label" })
                    }),
                    "format",
                ),
            )
        }
        if (!photo && clips.isNotEmpty() && project["pendingReview"] != JsonPrimitive(true)) {
            tool("select_clip", "Focus one clip for this request. Use only when the person identifies a different clip or sound track. Once, alone or with discovery only. Uses the refs in inspect_project.",
                parameters(mapOf("ref" to string(20)), "ref"))
        }
        tool("list_edits", "List compatible recipe settings, live edit groups and counts for this selection.")
        tool("list_templates", "Find usable built-in templates and their steps.")
        tool("preview_template", "Offer a template for review using an ID from list_templates.",
            parameters(mapOf("id" to string(80), "title" to string(100)), "id", "title"))
        tool("check_recipe", "Validate settings, order, compatibility and timing before proposing a recipe.", recipe)
        tool("preview_recipe", "Offer one editable recipe for local preview. Use for standard edits.", recipe)
        if (choices.isNotEmpty()) {
            tool("list_presets", "Find live edits and controls for preview_native. Filter by group or keywords. Use next_offset for more.",
                parameters(mapOf("group" to string(50), "query" to string(80), "offset" to buildJsonObject {
                    put("type", "integer"); put("minimum", 0)
                })))
            tool("preview_native", "Offer live edits by ID. Optional settings must match listed controls. Supply text only when required. Use standalone choices alone.",
                parameters(mapOf("title" to string(100), "choices" to buildJsonObject {
                    put("type", "array"); put("minItems", 1); put("maxItems", 4)
                    put("items", parameters(mapOf(
                        "id" to string(124), "text" to string(100),
                        "settings" to buildJsonObject {
                            put("type", "object")
                            put("description", "Use only controls returned by list_presets. Points are [x,y] in pixels. Omit to use the preset.")
                            put("minProperties", 1)
                            put("maxProperties", 24)
                            putJsonObject("additionalProperties") {
                                putJsonArray("anyOf") {
                                    addJsonObject { put("type", "number") }
                                    addJsonObject { put("type", "boolean") }
                                    add(string(64))
                                    add(pointControl)
                                }
                            }
                        }
                    ), "id"))
                }), "title", "choices"))
        }
        tool(WorkshopCards.TOOL, "Offer a choice menu, starters or a specialized editing card.",
            ui.getValue("parameters").jsonObject)
    }

    fun execute(name: String, arguments: JsonObject): WorkshopToolResult {
        val schema = descriptors.singleOrNull { it.jsonObject["name"] == JsonPrimitive(name) }
            ?.jsonObject?.get("inputSchema")?.jsonObject ?: return errorResult("Unknown or unavailable tool. Call list_edits.")
        val required = schema.getValue("required").jsonArray.map { it.jsonPrimitive.content }
        if (!arguments.keys.containsAll(required) || !schema.getValue("properties").jsonObject.keys.containsAll(arguments.keys))
            return errorResult("Use only the declared fields. Required fields: ${required.joinToString()}.")
        val title = arguments.word("title", 100)
        return when (name) {
            "inspect_project" -> WorkshopToolResult(project)
            "continuous_speed_ramp" -> {
                val curve = (arguments["curve"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                val strength = if ("strength" in arguments) arguments.integer("strength") else 75
                val card = timeline?.ramp(curve, strength)
                    ?: return errorResult("Use one listed curve and a whole strength percent from 1 to 95.")
                offer(card)
            }
            "reorder_effect" -> {
                val card = timeline?.move(arguments.integer("from"), arguments.integer("to"))
                    ?: return errorResult("Use two distinct 1-based positions in inspect_project.effects without crossing a fixed effect.")
                offer(card)
            }
            "review_playback" -> {
                val duration = handoff?.duration ?: return errorResult("Open a video timeline first.")
                val seconds = (arguments["seconds"] as? JsonPrimitive)?.takeUnless { it.isString }
                    ?.doubleOrNull?.takeIf { WorkshopCards.validRange(it, duration) }
                    ?: return errorResult("Use an absolute sequence time from zero to before $duration seconds.")
                val play = (arguments["play"] as? JsonPrimitive)?.takeUnless { it.isString }
                    ?.booleanOrNull ?: return errorResult("Use true to play or false to pause.")
                val time = seconds.toString().removeSuffix(".0")
                val label = if (play) "Play from ${time}s" else "Seek to ${time}s"
                offer(WorkshopCard.Playback(label, handoff.target, seconds, play))
            }
            "prepare_export" -> {
                val live = handoff ?: return errorResult("Finish reviewing your edits first.")
                val format = (arguments["format"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                    ?: return errorResult("Choose a listed export format.")
                val label = workshopExportOptions(photo)[format]
                    ?: return errorResult("Choose a listed export format.")
                offer(WorkshopCard.Export("Review export · $label", live.target, photo, format))
            }
            "select_clip" -> {
                val ref = arguments.word("ref", 20)
                if (ref == null || clips.none { it.word("ref", 20) == ref && it["editable"] == JsonPrimitive(true) })
                    return errorResult("Use an editable clip ref from inspect_project.")
                information { put("requested_clip", ref) }
            }
            "list_edits" -> information {
                putJsonArray("recipes") {
                    recipes.forEach { tool ->
                        addJsonObject {
                            put("tool", tool.wireId)
                            tool.amountRange?.let { put("min", it.start); put("max", it.endInclusive) }
                            if (tool.options.isNotEmpty()) putJsonArray("options") { options(tool).forEach { add(it) } }
                            if (tool == CraftRecipeTool.PHOTO_TEXT || tool == CraftRecipeTool.VIDEO_TITLE)
                                put("requires_text", true)
                        }
                    }
                }
                putJsonObject("groups") {
                    choices.groupingBy { it.getValue("group").jsonPrimitive.content }.eachCount().forEach { (group, n) -> put(group, n) }
                }
            }
            "list_templates" -> information {
                putJsonArray("templates") {
                    starters.forEach { starter ->
                        addJsonObject {
                            put("id", starter.id)
                            putJsonArray("tools") { starter.recipe.steps.forEach { add(it.tool.wireId) } }
                        }
                    }
                }
            }
            "find_editor_tools" -> searchCatalog(arguments)
            "list_presets" -> presets(arguments)
            "preview_native" -> nativeOffer(arguments)
            "preview_template" -> {
                val starter = starters.singleOrNull { it.id == arguments.word("id", 80) }
                if (starter == null || title == null) return errorResult("Use a title and an ID from list_templates.")
                offer(WorkshopCard.Workflow(title, photo, starter.recipe))
            }
            else -> {
                val card = if (name == WorkshopCards.TOOL) WorkshopCards.readCard(arguments, photo)
                else WorkshopCards.readCard(buildJsonObject {
                    put("template", "edit_workflow"); put("data", arguments)
                }, photo)
                if (card == null) return errorResult("Invalid edit. Check list_edits. Use distinct tools, exact option IDs, valid nonzero amounts, one-line titles and increasing ranges. Put format last.")
                if (card is WorkshopCard.Workflow) {
                    val steps = card.recipe?.steps ?: return errorResult("Supply recipe steps.")
                    val missing = steps.filterNot(::available).map { it.tool.wireId }
                    if (missing.isNotEmpty()) return errorResult("Unavailable on this selection: ${missing.joinToString()}. Call list_edits.")
                    val duration = project["selectedDurationSeconds"]?.jsonPrimitive?.doubleOrNull
                    if (duration != null && steps.any { step ->
                        val range = step.range ?: return@any false
                        range.from.toDouble() / CraftRecipeTime.TICKS_PER_SECOND >= duration ||
                            (range.to ?: 0L).toDouble() / CraftRecipeTime.TICKS_PER_SECOND > duration
                    }) return errorResult("Keep each range inside the selected clip ($duration seconds).")
                }
                if (card is WorkshopCard.Timeline) {
                    val requiredTool = if (card.look.film == null) card.look.wireId else "film_look"
                    if (recipes.none { it.wireId == requiredTool })
                        return errorResult("Select a compatible picture clip before previewing this look.")
                }
                if (card is WorkshopCard.Choices && card.starterIds.any { id -> starters.none { it.id == id } })
                    return errorResult("Select compatible IDs from list_templates.")
                if (card is WorkshopCard.Request || card is WorkshopCard.Photo)
                    return errorResult("Use preview_recipe to describe this edit.")
                if (name == "check_recipe") information { put("valid", true); put("requires_native_preview", true) }
                else offer(card)
            }
        }
    }

    private fun searchCatalog(args: JsonObject): WorkshopToolResult {
        val terms = args.word("query", 80)?.lowercase()?.split(Regex("[^a-z0-9]+"))
            ?.filter(String::isNotEmpty).orEmpty()
        val offset = if ("offset" in args) args.integer("offset") else 0
        val index = catalog ?: return errorResult("No catalog available.")
        if (terms.isEmpty() || offset == null || offset !in 0..index.size) return errorResult("Check the search and offset.")
        val safeId = Regex("[a-zA-Z0-9_.-]{1,124}")
        val matches = index.keys.asSequence().filter { id ->
            safeId.matches(id) && index.integer(id) in 0..3 && terms.all { id.contains(it, ignoreCase = true) }
        }.sortedWith(compareByDescending<String> { (index.integer(it)!! and 1) != 0 }.thenBy { it }).toList()
        val page = matches.drop(offset).take(24)
        return information {
            put("engine", if (photo) "PhotoCraft" else "FilmCraft")
            put("total", matches.size)
            put("usage", "All tools search only. Some results require Show unavailable or utilities. Use list_presets to check AI support.")
            putJsonArray("results") {
                page.forEach { id ->
                    val flags = index.integer(id)!!
                    addJsonObject {
                        put("search", id)
                        put("enabled", (flags and 1) != 0)
                        put("engine_previewable", (flags and 2) != 0)
                    }
                }
            }
            if (offset + page.size < matches.size) put("next_offset", offset + page.size)
        }
    }

    private fun presets(args: JsonObject): WorkshopToolResult {
        val group = args.word("group", 50)
        val query = args.word("query", 80)
        val offset = if ("offset" !in args) 0 else
            (args["offset"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
        if (offset == null || offset !in 0..choices.size || ("group" in args && group == null) ||
            ("query" in args && query == null)) return errorResult("Invalid preset filter.")
        val terms = query?.lowercase()?.split(Regex("[\\s_.-]+"))?.filter(String::isNotEmpty).orEmpty()
        val matching = choices.filter { item ->
            (group == null || group.equals(item.word("group", 50), true)) && (terms.isEmpty() || run {
                val searchable = (listOf("id", "label", "group").map { item.getValue(it).jsonPrimitive.content } +
                    (item["controls"] as? JsonObject)?.keys.orEmpty()).joinToString(" ").lowercase()
                terms.all { it in searchable }
            })
        }
        // Keep schema-rich results within a small tool response even for an unfiltered query.
        val page = mutableListOf<JsonObject>()
        var budget = 10_000
        for (item in matching.drop(offset).take(60)) {
            budget -= item.toString().length
            if (budget < 0 && page.isNotEmpty()) break
            page += item
        }
        return information {
            put("total", matching.size)
            put("choices", JsonArray(page))
            if (offset + page.size < matching.size) put("next_offset", offset + page.size)
        }
    }

    private fun nativeOffer(args: JsonObject): WorkshopToolResult {
        val invalid = errorResult("Check list_presets. Use 1–4 distinct families. Include text only when required. Preview standalone changes separately.")
        val rows = args["choices"] as? JsonArray ?: return invalid
        if (rows.size !in 1..4) return invalid
        val families = mutableSetOf<String>()
        val selected = rows.map { value ->
            val row = value as? JsonObject ?: return invalid
            val id = row.word("id", 124) ?: return invalid
            val item = choices.singleOrNull { it["id"] == JsonPrimitive(id) } ?: return invalid
            if (!families.add(item.getValue("family").jsonPrimitive.content) ||
                (rows.size > 1 && "standalone" in item)) return invalid
            val needsText = "requires_text" in item
            if (row.keys - "settings" != (if (needsText) setOf("id", "text") else setOf("id"))) return invalid
            if ("requires_settings" in item && "settings" !in row)
                return errorResult("Choose at least one listed setting for $id.")
            val settings = if ("settings" in row) {
                val values = row["settings"] as? JsonObject ?: return invalid
                val controls = item["controls"] as? JsonObject ?: return invalid
                if (values.isEmpty() || !validControls(controls, values))
                    return errorResult("Invalid settings. Use only the listed controls, types and limits for $id.")
                values
            } else JsonObject(emptyMap())
            WorkshopNativeChoice(id, item.getValue("label").jsonPrimitive.content,
                if (needsText) row.word("text", 100) ?: return invalid else null, settings)
        }
        return offer(WorkshopCard.Native(args.word("title", 100) ?: return invalid, photo,
            snapshot?.word("target", 128) ?: return invalid, selected))
    }

    private fun offer(card: WorkshopCard) =
        if (WorkshopCards.accepts(card, photo)) WorkshopToolResult(buildJsonObject { put("review_required", true) }, card)
        else errorResult("The requested card is invalid.")

    private fun information(block: JsonObjectBuilder.() -> Unit) = WorkshopToolResult(buildJsonObject(block))
    private fun errorResult(message: String) = information { put("error", message) }

    private fun JsonObject.integer(key: String) =
        (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull

    private fun JsonObject.word(key: String, max: Int) =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
            ?.takeIf { it.length in 1..max && it.none(Char::isISOControl) }

    private fun string(limit: Int) = buildJsonObject {
        put("type", "string"); put("minLength", 1); put("maxLength", limit)
    }

    private fun parameters(fields: Map<String, JsonElement>, vararg required: String) = buildJsonObject {
        put("type", "object"); put("properties", JsonObject(fields)); put("additionalProperties", false)
        putJsonArray("required") { required.forEach { add(it) } }
    }
}

/** Also used by the system prompt, including on models without tool support. */
internal fun publicWorkshopContext(context: JsonObject) = JsonObject(context.filterKeys {
    it in setOf("editor", "panel", "selection", "width", "height", "playing", "seekReady",
        "busy", "previewBusy", "previewReady", "hasDraft", "canUndo", "canRedo", "availablePreviewTools",
        "pictureRangesSeconds", "selectedDurationSeconds", "positionSeconds", "durationSeconds",
        "audioClips", "pictureClips", "clips", "layers", "nativeReady", "pendingReview")
})

package com.sal7one.heartheditor

import dev.hearth.core.automation.*
import dev.hearth.feature.workshop.isPairedOffer
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*

/**
 * One user turn on a fixed provider and project snapshot. Only the final answer or
 * reviewed offer enters chat storage. Intermediate tool exchanges stay in this turn.
 */
internal class CloudWorkshopTurn(
    private val model: WorkshopCloudModel,
    private val photo: Boolean,
    private val context: JsonObject,
    private val focus: (suspend (String) -> JsonObject)? = null,
    private val onTools: (List<String>) -> Unit = {},
) {
    suspend fun reply(
        messages: List<WorkshopMessage>,
        complete: suspend (JsonObject) -> String,
    ): WorkshopReply {
        val history = conversation(messages).toMutableList()
        var registry = if (model.genUi) WorkshopToolRegistry(photo, context) else null
        var instructions = WorkshopSystemPrompt.text(photo, context, model.genUi)
        var focused = false
        repeat(MAX_COMPLETIONS) { round ->
            currentCoroutineContext().ensureActive()
            val finalRound = round == MAX_COMPLETIONS - 1
            val selectClip = focus?.takeUnless { focused || finalRound }
            val response = complete(payload(history, registry, instructions, selectClip != null, finalRound))
            currentCoroutineContext().ensureActive()
            val message = readMessage(response)
            val calls = readCalls(message)
            if (calls.isEmpty()) {
                return WorkshopCards.readReply(message, photo)
                    ?: error("${model.name} sent an empty reply. Try again.")
            }
            val tools = checkNotNull(registry) { "Select a model with editing tools to request an edit." }
            // Some providers can emit only one function at a time. Expand an inline
            // continuation locally, keeping the original provider id and wire for retries.
            val plan = calls.singleOrNull()?.expandContinuation() ?: calls
            onTools(plan.map { it.name })
            val results = plan.map { call ->
                currentCoroutineContext().ensureActive()
                call.arguments?.let { tools.dispatch(call.name, it) }
            }
            val cards = reviewedOffers(tools, plan, results)
            if (cards.isNotEmpty()) {
                // The paired cards describe what will happen after approval. Provider
                // narration is not a receipt for an edit, playback or file creation.
                val text = if (cards.isPairedOffer()) ""
                    else message.string("content").orEmpty().trim().take(WorkshopCards.MAX_REPLY)
                return WorkshopReply(text, cards)
            }
            if (finalRound)
                error("${model.name} couldn't finish the edit. Try one change at a time.")

            // Some models batch selection and inspection. Resolve *all* reads on the
            // refreshed catalog, even those that preceded select_clip in wire order.
            // Never change focus in the presence of another action or an invalid ref.
            val selection = calls.indices.singleOrNull { calls[it].name == "select_clip" }
            val ref = selection?.let { results[it]?.output?.string("requested_clip") }
            val discoveryOnly = calls.all {
                it.arguments != null && (it.name == "select_clip" || it.name in DISCOVERY)
            }
            val refreshed = if (selectClip != null && ref != null && discoveryOnly) {
                val updated = selectClip(ref)
                currentCoroutineContext().ensureActive()
                focused = true
                instructions = WorkshopSystemPrompt.text(photo, updated, true)
                WorkshopToolRegistry(photo, updated).also { registry = it }
            } else null

            history += buildJsonObject {
                put("role", "assistant")
                put("content", message.string("content")?.take(WorkshopCards.MAX_REPLY).orEmpty())
                putJsonArray("tool_calls") { calls.forEach { add(it.wire) } }
            }
            calls.forEachIndexed { index, call ->
                currentCoroutineContext().ensureActive()
                val dispatched = results[index]
                val result = when {
                    dispatched == null -> toolError("Use a valid JSON object for arguments and try again.")
                    plan.size > calls.size && results.last()?.card == null ->
                        results.last()?.output ?: toolError("Supply a valid export or playback request in then.")
                    dispatched.card != null -> toolError(
                        "No action started. Send one compatible preview. When requested, follow it with " +
                            "one playback or export offer. Do not mix this with selection or discovery."
                    )
                    "requested_clip" in dispatched.output -> {
                        if (ref == null || refreshed == null)
                            toolError("Select one clip once, alone or with discovery calls only.")
                        else buildJsonObject {
                            put("selected", ref)
                            put("available", refreshed.call("list_edits", buildJsonObject {}))
                        }
                    }
                    refreshed != null -> refreshed.call(call.name, checkNotNull(call.arguments))
                    else -> dispatched.output
                }
                history += buildJsonObject {
                    put("role", "tool")
                    put("tool_call_id", call.id)
                    val text = result.toString()
                    put("content", if (text.withinBytes(MAX_RESULT_BYTES)) text
                        else toolError("Tool output too long. Request a smaller selection.").toString())
                }
            }
        }
        error("The request could not be completed.")
    }

    /**
     * A model can split a single requested edit across parallel calls. Only combine
     * homogeneous previews, in order, after each call succeeds. Revalidate the full
     * proposal through MCP so family conflicts, timing and step limits still apply.
     */
    private fun reviewedOffers(
        tools: WorkshopToolRegistry,
        calls: List<Call>,
        results: List<WorkshopToolRegistry.Result?>,
    ): List<WorkshopCard> {
        val cards = results.mapNotNull { it?.card }
        if (cards.size != calls.size) return emptyList()
        if (cards.size == 1 || (cards.size == 2 && cards.all { it is WorkshopCard.Choices })) return cards
        val handoff = cards.last().takeIf { it.isHandoff() }
        val edits = if (handoff == null) cards else cards.dropLast(1)
        val edit = edits.singleOrNull() ?: combinePreviews(tools, calls.take(edits.size), edits)
            ?: return emptyList()
        if (handoff == null) return listOf(edit)
        return listOf(edit, handoff).takeIf { it.isPairedOffer() }.orEmpty()
    }

    private fun WorkshopCard.isHandoff() = this is WorkshopCard.Playback || this is WorkshopCard.Export

    private fun combinePreviews(
        tools: WorkshopToolRegistry,
        calls: List<Call>,
        cards: List<WorkshopCard>,
    ): WorkshopCard? {
        val name = calls.first().name
        if (calls.any { it.name != name }) return null
        val field = when (name) {
            "preview_recipe" -> "steps"
            "preview_native" -> "choices"
            else -> return null
        }
        val combined = buildJsonObject {
            val title = cards.map { it.title }.distinct().joinToString(" · ")
            put("title", title.takeIf { it.length <= 100 } ?: cards.first().title)
            putJsonArray(field) {
                calls.forEach { call ->
                    val rows = checkNotNull(call.arguments).getValue(field).jsonArray
                    rows.forEach { add(it) }
                }
            }
        }
        return tools.offer(name, combined)
    }

    private fun Call.expandContinuation(): List<Call>? {
        if (name !in PREVIEWS) return null
        val args = arguments ?: return null
        val next = args["then"] as? JsonObject ?: return null
        // Both use MCP's live schemas and authorization. Extra fields, including
        // attempts to supply a path or mix delivery modes, fail validation there.
        val tool = if ("format" in next) "prepare_export" else "review_playback"
        return listOf(copy(arguments = JsonObject(args - "then")), copy(name = tool, arguments = next))
    }

    /** Expose only the follow-ups that this particular editor snapshot supports. */
    private fun withContinuation(tools: List<JsonElement>): List<JsonElement> {
        val functions = tools.map { it.jsonObject.getValue("function").jsonObject }
        val fields = buildJsonObject {
            functions.filter { it.string("name") in HANDOFFS }.forEach { fn ->
                fn.getValue("parameters").jsonObject.getValue("properties").jsonObject.forEach { (key, value) ->
                    put(key, JsonObject(value.jsonObject - "description"))
                }
            }
        }
        if (fields.isEmpty()) return tools
        val followUp = buildJsonObject {
            put("type", "object")
            put("properties", fields)
            put("additionalProperties", false)
            put("description", "Only if requested, after Apply use format for export settings" +
                (if ("play" in fields) " OR seconds and play for playback" else "") +
                ". Use this instead of a separate follow-up call.")
        }
        return functions.mapIndexed { index, fn ->
            if (fn.string("name") !in PREVIEWS) return@mapIndexed tools[index]
            val params = fn.getValue("parameters").jsonObject
            val properties = params.getValue("properties").jsonObject
            val expanded = JsonObject(params + ("properties" to JsonObject(properties + ("then" to followUp))))
            JsonObject(tools[index].jsonObject + ("function" to JsonObject(fn + ("parameters" to expanded))))
        }
    }

    private fun payload(
        history: List<JsonElement>,
        registry: WorkshopToolRegistry?,
        instructions: String,
        canFocus: Boolean,
        finalRound: Boolean,
    ) = buildJsonObject {
        put("model", model.id)
        put("max_tokens", 1800)
        if (model.provider == WorkshopProvider.DEEPSEEK)
            putJsonObject("thinking") { put("type", "disabled") }
        putJsonArray("messages") {
            addJsonObject {
                put("role", "system")
                put("content", buildString {
                    append(instructions)
                    if (registry != null) {
                        if (!photo && !canFocus) appendLine("Use the current selection. Clip switching is unavailable.")
                        appendLine("People speak in plain language. Never ask them to type commands. " +
                            "For an edit followed by requested playback or export, use the preview's optional " +
                            "then field when available. Do not claim an action happened before approval.")
                        if (finalRound) appendLine(
                            "This is the final turn. Offer a validated plan or answer directly. " +
                                "If an essential detail is missing, ask one question."
                        ) else appendLine(
                            "For an editing request, use the tools now. Batch independent catalog reads, " +
                                "then propose the requested changes together for review."
                        )
                    }
                })
            }
            history.forEach { add(it) }
        }
        registry?.let { active ->
            put("tools", JsonArray(withContinuation(active.tools.filter { descriptor ->
                val name = descriptor.jsonObject.getValue("function").jsonObject.string("name")
                (canFocus || name != "select_clip") && (!finalRound || (name !in DISCOVERY && name != "check_recipe"))
            })))
            put("tool_choice", "auto")
            if (model.provider == WorkshopProvider.OPENROUTER)
                putJsonObject("provider") { put("require_parameters", true) }
        }
        put("stream", false)
    }

    private fun readMessage(raw: String): JsonObject {
        val choices = parseObject(raw)?.get("choices") as? JsonArray
        val choice = choices?.firstOrNull() as? JsonObject ?: invalidReply()
        val message = choice["message"] as? JsonObject ?: invalidReply()
        if ("role" in message && message.string("role") != "assistant") invalidReply()
        when (choice.string("finish_reason")) {
            "stop" -> Unit
            "tool_calls" -> if ((message["tool_calls"] as? JsonArray).isNullOrEmpty()) invalidReply()
            else -> error("${model.name} did not finish its reply. Try again.")
        }
        return message
    }

    private data class Call(
        val id: String,
        val name: String,
        val arguments: JsonObject?,
        val wire: JsonObject,
    )

    private fun readCalls(message: JsonObject): List<Call> {
        val raw = message["tool_calls"]
        if (raw == null || raw == JsonNull) return emptyList()
        val rows = raw as? JsonArray ?: invalidReply()
        if (rows.size > MAX_PARALLEL_CALLS) invalidReply()
        val ids = mutableSetOf<String>()
        return rows.map { row ->
            val call = row as? JsonObject ?: invalidReply()
            val id = call.string("id") ?: invalidReply()
            if (id.length !in 1..256 || id.any { it.isISOControl() || it.isWhitespace() } ||
                !ids.add(id) || call.string("type") != "function") invalidReply()
            val fn = call["function"] as? JsonObject ?: invalidReply()
            val name = fn.string("name")?.takeIf { it.matches(FUNCTION_NAME) } ?: invalidReply()
            // Normalize provider adapters that already decoded the argument object.
            val rawArguments = fn["arguments"]
            val supplied = when (rawArguments) {
                is JsonObject -> rawArguments.toString()
                else -> fn.string("arguments") ?: invalidReply()
            }
            if (!supplied.withinBytes(MAX_ARGUMENT_BYTES)) invalidReply()
            val args = supplied.ifBlank { "{}" }
            // Reconstruct only the documented call fields. Do not echo private reasoning,
            // vendor extensions, or other untrusted response fields into the next request.
            val wire = buildJsonObject {
                put("id", id)
                put("type", "function")
                putJsonObject("function") {
                    put("name", name)
                    put("arguments", args)
                }
            }
            Call(id, name, parseObject(args), wire)
        }
    }

    private fun invalidReply(): Nothing =
        error("${model.name} sent an unreadable reply. Try again.")

    private fun toolError(detail: String) = buildJsonObject { put("error", detail) }

    private fun String.withinBytes(limit: Int) = length <= limit && encodeToByteArray().size <= limit

    private fun JsonObject.string(key: String): String? =
        (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun parseObject(text: String): JsonObject? =
        try {
            Json.parseToJsonElement(text) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        }

    private fun conversation(messages: List<WorkshopMessage>): JsonArray {
        val assistant = if (model.provider == WorkshopProvider.DEEPSEEK)
            WorkshopAuthor.DEEPSEEK else WorkshopAuthor.OPENROUTER
        val history = messages
            .filter { line ->
                line.provider == model.provider && when (line.author) {
                    WorkshopAuthor.USER, assistant -> true
                    WorkshopAuthor.HEARTH -> line.interactiveCards.isEmpty() &&
                        line.applied?.let { it.cardMessageId == null } == true
                    else -> false
                }
            }
            .takeLast(16)
            .dropWhile { it.author != WorkshopAuthor.USER }
        val appliedCards =
            messages
                .mapNotNull { message ->
                    val edit = message.applied ?: return@mapNotNull null
                    val card = edit.cardMessageId ?: return@mapNotNull null
                    val index = edit.cardIndex ?: return@mapNotNull null
                    (card to index) to edit
                }
                .toMap()
        return buildJsonArray {
            history.forEach { line ->
                addJsonObject {
                    val user = line.author == WorkshopAuthor.USER
                    put("role", if (user) "user" else "assistant")
                    put("content", if (user) line.text.take(WorkshopCards.MAX_PROMPT)
                        else assistantHistory(line, appliedCards))
                }
            }
        }
    }

    private fun assistantHistory(
        message: WorkshopMessage,
        applied: Map<Pair<Long, Int>, WorkshopAppliedEdit>,
    ): String {
        // An accepted project copy starts a new thread without its source card.
        // Confirm the previous request succeeded without forwarding local labels.
        if (message.author == WorkshopAuthor.HEARTH) return """{"event":"applied_in_history"}"""
        if (message.interactiveCards.isEmpty()) return message.text.take(3000)
        val cards = buildJsonArray {
            message.interactiveCards.forEachIndexed { index, card ->
                val result = applied[message.id to index]
                add(
                    buildJsonObject {
                        if (card is WorkshopCard.Launch) {
                            // A locally authored script must not enter a later provider's history.
                            put("event", if (result == null) "offered_for_review" else "applied_in_history")
                            put("template", "launch_story")
                        } else if (card is WorkshopCard.Playback || card is WorkshopCard.Export) {
                            // A review button is never evidence that playback or export ran.
                            put("event", "offered_for_review")
                            put("tool", if (card is WorkshopCard.Playback) "review_playback" else "prepare_export")
                        } else if (card is WorkshopCard.TimelineOp) {
                            // Neither raw effect identifiers nor editor bindings leave the device.
                            put("event", if (result == null) "offered_for_review" else "applied_in_history")
                            put("tool", if (card.kind == "retime") "continuous_speed_ramp" else "reorder_effect")
                        } else if (card is WorkshopCard.Native) {
                            // Target receipts are valid only in the local editor session.
                            put("event", if (result == null) "offered_for_review" else "applied_in_history")
                            put("title", card.title)
                        } else if (result == null) {
                            put("event", "offered_for_review")
                            put("card", Json.encodeToJsonElement(WorkshopCard.serializer(), card))
                        } else {
                            put("event", "applied_in_history")
                            put("title", card.title)
                            // Localized labels may include a privately edited title or asset name.
                            put("applied_count", result.steps.count { it.enabled })
                            result.recipe?.let { recipe ->
                                putJsonArray("applied_tools") { recipe.steps.forEach { add(it.tool.wireId) } }
                            }
                        }
                    }
                )
            }
        }
        return "${message.text.take(1200)}\nEarlier card events: $cards"
    }

    private companion object {
        const val MAX_COMPLETIONS = 4
        const val MAX_PARALLEL_CALLS = 4
        const val MAX_ARGUMENT_BYTES = 16 * 1024
        const val MAX_RESULT_BYTES = 32 * 1024
        val HANDOFFS = setOf("prepare_export", "review_playback")
        val PREVIEWS = setOf("preview_recipe", "preview_template", "preview_native", "continuous_speed_ramp", "reorder_effect")
        val DISCOVERY = setOf("inspect_project", "list_edits", "list_presets", "list_templates", "find_editor_tools")
        val FUNCTION_NAME = Regex("[a-zA-Z0-9_-]{1,64}")
    }
}

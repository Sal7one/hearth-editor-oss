package dev.hearth.core.automation

import kotlinx.serialization.json.*

/**
 * An enabled edit. Only the explicit bounded controls cross the provider
 * boundary. The command, selection, fixed parameters and defaults are rebuilt locally.
 */
class CraftRegistryChoice internal constructor(
    internal val group: String,
    internal val edit: CraftProposedEdit,
    internal val controls: JsonObject = JsonObject(emptyMap()),
    internal val alias: String = edit.commandId.replace('.', '_'),
    internal val standalone: Boolean = true,
    internal val requiresSettings: Boolean = false,
    internal val commandIds: Set<String> = setOf(edit.commandId),
    private val expand: ((JsonObject) -> List<CraftProposedEdit>)? = null,
    private val compile: ((JsonObject) -> JsonObject)? = null,
) {
    internal val id = "live.$alias"
    internal val label = requireNotNull(edit.label)

    internal fun step(settings: JsonObject): CraftAgentStep {
        require((!requiresSettings || settings.isNotEmpty()) && validControls(controls, settings)) { "These settings changed. Get a fresh list of edits." }
        val values = compile?.invoke(settings) ?: JsonObject(edit.parameters + settings)
        val summary = WorkshopNativeChoice(id, label, settings = settings).reviewLabel
        val commands = expand?.invoke(settings) ?: listOf(edit.copy(parameters = values))
        require(commands.isNotEmpty() && commands.all { it.commandId in commandIds })
        return CraftAgentStep(id, summary, 1.0, true, commands.map { it.copy(label = summary) })
    }
}

internal fun validControls(controls: JsonObject, settings: JsonObject): Boolean =
    settings.size <= 24 && settings.all { (key, value) ->
        val field = controls[key] as? JsonObject ?: return@all false
        if (value is JsonArray) return@all field["type"] == JsonPrimitive("array") && value.validPoint()
        if (value !is JsonPrimitive || value is JsonNull) return@all false
        when (field["type"]?.jsonPrimitive?.content) {
            "boolean" -> !value.isString && value.booleanOrNull != null
            "string" -> value in (field["enum"] as? JsonArray).orEmpty()
            "number", "integer" -> {
                if (value.isString || (field["type"] == JsonPrimitive("integer") && value.intOrNull == null)) return@all false
                val number = value.doubleOrNull ?: return@all false
                number.isFinite() && number >= field.getValue("minimum").jsonPrimitive.double &&
                    number <= field.getValue("maximum").jsonPrimitive.double
            }
            else -> false
        }
    }

internal fun JsonArray.validPoint() = size == 2 && all {
    it is JsonPrimitive && !it.isString && it.content.length <= 32 &&
        it.doubleOrNull?.let { number -> number in -32768.0..32768.0 } == true
}

internal val pointControl = buildJsonObject {
    put("type", "array")
    put("items", bounded(-32768, 32768))
    put("minItems", 2)
    put("maxItems", 2)
}

internal fun bounded(min: Number, max: Number, integer: Boolean = false) = buildJsonObject {
    put("type", if (integer) "integer" else "number")
    put("minimum", min)
    put("maximum", max)
}

internal fun oneOf(vararg values: String) = buildJsonObject {
    put("type", "string")
    putJsonArray("enum") { values.forEach { add(it) } }
}

internal val toggle = buildJsonObject { put("type", "boolean") }

/** Give offline decision models the same safe presets, without accepting arbitrary JSON. */
internal fun List<CraftRegistryChoice>.decisionTools(group: String, category: String, description: String): List<CraftAgentTool> =
    filterNot { it.requiresSettings }.chunked(40).mapIndexed { index, edits ->
        val options = edits.map { CraftAgentOption(it.alias, it.label, listOf(it.edit)) }
        CraftAgentTool(
            "live_${category}_$index", group, options.singleOrNull()?.description ?: description,
            edits.mapTo(mutableSetOf()) { it.edit.commandId },
            parameter = if (options.size == 1) null else CraftAgentParameter.Choice("Which edit is requested?", options),
            edits = options.singleOrNull()?.edits.orEmpty(),
            standalone = true,
        )
    }

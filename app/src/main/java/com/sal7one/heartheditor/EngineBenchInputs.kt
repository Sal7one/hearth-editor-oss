package com.sal7one.heartheditor

import kotlinx.serialization.json.*

/**
 * Inputs for an engine command, built from the engine's own description of its parameters, such
 * as `{"clip":id,"speed":percent=100,"reverse":bool}`. Required parameters get a value from the
 * bench media (its first clip, the playhead); the first optional setting with a default is moved
 * off that default, so the command has something visible to do. A parameter whose shape cannot be
 * filled plainly (a point list, a JSON object) makes the command "needs input" instead of a guess.
 */
internal class EngineBenchInputs(
    private val photo: Boolean,
    /** Values from the bench media: clip, clip2, audio, item, playhead, frame (ticks per frame). */
    private val known: Map<String, JsonElement>,
    /** Hand-written inputs for single commands, from assets/engine-bench/inputs.json. */
    private val overrides: Map<String, JsonObject>,
) {
    /** The inputs to try, or the reason none can be made. */
    sealed interface Result {
        data class Params(val params: JsonObject) : Result
        data class NeedsInput(val reason: String) : Result
        data object Nothing : Result
    }

    private class Field(val key: String, val type: String, val optional: Boolean, val default: String?)

    fun build(command: String, schema: String): Result {
        overrides[command]?.let { return Result.Params(resolve(it)) }
        val fields = fields(schema) ?: return Result.NeedsInput("Its parameter description could not be read")
        if (fields.isEmpty()) return Result.Nothing
        val out = LinkedHashMap<String, JsonElement>()
        var changed = false
        for (field in fields) {
            val required = !field.optional && field.default == null
            if (required) {
                out[field.key] = value(field) ?: return Result.NeedsInput("Needs “${field.key}” (${field.type.take(40)})")
            } else if (!changed && field.default != null) {
                // Move one setting off its default so the command has something to do.
                other(field)?.let { out[field.key] = it; changed = true }
            }
        }
        return if (out.isEmpty()) Result.Nothing else Result.Params(JsonObject(out))
    }

    /** Splits the top level of `{"a":x,"b":y}`; commas inside quotes, brackets or comments stay. */
    private fun fields(schema: String): List<Field>? {
        val text = schema.trim()
        if (text == "{}" || text.isEmpty()) return emptyList()
        if (!text.startsWith("{")) return null
        val end = matchingEnd(text) ?: return null
        val body = text.substring(1, end)
        val parts = mutableListOf<String>()
        var depth = 0
        var quoted = false
        var start = 0
        body.forEachIndexed { index, c ->
            when {
                c == '"' -> quoted = !quoted
                quoted -> Unit
                c in "{[(" -> depth++
                c in "}])" -> depth--
                c == ',' && depth == 0 -> { parts += body.substring(start, index); start = index + 1 }
            }
        }
        parts += body.substring(start)
        return parts.mapNotNull { part ->
            val match = Regex("""^\s*"(\w+)"\s*:\s*(.*)$""", RegexOption.DOT_MATCHES_ALL).find(part) ?: return@mapNotNull null
            parse(match.groupValues[1], match.groupValues[2].trim())
        }
    }

    private fun matchingEnd(text: String): Int? {
        var depth = 0
        var quoted = false
        text.forEachIndexed { index, c ->
            when {
                c == '"' -> quoted = !quoted
                quoted -> Unit
                c in "{[(" -> depth++
                c in "}])" -> { depth--; if (depth == 0) return index }
            }
        }
        return null
    }

    /** `type?`, `type=default`, `"a|b"="a"`, each maybe followed by a comment in brackets. */
    private fun parse(key: String, spec: String): Field {
        // Drop a trailing comment: the first " (" outside quotes.
        var quoted = false
        var cut = spec.length
        for (i in spec.indices) {
            val c = spec[i]
            if (c == '"') quoted = !quoted
            if (!quoted && c == '(' && i > 0 && spec[i - 1] == ' ') { cut = i; break }
        }
        val plain = spec.substring(0, cut).trim()
        // The default follows the first "=" outside quotes.
        quoted = false
        var equals = -1
        for (i in plain.indices) {
            if (plain[i] == '"') quoted = !quoted
            if (!quoted && plain[i] == '=') { equals = i; break }
        }
        val head = if (equals >= 0) plain.substring(0, equals) else plain
        val default = if (equals >= 0) plain.substring(equals + 1).trim().takeIf { it.isNotEmpty() } else null
        val optional = head.trimEnd().endsWith("?")
        // "ticks|\"deltaFrames\":i64" offers alternatives; the first is enough.
        val type = head.trimEnd().removeSuffix("?").split(Regex("""\|"\w+":""")).first().trim()
        return Field(key, type, optional, default)
    }

    /** A value for a required parameter. */
    private fun value(field: Field): JsonElement? {
        val key = field.key
        val type = field.type
        // A stroke or a polygon: three points across the bench picture.
        if (type.startsWith("[[x")) return JsonArray(listOf(listOf(60, 60), listOf(220, 140), listOf(320, 90)).map { point ->
            JsonArray(point.map { JsonPrimitive(it) })
        })
        if (type.startsWith("{") || type.startsWith("[[") || type == "json" || type.startsWith("[x") || type.contains("param:value"))
            return null
        byKey(key, type)?.let { return it }
        enumOptions(type)?.let { return JsonPrimitive(it.first()) }
        range(type)?.let { (low, high) -> return number(type, low + (high - low) * 0.6) }
        return when {
            type == "bool" -> JsonPrimitive(true)
            type == "ticks" -> known["playhead"]
            type == "id" -> if (photo) null else known["clip"]
            type == "[id]" -> if (photo) null else known["clip"]?.let { JsonArray(listOf(it)) }
            type.startsWith("str") || type.startsWith("text") || type == "name" -> JsonPrimitive("Bench")
            Regex("""^[fiu]\d+$|^n$|^px$|^int$|^float$""").matches(type) -> JsonPrimitive(if (type.startsWith("f")) 1.0 else 1)
            else -> null
        }
    }

    /** A value other than the default, for one optional setting. */
    private fun other(field: Field): JsonElement? {
        val default = field.default ?: return null
        if (field.key in setOf("clip", "clips", "item", "items", "track", "layer", "document", "target")) return null
        enumOptions(field.type)?.let { options ->
            return options.firstOrNull { "\"$it\"" != default && it != default.trim('"') }?.let(::JsonPrimitive)
        }
        if (field.type == "bool") return JsonPrimitive(default != "true")
        range(field.type)?.let { (low, high) ->
            val now = default.toDoubleOrNull() ?: return null
            val target = if (now - low < (high - low) / 2) low + (high - low) * 0.75 else low + (high - low) * 0.25
            return number(field.type, target)
        }
        if (field.type == "px" || field.type == "percent" || Regex("""^[fiu]\d+$|^n$""").matches(field.type)) {
            val now = default.toDoubleOrNull() ?: return null
            val target = if (now == 0.0) 10.0 else now * 2
            return number(field.type, target)
        }
        return null
    }

    private fun byKey(key: String, type: String): JsonElement? {
        if (!photo) when (key) {
            "clip" -> return known["clip"]
            "clips" -> return known["clip"]?.let { JsonArray(listOf(it)) }
            "item" -> return known["item"]
            "items" -> return known["item"]?.let { JsonArray(listOf(it)) }
            "left" -> return known["clip"]
            "right" -> return known["clip2"]
            "track" -> return JsonPrimitive(if (type.contains("\"A")) "A1" else "V1")
            "time", "start", "at" -> return known["playhead"]
            "end" -> return known["playhead"]?.jsonPrimitive?.longOrNull?.let { p ->
                known["frame"]?.jsonPrimitive?.longOrNull?.let { JsonPrimitive(p + it * 30) }
            }
            "delta" -> return known["frame"]?.jsonPrimitive?.longOrNull?.let { JsonPrimitive(it * 5) }
            "deltaFrames", "frames", "frame" -> return JsonPrimitive(5)
            "seconds" -> return JsonPrimitive(1.0)
            "effect" -> return JsonPrimitive("gaussian_blur")
            "target" -> return JsonPrimitive("program")
        }
        return when (key) {
            "x", "y", "left", "top" -> JsonPrimitive(60)
            "width" -> JsonPrimitive(200)
            "height" -> JsonPrimitive(120)
            "radius", "size" -> JsonPrimitive(12)
            "name", "text", "title" -> JsonPrimitive("Bench")
            "color" -> JsonPrimitive("#3A86FF")
            "label" -> JsonPrimitive("Iris")
            else -> null
        }
    }

    /** `"a|b|c"` as a list, or null. `"A1"|"S1"|id` offers its quoted names. */
    private fun enumOptions(type: String): List<String>? {
        val quoted = Regex(""""([^"|]+)"""").findAll(type).map { it.groupValues[1] }.toList()
        if (quoted.size >= 2 && Regex("""^("[^"]+"\|)+.*$""").matches(type.trim())) return quoted
        val match = Regex("""^"([^"]+)"$""").find(type.trim()) ?: return null
        val options = match.groupValues[1].split('|').map { it.trim() }.filter { it.isNotEmpty() && it != "…" }
        return options.takeIf { it.isNotEmpty() }
    }

    /** `0..100` or `-50..50 px` as numbers, or null. */
    private fun range(type: String): Pair<Double, Double>? {
        val match = Regex("""^(-?\d+(?:\.\d+)?)\s*\.\.\s*(-?\d+(?:\.\d+)?)""").find(type.trim()) ?: return null
        val low = match.groupValues[1].toDouble()
        val high = match.groupValues[2].toDouble()
        return if (high > low) low to high else null
    }

    private fun number(type: String, value: Double): JsonPrimitive {
        val whole = !type.contains('.') && !type.startsWith("f")
        return if (whole) JsonPrimitive(Math.round(value)) else JsonPrimitive((value * 100).toLong() / 100.0)
    }

    /** Replaces "$clip"-style strings in an override with the bench media's values. */
    private fun resolve(element: JsonElement): JsonObject = (substitute(element) as? JsonObject) ?: JsonObject(emptyMap())

    private fun substitute(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(element.mapValues { substitute(it.value) })
        is JsonArray -> JsonArray(element.map(::substitute))
        is JsonPrimitive -> if (element.isString && element.content.startsWith("$"))
            known[element.content.removePrefix("$")] ?: element else element
        else -> element
    }
}

package dev.hearth.feature.craft

import kotlin.math.round
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

private val jsonNumber = Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")
private val hex6or8 = Regex("^#?[0-9a-fA-F]{6}([0-9a-fA-F]{2})?$")
private val hex3 = Regex("^#?([0-9a-fA-F])([0-9a-fA-F])([0-9a-fA-F])$")
private val rgbFunc = Regex("^rgba?\\s*\\(\\s*(\\d{1,3})\\s*,\\s*(\\d{1,3})\\s*,\\s*(\\d{1,3})(?:\\s*,\\s*([0-9.]+))?\\s*\\)$", RegexOption.IGNORE_CASE)
private val rangePattern = Regex("(-?\\d+(?:\\.\\d+)?)\\.\\.=?(-?\\d+(?:\\.\\d+)?)")
private val colorKeyNames = setOf("color", "from", "to", "fill", "strokecolor", "foreground", "background", "tintcolor")

enum class CraftParameterKind {
    ENUM,
    BOOL,
    COLOR,
    NUMBER,
    ARRAY,
    OBJECT,
    STRING,
}

private fun hasValidJsonControlCharacters(raw: String): Boolean {
    var quoted = false
    var escaped = false
    for (c in raw) {
        if (quoted) {
            if (c.code < 0x20) return false
            if (escaped) escaped = false
            else if (c == '\\') escaped = true
            else if (c == '"') quoted = false
        } else {
            if (c.code < 0x20 && c != '\t' && c != '\n' && c != '\r') return false
            if (c == '"') quoted = true
        }
    }
    return true
}

/** Kotlin's JSON parser accepts some unquoted literals; Craft's serde parser does not. */
private fun JsonElement.isStrictCraftJson(): Boolean =
    when (this) {
        is JsonObject -> values.all { it.isStrictCraftJson() }
        is JsonArray -> all { it.isStrictCraftJson() }
        JsonNull -> true
        is JsonPrimitive ->
            isString || content == "true" || content == "false" ||
                (jsonNumber.matches(content) && content.toDoubleOrNull()?.isFinite() == true)
    }

fun parseCraftParameters(raw: String): JsonObject? =
    if (!hasValidJsonControlCharacters(raw)) null else runCatching { Json.parseToJsonElement(raw) }
        .getOrNull()
        ?.takeIf { it.isStrictCraftJson() } as? JsonObject

/** Normalizes Arabic-Indic digits and decimal/comma punctuation to ASCII for numeric parsing. */
internal fun normalizeDigitsAndUnits(raw: String): String {
    val sb = StringBuilder(raw.length)
    for (ch in raw.trim()) {
        when (ch) {
            in '\u0660'..'\u0669' -> sb.append(('0'.code + (ch.code - 0x0660)).toChar())
            in '\u06F0'..'\u06F9' -> sb.append(('0'.code + (ch.code - 0x06F0)).toChar())
            '\u066B' -> sb.append('.')
            '\u060C' -> sb.append(',')
            '−', '–' -> sb.append('-')
            else -> sb.append(ch)
        }
    }
    return sb.toString()
        .trim()
        .removeSuffix("px")
        .removeSuffix("pt")
        .removeSuffix("deg")
        .removeSuffix("°")
        .removeSuffix("%")
        .removeSuffix("em")
        .removeSuffix("ms")
        .removeSuffix("dB")
        .trim()
}

/** Auto-corrects common hex/rgb color formats (`ff6600`, `#f80`, `rgb(255,102,0)`) to `#rrggbb`. */
fun normalizeCraftHexColor(raw: String): String? {
    val cleaned = raw.trim()
    if (cleaned.isEmpty()) return null
    hex3.matchEntire(cleaned)?.let { m ->
        val r = m.groupValues[1].lowercase()
        val g = m.groupValues[2].lowercase()
        val b = m.groupValues[3].lowercase()
        return "#$r$r$g$g$b$b"
    }
    if (hex6or8.matches(cleaned)) {
        val hex = cleaned.removePrefix("#").lowercase()
        return "#$hex"
    }
    rgbFunc.matchEntire(cleaned)?.let { m ->
        val r = m.groupValues[1].toIntOrNull()?.coerceIn(0, 255) ?: return null
        val g = m.groupValues[2].toIntOrNull()?.coerceIn(0, 255) ?: return null
        val b = m.groupValues[3].toIntOrNull()?.coerceIn(0, 255) ?: return null
        fun hex2(v: Int) = v.toString(16).padStart(2, '0')
        return "#${hex2(r)}${hex2(g)}${hex2(b)}"
    }
    return null
}

/** Parses and auto-corrects numeric input (strips units, converts Arabic numerals, clamps to bounds). */
fun normalizeCraftNumber(raw: String, min: Double? = null, max: Double? = null, integral: Boolean = false): JsonPrimitive? {
    val stripped = normalizeDigitsAndUnits(raw)
    val parsed = stripped.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
    val clamped = when {
        min != null && max != null -> parsed.coerceIn(min, max)
        min != null -> parsed.coerceAtLeast(min)
        max != null -> parsed.coerceAtMost(max)
        else -> parsed
    }
    return if (integral) JsonPrimitive(clamped.roundToInt())
    else {
        val rounded = round(clamped * 1000.0) / 1000.0
        if (rounded == rounded.toLong().toDouble() && !stripped.contains('.')) JsonPrimitive(rounded.toLong())
        else JsonPrimitive(rounded)
    }
}

/** Keep free-form text as a quoted string unless it is a valid complete JSON value. */
internal fun craftParameterEntryValue(text: String): JsonElement? {
    if (text.isBlank()) return null
    val value = if (hasValidJsonControlCharacters(text)) runCatching { Json.parseToJsonElement(text) }.getOrNull() else null
    return value?.takeIf { it.isStrictCraftJson() } ?: JsonPrimitive(text)
}

/** Typed auto-correcting entry parser for parameter fields. */
internal fun craftTypedParameterEntryValue(p: CraftParameter, text: String): JsonElement? {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return null
    return when (p.kind) {
        CraftParameterKind.COLOR -> normalizeCraftHexColor(trimmed)?.let(::JsonPrimitive)
        CraftParameterKind.NUMBER -> normalizeCraftNumber(trimmed, p.min, p.max, p.integral)
        CraftParameterKind.BOOL -> when (trimmed.lowercase()) {
            "true", "1", "yes", "on" -> JsonPrimitive(true)
            "false", "0", "no", "off" -> JsonPrimitive(false)
            else -> null
        }
        CraftParameterKind.ENUM -> p.options.firstOrNull { it.equals(trimmed, ignoreCase = true) }?.let(::JsonPrimitive)
        CraftParameterKind.ARRAY -> {
            val normalized = normalizeDigitsAndUnits(trimmed)
            val candidate = if (normalized.startsWith("[")) normalized else "[$normalized]"
            runCatching { Json.parseToJsonElement(candidate) as? JsonArray }.getOrNull()?.takeIf { it.isStrictCraftJson() }
        }
        CraftParameterKind.OBJECT -> {
            val fixed = fixJsonSyntax(trimmed)
            runCatching { Json.parseToJsonElement(fixed) as? JsonObject }.getOrNull()?.takeIf { it.isStrictCraftJson() }
        }
        CraftParameterKind.STRING -> craftParameterEntryValue(text)
    }
}

/** Decimal defaults matter even when the DSL's endpoints are written as whole numbers. */
internal fun craftNumericRangeIsIntegral(description: String, default: JsonElement?): Boolean {
    val range = rangePattern.find(description) ?: return false
    val values = listOf(range.groupValues[1], range.groupValues[2]) +
        listOfNotNull((default as? JsonPrimitive)?.takeUnless { it.isString }?.content)
    return values.none { it.contains('.') || it.contains('e', ignoreCase = true) }
}

/** Best-effort typed scalar hints; the exact JSON remains available for the complete native contract. */
data class CraftParameter(
    val key: String,
    val description: String,
    val options: List<String>,
    val default: JsonElement?,
    val kind: CraftParameterKind = CraftParameterKind.STRING,
    val min: Double? = null,
    val max: Double? = null,
    val integral: Boolean = false,
    val unit: String? = null,
)

private fun detectUnit(desc: String): String? = when {
    Regex("\\bpx\\b").containsMatchIn(desc) -> "px"
    Regex("\\bpt\\b").containsMatchIn(desc) -> "pt"
    Regex("\\bdeg\\b|°").containsMatchIn(desc) -> "°"
    desc.contains("%") -> "%"
    else -> null
}

private fun extractOptions(value: String): List<String> {
    // 1. Quoted pipe alternatives: "arc|arch|wave"
    Regex("^\"([^\"]+)\"").find(value)?.groupValues?.get(1)
        ?.split('|')
        ?.map { it.trim().trimEnd('…', '.') }
        ?.filter { it.isNotEmpty() && !it.startsWith("#") && it != "…" }
        ?.takeIf { it.size > 1 }
        ?.let { return it.distinct() }

    // 2. Separately quoted alternatives: "linear"|"radial"|"angle"
    val multiQuoted = Regex("^(\"[^\"]+\"(?:\\s*\\|\\s*\"[^\"]+\")+)")
        .find(value)?.groupValues?.get(1)
    if (multiQuoted != null) {
        val items = Regex("\"([^\"]+)\"").findAll(multiQuoted)
            .map { it.groupValues[1].trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && it != "…" }
            .toList()
            .distinct()
        if (items.size > 1) return items
    }
    return emptyList()
}

fun craftParameters(description: String): List<CraftParameter> {
    val open = description.indexOf('{')
    if (open < 0) return emptyList()
    val fields = mutableListOf<String>()
    var depth = 0
    var quoted = false
    var escape = false
    var start = open + 1
    for (i in open + 1 until description.length) {
        val c = description[i]
        if (escape) {
            escape = false
            continue
        }
        if (c == '\\') {
            escape = true
            continue
        }
        if (c == '"') quoted = !quoted
        if (!quoted) {
            if (c in "{[(") depth++
            if (c in "}])") {
                if (c == '}' && depth == 0) {
                    fields += description.substring(start, i)
                    break
                }
                depth--
            }
            if (c == ',' && depth == 0) {
                fields += description.substring(start, i)
                start = i + 1
            }
        }
    }
    return fields.mapNotNull { field ->
        val m =
            Regex("^\\s*\"([^\"]+)\"\\s*:\\s*(.*)$", RegexOption.DOT_MATCHES_ALL).find(field)
                ?: return@mapNotNull null
        val key = m.groupValues[1]
        val value = m.groupValues[2].trim()
        val rhs = value.substringAfter('=', "").trim().substringBefore(" (").trim()
        val scalar = Regex("^(?:true|false|null|-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?|\"(?:[^\"\\\\]|\\\\.)*\")$")
        val default = if (scalar.matches(rhs)) runCatching { Json.parseToJsonElement(rhs) }.getOrNull() else null
        val alternatives = extractOptions(value)

        val head = value.substringBefore(" (").trim()
        val rangeMatch = rangePattern.find(head)
        val rangeMin = rangeMatch?.groupValues?.get(1)?.toDoubleOrNull()
        val rangeMax = rangeMatch?.groupValues?.get(2)?.toDoubleOrNull()
        val hasValidRange = rangeMin != null && rangeMax != null && rangeMin < rangeMax

        val isColor = value.contains("#rrggbb", ignoreCase = true) ||
            (key.lowercase() in colorKeyNames && alternatives.isEmpty() && !hasValidRange)
        val isBool = head.startsWith("bool")
        val isArray = head.startsWith("[")
        val isObject = head.startsWith("{")
        val isNumber = hasValidRange ||
            Regex("^(?:px|pt|deg|%|u8|u16|u32|u64|i32|i64|f32|f64|int|num|number|index|float|double|factor|percent)\\b").containsMatchIn(head) ||
            (default is JsonPrimitive && !default.isString && default.doubleOrNull != null)

        val kind = when {
            alternatives.isNotEmpty() -> CraftParameterKind.ENUM
            isBool -> CraftParameterKind.BOOL
            isColor -> CraftParameterKind.COLOR
            isNumber -> CraftParameterKind.NUMBER
            isArray -> CraftParameterKind.ARRAY
            isObject -> CraftParameterKind.OBJECT
            else -> CraftParameterKind.STRING
        }
        val integral = if (hasValidRange) craftNumericRangeIsIntegral(head, default)
            else Regex("\\b(?:u8|u16|u32|u64|i32|i64|int|index|px)\\b").containsMatchIn(head) &&
                !Regex("\\b(?:f32|f64|float|double|pt)\\b").containsMatchIn(head) &&
                (default as? JsonPrimitive)?.content?.contains('.') != true
        CraftParameter(
            key = key,
            description = value,
            options = alternatives,
            default = default,
            kind = kind,
            min = if (hasValidRange) rangeMin else null,
            max = if (hasValidRange) rangeMax else null,
            integral = integral,
            unit = detectUnit(head),
        )
    }
}

fun craftDefaultParameters(description: String): String =
    buildJsonObject {
        craftParameters(description).forEach { p -> p.default?.let { put(p.key, it) } }
    }.toString()

fun updateCraftParameter(raw: String, key: String, value: JsonElement?): String {
    val previous = parseCraftParameters(raw) ?: return raw
    return JsonObject(
        previous.toMutableMap().apply { if (value == null) remove(key) else put(key, value) }
    ).toString()
}

private fun fixJsonSyntax(raw: String): String {
    val ascii = buildString(raw.length) {
        for (c in raw.trim()) {
            when (c) {
                '“', '”', '„', '«', '»' -> append('"')
                '‘', '’' -> append('\'')
                '\u060C' -> append(',')
                in '\u0660'..'\u0669' -> append(('0'.code + (c.code - 0x0660)).toChar())
                in '\u06F0'..'\u06F9' -> append(('0'.code + (c.code - 0x06F0)).toChar())
                else -> append(c)
            }
        }
    }
    return ascii
        // Strip trailing commas before closing } or ]
        .replace(Regex(",\\s*([}\\]])"), "$1")
        // Quote bare hex colors like `: #ff6600`
        .replace(Regex(":\\s*(#[0-9a-fA-F]{3,8})(?=[,}\\s])"), ": \"$1\"")
}

/**
 * Validates parsed parameters against known Rust schema hints and returns user-facing messages
 * for out-of-range numbers, malformed colors, invalid enums, or wrong JSON types.
 */
fun validateCraftParameters(obj: JsonObject, hints: List<CraftParameter>): List<String> {
    if (hints.isEmpty()) return emptyList()
    val byKey = hints.associateBy { it.key }
    val issues = mutableListOf<String>()
    for ((k, v) in obj) {
        val spec = byKey[k] ?: continue
        if (v is JsonNull) continue
        when (spec.kind) {
            CraftParameterKind.COLOR -> {
                val str = (v as? JsonPrimitive)?.takeIf { it.isString }?.content
                if (str != null && normalizeCraftHexColor(str) == null) {
                    issues += "$k: expected hex color like #ff6b35"
                }
            }
            CraftParameterKind.NUMBER -> {
                val n = (v as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
                if (n == null || !n.isFinite()) {
                    issues += "$k: expected a number"
                } else {
                    if (spec.min != null && n < spec.min) issues += "$k: minimum is ${spec.min}"
                    if (spec.max != null && n > spec.max) issues += "$k: maximum is ${spec.max}"
                }
            }
            CraftParameterKind.BOOL -> {
                val b = (v as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
                if (b == null) issues += "$k: expected true or false"
            }
            CraftParameterKind.ENUM -> {
                val s = (v as? JsonPrimitive)?.takeIf { it.isString }?.content
                if (s == null || s !in spec.options) {
                    issues += "$k: choose one of ${spec.options.take(6).joinToString(", ")}"
                }
            }
            CraftParameterKind.ARRAY -> {
                if (v !is JsonArray) issues += "$k: expected a list like [x, y]"
            }
            CraftParameterKind.OBJECT -> {
                if (v !is JsonObject) issues += "$k: expected an object {...}"
            }
            CraftParameterKind.STRING -> Unit
        }
    }
    return issues
}

/**
 * Attempts to auto-correct broken JSON syntax, unquoted hex colors, Arabic numerals,
 * out-of-range numbers, string-typed booleans/numbers, and case-mismatched enums.
 * Returns null if already valid with no corrections needed or unfixable.
 */
fun autoCorrectCraftParameters(raw: String, hints: List<CraftParameter>): String? {
    val fixedRaw = fixJsonSyntax(raw)
    val parsed = parseCraftParameters(fixedRaw) ?: return null
    val byKey = hints.associateBy { it.key }
    val corrected = linkedMapOf<String, JsonElement>()
    for ((k, v) in parsed) {
        val spec = byKey[k]
        if (spec == null || v is JsonNull) {
            corrected[k] = v
            continue
        }
        corrected[k] = when (spec.kind) {
            CraftParameterKind.COLOR -> {
                val str = (v as? JsonPrimitive)?.content
                str?.let(::normalizeCraftHexColor)?.let(::JsonPrimitive) ?: v
            }
            CraftParameterKind.NUMBER -> {
                val str = (v as? JsonPrimitive)?.content
                str?.let { normalizeCraftNumber(it, spec.min, spec.max, spec.integral) } ?: v
            }
            CraftParameterKind.BOOL -> {
                when ((v as? JsonPrimitive)?.content?.lowercase()) {
                    "true", "1", "yes", "on" -> JsonPrimitive(true)
                    "false", "0", "no", "off" -> JsonPrimitive(false)
                    else -> v
                }
            }
            CraftParameterKind.ENUM -> {
                val s = (v as? JsonPrimitive)?.content
                spec.options.firstOrNull { it.equals(s, ignoreCase = true) }?.let(::JsonPrimitive) ?: v
            }
            else -> v
        }
    }
    val out = JsonObject(corrected).toString()
    return out.takeIf { it != raw }
}

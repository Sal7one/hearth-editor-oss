package dev.hearth.craft

import kotlinx.serialization.json.*

data class CraftCommand(
    val id: String,
    val label: String,
    val menu: List<String>,
    val parameters: String,
    val enabled: Boolean,
    val disabledReason: String?,
    val journal: Boolean,
    val previewable: Boolean,
) {
    val family: String
        get() = menu.firstOrNull() ?: id.substringBefore('.').replaceFirstChar(Char::uppercase)

    companion object {
        fun decode(raw: String): List<CraftCommand> =
            Json.parseToJsonElement(raw).jsonArray.map { value ->
                val o = value.jsonObject
                CraftCommand(
                    o.getValue("id").jsonPrimitive.content,
                    o.getValue("label").jsonPrimitive.content,
                    o["menu"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty(),
                    o["params"]?.jsonPrimitive?.content.orEmpty(),
                    o["enabled"]?.jsonPrimitive?.booleanOrNull == true,
                    o["disabledReason"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content,
                    o["journal"]?.jsonPrimitive?.booleanOrNull == true,
                    o["previewable"]?.jsonPrimitive?.booleanOrNull == true,
                )
            }
    }
}

data class CraftEdit(val id: String, val params: JsonObject = buildJsonObject {}) {
    fun json(): JsonObject = buildJsonObject {
        put("id", id)
        put("params", params)
    }
}

fun List<CraftEdit>.nativeJson(): String = JsonArray(map(CraftEdit::json)).toString()

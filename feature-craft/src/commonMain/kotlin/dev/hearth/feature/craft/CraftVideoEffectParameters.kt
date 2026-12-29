package dev.hearth.feature.craft

import kotlinx.serialization.json.*

const val CRAFT_VIDEO_STACK_PARAMETER = "effects.setParam"

/** Native slider limits. Only fields with explicit FilmCraft bounds can become controls. */
data class CraftVideoEffectRange(
    val id: String, val label: String, val min: Double, val max: Double, val unit: String,
)

internal data class CraftVideoEffectAxis(val range: CraftVideoEffectRange, val saved: Double)

private fun JsonObject.textField(key: String) =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.numberField(key: String) =
    (get(key) as? JsonPrimitive)?.takeUnless { it.isString }

fun craftVideoEffectRanges(info: JsonObject): List<CraftVideoEffectRange> {
    if (info.textField("id") !in craftRemovableVideoEffects || info.textField("kind")?.lowercase() != "video")
        return emptyList()
    val fields = (info["paramInfo"] as? JsonArray)?.takeIf { it.size <= 512 } ?: return emptyList()
    val ids = mutableSetOf<String>()
    return buildList {
        for (field in fields) {
            val param = field as? JsonObject ?: continue
            val id = param.textField("id")?.takeIf { it.isNotBlank() && it.length <= 128 } ?: continue
            if (!ids.add(id)) return emptyList()
            if (param.textField("type") != "float") continue
            val min = param.numberField("min")?.doubleOrNull ?: continue
            val max = param.numberField("max")?.doubleOrNull ?: continue
            if (min !in -1e6..1e6 || max !in -1e6..1e6 || max - min < .01 || min.toFloat() >= max.toFloat()) continue
            add(CraftVideoEffectRange(id, param.textField("label")?.takeIf { it.isNotBlank() } ?: id,
                min, max, param.textField("unit").orEmpty()))
        }
    }
}

/** Match by instance, including duplicates. Never replace a keyed parameter with a constant. */
internal fun craftVideoEffectAxes(
    context: CraftVideoEffectStackContext, index: Int, looks: List<CraftVideoLook>,
): List<CraftVideoEffectAxis> {
    val row = context.effects.getOrNull(index) as? JsonObject ?: return emptyList()
    val id = row.textField("effect") ?: return emptyList()
    if (id !in craftRemovableVideoEffects || row.numberField("enabled")?.booleanOrNull != true) return emptyList()
    val params = row["params"] as? JsonObject ?: return emptyList()
    val look = looks.singleOrNull { it.id == id } ?: return emptyList()
    return look.controls.mapNotNull { range ->
        val param = params[range.id] as? JsonObject ?: return@mapNotNull null
        if (param.numberField("keyframes")?.intOrNull != 0) return@mapNotNull null
        val raw = param.textField("value") ?: return@mapNotNull null
        if (!raw.startsWith("Float(") || !raw.endsWith(')')) return@mapNotNull null
        val saved = raw.substring(6, raw.lastIndex).toDoubleOrNull() ?: return@mapNotNull null
        if (saved !in range.min..range.max) return@mapNotNull null
        CraftVideoEffectAxis(range, saved)
    }
}

/** Validate the exact edit on staging, preview and Apply. Other stack actions keep their legacy schema. */
fun craftVideoStackCommandIndex(
    command: String, context: CraftVideoEffectStackContext, params: JsonObject, looks: List<CraftVideoLook>,
): Int? {
    if (command in craftVideoEffectStackCommands) return craftVideoEffectRemoveIndex(context.clipId, params.toString())
    if (command != CRAFT_VIDEO_STACK_PARAMETER || params.keys != setOf("clip", "effect", "param", "value")) return null
    val clip = params.numberField("clip")?.longOrNull ?: return null
    if (clip <= 0 || clip.toString() != context.clipId) return null
    val index = params.numberField("effect")?.intOrNull?.takeIf { it in 0..255 } ?: return null
    val param = params.textField("param") ?: return null
    val value = params.numberField("value")?.doubleOrNull ?: return null
    val axis = craftVideoEffectAxes(context, index, looks).singleOrNull { it.range.id == param } ?: return null
    return index.takeIf { value != axis.saved && value in axis.range.min..axis.range.max }
}

internal fun craftVideoEffectAdjustment(clip: Long, index: Int, param: String, value: Double) = buildJsonObject {
    put("clip", clip)
    put("effect", index)
    put("param", param)
    put("value", value)
}

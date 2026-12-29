package com.sal7one.heartheditor

import dev.hearth.feature.craft.CraftPhotoPanelId
import dev.hearth.feature.craft.CraftTimelinePanelId
import kotlinx.serialization.json.*

/**
 * The semantic log is not a replay log. Only the explicitly listed numeric settings, fixed UI
 * choices, and native command IDs may leave the in-memory editor state. In particular, arbitrary
 * text, filenames, provider errors, paths, media and model prompts are never copied into it.
 */
internal object CraftTracePrivacy {
    private val numberKeys = setOf(
        "time", "intensity", "brightness", "contrast", "exposure", "offset", "gamma",
        "vibrance", "saturation", "hue", "opacity", "fill", "width", "height", "x", "y",
        "left", "top", "right", "bottom", "radius", "amount", "size", "hardness", "flow",
        "angle", "rotation", "scale", "speed", "duration", "feather", "threshold", "levels",
    )
    private val boolKeys = setOf(
        "visible", "enabled", "legacy", "preserveTransparency", "antiAlias", "locked",
    )
    private val panels = setOf("ADJUST", "CROP", "PAINT", "SELECT", "LAYERS", "TIMELINE", "AUDIO", "TEXT", "TOOLS", "EXPORT")
    private val formats = setOf("png", "jpeg", "jpg", "webp", "mp4", "mov", "webm")
    private val candidateIds = setOf(
        "photo.mono", "photo.adjust.brighter", "photo.adjust.darker", "photo.adjust.more_contrast", "photo.adjust.less_contrast",
        "video.split.playhead", "video.trim.start.one_frame", "video.trim.end.one_frame", "video.speed.half", "video.speed.double",
        "video.effect.black_white", "video.effect.invert",
        "video.effect_split.black_white", "video.effect_split.invert",
    ) + listOf("left", "right", "top", "bottom").flatMap { listOf("photo.half.$it", "photo.mono.half.$it") } +
        listOf("left", "right", "180").flatMap { listOf("photo.rotate.$it", "photo.mono.rotate.$it") }
    private val commandId = Regex("[A-Za-z0-9._:-]{1,128}")
    private val adapterCommands = setOf("hearth.place", "hearth.photo.intensity")
    private val suggestionPanelIds = (CraftPhotoPanelId.entries.map { it.id } + CraftTimelinePanelId.entries.map { it.id })
        .map(::JsonPrimitive).toSet()
    private val suggestionSources = setOf(JsonPrimitive("context"), JsonPrimitive("d3"), JsonPrimitive("gemma2"))
    private val suggestionOutcomes = setOf("shown", "stale", "unsupported", "abstained", "unavailable")
        .map(::JsonPrimitive).toSet()

    fun panelSuggestion(details: JsonObject): JsonObject = buildJsonObject {
        val source = (details["source"] as? JsonPrimitive)?.takeIf { it in suggestionSources }
        val outcome = (details["outcome"] as? JsonPrimitive)?.takeIf { it in suggestionOutcomes }
        val offered = (details["panels"] as? JsonArray)?.takeIf { panels ->
            panels.size in 1..suggestionPanelIds.size && panels.distinct().size == panels.size &&
                panels.all { it in suggestionPanelIds }
        }
        source?.let { put("source", it) }
        outcome?.let { put("outcome", it) }
        offered?.let { put("panels", it) }
        if (source == null || outcome == null || offered == null || details.size != 3) put("redacted", true)
    }

    /** [trustedCommands] must come from the active pinned native engine's command catalog. */
    fun command(value: String?, trustedCommands: Set<String>): String? =
        value?.takeIf { commandId.matches(it) && (it in adapterCommands || it in trustedCommands) }

    fun filter(details: JsonObject, trustedCommands: Set<String> = emptySet()): JsonObject {
        val result = buildJsonObject {
        var omitted = false
        if (details.size > 64) omitted = true
        for ((key, value) in details.entries.take(64)) {
            when (key) {
                "commands" -> {
                    val commands = value as? JsonArray
                    if (commands == null) { omitted = true; continue }
                    if (commands.size > 32) omitted = true
                    put("commands", JsonArray(commands.take(32).map { entry ->
                        val obj = entry as? JsonObject ?: run {
                            omitted = true
                            return@map buildJsonObject { put("redacted", true) }
                        }
                        val id = (obj["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                        val approved = command(id, trustedCommands)
                        if (approved == null) {
                            omitted = true
                            return@map buildJsonObject { put("redacted", true) }
                        }
                        if (obj.keys.any { it != "id" && it != "params" }) omitted = true
                        if ("params" in obj && obj["params"] !is JsonObject) omitted = true
                        val params = obj["params"] as? JsonObject
                        buildJsonObject {
                            put("id", approved)
                            if (params != null) put("params", safeScalars(params))
                        }
                    }))
                }
                "parameters" -> if (value is JsonObject) put("parameters", safeScalars(value)) else omitted = true
                "action" -> if (value == JsonPrimitive("seek")) put("action", "seek") else omitted = true
                "panel" -> if ((value as? JsonPrimitive)?.contentOrNull in panels) put("panel", value) else omitted = true
                "format" -> if ((value as? JsonPrimitive)?.contentOrNull?.lowercase() in formats) put("format", value) else omitted = true
                "candidate" -> if ((value as? JsonPrimitive)?.contentOrNull in candidateIds) put("candidate", value) else omitted = true
                else -> {
                    val safe = safeScalar(key, value)
                    if (safe == null) omitted = true else put(key, safe)
                }
            }
        }
            if (omitted) put("redacted", true)
        }
        // CraftTraceEvent enforces a 64 KiB details bound. Cap lower to avoid dropping the entire
        // event when many valid numeric parameters and commands arrive together.
        return if (result.toString().encodeToByteArray().size <= 48 * 1024) result
        else buildJsonObject {
            (result["commands"] as? JsonArray)?.let { commands ->
                put("commands", JsonArray(commands.map { entry ->
                    buildJsonObject {
                        (entry as? JsonObject)?.get("id")?.let { put("id", it) }
                        put("redacted", true)
                    }
                }))
            }
            put("redacted", true)
        }
    }

    private fun safeScalars(source: JsonObject): JsonObject = buildJsonObject {
        var omitted = false
        source.entries.take(64).forEach { (key, value) ->
            val safe = safeScalar(key, value)
            if (safe == null) omitted = true else put(key, safe)
        }
        if (source.size > 64 || omitted) put("redacted", true)
    }

    private fun safeScalar(key: String, value: JsonElement): JsonPrimitive? {
        val primitive = value as? JsonPrimitive ?: return null
        if (primitive.isString || primitive.content.length > 32) return null
        if (key in boolKeys && primitive.booleanOrNull != null) return primitive
        if (key in numberKeys && primitive.doubleOrNull?.isFinite() == true) return primitive
        return null
    }
}

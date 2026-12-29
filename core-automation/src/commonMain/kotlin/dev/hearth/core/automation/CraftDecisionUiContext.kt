package dev.hearth.core.automation

import kotlinx.serialization.json.*

private const val MAX_TIMELINE_TICKS = 21_946_982_400_000_000L

/** Rebuild from a strict field and value allowlist; arbitrary nested JSON and strings cannot pass. */
fun craftDecisionUiContext(input: JsonObject?): JsonObject? {
    if (input == null) return null
    val editors = setOf("PHOTO", "VIDEO")
    val panels = setOf("ADJUST", "CROP", "PAINT", "SELECT", "LAYERS", "TIMELINE", "AUDIO", "TEXT", "TOOLS", "EXPORT")
    val selections = setOf("NONE", "ONE_PHOTO_LAYER", "ONE_VIDEO_CLIP", "ONE_AUDIO_CLIP", "ONE_OTHER_CLIP", "MULTIPLE", "UNKNOWN")
    fun enumValue(key: String, allowed: Set<String>): String? =
        (input[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it in allowed }
    fun integer(key: String, range: LongRange): Long? =
        (input[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull?.takeIf { it in range }
    fun boolean(key: String): Boolean? =
        (input[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
    return buildJsonObject {
        enumValue("editor", editors)?.let { put("editor", it) }
        enumValue("panel", panels)?.let { put("panel", it) }
        enumValue("selection", selections)?.let { put("selection", it) }
        listOf("width", "height").forEach { key -> integer(key, 1L..32768L)?.let { put(key, it) } }
        listOf("positionTicks", "durationTicks").forEach { key ->
            integer(key, 0L..MAX_TIMELINE_TICKS)?.let { put(key, it) }
        }
        listOf("playing", "seekReady", "busy", "previewBusy", "previewReady", "hasDraft", "canUndo", "canRedo").forEach { key ->
            boolean(key)?.let { put(key, it) }
        }
        integer("availablePreviewTools", 0L..256L)?.let { put("availablePreviewTools", it) }
    }
}

/**
 * Facts shared by both on-device rankers. Panel suggestions capture a flat UI snapshot,
 * while photo and clip offers wrap the same fields in "ui". Never copy an untrusted
 * context or nested value into a model request, even for an entirely local inference.
 */
fun craftDecisionEditorFacts(context: JsonObject): JsonObject = buildJsonObject {
    fun text(key: String) = (context[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    fun number(key: String, range: LongRange) =
        (context[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull?.takeIf { it in range }

    val snapshot = context["ui"] as? JsonObject
        ?: context.takeIf { text("editor") == "PHOTO" || text("editor") == "VIDEO" }
    val ui = craftDecisionUiContext(snapshot)?.takeIf { it.isNotEmpty() }
    if (ui != null) put("ui", ui)
    listOf("width", "height").forEach { key ->
        number(key, 1L..300_000L)?.takeUnless { ui?.get(key) == JsonPrimitive(it) }?.let { put(key, it) }
    }
    listOf("clipDurationTicks", "playheadTicks", "ticksPerFrame").forEach { key ->
        number(key, 0L..MAX_TIMELINE_TICKS)?.let { put(key, it) }
    }
    if (ui?.get("editor") == JsonPrimitive("VIDEO")) {
        val start = number("selectionStartTicks", 0L..MAX_TIMELINE_TICKS)
        val end = number("selectionEndExclusiveTicks", 1L..MAX_TIMELINE_TICKS)
        if (start != null && end != null && start < end) {
            put("selectionStartTicks", start)
            put("selectionEndExclusiveTicks", end)
        }
    }
    if (text("editor") == "photo") {
        put("editor", "photo")
        number("layers", 1L..100_000L)?.let { put("layers", it) }
        text("activeLayerKind")?.let { put("activeLayerKind", photoDecisionLayerKind(it)) }
        listOf("hasSelection", "hasLayerMask").forEach { key ->
            (context[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull?.let { put(key, it) }
        }
    }
    if (text("editor") == "FilmCraft") {
        put("editor", "FilmCraft")
        text("category")?.takeIf { value -> VideoEditGroup.entries.any { it.name.lowercase() == value } }
            ?.let { put("category", it) }
        number("clips", 1L..10_000L)?.let { put("clips", it) }
        if (text("target") == "selected video clip") put("target", "selected video clip")
    }
    // Product demos include this layout hint, never the source names or paths.
    val sheet = "Each row is one source. Columns show early, middle and late frames."
    if (text("sheet") == sheet) put("sheet", sheet)
}

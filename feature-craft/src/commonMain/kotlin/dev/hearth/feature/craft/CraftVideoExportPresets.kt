package dev.hearth.feature.craft

import kotlinx.serialization.json.*

internal data class VideoExportPreset(val width: Int, val height: Int, val fps: Int)

/** Prefer the sequence orientation, preserving the option to export another shape. */
internal fun videoExportPresets(width: Int, height: Int): List<VideoExportPreset> {
    val landscape = listOf(
        VideoExportPreset(1920, 1080, 30),
        VideoExportPreset(1920, 1080, 60),
        VideoExportPreset(1280, 720, 30),
        VideoExportPreset(3840, 2160, 30),
    )
    val portrait = landscape.map { VideoExportPreset(it.height, it.width, it.fps) }
    val square = VideoExportPreset(1080, 1080, 30)
    return when {
        width <= 0 || height <= 0 || width > height -> landscape + portrait + square
        width < height -> portrait + landscape + square
        else -> listOf(square) + landscape + portrait
    }
}

/** Explicit preset selections supersede only the matching advanced fields. */
internal fun JsonObject.withoutVideoPresetOverrides() =
    JsonObject(this - setOf("width", "height", "fps", "preset"))

/** Stable review IDs shared with Workshop. Neither a preset nor a raw format starts a job. */
internal data class VideoDelivery(
    val id: String,
    val format: String,
    val size: VideoExportPreset? = null,
    val options: JsonObject = JsonObject(emptyMap()),
)

internal fun videoDeliveries(width: Int, height: Int): List<VideoDelivery> {
    fun fit(shortEdge: Int, rate: Int): VideoExportPreset {
        // Use even dimensions for FilmCraft's chroma subsampling, also on non-16:9 sequences.
        val w = if (width > 0 && height > 0) width else 16
        val h = if (width > 0 && height > 0) height else 9
        val factor = minOf(shortEdge.toDouble() / minOf(w, h), 3840.0 / maxOf(w, h))
        fun side(value: Int) = ((value * factor + 1).toInt() / 2 * 2).coerceAtLeast(2)
        return VideoExportPreset(side(w), side(h), rate)
    }
    return listOf(
        VideoDelivery("original", "h264"),
        VideoDelivery("share", "h264", fit(720, 30), buildJsonObject { put("bitrateKbps", 4_000) }),
        VideoDelivery("full_hd", "h264", fit(1080, 30), buildJsonObject { put("bitrateKbps", 8_000) }),
        VideoDelivery("compact", "hevc", fit(1080, 30), buildJsonObject { put("bitrateKbps", 4_000) }),
        VideoDelivery("master", "prores", options = buildJsonObject { put("proresProfile", "hq") }),
        VideoDelivery("gif", "gif", fit(480, 12)),
        VideoDelivery("audio", "wav"),
    )
}

internal val audioExportIds = setOf("wav", "aiff", "aac", "flac")

internal fun videoExportSeed(id: String?, deliveries: List<VideoDelivery>): VideoDelivery? {
    if (id == null) return deliveries.first()
    if (id.startsWith("format_")) {
        val format = id.removePrefix("format_")
        return if (format in videoExportFormats) VideoDelivery(id, format) else null
    }
    return deliveries.firstOrNull { it.id == id }
}

internal data class ExportSpan(val start: Long, val end: Long)

/** The clip supplies bounds only. All visible and audible tracks in the interval are included. */
internal fun CraftWorkspaceState.exportSpan(): ExportSpan? {
    val selected = clips.singleOrNull { it.selected } ?: return null
    if (selected.start < 0 || selected.start >= duration || selected.duration !in 1..duration - selected.start) return null
    return ExportSpan(selected.start, selected.start + selected.duration)
}

internal enum class VideoExportIssue { SIZE, EVEN, RATE, MULTIPLE_FILES, FORMAT, SETTINGS, TOO_LARGE }

internal data class VideoExportReview(val issue: VideoExportIssue? = null, val request: JsonObject? = null) {
    val json: String? = request?.toString()
}

private val exportTimeKeys = setOf(
    "range", "startTime", "startSeconds", "startFrame", "startTimecode",
    "endTime", "endSeconds", "endFrame", "endTimecode",
)

internal fun JsonObject.withoutExportRange(): JsonObject {
    val remaining = this - exportTimeKeys
    val nested = remaining["settings"] as? JsonObject ?: return JsonObject(remaining)
    return JsonObject(remaining + ("settings" to JsonObject(nested - "range")))
}

private fun JsonElement?.primitive() = this as? JsonPrimitive
private fun JsonElement?.unsignedInt() = primitive()?.takeUnless { it.isString }?.intOrNull

private fun JsonElement?.validRate(): Boolean {
    val value = primitive() ?: return false
    val number = if (value.isString) {
        val parts = value.content.split('/')
        if (parts.size != 2) return false
        val num = parts[0].toUIntOrNull() ?: return false
        val den = parts[1].toUIntOrNull()?.takeIf { it > 0u } ?: return false
        num.toDouble() / den.toDouble()
    } else value.doubleOrNull ?: return false
    return number > 0 && number <= 1000
}

/** Validate the actual merged request before opening a destination. Native resolve is authoritative. */
internal fun reviewVideoExport(
    format: String,
    width: String = "",
    height: String = "",
    fps: String = "",
    audio: Boolean = true,
    captions: Boolean = false,
    extras: JsonObject? = JsonObject(emptyMap()),
    span: ExportSpan? = null,
): VideoExportReview {
    if (extras == null) return VideoExportReview(VideoExportIssue.SETTINGS)
    if (format !in videoExportFormats) return VideoExportReview(VideoExportIssue.FORMAT)
    val audioOnly = format in audioExportIds
    val nested = extras["settings"] as? JsonObject
    if ("settings" in extras && nested == null) return VideoExportReview(VideoExportIssue.SETTINGS)
    for (entry in listOfNotNull(extras, nested)) {
        for (key in listOf("captionSidecar", "caption_sidecar")) {
            val value = entry[key] ?: continue
            if (value != JsonNull && value.primitive()?.content !in setOf("", "none"))
                return VideoExportReview(VideoExportIssue.MULTIPLE_FILES)
        }
        if (entry["format"]?.let { it.primitive()?.content != format } == true)
            return VideoExportReview(VideoExportIssue.FORMAT)
        if ("path" in entry || "wait" in entry || "sequence" in entry)
            return VideoExportReview(VideoExportIssue.SETTINGS)
    }
    if (audioOnly && (extras.keys.any { it in setOf("width", "height", "fps", "scale") } ||
            extras["audio"] == JsonPrimitive(false) || extras["burnCaptions"] == JsonPrimitive(true)) ||
        format == "gif" && extras["audio"] == JsonPrimitive(true))
        return VideoExportReview(VideoExportIssue.FORMAT)

    if (span != null && (span.start < 0 || span.end <= span.start)) return VideoExportReview(VideoExportIssue.SETTINGS)
    val settings = buildJsonObject {
        put("format", format)
        if (!audioOnly) {
            put("audio", format != "gif" && audio)
            put("burnCaptions", captions)
            if (width.isNotBlank()) put("width", width.toIntOrNull() ?: 0)
            if (height.isNotBlank()) put("height", height.toIntOrNull() ?: 0)
            if (fps.isNotBlank()) put("fps", fps.toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0)
        }
        val overrides = if (span != null) extras.withoutExportRange() else extras
        overrides.forEach { (key, value) -> put(key, value) }
        if (span != null) {
            put("range", "custom")
            put("startTime", span.start)
            put("endTime", span.end)
        } else if (extras.keys.none { it in exportTimeKeys } &&
            nested?.containsKey("range") != true) {
            put("range", "entire")
        }
    }
    if ("width" in settings || "height" in settings) {
        val w = settings["width"].unsignedInt() ?: 0
        val h = settings["height"].unsignedInt() ?: 0
        if (w !in 2..32_768 || h !in 2..32_768 || w.toLong() * h > 268_435_456L)
            return VideoExportReview(VideoExportIssue.SIZE)
        if (format != "gif" && (w % 2 != 0 || h % 2 != 0))
            return VideoExportReview(VideoExportIssue.EVEN)
    }
    if ("fps" in settings && !settings["fps"].validRate()) return VideoExportReview(VideoExportIssue.RATE)
    if (listOf("audio", "burnCaptions").any { key ->
            key in settings && settings[key].primitive()?.let { !it.isString && it.booleanOrNull != null } != true
        }) return VideoExportReview(VideoExportIssue.SETTINGS)
    val reviewed = VideoExportReview(request = settings)
    if (reviewed.json!!.encodeToByteArray().size > 65_536) return VideoExportReview(VideoExportIssue.TOO_LARGE)
    return reviewed
}

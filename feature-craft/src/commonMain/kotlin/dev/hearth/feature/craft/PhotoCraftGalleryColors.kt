package dev.hearth.feature.craft

import kotlinx.serialization.json.*

private val galleryInkPaper = setOf("basRelief", "chalkCharcoal", "charcoal", "conteCrayon", "graphicPen", "halftonePattern", "notePaper", "photocopy", "plaster", "reticulation", "stamp", "tornEdges", "grain")

/** Only expose colors that PhotoCraft actually consumes for this gallery filter. */
internal fun photoGalleryColorKeys(filter: String): List<String> = when (filter) {
    "coloredPencil", "diffuseGlow" -> listOf("background")
    "neonGlow" -> listOf("foreground", "background", "glowColor")
    "stainedGlass" -> listOf("foreground")
    "filter.render.clouds", "filter.render.differenceClouds", "filter.render.fibers" -> listOf("foreground", "background")
    "filter.other.colorToAlpha" -> listOf("color")
    "filter.pixelate.pointillize" -> listOf("background")
    in galleryInkPaper -> listOf("foreground", "background")
    else -> emptyList()
}

internal sealed interface PhotoGalleryColor {
    data object SessionDefault : PhotoGalleryColor
    data object Unsupported : PhotoGalleryColor
    data class Known(val channels: List<JsonPrimitive>, val inherited: Boolean) : PhotoGalleryColor
}

/** PhotoCraft accepts #RRGGBB or RGB(A) arrays; retain native numeric precision until edited. */
internal fun photoGalleryColor(effect: JsonObject, gallery: JsonObject, key: String): PhotoGalleryColor {
    val local = effect["params"] as? JsonObject ?: effect
    val raw = local[key] ?: gallery[key]
    val inherited = local[key] == null
    if (raw == null) return if (key == "glowColor") PhotoGalleryColor.Known(
        listOf(JsonPrimitive(0), JsonPrimitive(.62), JsonPrimitive(1), JsonPrimitive(1)), true
    ) else PhotoGalleryColor.SessionDefault
    val channels = when (raw) {
        is JsonPrimitive -> {
            val text = raw.takeIf { it.isString }?.content ?: return PhotoGalleryColor.Unsupported
            if (!text.matches(Regex("#[0-9a-fA-F]{6}"))) return PhotoGalleryColor.Unsupported
            listOf(1, 3, 5).map { JsonPrimitive(text.substring(it, it + 2).toInt(16) / 255.0) } + JsonPrimitive(1)
        }
        is JsonArray -> {
            if (raw.size !in 3..4) return PhotoGalleryColor.Unsupported
            val parts = raw.map { value ->
                (value as? JsonPrimitive)?.takeUnless { it.isString }
                    ?.takeIf { it.doubleOrNull?.let { number -> number.isFinite() && number in 0.0..1.0 } == true }
                    ?: return PhotoGalleryColor.Unsupported
            }
            if (parts.size == 3) parts + JsonPrimitive(1) else parts
        }
        else -> return PhotoGalleryColor.Unsupported
    }
    return PhotoGalleryColor.Known(channels, inherited)
}

/** The caller explicitly chooses an entry; the write is local to that effect. */
internal fun photoGalleryColorUpdate(effect: JsonObject, key: String, channels: List<JsonPrimitive>): JsonObject {
    require(channels.size == 4 && channels.all { !it.isString && it.doubleOrNull?.let { number -> number.isFinite() && number in 0.0..1.0 } == true })
    return photoGalleryUpdateSetting(effect, key, JsonArray(channels))
}

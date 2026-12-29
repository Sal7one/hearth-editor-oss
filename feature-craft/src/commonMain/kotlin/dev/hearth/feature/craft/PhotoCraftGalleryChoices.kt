package dev.hearth.feature.craft

import kotlinx.serialization.json.*

internal data class PhotoGalleryChoice(val key: String, val label: String, val options: List<String>)
private val textures = listOf("canvas", "brick", "burlap", "sandstone")
private val lights = listOf("top", "topRight", "right", "bottomRight", "bottom", "bottomLeft", "left", "topLeft")
private val strokes = listOf("rightDiagonal", "horizontal", "leftDiagonal", "vertical")

/** Choice order is native order; the first item is PhotoCraft's default. */
internal fun photoGalleryChoices(filter: String): List<PhotoGalleryChoice> = when (filter) {
    "paintDaubs" -> listOf(PhotoGalleryChoice("brushType", "Brush type", listOf("simple", "lightRough", "darkRough", "wideSharp", "wideBlurry", "sparkle")))
    "roughPastels" -> listOf(PhotoGalleryChoice("texture", "Texture", textures), PhotoGalleryChoice("light", "Light direction", listOf("bottom", "bottomLeft", "left", "topLeft", "top", "topRight", "right", "bottomRight")))
    "underpainting", "conteCrayon", "texturizer" -> listOf(PhotoGalleryChoice("texture", "Texture", textures), PhotoGalleryChoice("light", "Light direction", lights))
    "sprayedStrokes", "graphicPen" -> listOf(PhotoGalleryChoice("strokeDirection", "Stroke direction", strokes))
    "glass" -> listOf(PhotoGalleryChoice("texture", "Texture", listOf("frosted", "blocks", "canvas", "tinyLens")))
    "basRelief" -> listOf(PhotoGalleryChoice("light", "Light direction", listOf("bottom", "bottomLeft", "left", "topLeft", "top", "topRight", "right", "bottomRight")))
    "halftonePattern" -> listOf(PhotoGalleryChoice("patternType", "Pattern", listOf("dot", "circle", "line")))
    "plaster" -> listOf(PhotoGalleryChoice("light", "Light direction", lights))
    "grain" -> listOf(PhotoGalleryChoice("grainType", "Grain type", listOf("regular", "soft", "sprinkles", "clumped", "contrasty", "enlarged", "stippled", "horizontal", "vertical", "speckle")))
    else -> emptyList()
}

internal fun photoGalleryBooleanKeys(filter: String): List<String> =
    if (filter in setOf("roughPastels", "underpainting", "glass", "conteCrayon", "texturizer")) listOf("invert") else emptyList()

/** Numeric native choice indices also occur in existing stacks; validate before changing them. */
internal fun photoGalleryChoiceValue(effect: JsonObject, choice: PhotoGalleryChoice): String? {
    val values = effect["params"] as? JsonObject ?: effect
    val value = values[choice.key] ?: return choice.options.firstOrNull()
    val primitive = value as? JsonPrimitive ?: return null
    if (primitive.isString) return choice.options.firstOrNull { it.equals(primitive.content, ignoreCase = true) }
    return primitive.intOrNull?.let { choice.options.getOrNull(it) }
}

internal fun photoGalleryBooleanValue(effect: JsonObject, key: String): Boolean? {
    val values = effect["params"] as? JsonObject ?: effect
    val value = values[key] ?: return false
    val primitive = value as? JsonPrimitive ?: return null
    if (primitive.isString) return null
    primitive.booleanOrNull?.let { return it }
    return primitive.intOrNull?.let { it != 0 }
}

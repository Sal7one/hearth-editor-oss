package dev.hearth.feature.craft

import kotlinx.serialization.json.*

/** A small, source-backed subset of native gallery parameters; unknown effects stay intact. */
internal data class PhotoGallerySetting(val key: String, val label: String, val initial: Float, val min: Float, val max: Float)

internal fun photoGallerySettings(filter: String): List<PhotoGallerySetting>? = when (filter) {
    "coloredPencil" -> listOf(PhotoGallerySetting("pencilWidth", "Pencil width", 4f, 1f, 24f), PhotoGallerySetting("strokePressure", "Stroke pressure", 8f, 0f, 15f), PhotoGallerySetting("paperBrightness", "Paper brightness", 25f, 0f, 50f))
    "cutout" -> listOf(PhotoGallerySetting("numberOfLevels", "Levels", 4f, 2f, 8f), PhotoGallerySetting("edgeSimplicity", "Edge simplicity", 4f, 0f, 10f), PhotoGallerySetting("edgeFidelity", "Edge fidelity", 2f, 1f, 3f))
    "dryBrush" -> listOf(PhotoGallerySetting("brushSize", "Brush size", 2f, 0f, 10f), PhotoGallerySetting("brushDetail", "Brush detail", 8f, 0f, 10f), PhotoGallerySetting("texture", "Texture", 1f, 1f, 3f))
    "filmGrain" -> listOf(PhotoGallerySetting("grain", "Grain", 4f, 0f, 20f), PhotoGallerySetting("highlightArea", "Highlight area", 0f, 0f, 20f), PhotoGallerySetting("intensity", "Grain intensity", 10f, 0f, 10f))
    "watercolor" -> listOf(PhotoGallerySetting("brushDetail", "Brush detail", 9f, 1f, 14f), PhotoGallerySetting("shadowIntensity", "Shadow intensity", 1f, 0f, 10f), PhotoGallerySetting("texture", "Texture", 1f, 1f, 3f))
    "charcoal" -> listOf(PhotoGallerySetting("charcoalThickness", "Charcoal thickness", 1f, 1f, 7f), PhotoGallerySetting("detail", "Detail", 5f, 0f, 5f), PhotoGallerySetting("lightDarkBalance", "Light/dark balance", 50f, 0f, 100f))
    "glowingEdges" -> listOf(PhotoGallerySetting("edgeWidth", "Edge width", 2f, 1f, 14f), PhotoGallerySetting("edgeBrightness", "Edge brightness", 6f, 0f, 20f), PhotoGallerySetting("smoothness", "Smoothness", 5f, 1f, 15f))
    "stainedGlass" -> listOf(PhotoGallerySetting("cellSize", "Cell size", 10f, 2f, 50f), PhotoGallerySetting("borderThickness", "Border thickness", 4f, 1f, 20f), PhotoGallerySetting("lightIntensity", "Light intensity", 3f, 0f, 10f))
    "glass" -> listOf(PhotoGallerySetting("distortion", "Distortion", 5f, 0f, 20f), PhotoGallerySetting("smoothness", "Smoothness", 3f, 1f, 15f), PhotoGallerySetting("scaling", "Scaling", 100f, 50f, 200f))
    "fresco" -> listOf(PhotoGallerySetting("brushSize", "Brush size", 2f, 0f, 10f), PhotoGallerySetting("brushDetail", "Brush detail", 8f, 0f, 10f), PhotoGallerySetting("texture", "Texture", 1f, 1f, 3f))
    "posterEdges" -> listOf(PhotoGallerySetting("edgeThickness", "Edge thickness", 2f, 0f, 10f), PhotoGallerySetting("edgeIntensity", "Edge intensity", 1f, 0f, 10f), PhotoGallerySetting("posterization", "Posterization", 2f, 0f, 6f))
    "sponge" -> listOf(PhotoGallerySetting("brushSize", "Brush size", 2f, 0f, 10f), PhotoGallerySetting("definition", "Definition", 12f, 0f, 25f), PhotoGallerySetting("smoothness", "Smoothness", 5f, 1f, 15f))
    "accentedEdges" -> listOf(PhotoGallerySetting("edgeWidth", "Edge width", 2f, 1f, 14f), PhotoGallerySetting("edgeBrightness", "Edge brightness", 38f, 0f, 50f), PhotoGallerySetting("smoothness", "Smoothness", 5f, 1f, 15f))
    "angledStrokes" -> listOf(PhotoGallerySetting("directionBalance", "Direction balance", 50f, 0f, 100f), PhotoGallerySetting("strokeLength", "Stroke length", 15f, 3f, 50f), PhotoGallerySetting("sharpness", "Sharpness", 3f, 0f, 10f))
    "crosshatch" -> listOf(PhotoGallerySetting("strokeLength", "Stroke length", 9f, 3f, 50f), PhotoGallerySetting("sharpness", "Sharpness", 6f, 0f, 20f), PhotoGallerySetting("strength", "Strength", 1f, 1f, 3f))
    "darkStrokes" -> listOf(PhotoGallerySetting("balance", "Balance", 5f, 0f, 10f), PhotoGallerySetting("blackIntensity", "Black intensity", 6f, 0f, 10f), PhotoGallerySetting("whiteIntensity", "White intensity", 2f, 0f, 10f))
    "inkOutlines" -> listOf(PhotoGallerySetting("strokeLength", "Stroke length", 4f, 1f, 50f), PhotoGallerySetting("darkIntensity", "Dark intensity", 20f, 0f, 50f), PhotoGallerySetting("lightIntensity", "Light intensity", 10f, 0f, 50f))
    "spatter" -> listOf(PhotoGallerySetting("sprayRadius", "Spray radius", 10f, 0f, 25f), PhotoGallerySetting("smoothness", "Smoothness", 5f, 1f, 15f))
    "oceanRipple" -> listOf(PhotoGallerySetting("rippleSize", "Ripple size", 9f, 1f, 15f), PhotoGallerySetting("rippleMagnitude", "Ripple magnitude", 9f, 0f, 20f))
    "chrome" -> listOf(PhotoGallerySetting("detail", "Detail", 4f, 0f, 10f), PhotoGallerySetting("smoothness", "Smoothness", 7f, 0f, 10f))
    "notePaper" -> listOf(PhotoGallerySetting("imageBalance", "Image balance", 25f, 0f, 50f), PhotoGallerySetting("graininess", "Graininess", 10f, 0f, 20f), PhotoGallerySetting("relief", "Relief", 11f, 0f, 25f))
    "photocopy" -> listOf(PhotoGallerySetting("detail", "Detail", 7f, 1f, 24f), PhotoGallerySetting("darkness", "Darkness", 8f, 1f, 50f))
    "reticulation" -> listOf(PhotoGallerySetting("density", "Density", 12f, 0f, 50f), PhotoGallerySetting("foregroundLevel", "Foreground level", 40f, 0f, 50f), PhotoGallerySetting("backgroundLevel", "Background level", 5f, 0f, 50f))
    "stamp" -> listOf(PhotoGallerySetting("lightDarkBalance", "Light/dark balance", 25f, 0f, 50f), PhotoGallerySetting("smoothness", "Smoothness", 5f, 1f, 50f))
    "tornEdges" -> listOf(PhotoGallerySetting("imageBalance", "Image balance", 25f, 0f, 50f), PhotoGallerySetting("smoothness", "Smoothness", 11f, 1f, 15f), PhotoGallerySetting("contrast", "Contrast", 17f, 1f, 25f))
    "waterPaper" -> listOf(PhotoGallerySetting("fiberLength", "Fiber length", 15f, 3f, 50f), PhotoGallerySetting("brightness", "Brightness", 60f, 0f, 100f), PhotoGallerySetting("contrast", "Contrast", 80f, 0f, 100f))
    "craquelure" -> listOf(PhotoGallerySetting("crackSpacing", "Crack spacing", 15f, 2f, 100f), PhotoGallerySetting("crackDepth", "Crack depth", 6f, 0f, 10f), PhotoGallerySetting("crackBrightness", "Crack brightness", 9f, 0f, 10f))
    "mosaicTiles" -> listOf(PhotoGallerySetting("tileSize", "Tile size", 12f, 2f, 100f), PhotoGallerySetting("groutWidth", "Grout width", 3f, 1f, 15f), PhotoGallerySetting("lightenGrout", "Grout brightness", 9f, 0f, 10f))
    "patchwork" -> listOf(PhotoGallerySetting("squareSize", "Square size", 4f, 0f, 10f), PhotoGallerySetting("relief", "Relief", 8f, 0f, 25f))
    "neonGlow" -> listOf(PhotoGallerySetting("glowSize", "Glow size", 5f, -24f, 24f), PhotoGallerySetting("glowBrightness", "Glow brightness", 15f, 0f, 50f))
    "paintDaubs" -> listOf(PhotoGallerySetting("brushSize", "Brush size", 8f, 1f, 50f), PhotoGallerySetting("sharpness", "Sharpness", 7f, 0f, 40f))
    "paletteKnife" -> listOf(PhotoGallerySetting("strokeSize", "Stroke size", 25f, 1f, 50f), PhotoGallerySetting("strokeDetail", "Stroke detail", 3f, 1f, 3f), PhotoGallerySetting("softness", "Softness", 0f, 0f, 10f))
    "plasticWrap" -> listOf(PhotoGallerySetting("highlightStrength", "Highlight strength", 15f, 0f, 20f), PhotoGallerySetting("detail", "Detail", 9f, 1f, 15f), PhotoGallerySetting("smoothness", "Smoothness", 7f, 1f, 15f))
    "roughPastels" -> listOf(PhotoGallerySetting("strokeLength", "Stroke length", 6f, 0f, 40f), PhotoGallerySetting("strokeDetail", "Stroke detail", 4f, 1f, 20f), PhotoGallerySetting("scaling", "Scaling", 100f, 50f, 200f), PhotoGallerySetting("relief", "Relief", 20f, 0f, 50f))
    "smudgeStick" -> listOf(PhotoGallerySetting("strokeLength", "Stroke length", 2f, 0f, 10f), PhotoGallerySetting("highlightArea", "Highlight area", 0f, 0f, 20f), PhotoGallerySetting("intensity", "Intensity", 10f, 0f, 10f))
    "underpainting" -> listOf(PhotoGallerySetting("brushSize", "Brush size", 6f, 0f, 40f), PhotoGallerySetting("textureCoverage", "Texture coverage", 16f, 0f, 40f), PhotoGallerySetting("scaling", "Scaling", 100f, 50f, 200f), PhotoGallerySetting("relief", "Relief", 4f, 0f, 50f))
    "sprayedStrokes" -> listOf(PhotoGallerySetting("strokeLength", "Stroke length", 12f, 0f, 20f), PhotoGallerySetting("sprayRadius", "Spray radius", 7f, 0f, 25f))
    "sumiE" -> listOf(PhotoGallerySetting("strokeWidth", "Stroke width", 10f, 3f, 15f), PhotoGallerySetting("strokePressure", "Stroke pressure", 2f, 0f, 15f), PhotoGallerySetting("contrast", "Contrast", 16f, 0f, 40f))
    "diffuseGlow" -> listOf(PhotoGallerySetting("graininess", "Graininess", 6f, 0f, 10f), PhotoGallerySetting("glowAmount", "Glow amount", 10f, 0f, 20f), PhotoGallerySetting("clearAmount", "Clear amount", 15f, 0f, 20f))
    "basRelief" -> listOf(PhotoGallerySetting("detail", "Detail", 13f, 1f, 15f), PhotoGallerySetting("smoothness", "Smoothness", 3f, 1f, 15f))
    "chalkCharcoal" -> listOf(PhotoGallerySetting("charcoalArea", "Charcoal area", 6f, 0f, 20f), PhotoGallerySetting("chalkArea", "Chalk area", 6f, 0f, 20f), PhotoGallerySetting("strokePressure", "Stroke pressure", 1f, 0f, 5f))
    "conteCrayon" -> listOf(PhotoGallerySetting("foregroundLevel", "Foreground level", 11f, 1f, 15f), PhotoGallerySetting("backgroundLevel", "Background level", 7f, 1f, 15f), PhotoGallerySetting("scaling", "Scaling", 100f, 50f, 200f), PhotoGallerySetting("relief", "Relief", 4f, 0f, 50f))
    "graphicPen" -> listOf(PhotoGallerySetting("strokeLength", "Stroke length", 15f, 1f, 15f), PhotoGallerySetting("lightDarkBalance", "Light/dark balance", 50f, 0f, 100f))
    "halftonePattern" -> listOf(PhotoGallerySetting("size", "Size", 1f, 1f, 12f), PhotoGallerySetting("contrast", "Contrast", 5f, 0f, 50f))
    "plaster" -> listOf(PhotoGallerySetting("imageBalance", "Image balance", 20f, 0f, 50f), PhotoGallerySetting("smoothness", "Smoothness", 2f, 1f, 15f))
    "grain" -> listOf(PhotoGallerySetting("intensity", "Intensity", 40f, 0f, 100f), PhotoGallerySetting("contrast", "Contrast", 50f, 0f, 100f))
    "texturizer" -> listOf(PhotoGallerySetting("scaling", "Scaling", 100f, 50f, 200f), PhotoGallerySetting("relief", "Relief", 4f, 0f, 50f))
    else -> null
}

/** Respect PhotoCraft's flat vs nested form; changing one field never rewrites peer entries. */
internal fun photoGallerySettingValues(effect: JsonObject, settings: List<PhotoGallerySetting>): List<Float>? {
    val values = effect["params"] as? JsonObject ?: effect
    return settings.map { setting ->
        val value = values[setting.key] ?: return@map setting.initial
        (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in setting.min.toDouble()..setting.max.toDouble() }?.toFloat() ?: return null
    }
}

internal fun photoGalleryUpdateSetting(effect: JsonObject, key: String, value: Int): JsonObject =
    photoGalleryUpdateSetting(effect, key, JsonPrimitive(value))

internal fun photoGalleryUpdateSetting(effect: JsonObject, key: String, value: JsonElement): JsonObject = buildJsonObject {
    val nested = effect["params"] as? JsonObject
    effect.forEach { (name, prior) ->
        if ((nested != null || name != key) && name != "params") put(name, prior)
        else if (name == "params" && nested == null) put(name, prior)
    }
    if (nested == null) put(key, value)
    else put("params", buildJsonObject {
        nested.forEach { (name, prior) -> if (name != key) put(name, prior) }
        put(key, value)
    })
}

package dev.hearth.core.automation

import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.CraftRecipeFilmLook
import kotlinx.serialization.json.*

/** Stable decision IDs. The numeric values are FilmCraft Lumetri look menu indices. */
enum class CraftFilmLook(
    val preset: CraftRecipeFilmLook,
    val nativeId: Int,
    val description: String,
) {
    TEAL_ORANGE(CraftRecipeFilmLook.TEAL_ORANGE, 1, "Cinematic teal shadows and contrasting orange highlights"),
    WARM_FILM(CraftRecipeFilmLook.WARM_FILM, 2, "Warm analog film with soft amber colors"),
    COOL_BLUE(CraftRecipeFilmLook.COOL_BLUE, 3, "Cool blue tones for a crisp, icy picture"),
    BLEACH_BYPASS(CraftRecipeFilmLook.BLEACH_BYPASS, 4, "Gritty high contrast with desaturated colors"),
    FADED_MATTE(CraftRecipeFilmLook.FADED_MATTE, 5, "Faded vintage film with soft contrast and lifted blacks"),
    MONOCHROME(CraftRecipeFilmLook.MONOCHROME, 6, "Black and white film with no color"),
    GOLDEN_HOUR(CraftRecipeFilmLook.GOLDEN_HOUR, 7, "Golden sunset light with glowing warm highlights"),
    NIGHT(CraftRecipeFilmLook.NIGHT, 8, "Dark blue evening light and moody shadows");

    val wireId: String get() = preset.wireId
    val label: String get() = preset.label(AppLanguage.EN)

    /** Always append to this clip. String selection could overwrite an existing animated grade. */
    fun edits(clipId: Long, effectIndex: Int, intensity: Int = 100): List<CraftProposedEdit> {
        require(clipId > 0 && effectIndex in 0..255 && intensity in 1..200)
        val summary = "$label · $intensity%"
        fun parameter(name: String, value: Int) = CraftProposedEdit("effects.setParam", buildJsonObject {
            put("clip", clipId)
            put("effect", effectIndex)
            put("param", name)
            put("value", value)
        }, summary)
        return listOf(
            CraftProposedEdit("effects.apply", buildJsonObject {
                put("clips", buildJsonArray { add(clipId) })
                put("effect", "lumetri")
            }, summary),
            parameter("look", nativeId),
            parameter("look_intensity", intensity),
        )
    }

    companion object {
        fun candidate(id: String?): CraftFilmLook? = entries.firstOrNull { id == "video.look.${it.wireId}" }
    }
}

/** User-editable fields of a reviewed preset. Timing and target remain on the original step. */
data class CraftFilmLookChoice(val look: CraftFilmLook, val strength: Int) {
    init { require(strength in 1..200) }
}

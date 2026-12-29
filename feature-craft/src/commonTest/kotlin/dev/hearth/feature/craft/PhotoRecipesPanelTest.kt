package dev.hearth.feature.craft

import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.CraftEditRecipe
import dev.hearth.core.model.CraftRecipeCollection
import dev.hearth.core.model.CraftRecipeRange
import dev.hearth.core.model.CraftRecipeStep
import dev.hearth.core.model.CraftRecipeTool
import dev.hearth.core.model.CraftStarterTemplate
import dev.hearth.core.model.MediaProjectKind
import dev.hearth.core.model.SavedCraftRecipe
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PhotoRecipesPanelTest {
    @Test fun previewDecisionsProtectUnappliedEditsAndDistinguishTracing() {
        val recipe = savedPhotoRecipe("warm", "Warm").recipe
        val trace = CraftEditRecipe(listOf(CraftRecipeStep(CraftRecipeTool.PHOTO_VECTORIZE, option = "logo")))
        assertEquals(PhotoPresetAction.PREVIEW, photoPresetAction(recipe, 0))
        assertEquals(PhotoPresetAction.REPLACE, photoPresetAction(recipe, 1))
        assertEquals(PhotoPresetAction.VECTORIZE, photoPresetAction(trace, 0))
        assertEquals(PhotoPresetAction.FINISH_DRAFT, photoPresetAction(trace, 3))
    }


    private fun savedPhotoRecipe(
        id: String,
        name: String,
        updatedAtEpochMs: Long = 1_000L,
        collection: CraftRecipeCollection = CraftRecipeCollection.TEMPLATE,
    ): SavedCraftRecipe =
        SavedCraftRecipe(
            id = id,
            name = name,
            collection = collection,
            recipe =
                CraftEditRecipe(
                    listOf(
                        CraftRecipeStep(CraftRecipeTool.PHOTO_WARMTH, amount = 18.0),
                        CraftRecipeStep(CraftRecipeTool.PHOTO_CONTRAST, amount = 12.0),
                    )
                ),
            updatedAtEpochMs = updatedAtEpochMs,
        )

    private fun savedVideoRecipe(
        id: String,
        name: String,
        updatedAtEpochMs: Long = 5_000L,
    ): SavedCraftRecipe =
        SavedCraftRecipe(
            id = id,
            name = name,
            collection = CraftRecipeCollection.WORKFLOW,
            recipe =
                CraftEditRecipe(
                    listOf(
                        CraftRecipeStep(
                            CraftRecipeTool.VIDEO_CONTRAST,
                            amount = 20.0,
                            range = CraftRecipeRange(),
                        ),
                        CraftRecipeStep(
                            CraftRecipeTool.VIDEO_WARMTH,
                            amount = 15.0,
                            range = CraftRecipeRange(),
                        ),
                    )
                ),
            updatedAtEpochMs = updatedAtEpochMs,
        )

    @Test
    fun `every built-in preset has valid photo-only recipe steps and trilingual copy`() {
        val presets = photoBuiltInPresets()
        assertTrue(presets.isNotEmpty(), "Expected built-in photo presets to be non-empty")
        assertEquals(
            presets.size,
            presets.map { it.id }.distinct().size,
            "Every built-in preset id must be unique",
        )

        presets.forEach { preset ->
            assertEquals(
                MediaProjectKind.PHOTO,
                preset.recipe.kind,
                "Preset ${preset.id} must target PHOTO",
            )
            assertTrue(
                preset.recipe.steps.size in 1..CraftEditRecipe.MAX_STEPS,
                "Preset ${preset.id} must have 1..${CraftEditRecipe.MAX_STEPS} steps",
            )
            preset.recipe.steps.forEach { step ->
                assertEquals(
                    MediaProjectKind.PHOTO,
                    step.tool.kind,
                    "Preset ${preset.id} step ${step.tool} must be a PHOTO tool",
                )
                assertFalse(
                    step.tool.name.startsWith("VIDEO_"),
                    "Preset ${preset.id} must not include VIDEO_* tool ${step.tool}",
                )
            }
            // Re-validates all CraftEditRecipe and CraftRecipeStep bounds/ordering invariants.
            val validated = CraftEditRecipe(preset.recipe.steps)
            assertEquals(preset.recipe, validated)

            assertFalse(preset.isSaved, "Built-in preset ${preset.id} must have isSaved = false")
            assertTrue(
                preset.category in
                    setOf(
                        PhotoPresetCategory.COLOR,
                        PhotoPresetCategory.PORTRAIT,
                        PhotoPresetCategory.SOCIAL,
                        PhotoPresetCategory.CREATIVE,
                    ),
                "Built-in preset ${preset.id} must belong to a concrete built-in category",
            )
            assertTrue(preset.titleEn.isNotBlank(), "${preset.id} missing EN title")
            assertTrue(preset.titleAr.isNotBlank(), "${preset.id} missing AR title")
            assertTrue(preset.titleZh.isNotBlank(), "${preset.id} missing ZH title")
            assertTrue(preset.subtitleEn.isNotBlank(), "${preset.id} missing EN subtitle")
            assertTrue(preset.subtitleAr.isNotBlank(), "${preset.id} missing AR subtitle")
            assertTrue(preset.subtitleZh.isNotBlank(), "${preset.id} missing ZH subtitle")
            assertTrue(preset.stepsSummary.isNotBlank(), "${preset.id} missing stepsSummary")
        }
    }

    @Test
    fun `built-in presets cover all photo CraftStarterTemplate entries and all built-in categories`() {
        val presets = photoBuiltInPresets()
        val presetIds = presets.map { it.id }.toSet()

        val photoStarters =
            CraftStarterTemplate.entries.filter { it.recipe.kind == MediaProjectKind.PHOTO }
        assertTrue(photoStarters.isNotEmpty())
        photoStarters.forEach { starter ->
            assertTrue(
                starter.id in presetIds,
                "Built-in presets must include photo CraftStarterTemplate '${starter.id}'",
            )
        }

        val categories = presets.map { it.category }.toSet()
        assertTrue(PhotoPresetCategory.COLOR in categories)
        assertTrue(PhotoPresetCategory.PORTRAIT in categories)
        assertTrue(PhotoPresetCategory.SOCIAL in categories)
        assertTrue(PhotoPresetCategory.CREATIVE in categories)
    }

    @Test
    fun `filterPhotoPresets filters cleanly by category`() {
        val builtIn = photoBuiltInPresets()
        val savedPhoto = savedPhotoRecipe("saved-photo-1", "Sunset Studio")
        val savedVideo = savedVideoRecipe("saved-video-1", "Cinema Clip")
        val saved = listOf(savedPhoto, savedVideo)

        val colorOnly = filterPhotoPresets(builtIn, saved, PhotoPresetCategory.COLOR, "")
        assertTrue(colorOnly.isNotEmpty())
        assertTrue(colorOnly.all { it.category == PhotoPresetCategory.COLOR && !it.isSaved })

        val portraitOnly = filterPhotoPresets(builtIn, saved, PhotoPresetCategory.PORTRAIT, "")
        assertTrue(portraitOnly.isNotEmpty())
        assertTrue(portraitOnly.all { it.category == PhotoPresetCategory.PORTRAIT && !it.isSaved })

        val socialOnly = filterPhotoPresets(builtIn, saved, PhotoPresetCategory.SOCIAL, "")
        assertTrue(socialOnly.isNotEmpty())
        assertTrue(socialOnly.all { it.category == PhotoPresetCategory.SOCIAL && !it.isSaved })

        val creativeOnly = filterPhotoPresets(builtIn, saved, PhotoPresetCategory.CREATIVE, "")
        assertTrue(creativeOnly.isNotEmpty())
        assertTrue(creativeOnly.all { it.category == PhotoPresetCategory.CREATIVE && !it.isSaved })
    }

    @Test
    fun `filterPhotoPresets includes saved photo recipes and strictly excludes saved video recipes`() {
        val builtIn = photoBuiltInPresets()
        val olderPhoto = savedPhotoRecipe("photo-older", "Desert Warmth", updatedAtEpochMs = 1_000L)
        val newerPhoto =
            savedPhotoRecipe(
                "photo-newer",
                "Studio Clean",
                updatedAtEpochMs = 9_000L,
                collection = CraftRecipeCollection.WORKFLOW,
            )
        val videoRecipe = savedVideoRecipe("video-only", "Midnight Film Grade", updatedAtEpochMs = 20_000L)
        val saved = listOf(olderPhoto, videoRecipe, newerPhoto)

        val savedTab = filterPhotoPresets(builtIn, saved, PhotoPresetCategory.SAVED, "")
        assertEquals(listOf("photo-newer", "photo-older"), savedTab.map { it.id })
        assertTrue(savedTab.all { it.isSaved && it.category == PhotoPresetCategory.SAVED })
        assertTrue(savedTab.all { it.recipe.kind == MediaProjectKind.PHOTO })

        val allTab = filterPhotoPresets(builtIn, saved, PhotoPresetCategory.ALL, "")
        assertEquals(builtIn.size + 2, allTab.size)
        assertTrue(allTab.any { it.id == "photo-newer" && it.isSaved })
        assertTrue(allTab.any { it.id == "photo-older" && it.isSaved })
        assertFalse(allTab.any { it.id == "video-only" })

        // Even an exact query for the video recipe name must not leak it.
        val videoQuery = filterPhotoPresets(builtIn, saved, PhotoPresetCategory.ALL, "Midnight Film Grade")
        assertTrue(videoQuery.isEmpty())
    }

    @Test
    fun `filterPhotoPresets matches queries case-insensitively across languages and recipe metadata`() {
        val builtIn = photoBuiltInPresets()
        val saved = listOf(savedPhotoRecipe("my-look", "Riyadh Night Glow"))

        // Case-insensitive English title match
        val golden = filterPhotoPresets(builtIn, saved, PhotoPresetCategory.ALL, "  GOLDEN hour ")
        assertTrue(golden.any { it.id == "warm-golden-hour" })

        // Arabic title match
        val arabicCinematic = filterPhotoPresets(builtIn, saved, PhotoPresetCategory.ALL, "سينمائي")
        assertTrue(arabicCinematic.any { it.id == CraftStarterTemplate.CINEMATIC_MOODY.id })

        // Chinese title match
        val zhBokeh = filterPhotoPresets(builtIn, saved, PhotoPresetCategory.ALL, "人像虚化")
        assertTrue(zhBokeh.any { it.id == CraftStarterTemplate.PORTRAIT_BOKEH.id })

        // Saved recipe name match (case-insensitive)
        val savedMatch = filterPhotoPresets(builtIn, saved, PhotoPresetCategory.SAVED, "riyadh")
        assertEquals(listOf("my-look"), savedMatch.map { it.id })

        // Metadata / dimensions match scoped by category
        val socialSticker = filterPhotoPresets(builtIn, saved, PhotoPresetCategory.SOCIAL, "sticker")
        assertEquals(
            listOf(CraftStarterTemplate.WHATSAPP_STICKER_SIZE.id),
            socialSticker.map { it.id },
        )

        // Unmatched query yields empty list
        val noMatch = filterPhotoPresets(builtIn, saved, PhotoPresetCategory.ALL, "nonexistent-xyz-999")
        assertTrue(noMatch.isEmpty())
    }

    @Test
    fun `filterPhotoPresets handles empty saved list cleanly and localizes titles`() {
        val builtIn = photoBuiltInPresets()
        val emptySaved = filterPhotoPresets(builtIn, emptyList(), PhotoPresetCategory.SAVED, "")
        assertTrue(emptySaved.isEmpty())

        val first = builtIn.first()
        assertEquals(first.titleEn, first.localizedTitle(AppLanguage.EN))
        assertEquals(first.titleAr, first.localizedTitle(AppLanguage.AR))
        assertEquals(first.titleZh, first.localizedTitle(AppLanguage.ZH))
        assertEquals(first.subtitleEn, first.localizedSubtitle(AppLanguage.EN))
        assertEquals(first.subtitleAr, first.localizedSubtitle(AppLanguage.AR))
        assertEquals(first.subtitleZh, first.localizedSubtitle(AppLanguage.ZH))

        val formatted = formatPhotoRecipeStepsSummary(savedPhotoRecipe("fmt-1", "Test").recipe)
        assertTrue(formatted.contains("Warmth +18"))
        assertTrue(formatted.contains("Contrast +12"))
    }
}

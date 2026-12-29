package dev.hearth.feature.workflows

import dev.hearth.core.automation.*
import dev.hearth.core.model.*
import dev.hearth.core.model.CraftRecipeTool.*
import kotlin.test.*

class AgenticBuilderTest {
    @Test
    fun everyPortableToolHasValidSettingsAndAllOptionsCanBeSaved() {
        for (tool in CraftRecipeTool.entries) {
            val step = emptyList<AgenticDraftStep>().adding(tool)!!.single()
            if (step.text != null) assertNull(listOf(step).buildAgenticRecipe())
            val filled = if (step.text != null) step.copy(text = "أهلاً") else step
            assertNotNull(listOf(filled).buildAgenticRecipe(), tool.name)
            for (option in tool.options) {
                val recipe = assertNotNull(listOf(filled.copy(option = option)).buildAgenticRecipe(), tool.name)
                assertEquals(option, recipe.steps.single().option)
                AppLanguage.entries.forEach { assertTrue(tool.agenticOptionLabel(option, it).isNotBlank()) }
            }
        }
    }

    @Test
    fun editingEightStepsKeepsFullTimingAndAmountPrecision() {
        val steps = listOf(
            VIDEO_MONO, VIDEO_BRIGHTNESS, VIDEO_SHARPEN, VIDEO_CONTRAST, VIDEO_VOLUME,
            VIDEO_FILM_LOOK, VIDEO_GRAIN, VIDEO_TITLE,
        ).map { it.newAgenticStep() }.toMutableList()
        steps[1] = steps[1].copy(amount = -10.5)
        steps[4] = steps[4].copy(amount = -2.5)
        steps[5] = steps[5].copy(amount = 172.0, option = "night")
        steps[7] = steps[7].copy(text = "新闻", from = "٠٫٥", to = "2.123456789")
        val recipe = assertNotNull(steps.buildAgenticRecipe())
        assertEquals(8, recipe.steps.size)
        assertEquals(CraftRecipeTime.TICKS_PER_SECOND / 2, recipe.steps.last().range?.from)
        assertEquals(recipe, recipe.steps.map(::AgenticDraftStep).buildAgenticRecipe())
        assertNull(steps.adding(VIDEO_BLUR))
        val saved = SavedCraftRecipe("agent-test", "Story", CraftRecipeCollection.WORKFLOW, recipe, 1L)
        val card = saved.toAgenticCard(AppLanguage.EN, AgenticMood.GOLD)
        assertEquals(saved.id, card.savedRecipeId)
        assertTrue("-2.5 dB" in card.nodes[4].subtitle)
        assertTrue("172%" in card.nodes[5].subtitle)
        assertTrue("0.5s" in card.nodes[7].subtitle)
        assertTrue("新闻" in card.nodes[7].subtitle)
    }

    @Test
    fun invalidDraftsNeverFallBackToAnotherEditOrTheEntireClip() {
        val step = VIDEO_VOLUME.newAgenticStep()
        for (bad in listOf("", "-1", "3", "4", "a", "12..1", "86401")) {
            assertNull(listOf(step.copy(from = bad, to = "3")).buildAgenticRecipe())
        }
        assertNull(listOf(step.copy(to = "bad")).buildAgenticRecipe())
        assertNull(listOf(step.copy(amount = 0.0)).buildAgenticRecipe())
        assertNull(listOf(PHOTO_CLARITY.newAgenticStep().copy(amount = -1.0)).buildAgenticRecipe())
        assertNull(listOf(PHOTO_EXPOSURE.newAgenticStep().copy(amount = 0.02)).buildAgenticRecipe())
        assertNull(listOf(VIDEO_FILM_LOOK.newAgenticStep().copy(amount = 100.5)).buildAgenticRecipe())
        assertNull(listOf(step, step).buildAgenticRecipe())
        assertNull(listOf(step, PHOTO_MONO.newAgenticStep()).buildAgenticRecipe())
    }

    @Test
    fun insertAndReorderNeverDeleteConflictingTools() {
        val rotated = listOf(PHOTO_ROTATE.newAgenticStep())
        val crop = assertNotNull(rotated.adding(PHOTO_CROP))
        assertEquals(listOf(PHOTO_CROP, PHOTO_ROTATE), crop.map { it.tool })
        assertNull(crop.moving(1, 0))
        assertNull(crop.adding(PHOTO_FORMAT))
        assertNull(crop.adding(PHOTO_CROP))
        val format = listOf(PHOTO_FORMAT.newAgenticStep()).adding(PHOTO_MONO)!!.adding(PHOTO_GRAIN)!!
        assertEquals(listOf(PHOTO_MONO, PHOTO_GRAIN, PHOTO_FORMAT), format.map { it.tool })
        assertNull(format.adding(PHOTO_ROTATE))
        assertNull(format.moving(2, 0))
        assertEquals(listOf(PHOTO_GRAIN, PHOTO_MONO, PHOTO_FORMAT), format.moving(1, 0)!!.map { it.tool })
    }

    @Test
    fun vectorWorkflowsCannotSilentlyDropSteps() {
        val trace = PHOTO_VECTORIZE.newAgenticStep()
        val svg = listOf(trace)
        assertNull(svg.adding(PHOTO_MONO))
        assertEquals(
            setOf("outline", "gold_gradient", "drop_shadow", "outer_glow"),
            svg.availableOptions(PHOTO_LAYER_FX).toSet(),
        )
        val valid = svg.adding(PHOTO_LAYER_FX)!!
        assertFalse(valid.buildAgenticRecipe()!!.hasUnsupportedVectorSteps())
        assertNull(valid.moving(1, 0))
        val unsupported = listOf(trace, PHOTO_LAYER_FX.newAgenticStep().copy(option = "bevel_3d"))
        assertTrue(unsupported.hasVectorConflict())
        assertNull(unsupported.buildAgenticRecipe())
        assertTrue(
            CraftEditRecipe(listOf(CraftRecipeStep(PHOTO_MONO), CraftRecipeStep(PHOTO_VECTORIZE, option = "sketch")))
                .hasUnsupportedVectorSteps()
        )
    }

    @Test
    fun starterCardsShowExactlyTheirExecutableStepsInEachLanguage() {
        for (language in AppLanguage.entries) {
            val starters = flagshipAgenticWorkflows(language)
            assertTrue(starters.isNotEmpty())
            assertEquals(starters.size, starters.distinctBy { it.id }.size)
            for (card in starters) {
                assertEquals(card.recipe.kind, card.kind)
                assertEquals(card.recipe.steps.map { it.tool.agenticStepTitle(language) }, card.nodes.map { it.title })
                assertEquals(card.recipe, card.recipe.steps.map(::AgenticDraftStep).buildAgenticRecipe())
                assertFalse(card.recipe.hasUnsupportedVectorSteps())
            }
        }
    }

    @Test
    fun videoStartersCompileAgainstAThreeSecondClipWithLinkedAudio() {
        val second = CraftRecipeTime.TICKS_PER_SECOND
        val clip = CraftTimelineClip(1L, "clip", 0, 3 * second, 1.0, false, emptySet(), 2L)
        val timeline = CraftTimeline(1uL, 0, second / 30, listOf(clip))
        val available = setOf(
            "effects.apply", "effects.setParam", "effects.remove", "timeline.razor", "clip.audioGain", "graphics.newText",
        )
        val toolbox = assertNotNull(CraftVideoTools.toolbox(available, timeline))
        val starters = flagshipAgenticWorkflows(AppLanguage.EN).filter { it.kind == MediaProjectKind.VIDEO }
        assertTrue(starters.isNotEmpty())
        for (card in starters) {
            val plan = CraftRecipeCompiler.timeline(card.recipe, toolbox, timeline, clip.id)
            assertEquals(card.recipe.steps.size, plan.size, card.title)
            assertTrue(CraftVideoTools.commands(plan, timeline).isNotEmpty(), card.title)
        }
    }

    @Test
    fun photoStartersCompileAgainstAPhotoCatalog() {
        val commands = setOf(
            "image.autoTone", "image.adjustments.brightnessContrast", "image.adjustments.vibrance",
            "image.adjustments.photoFilter", "image.crop", "image.imageSize", "layer.removeBackground",
            "filter.cameraRaw", "filter.sharpen.unsharpMask", "filter.noise.addNoise", "filter.blur.gaussianBlur",
            "select.subject", "select.inverse", "select.deselect", "type.create", "layer.layerStyle.gradientOverlay",
        )
        val catalog = CraftCatalog(
            CraftBackend.PHOTO, "build", "project", "session", "revision", "context",
            commands.map { CraftCapability(it, it, emptyList(), "", true, null, true, true) },
        )
        val context = CraftPhotoAgentContext(2560, 1600, "1", "revision", "context")
        val toolbox = CraftPhotoTools.build(catalog, context, workshopFormats = true)
        val starters = flagshipAgenticWorkflows(AppLanguage.EN).filter {
            it.kind == MediaProjectKind.PHOTO && it.category != AgenticCategory.VECTORIZE
        }
        assertTrue(starters.isNotEmpty())
        for (card in starters) {
            val edits = CraftRecipeCompiler.photo(card.recipe, toolbox, card.title).edits
            assertTrue(edits.size >= card.recipe.steps.size, card.title)
            assertTrue(edits.all { it.commandId in commands })
        }
    }
}

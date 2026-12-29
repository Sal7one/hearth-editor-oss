package dev.hearth.feature.workflows

import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.CraftEditRecipe
import dev.hearth.core.model.CraftRecipeCollection
import dev.hearth.core.model.CraftRecipeRange
import dev.hearth.core.model.CraftRecipeStep
import dev.hearth.core.model.CraftRecipeTool
import dev.hearth.core.model.MediaProjectKind
import dev.hearth.core.model.SavedCraftRecipe
import kotlin.test.Test
import kotlin.test.assertEquals

class AgenticWorkflowBrowseTest {
    private fun card(name: String, vararg steps: CraftRecipeStep) = SavedCraftRecipe(
        "item-${steps.size}",
        name, CraftRecipeCollection.WORKFLOW, CraftEditRecipe(steps.toList()), 100,
    ).toAgenticCard(AppLanguage.EN, AgenticMood.EMBER)

    private val vector = CraftRecipeStep(CraftRecipeTool.PHOTO_VECTORIZE, option = "sketch")
    private val mono = CraftRecipeStep(CraftRecipeTool.PHOTO_MONO)
    private val saved = card(
        "City lights",
        CraftRecipeStep(CraftRecipeTool.VIDEO_TITLE, option = "top", range = CraftRecipeRange(), text = "الرياض"),
    )
    private val svg = card("Drawing", vector, CraftRecipeStep(CraftRecipeTool.PHOTO_LAYER_FX, option = "outline"))

    @Test
    fun searchMatchesTitleWordsAndRecipeTextAndRetainsMediaFilters() {
        val cards = listOf(saved, svg)
        val query = "  LIGHTS    الرياض  "
        assertEquals(listOf(saved), visibleWorkflows(cards, AgenticFilter.VIDEO, query, emptyList(), false))
        assertEquals(emptyList(), visibleWorkflows(cards, AgenticFilter.PHOTO, query, emptyList(), false))
        assertEquals(listOf(svg), visibleWorkflows(cards, AgenticFilter.PHOTO, "outLINE", emptyList(), false))
        val starters = flagshipAgenticWorkflows(AppLanguage.EN)
        assertEquals(cards, visibleWorkflows(cards + starters, AgenticFilter.SAVED, "", emptyList(), true))
    }

    @Test
    fun previewsComeFirstUnlessUserPinsAnotherWorkflow() {
        val cards = listOf(svg, saved)
        assertEquals(listOf(saved, svg), visibleWorkflows(cards, AgenticFilter.ALL, "", emptyList(), false))
        assertEquals(cards, visibleWorkflows(cards, AgenticFilter.ALL, "", listOf(svg.id), false))
        assertEquals(WorkflowLaunch.PREVIEW, saved.launchMode(false))
        assertEquals(WorkflowLaunch.SETUP, svg.launchMode(false))
        assertEquals(WorkflowLaunch.VECTOR, svg.launchMode(true))
    }

    @Test
    fun unsupportedVectorStepsCannotSilentlyRunAsPartialWorkflow() {
        val invalid = card("Sketch", mono, vector)
        assertEquals(WorkflowLaunch.REPAIR, invalid.launchMode(false))
        assertEquals(WorkflowLaunch.REPAIR, invalid.launchMode(true))
    }

    @Test
    fun projectChatAcceptsBothKindsAndWorkflowsOnlyOfferCompatibleProjects() {
        val photo = AgenticTargetProject("still", "Garden", true)
        val movie = AgenticTargetProject("clip", "Garden", false)
        val projects = listOf(photo, movie, AgenticTargetProject("other", "Beach", true))
        assertEquals(listOf(photo, movie), projects.projectChoices(null, "garden"))
        assertEquals(listOf(movie), projects.projectChoices(MediaProjectKind.VIDEO, " GARDEN "))
        assertEquals(listOf(photo), projects.projectChoices(MediaProjectKind.PHOTO, "garden"))
    }
}

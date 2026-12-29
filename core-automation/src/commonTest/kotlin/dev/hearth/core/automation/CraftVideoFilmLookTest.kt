package dev.hearth.core.automation

import dev.hearth.core.model.*
import kotlin.test.*
import kotlinx.serialization.json.*

class CraftVideoFilmLookTest {
    private val frame = 8_467_200_000L
    private val basic = setOf("effects.apply", "effects.setParam")
    private val stretch = basic + setOf("timeline.razor", "effects.remove")
    private fun clip(index: Int = 0, count: Int = 4, safe: Boolean = true) = CraftTimelineClip(
        index + 1L, "Clip", index * 90 * frame, 90 * frame, 1.0, false,
        setOf("motion", "opacity", "time_remap", "lumetri"), null, count, reviewCutsSafe = safe,
    )
    private fun timeline(count: Int = 1) = CraftTimeline(
        4u, 0, frame, List(count) { clip(it) }, selectedClipId = count.toLong(),
    )
    private fun toolbox(timeline: CraftTimeline, commands: Set<String> = stretch) =
        assertNotNull(CraftVideoTools.toolbox(commands, timeline))

    private fun model(look: String, target: String = "all", span: String = "") =
        """{"tool":"film_look","target":{"choice":"$target"},"parameter":{"choice":"$look"},"probability":0.95$span}"""

    @Test fun offersTheEightNamedStylesButNoNativeInstructionsOrModelParameters() {
        val timeline = timeline(2)
        val tools = toolbox(timeline)
        val request = tools.planRequest("Cool blue on the selected clip", CraftVideoTools.state(timeline), byPart = true)
        assertFalse("effects.apply" in request.toString())
        val tool = request.getValue("tools").jsonArray.single { it.jsonObject["id"] == JsonPrimitive("film_look") }.jsonObject
        val options = tool.getValue("parameter").jsonObject.getValue("criteria").jsonObject
        assertEquals(8, options.size)
        assertEquals(CraftFilmLook.entries.map { it.wireId }.toSet(), options.keys)
        assertTrue("currently selected" in tool.getValue("target").jsonObject.getValue("criteria").jsonObject.getValue("clip2").toString())
        for (look in CraftFilmLook.entries) {
            val plan = tools.compose("""{"steps":[${model(look.wireId, "clip2")}]}""")
            assertTrue(look.label in plan.steps.single().label)
            val commands = CraftVideoTools.commands(plan.steps, timeline)
            assertEquals(look.edits(2, 4), commands)
            assertEquals(2L, CraftVideoTools.reviewRange(plan.steps.single(), timeline)?.clipId)
        }
        assertFails { tools.compose("""{"steps":[${model("unlisted")}]}""") }
    }

    @Test fun allClipsUseTheirOwnAppendIndexAndNoRazorIsNeeded() {
        val timeline = CraftTimeline(4u, 0L, frame, listOf(clip(), clip(1, 7)))
        val tools = toolbox(timeline, basic)
        val plan = tools.compose("""{"steps":[${model("night")}]}""")
        assertEquals(CraftFilmLook.NIGHT.edits(1, 4) + CraftFilmLook.NIGHT.edits(2, 7),
            CraftVideoTools.commands(plan.steps, timeline))
        val step = assertNotNull(CraftVideoTools.filmLookStep(tools, timeline, 1, CraftFilmLook.NIGHT, 45))
        assertNull(CraftVideoTools.reviewRange(step, timeline))
        assertEquals(CraftFilmLook.NIGHT.edits(1, 4, 45), CraftVideoTools.commands(listOf(step), timeline))
        assertNull(CraftVideoTools.filmLookStep(tools, timeline, 3, CraftFilmLook.NIGHT))
        assertNull(CraftVideoTools.filmLookStep(tools, timeline, 1, CraftFilmLook.NIGHT, 201))
    }

    @Test fun recalculatesStackAfterTogglingSharedStepsAndPreservesPriorLumetri() {
        val timeline = timeline()
        val tools = toolbox(timeline)
        fun adjust(id: String) = """{"tool":"$id","probability":0.96,"parameter":{"score":5}}"""
        val plan = tools.compose("""{"steps":[${model("warm_film")},${adjust("brightness")},${adjust("contrast")},${adjust("warmth")},${adjust("saturation")}]}""")
        val commands = CraftVideoTools.commands(plan.steps, timeline)
        assertEquals(3, commands.count { it.commandId == "effects.apply" })
        assertEquals(CraftFilmLook.WARM_FILM.edits(1, 6), commands.takeLast(3))
        val tuning = commands.filter { it.parameters["param"] in setOf(JsonPrimitive("temperature"), JsonPrimitive("saturation")) }
        assertEquals(2, tuning.size)
        assertTrue(tuning.all { it.parameters["effect"] == JsonPrimitive(5) })
        assertEquals(CraftFilmLook.WARM_FILM.edits(1, 4),
            CraftVideoTools.commands(plan.steps.filter { it.toolId == "film_look" }, timeline))
    }

    @Test fun timeRangeCanBeRevisedWithoutLosingEitherNativeLookSetting() {
        val timeline = timeline()
        val tools = toolbox(timeline)
        val span = ""","span":{"start":1,"end":2}"""
        val plan = tools.compose("""{"steps":[${model("cool_blue", span = span)}]}""")
        val step = plan.steps.single()
        val range = assertNotNull(CraftVideoTools.reviewRange(step, timeline))
        assertEquals(30 * frame, range.fromTicks)
        assertEquals(60 * frame, range.toExclusiveTicks)
        val revised = assertIs<CraftTimelineReviewRangeEdit.Ready>(
            CraftVideoTools.editReviewRange(step, timeline, range, 12 * frame, 59 * frame))
        val edits = CraftVideoTools.commands(listOf(revised.step), timeline)
        assertEquals(listOf(59 * frame, 12 * frame), edits.mapNotNull { it.parameters["time"]?.jsonPrimitive?.long })
        assertEquals(CraftFilmLook.COOL_BLUE.edits(1, 4), edits.subList(1, 4))
        assertEquals("effects.remove", edits.last().commandId)
        assertEquals(4, edits.last().parameters.getValue("index").jsonPrimitive.int)
    }

    @Test fun withholdsInvalidTargetsAndUnsafeRanges() {
        val unsafe = CraftTimeline(4u, 0L, frame, listOf(clip(safe = false)))
        val tools = toolbox(unsafe)
        val span = ""","span":{"start":1,"end":2}"""
        assertTrue(tools.compose("""{"steps":[${model("night", span = span)}]}""").steps.isEmpty())
        assertTrue(toolbox(unsafe, setOf("effects.apply")).tools.none { it.id == "film_look" })
        val full = CraftTimeline(4u, 0L, frame, listOf(clip(count = 256)))
        assertTrue(toolbox(full).tools.none { it.id == "film_look" })
        val many = timeline(43)
        val film = toolbox(many).tools.single { it.id == "film_look" }
        assertTrue(film.targets.none { it.id == "all" })
        assertTrue(film.targets.any { it.id == "selected" })
    }

    @Test fun inspectedStackCountsRepeatedEffectsAndRequiresCompleteMetadata() {
        fun inspected(effects: String) = assertNotNull(CraftTimeline.parse("""{
            "revision":3,"sequence":{"id":9,"settings":{"frame_rate":{"num":30,"den":1}},
            "selection":[1,2],"video":[{"transitions":[],"items":[
                {"clip":1,"start":0,"duration":${frame * 90},"effects":$effects}
            ]}]}}"""))
        val timeline = inspected("""[{"effect":"motion"},{"effect":"lumetri"},{"effect":"lumetri"}]""")
        assertEquals(1L, timeline.selectedClipId)
        val tools = toolbox(timeline)
        val step = assertNotNull(CraftVideoTools.filmLookStep(tools, timeline, 1, CraftFilmLook.TEAL_ORANGE))
        assertEquals(CraftFilmLook.TEAL_ORANGE.edits(1L, 3), CraftVideoTools.commands(listOf(step), timeline))
        for (effects in listOf("null", "[{}]", "[null]")) {
            assertTrue(toolbox(inspected(effects)).tools.none { it.id == "film_look" })
        }
    }

    @Test fun recipeReplaysTheLookAndStrengthRelativeToTheNewClip() {
        val tool = CraftRecipeTool.VIDEO_FILM_LOOK
        assertEquals(CraftFilmLook.entries.map { it.wireId }, tool.options)
        val source = timeline(2)
        val destination = CraftTimeline(4u, 0, frame, listOf(clip(count = 8)))
        for (look in CraftFilmLook.entries) {
            val recipe = CraftEditRecipe(listOf(CraftRecipeStep(tool, 147.0, look.wireId, CraftRecipeRange(10 * frame))))
            val steps = CraftRecipeCompiler.timeline(recipe, toolbox(source), source, 2)
            assertEquals(100 * frame, CraftVideoTools.reviewRange(steps.single(), source)?.fromTicks)
            val saved = assertNotNull(CraftRecipeCompiler.captureTimeline(steps, source))
            assertEquals(recipe, saved)
            val replay = CraftRecipeCompiler.timeline(saved, toolbox(destination), destination, 1)
            assertEquals(10 * frame, CraftVideoTools.reviewRange(replay.single(), destination)?.fromTicks)
            val commands = CraftVideoTools.commands(replay, destination)
            assertEquals(look.edits(1, 8, 147), commands.filter { it.commandId == "effects.apply" || it.commandId == "effects.setParam" })
        }
        for (bad in listOf(0.0, 1.25, 201.0)) {
            assertFails { CraftRecipeStep(tool, bad, "night", CraftRecipeRange()) }
        }
        assertFails { CraftRecipeStep(tool, 100.0, "unknown", CraftRecipeRange()) }
    }

    @Test fun selectionCanTargetTheOverlayWithoutRedirectingLockedOrAmbiguousClips() {
        fun raw(selection: String = "3,40", locked: Boolean = false, enabled: Boolean = true) = """{
            "revision":3,"sequence":{"id":9,"settings":{"frame_rate":{"num":30,"den":1}},
            "selection":[$selection],"video":[{"transitions":[],"items":[
                {"clip":1,"start":0,"duration":${frame * 90},"effects":[]},
                {"clip":2,"start":${frame * 90},"duration":${frame * 90},"effects":[]}
            ]},{"locked":$locked,"transitions":[],"items":[
                {"clip":3,"enabled":$enabled,"start":0,"duration":${frame * 90},"effects":[]}
            ]}]}}"""
        assertEquals(listOf(1L, 2L), CraftTimeline.parse(raw())?.clips?.map { it.id })
        val overlay = assertNotNull(CraftTimeline.parse(raw(), followSelection = true))
        assertEquals(3L, overlay.selectedClipId)
        val tools = toolbox(overlay)
        val steps = tools.compose("""{"steps":[${model("night")}]}""").steps
        assertEquals(CraftFilmLook.NIGHT.edits(3, 0), CraftVideoTools.commands(steps, overlay))
        assertNull(CraftTimeline.parse(raw(locked = true), followSelection = true))
        assertNull(CraftTimeline.parse(raw(enabled = false), followSelection = true))
        assertNull(CraftTimeline.parse(raw("1,3"), followSelection = true))
    }

    @Test fun adjustingTheModelRecommendationPreservesTimeAndRejectsStaleChanges() {
        val timeline = timeline()
        val span = ""","span":{"start":1,"end":2}"""
        val step = toolbox(timeline).compose("""{"steps":[${model("night", span = span)}]}""").steps.single()
        val original = assertNotNull(CraftVideoTools.reviewedFilmLook(step))
        val choice = CraftFilmLookChoice(CraftFilmLook.COOL_BLUE, 75)
        val revised = CraftVideoTools.changeFilmLook(step, original, choice)
        assertEquals(choice, CraftVideoTools.reviewedFilmLook(revised))
        assertFails { CraftVideoTools.changeFilmLook(revised, original, choice) }
        assertFails { choice.copy(strength = 0) }
        assertFails { choice.copy(strength = 201) }
        val range = assertNotNull(CraftVideoTools.reviewRange(revised, timeline))
        assertEquals(30 * frame, range.fromTicks)
        assertEquals(60 * frame, range.toExclusiveTicks)
        assertEquals(choice.look.edits(1, 4, 75), CraftVideoTools.commands(listOf(revised), timeline).subList(1, 4))
        val recipe = assertNotNull(CraftRecipeCompiler.captureTimeline(listOf(revised), timeline))
        assertEquals("cool_blue", recipe.steps.single().option)
        assertEquals(75.0, recipe.steps.single().amount)
    }

    @Test fun workshopIntensityIsBoundToTheChosenRange() {
        val timeline = timeline()
        val tools = toolbox(timeline)
        val tool = tools.tools.single { it.id == "film_look" }
        val bound = assertNotNull(tool.ranged?.invoke(CraftAgentSpan(1.0, 2.0, null, false)))
        val look = CraftFilmLook.GOLDEN_HOUR
        val step = assertNotNull(CraftVideoTools.filmLookRangeStep(bound, look, 74))
        assertTrue("74%" in step.label)
        assertEquals(look.edits(1, 4, 74), CraftVideoTools.commands(listOf(step), timeline).subList(1, 4))
        assertNull(CraftVideoTools.filmLookRangeStep(bound, look, 0))
        assertNull(CraftVideoTools.filmLookRangeStep(bound, look, 201))
    }
}

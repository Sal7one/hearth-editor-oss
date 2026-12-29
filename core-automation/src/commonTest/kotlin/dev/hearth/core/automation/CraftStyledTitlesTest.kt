package dev.hearth.core.automation

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftStyledTitlesTest {
    private val frame = 8_467_200_000L
    private fun timeline(tracks: Int = 3, exact: Boolean = true) = CraftTimeline(
        revision = 4u, playhead = 0, ticksPerFrame = frame,
        clips = listOf(0, 1).map { i -> CraftTimelineClip(
            i + 1L, "Movie", i * 90 * frame, 90 * frame, 1.0, false, emptySet(), null,
        ) },
        width = 640, height = 360, videoTracks = tracks, exactFrameGrid = exact, selectedClipId = 2,
    )
    private fun tools(timeline: CraftTimeline) =
        assertNotNull(CraftVideoTools.toolbox(setOf("graphics.newText", "effects.apply"), timeline))

    @Test fun d3GetsStyleDescriptionsButOnlyTheNativeAdapterReceivesTheCommands() {
        val timeline = timeline()
        val tools = tools(timeline)
        val request = tools.planRequest("Add a lower third \"Welcome\"", CraftVideoTools.state(timeline))
        assertFalse("hearth.video.styledTitle" in request.toString())
        val offered = request.getValue("tools").jsonArray.single { it.jsonObject["id"] == JsonPrimitive("styled_title") }.jsonObject
        assertTrue(offered.getValue("text").jsonPrimitive.boolean)
        assertTrue(offered.getValue("standalone").jsonPrimitive.boolean)
        val options = offered.getValue("parameter").jsonObject.getValue("criteria").jsonObject
        assertEquals(8, options.size)
        for (style in options.keys) {
            val answer = """{"steps":[{"tool":"styled_title","probability":0.9,"text":"أهلاً بالشتاء","parameter":{"choice":"$style"}}]}"""
            val steps = tools.compose(answer).steps
            val edit = CraftVideoTools.commands(steps, timeline).single()
            assertEquals("hearth.video.styledTitle", edit.commandId)
            val create = edit.parameters.getValue("create").jsonObject
            assertEquals(JsonPrimitive("أهلاً بالشتاء"), create["text"])
            assertEquals(JsonPrimitive(90 * frame), create["time"])
            assertEquals(JsonPrimitive(3), create["track"])
            assertEquals(JsonPrimitive(3.0), create["seconds"])
            assertTrue(edit.parameters.getValue("fill").jsonPrimitive.content in
                setOf("#FFFFFF", "#000000", "#FF5050", "#FFC44D", "#55A9FF"))
            val xy = create.getValue("position").jsonArray
            val box = create.getValue("box").jsonArray
            assertTrue(xy[0].jsonPrimitive.int + box[0].jsonPrimitive.int <= 640)
            assertTrue(xy[1].jsonPrimitive.int + box[1].jsonPrimitive.int <= 360)
            assertEquals(134 * frame, CraftStyledTitles.previewTick(steps, timeline))
        }
    }

    @Test fun rangeAndTextValidationLeaveTheTitleAsOneAtomicStep() {
        val timeline = timeline()
        val tools = tools(timeline)
        fun steps(words: String, style: String = "label") =
            tools.compose("""{"steps":[{"tool":"styled_title","probability":0.91,"text":"$words","parameter":{"choice":"$style"},"span":{"start":1,"end":2}}]}""").steps
        val result = steps("Welcome")
        val title = result.single().edits.single().parameters
        assertEquals(JsonPrimitive("#FFC44D"), title["fill"])
        assertEquals(JsonPrimitive(true), title["background"])
        assertEquals(JsonPrimitive(30 * frame), title.getValue("create").jsonObject["time"])
        assertEquals(44 * frame, CraftStyledTitles.previewTick(result, timeline))
        assertTrue(steps("").isEmpty())
        assertTrue(steps("a".repeat(201)).isEmpty())
        assertFails { steps("Welcome", "unsupported") }
        val other = tools.compose("""{"steps":[{"tool":"invert","probability":1,"target":{"choice":"all"}}]}""")
        assertFails { CraftVideoTools.commands(result + other.steps, timeline) }
    }

    @Test fun localRankingPickerUsesTheSameBoundedStylesWithoutLeakingTitleText() {
        val timeline = timeline()
        val picker = CraftVideoPalette(timeline, tools(timeline))
        val group = VideoEditGroup.TITLES
        val request = picker.request(group, "p", "n", "bright gold location label", false)
        assertTrue(request.candidates.any { it.id == "styled_title.label" })
        assertFalse(request.candidates.any { CraftAgentToolbox.TEXT in it.description })
        assertFails { picker.step(group, "styled_title.label", "") }
        val step = picker.step(group, "styled_title.label", "ARRIVALS")
        assertEquals(JsonPrimitive("ARRIVALS"),
            step.edits.single().parameters.getValue("create").jsonObject["text"])
    }

    @Test fun eligibilityNeedsATopTrackAndExactFrameRate() {
        assertTrue(tools(timeline(101)).tools.none { it.id == "styled_title" })
        assertTrue(tools(timeline(exact = false)).tools.none { it.id == "styled_title" })
        assertNull(CraftStyledTitles.tool(setOf("graphics.set"), timeline()) { null })
    }
}

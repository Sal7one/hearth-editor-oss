package dev.hearth.core.automation

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftTimelineChoicesTest {
    private val frame = 8_467_200_000L
    private val commands = setOf("timeline.razor", "timeline.slip", "timeline.move")
    private val group = VideoEditGroup.TIMELINE

    private fun inspection(
        linked: Boolean = true,
        length: Int = 90,
        playhead: Int = 44,
        audioBefore: Int = 17,
        audioGap: Int = 2,
    ): String {
        val common = """"enabled":true,"item":8,"start":${20 * frame},"duration":${length * frame},
            "sourceIn":${5 * frame},"sourceOut":${(5 + length) * frame},"speed":1.0,"reverse":false,
            "link":${if (linked) 31 else "null"}"""
        val pair = if (linked) """"hearthTrimPair":{"video":6,"audio":7},""" else ""
        val audio = if (linked) """{"clip":7,$common},""" else ""
        return """{"revision":12,"root":{"children":[{"item":8,"type":"Movie","duration":${frame * 100}}]},
            "sequence":{"id":3,"settings":{"frame_rate":{"num":30,"den":1}},
            "selection":[6],"playhead":${playhead * frame},"transitionSelection":[],"gapSelection":null,$pair
            "video":[{"items":[]},{"enabled":true,"locked":false,"transitions":[],"items":[
                {"clip":2,"start":0,"duration":${frame * 4}},
                {"clip":6,"name":"private.mov",$common,"frameHold":false,"effects":[
                {"effect":"time_remap","enabled":true,"params":{"speed":{"value":"Float(100.0)","keyframes":0}}}]},
                {"clip":3,"start":${frame * 170},"duration":${frame * 25}}
            ]}],"audio":[{"enabled":true,"locked":false,"transitions":[],"items":[
                {"clip":9,"start":0,"duration":${frame * audioBefore}},$audio
                {"clip":10,"start":${frame * (20 + length + audioGap)},"duration":${frame * 14}}
            ]}]}}"""
    }

    private fun timeline(raw: String = inspection()) = assertNotNull(CraftTimeline.parse(raw, followSelection = true))
    private fun box(view: CraftTimeline) = assertNotNull(CraftVideoTools.toolbox(commands, view))
    private fun palette(view: CraftTimeline) = CraftVideoPalette(view, box(view))

    @Test fun pictureAndSoundShareTheSameMoveBoundsAndTrackIdentity() {
        val view = timeline()
        val menu = palette(view)
        val moves = menu.options(group).map { it.id }.filter { it.startsWith("move_clip.") }
        assertEquals(setOf("move_clip.earlier_1f", "move_clip.earlier_3f", "move_clip.later_1f", "move_clip.later_2f"),
            moves.toSet())
        val move = menu.step(group, "move_clip.earlier_3f", "")
        val command = CraftVideoTools.commands(listOf(move), view).single()
        assertEquals("timeline.move", command.commandId)
        assertEquals(Json.parseToJsonElement("""{"moves":[{"clip":6,"track":"V2","time":${frame * 17}}],
            "insert":false,"linked":true,"copy":false}"""), command.parameters)
        assertEquals(frame * 41, CraftTimelineChoices.reviewTick(listOf(move), view))
        assertFails { CraftVideoTools.commands(listOf(move), timeline(inspection(audioBefore = 19))) }
        val unlinked = palette(timeline(inspection(linked = false)))
        val free = unlinked.step(group, "move_clip.later_30f", "")
        assertEquals(JsonPrimitive(false), free.edits.single().parameters["linked"])
        assertFails { CraftVideoTools.commands(listOf(move), unlinked.timeline) }
    }

    @Test fun slipUsesOnlyTheAvailableSourceAndKeepsThePlayheadFixed() {
        for (linked in listOf(false, true)) {
            val view = timeline(inspection(linked))
            val menu = palette(view)
            assertEquals(4, menu.options(group).count { it.toolId == "slip_source" })
            val plan = box(view).compose("""{"steps":[{"tool":"slip_source","probability":0.95,
                "parameter":{"choice":"earlier_5f"}}]}""")
            val command = CraftVideoTools.commands(plan.steps, view).single()
            assertEquals("timeline.slip", command.commandId)
            assertEquals(Json.parseToJsonElement("""{"clip":6,"deltaFrames":-5}"""), command.parameters)
            assertEquals(linked, "linked audio" in plan.steps.single().label)
            assertEquals(view.playhead, CraftTimelineChoices.reviewTick(plan.steps, view))
            assertFails { menu.step(group, "slip_source.later_30f", "") }
            val forged = CraftAgentStep("slip_source", "Slip", 1.0, true, listOf(command.copy(
                parameters = Json.parseToJsonElement("""{"clip":6,"deltaFrames":-6}""").jsonObject)))
            assertFails { CraftVideoTools.commands(listOf(forged), view) }
        }
    }

    @Test fun localSplitIsFrameAlignedAndMayNeverCreateATinyFragment() {
        val view = timeline()
        val menu = palette(view)
        val rank = menu.request(group, "project", "request", "Split here", false)
        assertTrue(rank.candidates.size in 2..20)
        assertFalse("private.mov" in rank.toString())
        assertTrue(commands.none { it in rank.toString() })
        val split = menu.step(group, "split_clip.playhead", "")
        val edit = CraftVideoTools.commands(listOf(split), view).single()
        assertEquals("timeline.razor", edit.commandId)
        assertEquals(JsonPrimitive(6), edit.parameters["clip"])
        assertEquals(JsonPrimitive(44 * frame), edit.parameters["time"])
        assertEquals(44 * frame, CraftTimelineChoices.reviewTick(listOf(split), view))
        assertFails { CraftVideoTools.commands(listOf(split), timeline(inspection(playhead = 41))) }
        assertFails { CraftVideoTools.commands(listOf(split, menu.step(group, "move_clip.later_1f", "")), view) }
        val edge = palette(timeline(inspection(playhead = 21)))
        assertTrue(edge.options(group).none { it.id == "split_clip.playhead" })
        val short = box(timeline(inspection(length = 4, playhead = 22))).tools.single { it.id == "split_clip" }
        assertNull(short.parameter)
        assertEquals(JsonPrimitive(22 * frame), short.edits.single().parameters["time"])
        assertTrue(box(timeline(inspection(length = 3, playhead = 21))).tools.none { it.id == "split_clip" })
    }

    @Test fun workshopOffersOnlyStandaloneActionsAndRejectsStaleCards() {
        val view = timeline()
        val menu = WorkshopNativeMenu.video("private-target", box(view), view)
        val tools = WorkshopToolset(false, buildJsonObject { put("_tools", menu.snapshot()) })
        val listed = tools.execute("list_presets", buildJsonObject { put("group", "timeline") }).output
        val rows = listed.getValue("choices").jsonArray
        assertTrue(rows.isNotEmpty() && rows.all { it.jsonObject["standalone"] == JsonPrimitive(true) })
        assertFalse("private-target" in listed.toString())
        fun ask(vararg ids: String) = tools.execute("preview_native", buildJsonObject {
            put("title", "Review cut")
            putJsonArray("choices") { ids.forEach { id -> addJsonObject { put("id", id) } } }
        })
        val card = assertIs<WorkshopCard.Native>(ask("split_clip.playhead").card)
        assertEquals("timeline.razor", menu.steps(card).single().edits.single().commandId)
        assertNull(ask("split_clip.playhead", "slip_source.earlier_1f").card)
        assertNull(ask("move_clip.later_30f").card)
        val changed = timeline(inspection(playhead = 41))
        assertFails { WorkshopNativeMenu.video("private-target", box(changed), changed).steps(card) }
    }

    @Test fun malformedOrUnsupportedTargetsAreNeverAdvertised() {
        assertTrue(CraftTimelineChoices.tools(emptySet(), timeline()).isEmpty())
        assertTrue(CraftTimelineChoices.tools(setOf("timeline.move"),
            timeline(inspection(audioBefore = 20, audioGap = 0))).isEmpty())
        val source = inspection()
        for ((from, to) in listOf(
            "Movie" to "Still", """"frameHold":false""" to """"frameHold":true""",
            """"audio":7""" to """"audio":17""", """"transitions":[]""" to """"transitions":[{}]""",
            """"speed":1.0""" to """"speed":1.25""", """"selection":[6]""" to """"selection":[]""",
        )) {
            assertTrue(from in source)
            assertTrue(CraftTimelineChoices.tools(commands, timeline(source.replace(from, to))).isEmpty(), from)
        }
    }

    @Test fun chatKeepsCutsOnTheRequestedFrameAndMovesWithinTheLinkedGap() {
        val view = timeline()
        val menu = CraftVideoPalette(view, assertNotNull(CraftVideoTools.toolbox(commands + "timeline.trim", view)))
        val split = assertNotNull(menu.shortlist("p", "r", "Split at the playhead", false))
        assertEquals(listOf("split_clip.playhead", "keep_current"), split.request.candidates.map { it.id })
        assertEquals(JsonPrimitive(view.playhead), split.step("split_clip.playhead").edits.single().parameters["time"])
        val edge = palette(timeline(inspection(playhead = 21)))
        assertNull(edge.shortlist("p", "r", "Split here", false))
        val move = assertNotNull(menu.shortlist("p", "r", "Move one frame later", false))
        assertEquals(setOf("move_clip.later_1f", "move_clip.later_2f", "keep_current"),
            move.request.candidates.map { it.id }.toSet())
        assertNotNull(menu.shortlist("p", "r", "Move clip 1 frame later", false))
        val trim = assertNotNull(menu.shortlist("p", "r", "Trim one frame from the start", false))
        val step = trim.step("trim_start.1f")
        assertEquals(JsonPrimitive(true), step.edits.single().parameters["linked"])
        assertEquals(20 * frame to 21 * frame, CraftVideoPalette.trimTicks(listOf(step), view))
        assertFails { trim.step("trim_end.1f") }
    }
}

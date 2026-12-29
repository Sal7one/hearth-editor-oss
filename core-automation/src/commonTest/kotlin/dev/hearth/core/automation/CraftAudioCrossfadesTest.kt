package dev.hearth.core.automation

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftAudioCrossfadesTest {
    private val frame = 8_467_200_000L
    private val command = "sequence.applyAudioTransition"
    private val commands = setOf(command, "clip.audioGain")
    private val group = VideoEditGroup.AUDIO
    private val tool = "audio_crossfade"

    private fun timeline(
        selected: Int = 2, after: Int = 45, before: Int = 45, at: Int = 90, gain: Int = 0,
        enabled: Boolean = true, reverse: Boolean = false, busy: String = "", rightType: String = "Audio",
    ) = assertNotNull(CraftTimeline.parse("""{
        "revision":7, "root":{"children":[
            {"type":"Movie","item":5,"duration":${frame * (90+after)}},
            {"children":[{"type":"$rightType","item":6,"duration":${frame * 200}}]}
        ]},
        "sequence":{"id":12,"selection":[$selected],"transitionSelection":[],"gapSelection":null,
            "settings":{"frame_rate":{"num":30,"den":1}},
            "video":[{"enabled":true,"locked":false,"transitions":[],"items":[
                {"clip":1,"start":0,"duration":${90 * frame},"enabled":true,"link":8}]}],
            "audio":[{"enabled":true,"locked":false,"muted":false,"solo":false,
                "transitions":[$busy],"items":[
                    {"clip":2,"item":5,"link":8,"start":0,"duration":${90 * frame},
                      "speed":1,"reverse":false,"sourceIn":0,"sourceOut":${90 * frame},"enabled":true,"gainDb":0},
                    {"clip":3,"item":6,"link":null,"start":${at * frame},"duration":${90 * frame},
                      "speed":1,"reverse":$reverse,"sourceIn":${before * frame},"sourceOut":${(before+90)*frame},
                      "enabled":$enabled,"gainDb":$gain}
                ]}]}}
        """, followSelection = true))

    private fun toolbox(timeline: CraftTimeline) = assertNotNull(CraftVideoTools.toolbox(commands, timeline))
    private fun options(timeline: CraftTimeline) = CraftVideoPalette(timeline, toolbox(timeline))
        .options(group).filter { it.id.startsWith("$tool.") }

    @Test fun manualAndD3ResolveTheSameTwoSidedNativeCommand() {
        for (selected in listOf(1, 2, 3)) {
            val timeline = timeline(selected)
            val toolbox = toolbox(timeline)
            val menu = CraftVideoPalette(timeline, toolbox)
            val edge = if (selected == 3) "in" else "out"
            val id = "quick_$edge"
            val manual = menu.step(group, "$tool.$id", "")
            val plan = toolbox.compose("""{"steps":[{"tool":"$tool","parameter":{"choice":"$id"},"probability":1}]}""")
            val actual = CraftVideoTools.commands(plan.steps, timeline).single()
            assertEquals(manual.edits.single(), actual)
            assertEquals(command, actual.commandId)
            val sound = if (selected == 3) 3 else 2
            assertEquals(Json.parseToJsonElement("""{"clip":$sound,"edge":"$edge","frames":8,
                "align":"center","effect":"constant_power"}"""), actual.parameters)
            assertEquals((if (selected == 3) 90 else 89) * frame, CraftAudioDecisions.previewTick(timeline, plan.steps))
        }
    }

    @Test fun mcpShowsOneStandaloneReviewAndRejectsStaleCuts() {
        val original = timeline()
        fun requests(t: CraftTimeline) = WorkshopNativeMenu.video("session", toolbox(t), t)
        val menu = requests(original)
        val rows = menu.snapshot().getValue("choices").jsonArray.map { it.jsonObject }
        val offered = rows.single { it["id"] == JsonPrimitive("$tool.gentle_out") }
        assertEquals(JsonPrimitive(true), offered["standalone"])
        val choice = WorkshopNativeChoice("$tool.gentle_out", offered.getValue("label").jsonPrimitive.content)
        val card = WorkshopCard.Native("Blend", false, "session", listOf(choice))
        val reviewed = menu.steps(card)
        assertEquals(30, reviewed.single().edits.single().parameters.getValue("frames").jsonPrimitive.int)
        assertFails { requests(timeline(at = 92)).steps(card) }
        assertFails { CraftVideoTools.commands(reviewed, timeline(gain = -96)) }
        assertFails { CraftVideoTools.commands(reviewed + reviewed, original) }
        assertFails { menu.steps(card.copy(target = "stale")) }
    }

    @Test fun aSingleHandleOffsetsTheCrossfadeAndShortOptionsCollapse() {
        val incoming = options(timeline(after = 0, before = 6)).single()
        assertEquals("end", incoming.edits.single().parameters.getValue("align").jsonPrimitive.content)
        assertEquals(6, incoming.edits.single().parameters.getValue("frames").jsonPrimitive.int)
        val outgoing = options(timeline(after = 3, before = 0)).single()
        assertEquals("start", outgoing.edits.single().parameters.getValue("align").jsonPrimitive.content)
        assertEquals(3, outgoing.edits.single().parameters.getValue("frames").jsonPrimitive.int)
        assertNull(toolbox(timeline(after = 3, before = 0)).tools.single { it.id == tool }.parameter)
    }

    @Test fun emptyHandlesAndUnusableNeighborsCannotMasqueradeAsCrossfades() {
        for (t in listOf(timeline(after = 0, before = 0), timeline(at = 91), timeline(enabled = false),
            timeline(reverse = true), timeline(gain = -96), timeline(rightType = "Still Image"),
            timeline(busy = """{"start":${88 * frame},"duration":${2 * frame}}"""),
            timeline(busy = """{"start":${88 * frame},"duration":${4 * frame}}"""))) {
            assertTrue(options(t).isEmpty())
        }
        assertTrue(CraftAudioDecisions.tools(setOf("clip.audioGain"), timeline()).none { it.id == tool })
    }
}

package dev.hearth.core.automation

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftAudioDecisionsTest {
    private val frame = 8_467_200_000L
    private val gain = "clip.audioGain"
    private val fade = "sequence.applyAudioTransition"
    private val commands = setOf(gain, fade)

    private fun audio(id: Int = 2, link: Int? = 8, at: Int = 0, db: Int = 0) =
        """{"clip":$id,"link":$link,"start":${at * frame},"duration":${90 * frame},"enabled":true,"gainDb":$db}"""
    private fun inspected(
        selection: String = "1", sound: String = audio(), muted: Boolean = false, locked: Boolean = false,
        occupied: String = "", extraTrack: String = "",
    ) = assertNotNull(CraftTimeline.parse("""{
        "revision":3,"sequence":{"id":9,"selection":[$selection],"transitionSelection":[],"gapSelection":null,
            "settings":{"frame_rate":{"num":30,"den":1}},
            "video":[{"enabled":true,"locked":false,"transitions":[],"items":[
                {"clip":1,"start":0,"duration":${90 * frame},"enabled":true,"link":8}]}],
            "audio":[{"enabled":true,"locked":$locked,"muted":$muted,"solo":false,
                "transitions":[$occupied],"items":[$sound]}$extraTrack]}}
        """, followSelection = true))

    private fun model(tool: String, option: String) =
        """{"tool":"$tool","parameter":{"choice":"$option"},"probability":0.95}"""
    private fun plan(timeline: CraftTimeline, vararg steps: String) =
        assertNotNull(CraftVideoTools.toolbox(commands, timeline))
            .compose("""{"steps":[${steps.joinToString()}]}""").steps
    private fun choices(timeline: CraftTimeline, id: String) =
        (CraftAudioDecisions.tools(commands, timeline).single { it.id == id }.parameter as CraftAgentParameter.Choice).options

    @Test fun linkedPictureRoutesGainToActualAudioAndPreservesNativeShape() {
        for (selection in listOf("1", "2", "1,2")) {
            val timeline = inspected(selection)
            val target = assertNotNull(timeline.audio)
            assertEquals(2L, target.clipId)
            assertEquals(selection == "2", target.direct)
            assertEquals("A1", target.lane)
            val steps = plan(timeline, model("audio_mix", "bed"))
            val command = CraftVideoTools.commands(steps, timeline).single()
            assertEquals(gain, command.commandId)
            assertEquals(Json.parseToJsonElement("""{"clips":[2],"mode":"set","db":-14}"""), command.parameters)
            assertEquals(45 * frame, CraftAudioDecisions.previewTick(timeline, steps))
            assertTrue(choices(timeline, "audio_mix").none { it.id == "original" })
            assertFails { plan(timeline, model("audio_mix", "invented")) }
        }
    }

    @Test fun independentSoundtrackIsNeverInferredFromPosition() {
        val lane = """,{"enabled":true,"locked":false,"muted":false,"solo":false,
            "transitions":[],"items":[${audio(3, null, db = -5)}]}"""
        val linked = inspected(extraTrack = lane)
        val soundtrack = inspected(selection = "3", extraTrack = lane)
        assertEquals(2L, linked.audio?.clipId)
        assertEquals("A2", soundtrack.audio?.lane)
        val steps = plan(soundtrack, model("audio_mix", "original"))
        val command = CraftVideoTools.commands(steps, soundtrack).single()
        assertEquals(JsonPrimitive(3), command.parameters.getValue("clips").jsonArray.single())
        assertFails { CraftVideoTools.commands(steps, linked) }
        assertNull(inspected(selection = "1,3", extraTrack = lane).audio)
        assertNull(inspected(sound = audio(link = null)).audio)
    }

    @Test fun rejectsLockedMutedDesynchronizedAndAmbiguousTargets() {
        for (timeline in listOf(
            inspected(locked = true), inspected(muted = true), inspected(sound = audio(at = 1)),
            inspected(sound = audio() + "," + audio(3, 8, 90)), inspected(sound = audio(db = 97)),
            inspected(selection = ""), inspected(selection = "2,2"),
            inspected(extraTrack = """,{"solo":true,"items":[]}"""),
        )) {
            assertNull(timeline.audio)
            assertTrue(CraftAudioDecisions.tools(commands, timeline).isEmpty())
        }
    }

    @Test fun anInvalidDirectSoundSelectionCannotOfferTheUnderlyingPicture() {
        for (timeline in listOf(
            inspected(selection = "2", locked = true), inspected(selection = "2", muted = true),
            inspected(selection = "2,2"),
        )) {
            assertNull(CraftVideoTools.toolbox(commands + setOf("effects.apply", "graphics.newText"), timeline))
        }
    }

    @Test fun fadesUseOnlyExposedEdgesAndSampleTheChosenEdge() {
        val timeline = inspected()
        assertEquals(6, choices(timeline, "audio_fade").size)
        val steps = plan(timeline, model("audio_fade", "gentle_out"))
        val command = CraftVideoTools.commands(steps, timeline).single()
        assertEquals(fade, command.commandId)
        assertEquals(Json.parseToJsonElement("""{"clip":2,"edge":"out","effect":"constant_power","frames":30}"""),
            command.parameters)
        assertEquals(74 * frame, CraftAudioDecisions.previewTick(timeline, steps))
        val adjacent = inspected(sound = audio() + "," + audio(3, null, 90))
        assertEquals(listOf("quick_in", "gentle_in"), choices(adjacent, "audio_fade").map { it.id })
        val occupied = inspected(occupied = """{"start":0,"duration":$frame}""")
        assertEquals(listOf("quick_out", "gentle_out"), choices(occupied, "audio_fade").map { it.id })
        assertFails { CraftVideoTools.commands(steps, adjacent) }
        assertTrue(CraftAudioDecisions.tools(setOf(gain), timeline).none { it.id == "audio_fade" })
        assertTrue(CraftAudioDecisions.tools(setOf(fade), timeline).none { it.id == "audio_mix" })
    }

    @Test fun aSingleOpenEdgeOnAShortClipDoesNotBreakThePlanner() {
        val partial = audio(2, null).replace("${90 * frame}", "${12 * frame}")
        val timeline = inspected(selection = "2", sound = partial + "," + audio(3, null, 12))
        val toolbox = assertNotNull(CraftVideoTools.toolbox(setOf(fade), timeline))
        val tool = toolbox.tools.single()
        assertEquals("audio_fade", tool.id)
        assertNull(tool.parameter)
        val steps = toolbox.compose("""{"steps":[{"tool":"audio_fade","probability":1}]}""").steps
        val command = CraftVideoTools.commands(steps, timeline).single()
        assertEquals(6, command.parameters.getValue("frames").jsonPrimitive.int)
        assertEquals("in", command.parameters.getValue("edge").jsonPrimitive.content)
    }

    @Test fun twoFadesAreOneStepAndCanBeCombinedWithGainButNotSilence() {
        val timeline = inspected()
        val pair = model("audio_fade", "quick_both")
        val steps = plan(timeline, pair, model("audio_mix", "voice"))
        val applied = CraftVideoTools.commands(steps, timeline)
        assertEquals(2, steps.size)
        assertEquals(listOf(gain, fade, fade), applied.map { it.commandId })
        assertEquals(listOf("in", "out"), applied.drop(1).map { it.parameters.getValue("edge").jsonPrimitive.content })
        assertEquals(8, applied.last().parameters.getValue("frames").jsonPrimitive.int)
        assertFails { CraftVideoTools.commands(plan(timeline, pair, model("audio_mix", "silence")), timeline) }
    }
}

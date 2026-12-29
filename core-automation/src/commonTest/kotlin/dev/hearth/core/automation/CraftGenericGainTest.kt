package dev.hearth.core.automation

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftGenericGainTest {
    private val frame = 8_467_200_000L
    private val capabilities = setOf("clip.audioGain", "timeline.razor")
    private fun sound(id: Long = 35, start: Long = 0) =
        """{"clip":$id,"start":$start,"duration":${frame * 90},"gainDb":-8,"enabled":true,"link":66}"""

    private fun view(
        items: String = sound(), locked: Boolean = false, muted: Boolean = false,
        enabled: Boolean = true, selection: String = "19", transitions: String = "",
    ) = assertNotNull(CraftTimeline.parse("""{
        "revision":3,"sequence":{"id":9,"selection":[$selection],"transitionSelection":[],"gapSelection":null,
        "settings":{"frame_rate":{"num":30,"den":1}},
        "video":[{"enabled":true,"locked":false,"transitions":[],"items":[
            {"clip":19,"enabled":true,"start":0,"duration":${frame * 90},"link":66}]}],
        "audio":[{"enabled":$enabled,"locked":$locked,"muted":$muted,"solo":false,
            "transitions":[$transitions],"items":[$items]}]}}
        """, followSelection = true))

    private fun plan(view: CraftTimeline, steps: String) =
        assertNotNull(CraftVideoTools.toolbox(capabilities, view)).compose("""{"steps":[$steps]}""").steps

    private val volume = """{"tool":"volume","probability":1,"parameter":{"score":3}}"""
    private val mute = """{"tool":"mute","probability":1}"""
    private val middle = """{"tool":"mute","probability":1,"span":{"start":1,"end":2}}"""

    @Test fun wholeClipGainAndMuteAddressOnlyTheAudioClip() {
        val view = view()
        for (request in listOf(volume, mute)) {
            val command = CraftVideoTools.commands(plan(view, request), view).single()
            assertEquals("clip.audioGain", command.commandId)
            assertEquals("[35]", command.parameters.getValue("clips").toString())
        }
    }

    @Test fun rangeSplitsPictureButRestoresSoundAtPreviouslyAdjustedGain() {
        val view = view()
        val edits = CraftVideoTools.commands(plan(view, "$volume,$middle"), view)
        val cuts = edits.filter { it.commandId == "timeline.razor" }
        assertEquals(listOf(60 * frame, 30 * frame), cuts.map { it.parameters.getValue("time").jsonPrimitive.long })
        assertTrue(cuts.all { it.parameters["clip"] == JsonPrimitive(19) })
        val adjustment = edits.filter { it.commandId == "clip.audioGain" }
        assertEquals(3, adjustment.size)
        assertTrue(adjustment.all { it.parameters.getValue("clips").toString() == "[35]" })
        assertEquals(-96.0, adjustment[1].parameters.getValue("db").jsonPrimitive.double)
        assertEquals(-8.0 + adjustment[0].parameters.getValue("db").jsonPrimitive.double,
            adjustment[2].parameters.getValue("db").jsonPrimitive.double)
    }

    @Test fun lockedMutedAmbiguousAndUnsynchronizedPartnersAreWithheld() {
        for (timeline in listOf(
            view(locked = true), view(muted = true), view(enabled = false),
            view(items = sound(start = frame)), view(items = "${sound()},${sound(37)}"),
            view(items = sound().replace("true", "false")), view(items = sound().replace("-8", "120")),
            view(items = sound(19)), view(selection = "35"),
        )) {
            assertTrue(CraftVideoTools.toolbox(capabilities, timeline)?.tools.orEmpty()
                .none { it.id in setOf("volume", "mute") })
        }
        assertFalse(view(locked = true).clips.single().reviewCutsSafe)
    }

    @Test fun changedAudioPartnerCannotReuseAWholeClipOrRangeCommand() {
        for (request in listOf(volume, mute, middle)) {
            val steps = plan(view(), request)
            assertFails { CraftVideoTools.commands(steps, view(locked = true)) }
            assertFails { CraftVideoTools.commands(steps, view(items = sound(38))) }
        }
    }

    @Test fun unsafePartialCutsCannotDisturbAudioTransitions() {
        val timeline = view(transitions = """{"start":0,"duration":${frame * 9}}""")
        assertTrue(plan(timeline, middle).isEmpty())
        assertEquals(1, plan(timeline, mute).size)
    }
}

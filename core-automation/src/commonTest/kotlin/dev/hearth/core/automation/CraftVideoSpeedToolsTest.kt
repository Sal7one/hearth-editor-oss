package dev.hearth.core.automation

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftVideoSpeedToolsTest {
    private val frame = 8_467_200_000L
    private val capabilities = setOf("timeline.razor", "clip.speedDuration")

    private fun inspect(link: Boolean = false, nextAudio: Int? = null): String {
        val fields = """"item":8,"enabled":true,"start":${frame * 15},"duration":${frame * 75},
            "sourceIn":${frame * 5},"sourceOut":${frame * 80},"speed":1.0,"reverse":false,
            "link":${if (link) "3" else "null"}"""
        val next = if (nextAudio == null) "" else """,{"clip":45,"start":${nextAudio * frame},"duration":$frame}"""
        val pair = if (link) """"hearthTrimPair":{"video":6,"audio":7},""" else ""
        val audio = if (link) """{"locked":false,"enabled":true,"transitions":[],"items":[{"clip":7,$fields}$next]}""" else ""
        return """{"revision":45,"root":{"children":[{"children":[{"item":8,"type":"Movie","duration":${frame * 100}}]}]},
            "sequence":{"id":9,"selection":[6],"transitionSelection":[],"gapSelection":null,$pair
            "settings":{"frame_rate":{"num":30,"den":1}},
            "video":[{"locked":false,"enabled":true,"transitions":[],"items":[{
                "clip":6,$fields,"frameHold":false,"effects":[{"effect":"motion"},{"effect":"time_remap",
                "enabled":true,"params":{"speed":{"value":"Float(100.0)","keyframes":0}}},{"effect":"lumetri"}]
            }]}],"audio":[$audio]}}"""
    }

    private fun timeline(raw: String = inspect()) = assertNotNull(CraftTimeline.parse(raw, followSelection = true))
    private fun tools(view: CraftTimeline) = assertNotNull(CraftVideoTools.toolbox(capabilities, view))
    private fun ramp(box: CraftAgentToolbox, option: String) = box.compose(
        """{"steps":[{"tool":"speed_ramp","probability":0.96,"parameter":{"choice":"$option"}}]}"""
    ).steps

    @Test fun fourNamedRampsUseFiveNativeRatesOnTheSelectedTail() {
        val view = timeline()
        val box = tools(view)
        val request = box.planRequest("Gradually accelerate", CraftVideoTools.state(view))
        assertFalse("effects.setParam" in request.toString())
        for ((option, speeds) in mapOf(
            "accelerate" to listOf(50, 75, 100, 125, 150), "decelerate" to listOf(150, 125, 100, 75, 50),
            "slow_middle" to listOf(150, 75, 50, 75, 150), "fast_middle" to listOf(50, 125, 150, 125, 50),
        )) {
            val steps = ramp(box, option)
            val commands = CraftVideoTools.commands(steps, view)
            assertEquals(9, commands.size)
            assertEquals(speeds.reversed(), commands.filter { it.commandId == "clip.speedDuration" }
                .map { it.parameters.getValue("speed").jsonPrimitive.int })
            assertEquals(4, commands.count { it.commandId == "timeline.razor" &&
                it.parameters["clip"] == JsonPrimitive(6) && it.parameters.getValue("time").jsonPrimitive.long % frame == 0L })
            val sample = assertNotNull(CraftVideoSpeedTools.reviewTick(steps, view))
            assertTrue(sample in (15 * frame + 1) until (89 * frame))
        }
        assertFails { ramp(box, "unknown") }
        assertTrue(CraftVideoSpeedTools.tools(setOf("clip.speedDuration"), view).none { it.id == "speed_ramp" })
    }

    @Test fun keepVerifiedAudioAndVideoTogetherAndRefuseUnequalLaneRoom() {
        val view = timeline(inspect(true))
        val box = tools(view)
        assertTrue(box.tools.none { it.id == "speed_ramp" })
        for ((name, score, percent) in listOf(
            Triple("speed_up", 2, 200), Triple("slow_motion", 1, 50), Triple("reverse", 0, 100)
        )) {
            val steps = box.compose("""{"steps":[{"tool":"$name","probability":0.95,"parameter":{"score":$score}}]}""").steps
            val command = CraftVideoTools.commands(steps, view).single()
            assertEquals("clip.speedDuration", command.commandId)
            assertEquals("[6,7]", command.parameters["clips"].toString())
            assertEquals(JsonPrimitive(percent), command.parameters["speed"])
            assertEquals(JsonPrimitive(false), command.parameters["ripple"])
            assertEquals(JsonPrimitive(name == "reverse"), command.parameters["reverse"])
            assertTrue(assertNotNull(CraftVideoSpeedTools.reviewTick(steps, view)) in (15 * frame) until (53 * frame))
        }
        val crowded = tools(timeline(inspect(true, nextAudio = 91)))
        assertTrue(crowded.tools.none { it.id == "slow_motion" })
        assertTrue(crowded.tools.any { it.id == "speed_up" })
    }

    @Test fun withholdSpeedWhenSourceOrRemapIsUnsafe() {
        for (raw in listOf(
            inspect().replace("Movie", "Still"), inspect().replace("Float(100.0)", "Float(80.0)"),
            inspect().replace("\"keyframes\":0", "\"keyframes\":2"),
            inspect().replace("\"frameHold\":false", "\"frameHold\":true"),
            inspect().replace("\"transitions\":[]", "\"transitions\":[{}]"),
            inspect(true).replace("hearthTrimPair", "missingPair"),
            inspect(true).replace("\"clip\":7,\"item\":8", "\"clip\":7,\"item\":2"),
        )) assertTrue(CraftVideoSpeedTools.tools(capabilities, timeline(raw)).isEmpty(), raw)
    }

    @Test fun modelsRankWholePresetsAndCannotSplitTheAudioPartner() {
        for (linked in listOf(false, true)) {
            val view = timeline(inspect(linked))
            val palette = CraftVideoPalette(view, tools(view))
            val group = VideoEditGroup.SPEED
            val request = palette.request(group, "demo", "speed-rank", "Slow down", false)
            assertEquals(!linked, request.candidates.any { it.id == "speed_ramp.decelerate" })
            assertFalse(request.toString().contains("clip.speedDuration"))
            for (option in palette.options(group)) {
                val step = palette.step(group, option.id, "")
                val edits = CraftVideoTools.commands(listOf(step), view)
                if (linked) assertEquals("[6,7]", edits.single().parameters["clips"].toString())
                else assertTrue(edits.isNotEmpty())
            }
        }
    }

    @Test fun downstreamClipsOnOtherTracksForbidRippleRamps() {
        val other = """{"transitions":[],"items":[{"clip":9,"start":${25 * frame},"duration":${65 * frame}}]}"""
        val view = timeline(inspect().replace(""""audio":[]""", """"audio":[$other]"""))
        assertTrue(tools(view).tools.none { it.id == "speed_ramp" })
        assertTrue(tools(view).tools.any { it.id == "speed_up" })
    }

    @Test fun staleAndConflictingSpeedChangesAreRefused() {
        val view = timeline()
        val steps = ramp(tools(view), "accelerate")
        val cut = CraftAgentStep("split", "Cut", 1.0, true,
            listOf(CraftProposedEdit("timeline.razor", buildJsonObject { put("clip", 6) })))
        assertFails { CraftVideoTools.commands(steps + cut, view) }
        assertFails { CraftVideoTools.commands(steps + steps, view) }
        assertFails { CraftVideoSpeedTools.validate(steps, timeline(inspect(true))) }
    }
}

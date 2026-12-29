package dev.hearth.core.automation

import kotlin.test.*
import kotlinx.serialization.json.*

class WorkshopTrimPaletteTest {
    private val frame = 8_467_200_000L
    private val group = VideoEditGroup.TRIM

    private fun inspect(linked: Boolean = false, length: Int = 90): String {
        val fields = """"item":8,"enabled":true,"start":${frame * 15},"duration":${frame * length},
            "sourceIn":${frame * 5},"sourceOut":${frame * (length + 5)},"speed":1.0,"reverse":false,
            "link":${if (linked) "3" else "null"}"""
        val pair = if (linked) """"hearthTrimPair":{"video":6,"audio":7},""" else ""
        val sound = if (linked) """{"clip":7,$fields},""" else ""
        return """{"revision":3,"root":{"children":[{"item":8,"type":"Movie","duration":${frame * 100}}]},
            "sequence":{"id":9,"selection":[6],"transitionSelection":[],"gapSelection":null,$pair
            "settings":{"frame_rate":{"num":30,"den":1}},
            "video":[{"locked":false,"enabled":true,"transitions":[],"items":[
                {"clip":4,"start":0,"duration":${frame * 15},"enabled":true},
                {"clip":6,$fields,"frameHold":false,"effects":[{"effect":"time_remap",
                "enabled":true,"params":{"speed":{"value":"Float(100.0)","keyframes":0}}}]},
                {"clip":10,"start":${frame * 105},"duration":${frame * 30},"enabled":true}
            ]}],"audio":[{"locked":false,"enabled":true,"transitions":[],"items":[
                ${sound}{"clip":15,"start":${frame * 115},"duration":${frame * 15}}
            ]}]}}"""
    }

    private fun palette(raw: String): CraftVideoPalette {
        val timeline = assertNotNull(CraftTimeline.parse(raw, followSelection = true))
        val tools = assertNotNull(CraftVideoTools.toolbox(setOf("timeline.trim"), timeline))
        return CraftVideoPalette(timeline, tools)
    }

    @Test fun selectedTrimLeavesNeighboringClipsInPlaceAndShowsBothEdges() {
        for (linked in listOf(true, false)) {
            val menu = palette(inspect(linked))
            val request = menu.request(group, "project", "nonce", "Trim one second from the start", false)
            assertEquals(menu.options(group).size + 1, request.candidates.size)
            assertTrue(menu.options(group).single { it.id == "trim_start.8f" }.label.contains("0.267s"))
            for (start in listOf(false, true)) {
                val step = menu.step(group, if (start) "trim_start.30f" else "trim_end.30f", "")
                val edit = CraftVideoTools.commands(listOf(step), menu.timeline).single()
                assertEquals("timeline.trim", edit.commandId)
                assertEquals(buildJsonObject {
                    put("clip", 6); put("edge", if (start) "in" else "out"); put("mode", "regular")
                    put("deltaFrames", if (start) 30 else -30); put("linked", linked)
                }, edit.parameters)
                val edges = if (start) 15 * frame to 45 * frame else 104 * frame to 74 * frame
                assertEquals(edges, CraftVideoPalette.trimTicks(listOf(step), menu.timeline))
                assertNull(CraftVideoPalette.trimTicks(listOf(step, step), menu.timeline))
                assertNull(CraftVideoPalette.trimTicks(listOf(step), palette(inspect(!linked)).timeline))
            }
        }
    }

    @Test fun shortClipsDeduplicateRoundedLevelsAndNeverPromiseAStrongerCut() {
        val menu = palette(inspect(length = 9))
        val options = menu.options(group)
        assertEquals(setOf("trim_start.4f", "trim_end.4f"), options.map { it.id }.toSet())
        assertTrue(options.all { "0.133s" in it.description && "4 frames" in it.label })
        assertTrue(palette(inspect(length = 1)).options(group).isEmpty())
    }

    @Test fun withholdWhenSelectionOrVerifiedLinkedSourceCannotBePreserved() {
        val source = inspect(linked = true)
        for ((old, replacement) in listOf(
            """"selection":[6]""" to """"selection":[]""",
            """"audio":7""" to """"audio":99""",
            """"clip":7,"item":8""" to """"clip":7,"item":10""",
            """"keyframes":0""" to """"keyframes":1""",
            """"frameHold":false""" to """"frameHold":true""",
            """"transitions":[]""" to """"transitions":[{}]""",
            """"Movie"""" to """"Still"""",
        )) {
            assertTrue(old in source)
            assertTrue(palette(source.replace(old, replacement)).options(group).isEmpty(), old)
        }
    }
}

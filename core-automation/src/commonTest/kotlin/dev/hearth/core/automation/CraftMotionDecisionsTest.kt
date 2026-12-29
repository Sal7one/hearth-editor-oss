package dev.hearth.core.automation

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftMotionDecisionsTest {
    private val frame = 8_467_200_000L
    private val commands = setOf("effects.setParam", "effects.apply", "timeline.razor", "effects.remove")

    private fun snapshot(linked: Boolean = true): String {
        val pair = if (linked) """ "hearthTrimPair":{"video":9,"audio":10},""" else ""
        val audio = if (linked) """{"enabled":true,"locked":false,"transitions":[],"items":[
            {"clip":10,"enabled":true,"link":2,"start":${frame * 3},"duration":${frame * 60}}]}""" else ""
        return """{
            "revision":17,"root":{"children":[{"children":[{"item":4,"type":"Movie","duration":${frame * 100}}]}]},
            "sequence":{"id":2,"settings":{"frame_rate":{"num":30,"den":1},"width":640,"height":360},
            "selection":[9],"transitionSelection":[],"gapSelection":null,$pair
            "video":[{"enabled":true,"locked":false,"transitions":[],"items":[{
                "clip":9,"item":4,"start":${frame * 3},"duration":${frame * 60},
                "sourceIn":${frame * 4},"sourceOut":${frame * 64},"speed":1.0,"reverse":false,
                "enabled":true,"frameHold":false,"link":${if (linked) "2" else "null"},
                "effects":[{"effect":"motion","enabled":true,"masks":0,"params":{
                    "scale":{"value":"Float(106.25)","keyframes":0},
                    "uniform_scale":{"value":"Bool(true)","keyframes":0},
                    "position":{"value":"Vec2(Vec2 { x: 300.5, y: 160.0 })","keyframes":0}}}]}]}],
            "audio":[$audio]}}"""
    }

    private fun timeline(raw: String = snapshot()) = assertNotNull(CraftTimeline.parse(raw, followSelection = true))

    private fun compose(view: CraftTimeline, choice: String, confident: Boolean = true) =
        assertNotNull(CraftVideoTools.toolbox(commands, view)).compose(
            """{"steps":[{"tool":"camera_move","probability":0.95,"confident":$confident,"parameter":{"choice":"$choice"}}]}"""
        )

    @Test fun advertisesOnlyNamedChoicesAndKeepsTheEntirePanOnOneStep() {
        val view = timeline()
        val box = assertNotNull(CraftVideoTools.toolbox(commands, view))
        val plan = box.planRequest("Pan to the right", CraftVideoTools.state(view))
        val camera = plan.getValue("tools").jsonArray.single {
            it.jsonObject["id"] == JsonPrimitive("camera_move")
        }.jsonObject
        assertFalse("effects.setParam" in camera.toString())
        val offered = camera.getValue("parameter").jsonObject.getValue("criteria").jsonObject.keys
        assertEquals(setOf("slow_push", "push_in", "reveal", "pulse", "pan_left", "pan_right", "pan_up", "pan_down",
            "arc_left", "arc_right", "sweep", "rise_return", "push_hold", "ease_push", "punch_back", "double_beat"), offered)
        assertFails { compose(view, "unsupported") }
        val result = compose(view, "pan_right")
        assertEquals((0..3).toSet(), result.enabledEdits)
        assertEquals("Pan right · clip 1", result.steps.single().label)
        assertEquals(frame * 33, view.motion?.previewTick)
        val keys = CraftVideoTools.commands(result.steps, view).map { it.parameters }
        assertEquals(listOf("scale", "scale", "position", "position"), keys.map { it.getValue("param").jsonPrimitive.content })
        assertEquals(listOf(3L, 62L, 3L, 62L), keys.map { it.getValue("time").jsonPrimitive.long / frame })
        assertTrue(keys.all { it["keyframe"] == JsonPrimitive(true) && it["effect"] == JsonPrimitive("motion") &&
            it["clip"] == JsonPrimitive(9) })
        assertEquals(106.25, keys.first().getValue("value").jsonPrimitive.double)
        assertEquals(124.25, keys[1].getValue("value").jsonPrimitive.double)
        assertEquals(listOf(332.5, 160.0), keys.last().getValue("value").jsonArray.map { it.jsonPrimitive.double })
        assertTrue(compose(view, "pan_right", false).enabledEdits.isEmpty())
    }

    @Test fun aRevealEndsAtTheSavedFramingAndThePulseReturnsToIt() {
        val view = timeline(snapshot(linked = false))
        fun scales(id: String) = CraftVideoTools.commands(compose(view, id).steps, view)
            .map { it.parameters.getValue("value").jsonPrimitive.double }
        assertEquals(listOf(106.25, 114.25), scales("slow_push"))
        assertEquals(listOf(106.25, 134.25), scales("push_in"))
        assertEquals(listOf(134.25, 106.25), scales("reveal"))
        assertEquals(listOf(106.25, 128.25, 106.25), scales("pulse"))
    }

    @Test fun withholdsMotionWhenTheSourceOrAnExistingAnimationCannotBePreserved() {
        val raw = snapshot()
        assertNull(CraftMotionDecisions.tool(commands - "effects.setParam", timeline(raw)))
        for ((before, after) in listOf(
            "Bool(true)" to "Bool(false)", "Float(106.25)" to "Float(NaN)",
            "\"keyframes\":0" to "\"keyframes\":1", "\"masks\":0" to "\"masks\":1",
            "\"frameHold\":false" to "\"frameHold\":true", "\"speed\":1.0" to "\"speed\":0.5",
            "\"audio\":10" to "\"audio\":11", "\"sourceIn\":${frame * 4}" to "\"sourceIn\":1",
            "\"clip\":10,\"enabled\":true" to "\"clip\":10,\"enabled\":false",
            "\"Movie\"" to "\"Still\"", "\"selection\":[9]" to "\"selection\":[9,10]",
            "\"transitions\":[]" to "\"transitions\":[{}]", "\"locked\":false" to "\"locked\":true",
        )) {
            assertTrue(before in raw)
            assertNull(CraftTimeline.parse(raw.replace(before, after), followSelection = true)?.motion, before)
        }
    }

    @Test fun supportsWholeClipGradesAndFadesButRejectsCutsAndStaleKeys() {
        val view = timeline()
        val motion = compose(view, "push_in").steps.single()
        val box = assertNotNull(CraftVideoTools.toolbox(commands, view))
        val grade = assertNotNull(CraftVideoTools.filmLookStep(box, view, 9, CraftFilmLook.WARM_FILM))
        fun peer(id: String, data: JsonObject) = CraftAgentStep("peer", "peer", 1.0, true, listOf(CraftProposedEdit(id, data)))
        val fade = peer("effects.setParam", buildJsonObject {
            put("clip", 9); put("effect", "opacity"); put("param", "opacity"); put("value", 0)
            put("time", frame * 3); put("keyframe", true)
        })
        assertEquals(6, CraftVideoTools.commands(listOf(motion, fade, grade), view).size)
        val split = peer("hearth.range.effect", buildJsonObject {
            put("from", frame * 4); put("to", frame * 63); put("effect", "black_white")
        })
        assertFails { CraftVideoTools.commands(listOf(motion, split), view) }
        assertFails { CraftVideoTools.commands(listOf(motion, peer("clip.speedDuration", buildJsonObject {})), view) }
        assertFails { CraftVideoTools.commands(listOf(motion), timeline(snapshot().replace("Float(106.25)", "Float(100.0)"))) }
    }
    private fun turnSnapshot(angle: String = "8.5", keys: Int = 0) =
        snapshot().replace("\"scale\":", """"rotation":{"value":"Float($angle)","keyframes":$keys},"scale":""")

    @Test fun everyEligibleMoveIsSharedByLocalRankingPlannerAndWorkshop() {
        val view = timeline(turnSnapshot())
        val box = assertNotNull(CraftVideoTools.toolbox(commands, view))
        val palette = CraftVideoPalette(view, box)
        val menu = WorkshopNativeMenu.video("target", box, view)
        val options = palette.options(VideoEditGroup.MOTION)
        assertEquals(19, options.size)
        val ranking = palette.request(VideoEditGroup.MOTION, "project", "nonce", "a subtle arc", false)
        assertEquals(20, ranking.candidates.size)
        assertEquals("keep_current", ranking.candidates.last().id)
        val exposed = menu.snapshot().getValue("choices").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content }
        for (option in options) {
            assertTrue(option.id in exposed)
            val card = WorkshopCard.Native("Motion", false, "target", listOf(WorkshopNativeChoice(option.id, option.label)))
            val workshop = CraftVideoTools.commands(menu.steps(card), view)
            val local = compose(view, option.id.substringAfter('.'))
            assertEquals(CraftVideoTools.commands(local.steps, view), workshop)
            assertEquals(workshop.indices.toSet(), local.enabledEdits)
            assertTrue(workshop.all { it.commandId == "effects.setParam" && it.parameters["clip"] == JsonPrimitive(9) &&
                it.parameters["effect"] == JsonPrimitive("motion") && it.parameters["keyframe"] == JsonPrimitive(true) })
            for (channel in workshop.groupBy { it.parameters["param"] }.values) {
                val times = channel.map { it.parameters.getValue("time").jsonPrimitive.long }
                assertEquals(3 * frame, times.first())
                assertEquals(62 * frame, times.last())
                assertTrue(times.all { it % frame == 0L })
                assertTrue(times.zipWithNext().all { (first, second) -> first < second })
                if (times.size > 2) assertEquals(view.motion!!.previewTick, times[times.size / 2])
            }
        }
    }

    @Test fun turnsPreserveSavedAngleAndAreHiddenWhenUnsafe() {
        val view = timeline(turnSnapshot())
        val step = compose(view, "rock").steps.single()
        val edits = CraftVideoTools.commands(listOf(step), view).filter { it.parameters["param"] == JsonPrimitive("rotation") }
        assertEquals(listOf(8.5, 6.5, 10.5, 6.5, 8.5), edits.map { it.parameters.getValue("value").jsonPrimitive.double })
        assertEquals(listOf(3L, 18L, 33L, 48L, 62L), edits.map { it.parameters.getValue("time").jsonPrimitive.long / frame })
        assertFails { CraftVideoTools.commands(listOf(step), timeline(turnSnapshot("9.5"))) }
        assertFails { compose(timeline(turnSnapshot(keys = 1)), "rock") }
        assertFails { compose(timeline(turnSnapshot("178.5")), "tilt_right") }
        assertFails { compose(timeline(turnSnapshot("-179.0")), "tilt_left") }
        assertEquals(6, compose(timeline(turnSnapshot(keys = 1)), "arc_left").steps.single().edits.size)
    }

    @Test fun shortClipsWithholdFivePosePathsAndRetainThreeFrameMoves() {
        val view = timeline(turnSnapshot().replace((frame * 60).toString(), (frame * 3).toString())
            .replace((frame * 64).toString(), (frame * 7).toString()))
        assertFails { compose(view, "double_beat") }
        assertFails { compose(view, "ease_push") }
        val path = CraftVideoTools.commands(compose(view, "arc_right").steps, view)
        val xy = path.filter { it.parameters["param"] == JsonPrimitive("position") }
        assertEquals(listOf(3L, 4L, 5L), xy.map { it.parameters.getValue("time").jsonPrimitive.long / frame })
        assertEquals(listOf(316.5, 142.0), xy[1].parameters.getValue("value").jsonArray.map { it.jsonPrimitive.double })
        assertEquals(listOf(332.5, 160.0), xy[2].parameters.getValue("value").jsonArray.map { it.jsonPrimitive.double })
    }
}

package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftVideoMoveTest {
    private val frame = 8_467_200_000L
    private fun sequence(otherStart: Long = frame * 20, link: String = "null", transitions: String = "[]") =
        Json.parseToJsonElement("""{"settings":{"frame_rate":{"num":30,"den":1}},
            "selection":[9],"transitionSelection":[],"gapSelection":null,
            "video":[{"locked":false,"enabled":true,"transitions":$transitions,"items":[
              {"clip":9,"start":${frame * 4},"duration":${frame * 10},"enabled":true,"link":$link,"speed":1.0,"reverse":false},
              {"clip":10,"link":null,"start":$otherStart,"duration":${frame * 10},"enabled":true}]}],"audio":[]}""").jsonObject
    private val clip get() = CraftClip("9", "clip", "V1", frame * 4, frame * 10,
        selected = true, speed = 1.0, reverse = false, enabled = true, trackLocked = false, trackEnabled = true)

    @Test fun onlyEmptyDestinationsAreOfferedAndExactCommandsRoundTrip() {
        val context = craftVideoMoveContext(sequence(), "7")!!
        val draft = CraftVideoMoveDraft("9", 6)
        val plan = craftVideoMovePlan(context, "7", listOf(clip), frame * 5, draft)!!
        assertEquals(frame * 10, plan.start)
        assertEquals(frame * 20, plan.end)
        assertEquals(frame * 11, plan.reviewTime)
        val params = craftVideoMoveParams(context, plan)
        assertEquals(draft, craftVideoMoveDraft(params, context))
        assertFalse(Json.parseToJsonElement(params).jsonObject["linked"]!!.jsonPrimitive.boolean)
        assertNull(craftVideoMovePlan(context, "7", listOf(clip), frame * 5, draft.copy(frames = 7)))
        assertNull(craftVideoMovePlan(context, "7", listOf(clip), frame * 5, draft.copy(frames = -5)))
        assertNull(craftVideoMovePlan(context, "8", listOf(clip), frame * 5, draft))
        assertNull(craftVideoMovePlan(context, "7", listOf(clip), frame * 14, draft))
    }

    @Test fun overlappingAmbiguousOrLinkedContextsFailClosed() {
        assertNull(craftVideoMoveContext(sequence(otherStart = frame * 13), "7"))
        assertNull(craftVideoMoveContext(sequence(link = "1"), "7"))
        assertNull(craftVideoMoveContext(sequence(transitions = """[{"start":0,"duration":1}]"""), "7"))
        val context = craftVideoMoveContext(sequence(), "7")!!
        assertNull(craftVideoMoveDraft("""{"moves":[{"clip":9,"track":"V1","time":0}],"insert":true,"linked":false,"copy":false}""", context))
        assertNull(craftVideoMovePlan(context, "7", listOf(clip.copy(trackLocked = true)), frame * 5, CraftVideoMoveDraft("9", 1)))
    }

    private fun linkedSequence(): JsonObject {
        val video = sequence(link = "1")
        val audio = Json.parseToJsonElement("""[
            {"locked":false,"enabled":true,"transitions":[],"items":[]},
            {"locked":false,"enabled":true,"transitions":[],"items":[
                {"clip":11,"link":1,"start":${frame * 4},"duration":${frame * 10},"enabled":true},
                {"clip":12,"link":null,"start":${frame * 16},"duration":${frame * 8},"enabled":true}
            ]}]""")
        return JsonObject(video + mapOf(
            "audio" to audio, "hearthTrimPair" to Json.parseToJsonElement("""{"video":9,"audio":11}""")))
    }

    @Test fun linkedMoveChecksBothLanesAndKeepsOtherToolsUnlinked() {
        val context = assertNotNull(craftVideoMoveContext(linkedSequence(), "7"))
        assertEquals((-4..2).toList() + (26..300).toList(), context.moveOffsets())
        val audio = clip.copy(id = "11", track = "A2", selected = false)
        val clips = listOf(clip, audio)
        val time = frame * 5
        val draft = CraftVideoMoveDraft("9", 2)
        val plan = assertNotNull(craftVideoMovePlan(context, "7", clips, time, draft))
        assertEquals(frame * 16, plan.end)
        val params = craftVideoMoveParams(context, plan)
        assertTrue(Json.parseToJsonElement(params).jsonObject.getValue("linked").jsonPrimitive.boolean)
        assertEquals(draft, craftVideoMoveDraft(params, context))
        assertNull(craftVideoMoveDraft(params.replace("true", "false"), context))
        assertNull(craftVideoMovePlan(context, "7", clips, time, draft.copy(frames = 3)))
        assertNull(craftVideoMovePlan(context, "7", listOf(clip), time, draft))
        for (stale in listOf(audio.copy(track = "A1"), audio.copy(trackLocked = true), audio.copy(start = 0))) {
            assertNull(craftVideoMovePlan(context, "7", listOf(clip, stale), time, draft))
        }
        assertFalse(craftVideoClearValid(context, "7", clips, time))
        assertNull(craftVideoDuplicatePlan(context.copy(neighbors = emptyList()), "7", clips, time))
    }

    @Test fun packedClipCanReachTheNextGapWithoutOverwriting() {
        val context = assertNotNull(craftVideoMoveContext(sequence(otherStart = frame * 14), "7"))
        val packed = context.copy(neighbors = context.neighbors + CraftVideoMoveNeighbor(21, 0, frame * 4))
        assertEquals(listOf(0) + (20..300).toList(), packed.moveOffsets())
        for (offset in -300..300) {
            val draft = CraftVideoMoveDraft("9", offset)
            val allowed = craftVideoMovePlan(packed, "7", listOf(clip), frame * 5, draft) != null
            assertEquals(offset != 0 && offset in packed.moveOffsets(), allowed)
        }
    }

    @Test fun closeGapsStopsAtFirstObstacleOnEitherLinkedLane() {
        val context = assertNotNull(craftVideoMoveContext(linkedSequence(), "7"))
        val clips = listOf(clip, clip.copy(id = "11", track = "A2", selected = false))
        assertEquals(listOf(-4, 2), context.gapOffsets())
        for (offset in context.gapOffsets()) {
            val draft = CraftVideoMoveDraft("9", offset)
            val plan = assertNotNull(craftVideoMovePlan(context, "7", clips, frame * 5, draft))
            assertEquals(if (offset < 0) 0L else frame * 6, plan.start)
            assertEquals(draft, craftVideoMoveDraft(craftVideoMoveParams(context, plan), context))
        }
        val earlier = context.copy(neighbors = context.neighbors + CraftVideoMoveNeighbor(16, 0, frame * 3))
        assertEquals(listOf(-1, 2), earlier.gapOffsets())
    }

    @Test fun closeGapsNeverRoundsOrJumpsOverNeighbors() {
        val base = assertNotNull(craftVideoMoveContext(sequence(), "7"))
        assertEquals(listOf(-4, 6), base.gapOffsets())
        val previous = CraftVideoMoveNeighbor(11, frame, frame * 3)
        val next = CraftVideoMoveNeighbor(12, frame * 14, frame * 3)
        assertTrue(base.copy(neighbors = listOf(previous, next)).gapOffsets().isEmpty())
        assertTrue(base.copy(neighbors = listOf(previous, next.copy(start = frame * 15 - 1))).gapOffsets().isEmpty())
        assertTrue(base.copy(neighbors = listOf(previous, next.copy(start = frame * 315))).gapOffsets().isEmpty())
        assertEquals(listOf(-4), base.copy(neighbors = emptyList()).gapOffsets())
        assertTrue(base.copy(neighbors = listOf(next.copy(start = 0, duration = Long.MAX_VALUE))).gapOffsets().isEmpty())
    }
}

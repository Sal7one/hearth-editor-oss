package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftVideoTrimTest {
    private val frame = 8_467_200_000L
    private fun snapshot(link: String = "null", transitions: String = "[]", selection: String = "[9]", speed: String = "1.0") =
        Json.parseToJsonElement("""{
          "settings":{"frame_rate":{"num":30,"den":1}},
          "selection":$selection,"transitionSelection":[],"gapSelection":null,
          "video":[{"locked":false,"enabled":true,"transitions":$transitions,
            "items":[{"clip":9,"start":${frame * 3},"duration":${frame * 60},
              "enabled":true,"link":$link,"speed":$speed,"reverse":false}]}],"audio":[]
        }""").jsonObject
    private val clip get() = CraftClip("9", "clip", "V1", frame * 3, frame * 60,
        selected = true, speed = 1.0, reverse = false, enabled = true, trackLocked = false, trackEnabled = true)

    @Test
    fun trimIsInwardFrameAlignedAndHasDistinctBeforeAndAfterEdges() {
        val context = craftVideoTrimContext(snapshot(), "7")!!
        val start = CraftVideoTrimDraft("9", CraftVideoTrimEdge.START, 5)
        val plan = craftVideoTrimPlan(context, "7", listOf(clip), start)!!
        assertEquals(frame * 8, plan.resultStart)
        assertEquals(frame * 55, plan.resultDuration)
        assertEquals(frame * 3, plan.beforeTime)
        assertEquals(frame * 8, plan.reviewTime)
        assertEquals(start, craftVideoTrimDraft(craftVideoTrimParams(start), "9"))
        val end = CraftVideoTrimDraft("9", CraftVideoTrimEdge.END, 5)
        val after = craftVideoTrimPlan(context, "7", listOf(clip), end)!!
        assertEquals(frame * 62, after.beforeTime)
        assertEquals(frame * 57, after.reviewTime)
        assertEquals(-5, Json.parseToJsonElement(craftVideoTrimParams(end)!!).jsonObject["deltaFrames"]!!.jsonPrimitive.int)
    }

    @Test
    fun overlayCanEndAtTheFirstV1CutIncludingAfterARetime() {
        val base = clip.copy(id = "8", selected = false, start = 0, duration = frame * 45, speed = 2.0)
        val overlay = clip.copy(track = "V2", start = 0, duration = frame * 150)
        val context = CraftVideoTrimContext("7", "9", "V2", 0, overlay.duration, frame)
        val tracks = listOf(overlay, base, base.copy(id = "11", start = frame * 45))
        val draft = assertNotNull(craftVideoTrimToBaseCut(context, "7", tracks))
        assertEquals(CraftVideoTrimDraft("9", CraftVideoTrimEdge.END, 105), draft)
        val plan = assertNotNull(craftVideoTrimPlan(context, "7", tracks, draft))
        assertEquals(frame * 45, plan.resultDuration)
        assertEquals(frame * 44, plan.reviewTime)
        assertEquals(draft, craftVideoTrimDraft(craftVideoTrimParams(draft), "9"))
        assertNull(craftVideoTrimToBaseCut(context, "8", tracks))
        assertNull(craftVideoTrimToBaseCut(context, "7", tracks + base.copy(id = "12")))
        assertNull(craftVideoTrimToBaseCut(context, "7", listOf(overlay.copy(trackLocked = true), base)))
        assertNull(craftVideoTrimToBaseCut(context, "7", listOf(overlay, base.copy(trackEnabled = false))))
        for (duration in listOf(frame * 45 + 1, overlay.duration, frame * 170)) {
            assertNull(craftVideoTrimToBaseCut(context, "7", listOf(overlay, base.copy(duration = duration))))
        }
    }

    @Test
    fun playheadShortcutsAreExactOrUnavailable() {
        val context = craftVideoTrimContext(snapshot(), "7")!!
        fun at(tick: Long, edge: CraftVideoTrimEdge) = craftVideoTrimAt(context, "7", listOf(clip), edge, tick)
        assertEquals(10, at(frame * 13, CraftVideoTrimEdge.START)?.frames)
        assertEquals(50, at(frame * 13, CraftVideoTrimEdge.END)?.frames)
        for (edge in CraftVideoTrimEdge.entries) {
            for (tick in listOf(-1L, clip.start, frame * 13 + 1, clip.start + clip.duration, Long.MAX_VALUE)) {
                assertNull(at(tick, edge))
            }
            val longClip = clip.copy(duration = frame * 602)
            assertNull(craftVideoTrimAt(context.copy(duration = longClip.duration), "7", listOf(longClip), edge,
                clip.start + frame * 301))
        }
    }

    @Test
    fun linkedTrimRequiresNativeValidatedAudioPair() {
        val source = snapshot(link = "7")
        val audio = Json.parseToJsonElement("""[{"locked":false,"enabled":true,"items":[{"clip":10,"link":7}]}]""")
        val pair = Json.parseToJsonElement("""{"video":9,"audio":10}""")
        val sequence = JsonObject(source + mapOf("audio" to audio, "hearthTrimPair" to pair))
        assertNull(craftVideoTrimContext(sequence, "7"))
        assertNull(craftVideoTrimContext(JsonObject(sequence - "hearthTrimPair"), "7", true))
        val context = assertNotNull(craftVideoTrimContext(sequence, "7", allowAudioPair = true))
        assertEquals("10", context.audioPartnerId)
        val sound = clip.copy(id = "10", track = "A1", selected = false)
        val draft = CraftVideoTrimDraft("9", CraftVideoTrimEdge.END, 15)
        fun plan(partner: CraftClip) = craftVideoTrimPlan(context, "7", listOf(clip, partner), draft)
        assertEquals(frame * 45, plan(sound)?.resultDuration)
        assertNull(plan(sound.copy(trackLocked = true)))
        assertNull(plan(sound.copy(start = 0)))
        assertNull(plan(sound.copy(duration = frame * 59)))
        val params = craftVideoTrimParams(draft, context.audioPartnerId)
        assertEquals(draft, craftVideoTrimDraft(params, "9", context.audioPartnerId))
        assertNull(craftVideoTrimDraft(params, "9"))
        assertNull(craftVideoTrimDraft(craftVideoTrimParams(draft), "9", context.audioPartnerId))
    }

    @Test
    fun linkedVariableSpeedTransitionAndAmbiguousSelectionAreUnavailable() {
        assertNull(craftVideoTrimContext(snapshot(link = "1"), "7"))
        assertNull(craftVideoTrimContext(snapshot(speed = "2"), "7"))
        assertNull(craftVideoTrimContext(snapshot(selection = "[9,10]"), "7"))
        assertNull(craftVideoTrimContext(snapshot(transitions = """[{"start":0,"duration":1}]"""), "7"))
        assertNull(craftVideoTrimContext(snapshot().toMutableMap().apply { remove("gapSelection") }.let(::JsonObject), "7"))
        assertNull(craftVideoTrimContext(snapshot(), "bad"))
    }

    @Test
    fun staleTargetAndTooMuchRemovalCannotBePlanned() {
        val context = craftVideoTrimContext(snapshot(), "7")!!
        fun plan(c: CraftClip = clip, rev: String = "7", n: Int = 1) =
            craftVideoTrimPlan(context, rev, listOf(c), CraftVideoTrimDraft("9", CraftVideoTrimEdge.START, n))
        assertNotNull(plan(n = 59))
        assertNull(plan(n = 60))
        assertNull(plan(n = 301))
        assertNull(plan(rev = "8"))
        assertNull(plan(c = clip.copy(start = frame * 4)))
        assertNull(plan(c = clip.copy(trackLocked = true)))
        assertNull(plan(c = clip.copy(selected = false)))
    }

    @Test
    fun foreignParametersOrWrongSignDoNotBecomeReplaceableDrafts() {
        assertNull(craftVideoTrimDraft("""{"clip":9,"edge":"in","mode":"regular","deltaFrames":-1,"linked":false}""", "9"))
        assertNull(craftVideoTrimDraft("""{"clip":9,"edge":"out","mode":"ripple","deltaFrames":-1,"linked":false}""", "9"))
        assertNull(craftVideoTrimDraft("""{"clip":9,"edge":"out","mode":"regular","deltaFrames":-1,"linked":true}""", "9"))
        assertNull(craftVideoTrimDraft("""{"clip":9,"edge":"out","mode":"regular","deltaFrames":-1,"linked":false,"extra":1}""", "9"))
        assertNull(craftVideoTrimDraft("""{"clip":9,"edge":"out","mode":"regular","deltaFrames":-1,"linked":false}""", "10"))
    }
}

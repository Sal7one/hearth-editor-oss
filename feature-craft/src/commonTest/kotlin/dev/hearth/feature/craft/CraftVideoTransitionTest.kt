package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.serialization.json.*

class CraftVideoTransitionTest {
    private val frame = 1000L
    private val context = CraftVideoTransitionContext("7", frame, mapOf("V1" to emptyList()))
    private val left = CraftClip("1", "Left", "V1", 0, 50_000, selected = true,
        enabled = true, trackLocked = false, trackEnabled = true)
    private val right = CraftClip("2", "Right", "V1", 50_000, 50_000,
        enabled = true, trackLocked = false, trackEnabled = true)

    @Test
    fun nativeWipesAndSlidesRoundTripWithoutChangingBoundaryParameters() {
        val allowed = mapOf(
            "linear_wipe" to CraftVideoTransitionFamily.WIPE, "soft_wipe" to CraftVideoTransitionFamily.WIPE,
            "clock_wipe" to CraftVideoTransitionFamily.WIPE, "radial_wipe" to CraftVideoTransitionFamily.WIPE,
            "iris_round" to CraftVideoTransitionFamily.WIPE, "iris_box" to CraftVideoTransitionFamily.WIPE,
            "iris_diamond" to CraftVideoTransitionFamily.WIPE, "push" to CraftVideoTransitionFamily.SLIDE,
            "slide" to CraftVideoTransitionFamily.SLIDE,
        )
        for ((nativeId, family) in allowed) {
            val effect = CraftVideoTransitionEffect.entries.single { it.nativeId == nativeId }
            assertEquals(family, effect.family)
            val draft = CraftVideoTransitionDraft("1", CraftVideoTransitionEdge.OUT, effect, 12)
            val params = craftVideoTransitionParams(draft)!!
            assertEquals(draft, craftVideoTransitionDraft(params, "1"))
            assertNotNull(craftVideoTransitionPlan(context, "7", listOf(left, right), "1", draft.edge, draft.frames))
            assertNull(craftVideoTransitionPlan(context, "8", listOf(left, right), "1", draft.edge, draft.frames))
        }
    }

    @Test
    fun dipToColorAcceptsOnlyTheReviewedPaletteAndPreservesItsColor() {
        for (color in CraftVideoTransitionColor.entries) {
            val draft = CraftVideoTransitionDraft("1", CraftVideoTransitionEdge.OUT, CraftVideoTransitionEffect.DIP_TO_COLOR, 12, color)
            val encoded = craftVideoTransitionParams(draft)!!
            assertEquals(draft, craftVideoTransitionDraft(encoded, "1"))
            val values = Json.parseToJsonElement(encoded).jsonObject
            assertEquals(color.hex, values.getValue("params").jsonObject.getValue("color").jsonPrimitive.content)
            assertEquals(color, draft.copy(frames = 24).color)
        }
        assertNull(craftVideoTransitionParams(CraftVideoTransitionDraft("1", CraftVideoTransitionEdge.OUT, CraftVideoTransitionEffect.DIP_TO_COLOR, 12)))
        assertNull(craftVideoTransitionParams(CraftVideoTransitionDraft("1", CraftVideoTransitionEdge.OUT, CraftVideoTransitionEffect.CROSS_DISSOLVE, 12, CraftVideoTransitionColor.BLUE)))
        assertNull(craftVideoTransitionDraft("""{"clip":1,"edge":"out","effect":"dip_to_color","frames":12,"params":{"color":"#D93333","hold":99}}""", "1"))
        assertNull(craftVideoTransitionDraft("""{"clip":1,"edge":"out","effect":"dip_to_color","frames":12,"params":{"color":"#FFFFFF"}}""", "1"))
    }

    @Test
    fun selectedBoundaryBuildsAnExplicitTypedFilmCraftCommand() {
        val plan = craftVideoTransitionPlan(context, "7", listOf(left, right), "1", CraftVideoTransitionEdge.OUT, 12)!!
        assertEquals("2", plan.neighborId)
        assertEquals(50_000L, plan.cut)
        val draft = CraftVideoTransitionDraft("1", CraftVideoTransitionEdge.OUT, CraftVideoTransitionEffect.CROSS_DISSOLVE, 12)
        val raw = craftVideoTransitionParams(draft)!!
        assertEquals(draft, craftVideoTransitionDraft(raw, "1"))
        val params = Json.parseToJsonElement(raw).jsonObject
        assertEquals(1, params.getValue("clip").jsonPrimitive.int)
        assertEquals("out", params.getValue("edge").jsonPrimitive.content)
        assertEquals("cross_dissolve", params.getValue("effect").jsonPrimitive.content)
        assertEquals(12, params.getValue("frames").jsonPrimitive.int)
        val incoming = craftVideoTransitionPlan(context, "7", listOf(left.copy(selected = false), right.copy(selected = true)), "2", CraftVideoTransitionEdge.IN, 12)
        assertEquals(50_000L, incoming?.cut)
    }

    @Test
    fun fiveReviewFramesStayInsideTheProposedSpanWithoutMovingTheCut() {
        val plan = craftVideoTransitionPlan(context, "7", listOf(left, right), "1", CraftVideoTransitionEdge.OUT, 12)!!
        assertEquals(listOf(44_000L, 46_000L, 49_000L, 52_000L, 55_000L),
            (0..4).map { craftVideoTransitionReviewFrame(plan, frame, it) })
        assertEquals(50_000L, plan.cut)
        assertNull(craftVideoTransitionReviewFrame(plan, frame, -1))
        assertNull(craftVideoTransitionReviewFrame(plan, frame, 5))
        assertNull(craftVideoTransitionReviewFrame(plan, 0, 2))
        assertNull(craftVideoTransitionReviewFrame(plan.copy(cut = 1), frame, 2))
        assertNull(craftVideoTransitionReviewFrame(plan.copy(frames = 121), frame, 2))
        val nearLimit = (Long.MAX_VALUE / 4 / frame) * frame
        assertNull(craftVideoTransitionReviewFrame(plan.copy(cut = nearLimit), frame, 2))
        val odd = plan.copy(frames = 3)
        assertEquals(listOf(48_000L, 48_000L, 49_000L, 49_000L, 50_000L),
            (0..4).map { craftVideoTransitionReviewFrame(odd, frame, it) })
    }

    @Test
    fun overlapLockedDisabledAndAmbiguousTargetsAreRefused() {
        fun plan(clips: List<CraftClip>) = craftVideoTransitionPlan(context, "7", clips, "1", CraftVideoTransitionEdge.OUT, 12)
        assertNull(plan(listOf(left, right.copy(start = 49_000))))
        assertNull(plan(listOf(left.copy(trackLocked = true), right)))
        assertNull(plan(listOf(left, right.copy(enabled = false))))
        assertNull(plan(listOf(left, right.copy(trackEnabled = null))))
        assertNull(plan(listOf(left, right.copy(selected = true))))
        assertNull(plan(listOf(left, right.copy(id = "1"))))
    }

    @Test
    fun transitionCannotReplaceExistingOrExtendBeyondEitherClip() {
        val occupied = context.copy(tracks = mapOf("V1" to listOf(CraftVideoTransitionRecord(49_000, 2_000))))
        assertNull(craftVideoTransitionPlan(occupied, "7", listOf(left, right), "1", CraftVideoTransitionEdge.OUT, 12))
        val elsewhere = context.copy(tracks = mapOf("V1" to listOf(CraftVideoTransitionRecord(1_000, 2_000))))
        assertNotNull(craftVideoTransitionPlan(elsewhere, "7", listOf(left, right), "1", CraftVideoTransitionEdge.OUT, 12))
        assertNull(craftVideoTransitionPlan(context, "7", listOf(left.copy(duration = 4_000), right.copy(start = 4_000)), "1", CraftVideoTransitionEdge.OUT, 12))
        assertNull(craftVideoTransitionPlan(context, "7", listOf(left, right.copy(start = 50_001)), "1", CraftVideoTransitionEdge.OUT, 12))
        assertNull(craftVideoTransitionPlan(context, "8", listOf(left, right), "1", CraftVideoTransitionEdge.OUT, 12))
        assertNull(craftVideoTransitionPlan(context.copy(ticksPerFrame = 0), "7", listOf(left, right), "1", CraftVideoTransitionEdge.OUT, 12))
        assertNull(craftVideoTransitionPlan(context, "7", listOf(left, right), "1", CraftVideoTransitionEdge.OUT, 1))
    }

    @Test
    fun oddFrameDurationUsesFilmCraftsSnappedStartForBoundaryChecks() {
        val oddRate = CraftVideoTransitionContext("7", 3, mapOf("V1" to emptyList()))
        val shortLeft = left.copy(start = 27, duration = 3)
        val shortRight = right.copy(start = 30, duration = 3)
        assertNull(craftVideoTransitionPlan(oddRate, "7", listOf(shortLeft, shortRight), "1", CraftVideoTransitionEdge.OUT, 3))
        val longerLeft = shortLeft.copy(start = 24, duration = 6)
        // The snapped endpoint fits, but FilmCraft would clamp 3 frames to 2 on this short right clip.
        assertNull(craftVideoTransitionPlan(oddRate, "7", listOf(longerLeft, shortRight), "1", CraftVideoTransitionEdge.OUT, 3))
        assertNotNull(craftVideoTransitionPlan(oddRate, "7", listOf(longerLeft, shortRight), "1", CraftVideoTransitionEdge.OUT, 2))
        assertNotNull(craftVideoTransitionPlan(oddRate, "7", listOf(longerLeft, shortRight.copy(duration = 6)), "1", CraftVideoTransitionEdge.OUT, 3))
    }

    @Test
    fun inspectionRequiresExactKnownFrameRateAndTrackTransitions() {
        fun sequence(rate: String, transitions: String = "[]") = Json.parseToJsonElement(
            """{"settings":{"frame_rate":$rate},"video":[{"transitions":$transitions}]}"""
        ).jsonObject
        val parsed = craftVideoTransitionContext(sequence("""{"num":30000,"den":1001}"""), "7")!!
        assertEquals(8_475_667_200L, parsed.ticksPerFrame)
        assertNull(craftVideoTransitionContext(sequence("""{"num":0,"den":1}"""), "7"))
        assertNull(craftVideoTransitionContext(sequence("""{"num":37,"den":1}"""), "7"))
        assertNull(craftVideoTransitionContext(sequence("""{"num":30,"den":1}""", "null"), "7"))
        assertNull(craftVideoTransitionContext(sequence("""{"num":30,"den":1}""", """[{"start":1,"duration":0}]"""), "7"))
        assertNull(craftVideoTransitionContext(sequence("""{"num":30,"den":1}"""), "invalid"))
    }

    @Test
    fun arbitraryOrOtherTargetsNeverBecomeOurReplaceableDraft() {
        assertNull(craftVideoTransitionParams(CraftVideoTransitionDraft("0", CraftVideoTransitionEdge.IN, CraftVideoTransitionEffect.DIP_TO_BLACK, 12)))
        assertNull(craftVideoTransitionParams(CraftVideoTransitionDraft("1", CraftVideoTransitionEdge.IN, CraftVideoTransitionEffect.DIP_TO_BLACK, 121)))
        assertNull(craftVideoTransitionDraft("""{"clip":1,"edge":"out","effect":"cross_dissolve","frames":12,"reverse":true}""", "1"))
        assertNull(craftVideoTransitionDraft("""{"clip":"1","edge":"out","effect":"cross_dissolve","frames":12}""", "1"))
        assertNull(craftVideoTransitionDraft("""{"clip":1,"edge":"out","effect":"cross_dissolve","frames":12}""", "2"))
        assertNull(craftVideoTransitionDraft("not-json", "1"))
    }

    @Test fun isolatedEdgesFadeInsideTheClipWithoutEnteringAGap() {
        val isolated = left.copy(start = 10_000)
        val start = assertNotNull(craftVideoTransitionPlan(context, "7", listOf(isolated), "1", CraftVideoTransitionEdge.IN, 12))
        val end = assertNotNull(craftVideoTransitionPlan(context, "7", listOf(isolated), "1", CraftVideoTransitionEdge.OUT, 12))
        assertNull(start.neighborId)
        assertNull(end.neighborId)
        assertEquals(10_000L, start.cut)
        assertEquals(60_000L, end.cut)
        assertEquals(listOf(10_000L, 12_000L, 15_000L, 18_000L, 21_000L),
            (0..4).map { craftVideoTransitionReviewFrame(start, frame, it) })
        assertEquals(listOf(48_000L, 50_000L, 53_000L, 56_000L, 59_000L),
            (0..4).map { craftVideoTransitionReviewFrame(end, frame, it) })
        assertEquals(end, craftVideoTransitionPlan(context, "7", listOf(isolated, right.copy(start = 61_000)), "1", CraftVideoTransitionEdge.OUT, 12))
    }

    @Test fun openEdgesStayWithinTheAvailableSpanAndRespectExistingFades() {
        val occupied = context.copy(tracks = mapOf("V1" to listOf(CraftVideoTransitionRecord(0, 6_000))))
        val choices = craftTransitionChoices(occupied, "7", listOf(left), left.id)
        assertEquals(emptyList(), choices[CraftVideoTransitionEdge.IN])
        assertNotNull(choices[CraftVideoTransitionEdge.OUT]?.singleOrNull { it.frames == 12 })
        assertNull(craftVideoTransitionPlan(context, "7", listOf(left), left.id, CraftVideoTransitionEdge.IN, 51))
        assertNull(craftVideoTransitionPlan(context, "7", listOf(left), left.id, CraftVideoTransitionEdge.OUT, 51))
        for (edge in CraftVideoTransitionEdge.entries) {
            val tiny = listOf(left.copy(duration = 3_000))
            assertEquals(listOf(2), craftTransitionChoices(context, "7", tiny, left.id)[edge]?.map { it.frames })
        }
    }

    @Test fun shortcutsOfferHalfSecondAtSequenceFrameRate() {
        val rate30 = context.copy(ticksPerFrame = 8_467_200_000L)
        val first = left.copy(duration = 254_016_000_000L)
        val next = right.copy(start = first.duration, duration = first.duration)
        val choices = craftTransitionChoices(rate30, "7", listOf(first, next), first.id)
        assertEquals("2", choices[CraftVideoTransitionEdge.OUT]?.single { it.frames == 15 }?.neighborId)
        assertNull(choices[CraftVideoTransitionEdge.IN]?.single { it.frames == 15 }?.neighborId)
    }
}

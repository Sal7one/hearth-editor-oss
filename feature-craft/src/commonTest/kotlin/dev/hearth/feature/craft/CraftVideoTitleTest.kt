package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftVideoTitleTest {
    private val frame = 8_467_200_000L
    private fun sequence(video: String, selection: String = "[9]") = Json.parseToJsonElement("""{
        "id":23,"playhead":${frame * 30},"selection":$selection,
        "transitionSelection":[],"gapSelection":null,
        "settings":{"width":1920,"height":1080,"frame_rate":{"num":30,"den":1}},
        "video":$video
    }""").jsonObject
    private fun track(items: String, enabled: Boolean = true, locked: Boolean = false) =
        """{"enabled":$enabled,"locked":$locked,"items":$items,"transitions":[]}"""
    private val fullClip get() = """[{"start":0,"duration":${frame * 120}}]"""
    private val empty = "[]"
    private val draft = CraftVideoTitleDraft("Hello", 60, 960, 540, 100)

    @Test
    fun newTitleUsesExplicitTopTrackAndFrameBoundedTime() {
        val context = craftVideoTitleContext(sequence("[${track(fullClip)},${track(empty)}]"), "7")!!
        val plan = craftVideoTitlePlan(context, "7", draft)!!
        assertEquals(1, plan.trackIndex)
        assertFalse(plan.createsTrack)
        assertEquals(frame * 30, plan.start)
        assertEquals(frame * 90, plan.end)
        assertEquals(true, plan.parameters["newClip"]!!.jsonPrimitive.boolean)
        assertEquals(1, plan.parameters["track"]!!.jsonPrimitive.int)
        assertEquals(2.0, plan.parameters["seconds"]!!.jsonPrimitive.double, 0.000001)
        assertEquals("Inter", plan.parameters["font"]!!.jsonPrimitive.content)
        assertEquals(listOf(960, 540), plan.parameters["position"]!!.jsonArray.map { it.jsonPrimitive.int })
    }

    @Test
    fun engineMayCreateNewTopTrackAndCannotChooseHiddenTrack() {
        val one = craftVideoTitleContext(sequence("[${track(fullClip)}]"), "7")!!
        val newTrack = craftVideoTitlePlan(one, "7", draft)!!
        assertTrue(newTrack.createsTrack)
        assertEquals(1, newTrack.trackIndex)
        val disabled = craftVideoTitleContext(sequence("[${track(fullClip)},${track(empty, enabled = false)}]"), "7")!!
        assertNull(craftVideoTitlePlan(disabled, "7", draft))
        val locked = craftVideoTitleContext(sequence("[${track(fullClip)},${track(empty, locked = true)}]"), "7")!!
        assertTrue(craftVideoTitlePlan(locked, "7", draft)!!.createsTrack)
    }

    @Test
    fun laterHigherTrackCannotCoverPartOfTitle() {
        val later = """[{"start":${frame * 45},"duration":${frame * 30}}]"""
        val context = craftVideoTitleContext(sequence("[${track(fullClip)},${track(empty)},${track(later)}]"), "7")!!
        assertNull(craftVideoTitlePlan(context, "7", draft))
        assertNotNull(craftVideoTitlePlan(context, "7", draft.copy(frames = 10)))
    }

    @Test
    fun invalidOrStaleDraftsNeverBecomeCommands() {
        val context = craftVideoTitleContext(sequence("[${track(fullClip)}]"), "7")!!
        assertNull(craftVideoTitlePlan(context, "8", draft))
        assertNull(craftVideoTitlePlan(context, "7", draft.copy(text = "  ")))
        assertNull(craftVideoTitlePlan(context, "7", draft.copy(text = "x".repeat(2049))))
        assertNull(craftVideoTitlePlan(context, "7", draft.copy(frames = 0)))
        assertNull(craftVideoTitlePlan(context, "7", draft.copy(x = 1921)))
        assertNull(craftVideoTitlePlan(context, "7", draft.copy(boxWidth = 400)))
        assertNull(craftVideoTitlePlan(context, "7", draft.copy(boxWidth = 0, boxHeight = 200)))
        assertNull(craftVideoTitlePlan(context, "7", draft.copy(boxWidth = 1921, boxHeight = 200)))
        assertNull(craftVideoTitlePlan(context, "7", draft.copy(boxWidth = 400, boxHeight = 1081)))
        assertNull(craftVideoTitleContext(sequence("[${track(fullClip)}]").toMutableMap().apply { remove("selection") }.let(::JsonObject), "7"))
    }

    @Test
    fun paragraphBoxUsesNativeExplicitDimensionsWithoutChangingTitleIdentity() {
        val context = craftVideoTitleContext(sequence("[${track(fullClip)},${track(empty)}]"), "7")!!
        val point = craftVideoTitlePlan(context, "7", draft)!!
        assertFalse("box" in point.parameters)
        val boxed = craftVideoTitlePlan(context, "7", draft.copy(boxWidth = 600, boxHeight = 240))!!
        assertEquals(listOf(600, 240), boxed.parameters.getValue("box").jsonArray.map { it.jsonPrimitive.int })
        assertEquals(point.parameters["position"], boxed.parameters["position"])
        assertEquals(point.parameters["track"], boxed.parameters["track"])
        assertEquals(point.parameters["text"], boxed.parameters["text"])
        assertNull(craftVideoTitlePlan(context, "8", draft.copy(boxWidth = 600, boxHeight = 240)))
    }

    @Test
    fun verticalTitleUsesNativeFlagAndRefusesAnIgnoredWrappingBox() {
        val context = craftVideoTitleContext(sequence("[${track(fullClip)},${track(empty)}]"), "7")!!
        val point = craftVideoTitlePlan(context, "7", draft)!!
        assertFalse("vertical" in point.parameters)
        val vertical = craftVideoTitlePlan(context, "7", draft.copy(vertical = true))!!
        assertTrue(vertical.parameters.getValue("vertical").jsonPrimitive.boolean)
        assertFalse("box" in vertical.parameters)
        assertEquals(point.parameters["position"], vertical.parameters["position"])
        assertEquals(point.parameters["track"], vertical.parameters["track"])
        assertNull(craftVideoTitlePlan(context, "7", draft.copy(vertical = true, boxWidth = 600, boxHeight = 240)))
        assertNull(craftVideoTitlePlan(context, "8", draft.copy(vertical = true)))
    }

    @Test
    fun bundledInterStylesPreserveTitleAndLayoutAcrossTheNativePlan() {
        val context = craftVideoTitleContext(sequence("[${track(fullClip)},${track(empty)}]"), "7")!!
        val boxed = draft.copy(boxWidth = 600, boxHeight = 240)
        for (style in CraftVideoTitleStyle.entries) {
            val plan = craftVideoTitlePlan(context, "7", boxed.copy(style = style))!!
            assertEquals("Inter", plan.parameters.getValue("font").jsonPrimitive.content)
            assertEquals(style.nativeName, plan.parameters.getValue("fontStyle").jsonPrimitive.content)
            assertEquals("Hello", plan.parameters.getValue("text").jsonPrimitive.content)
            assertEquals(listOf(600, 240), plan.parameters.getValue("box").jsonArray.map { it.jsonPrimitive.int })
            val vertical = boxed.copy(boxWidth = null, boxHeight = null, vertical = true, style = style)
            assertEquals(style.nativeName, craftVideoTitlePlan(context, "7", vertical)!!.parameters.getValue("fontStyle").jsonPrimitive.content)
        }
    }

    @Test
    fun styledTitleUsesBoundedAdapterAndPreservesNativeCreationSettings() {
        val context = craftVideoTitleContext(sequence("[${track(fullClip)},${track(empty)}]"), "7")!!
        val original = craftVideoTitlePlan(context, "7", draft)!!
        assertEquals(CRAFT_VIDEO_TITLE_COMMAND, original.command)
        for (color in CraftVideoTitleColor.entries) {
            val input = draft.copy(boxWidth = 600, boxHeight = 240, style = CraftVideoTitleStyle.BOLD, color = color, background = true)
            val plan = craftVideoTitlePlan(context, "7", input)!!
            assertEquals(CRAFT_VIDEO_STYLED_TITLE_COMMAND, plan.command)
            assertEquals(color.hex, plan.parameters.getValue("fill").jsonPrimitive.content)
            assertTrue(plan.parameters.getValue("background").jsonPrimitive.boolean)
            val create = plan.parameters.getValue("create").jsonObject
            assertEquals("Hello", create.getValue("text").jsonPrimitive.content)
            assertEquals("Bold", create.getValue("fontStyle").jsonPrimitive.content)
            assertEquals(listOf(600, 240), create.getValue("box").jsonArray.map { it.jsonPrimitive.int })
            assertEquals(original.parameters["track"], create["track"])
            assertNull(craftVideoTitlePlan(context, "8", input))
        }
        val nearLimit = (Long.MAX_VALUE / 4 / frame) * frame
        assertNull(craftVideoTitlePlan(context.copy(time = nearLimit), "7", draft))
        val slow = context.copy(time = 0, ticksPerFrame = 254_016_000_001L)
        assertNull(craftVideoTitlePlan(slow, "7", draft.copy(frames = 300, background = true)))
    }

    @Test fun quickLayoutsPreserveWordsAndFitLandscapePortraitAndSquare() {
        val source = sequence("[${track(fullClip)}]", "[9,12]")
        val base = craftVideoTitleContext(source, "7")!!
        for ((width, height) in listOf(640 to 360, 1080 to 1920, 1080 to 1080, 3840 to 2160)) {
            val context = base.copy(width = width, height = height)
            for (preset in TitleLayout.entries) {
                val next = context.titleLayout(preset, "عنوان", 45)
                val plan = assertNotNull(craftVideoTitlePlan(context, "7", next))
                assertEquals(1, plan.trackIndex)
                assertEquals("عنوان", plan.draft.text)
                assertEquals(frame * 75, plan.end)
                assertTrue(next.x + next.boxWidth!! <= width)
                assertTrue(next.y + next.boxHeight!! <= height)
                assertTrue(next.size <= assertNotNull(next.boxHeight))
                if (next.background || next.color != CraftVideoTitleColor.WHITE) {
                    assertEquals(CRAFT_VIDEO_STYLED_TITLE_COMMAND, plan.command)
                }
            }
        }
    }

    @Test fun presetDurationUsesSequenceRateAndNeverSilentlyClampsAChoice() {
        val context = craftVideoTitleContext(sequence("[${track(fullClip)}]"), "7")!!
        assertEquals(90, context.titleFrames(3))
        assertEquals(72, context.copy(ticksPerFrame = 10_584_000_000L).titleFrames(3))
        assertEquals(180, context.copy(ticksPerFrame = frame / 2).titleFrames(3))
        assertNull(context.copy(ticksPerFrame = frame / 2).titleFrames(10))
        assertNull(context.copy(ticksPerFrame = 0).titleFrames(1))
        assertNull(context.titleFrames(-1))
    }

    @Test fun defaultTitleDoesNotAddBlackTailOnShortVideo() {
        val context = craftVideoTitleContext(sequence("[${track(fullClip)}]"), "7")!!
        val nearCut = context.copy(time = frame * 115)
        assertEquals(5, nearCut.remainingTitleFrames())
        val plan = craftVideoTitlePlan(nearCut, "7", nearCut.initialTitle().copy(text = "ABC"))
        assertEquals(frame * 120, assertNotNull(plan).end)
        assertNull(context.copy(time = frame * 120).remainingTitleFrames())
        assertEquals(90, context.copy(time = frame).initialTitle().frames)
    }
}

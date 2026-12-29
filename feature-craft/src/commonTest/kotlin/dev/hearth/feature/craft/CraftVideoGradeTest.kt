package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftVideoGradeTest {
    private fun sequence(effects: String = """[{"effect":"crop"},{"effect":"motion"}]""", selection: String = "[9]", locked: Boolean = false) =
        Json.parseToJsonElement("""{
          "selection":$selection,"transitionSelection":[],"gapSelection":null,
          "video":[{"locked":$locked,"enabled":true,"items":[{"clip":9,"start":100,"duration":500,
            "enabled":true,"effects":$effects}]}],"audio":[]
        }""").jsonObject
    private val clip = CraftClip("9", "clip", "V1", 100, 500, selected = true,
        enabled = true, trackLocked = false, trackEnabled = true)

    @Test
    fun buildsOrderedNativeEffectsOnlyWhenNeeded() {
        val context = craftVideoGradeContext(sequence(), "7")!!
        val both = craftVideoGradePlan(context, "7", listOf(clip), 200,
            CraftVideoGradeDraft("9", brightness = 10, contrast = -20, saturation = 150))!!
        assertEquals(listOf("effects.apply", "effects.setParam", "effects.setParam", "effects.apply", "effects.setParam"), both.map { it.command })
        assertEquals(listOf("brightness_contrast", "brightness_contrast", "brightness_contrast", "proc_amp", "proc_amp"),
            both.map { it.parameters["effect"]!!.jsonPrimitive.content })
        assertEquals(9L, both.first().parameters["clips"]!!.jsonArray.single().jsonPrimitive.long)
        assertEquals(listOf(10, -20, 150), listOf(both[1], both[2], both[4]).map { it.parameters["value"]!!.jsonPrimitive.int })
        val saturationOnly = craftVideoGradePlan(context, "7", listOf(clip), 200, CraftVideoGradeDraft("9", saturation = 0))!!
        assertEquals(listOf("effects.apply", "effects.setParam"), saturationOnly.map { it.command })
        assertEquals("proc_amp", saturationOnly.first().parameters["effect"]!!.jsonPrimitive.content)
    }

    @Test
    fun existingGradeAndUncertainTargetsDoNotGetOverwritten() {
        assertNull(craftVideoGradeContext(sequence(effects = """[{"effect":"brightness_contrast"}]"""), "7"))
        assertNull(craftVideoGradeContext(sequence(effects = """[{"effect":"proc_amp"}]"""), "7"))
        assertNull(craftVideoGradeContext(sequence(effects = """[{"effect":"gaussian_blur"}]"""), "7"))
        assertNull(craftVideoGradeContext(sequence(effects = """[{"effect":"sharpen"}]"""), "7"))
        assertNull(craftVideoGradeContext(sequence(effects = """[{"effect":"black_white"}]"""), "7"))
        assertNull(craftVideoGradeContext(sequence(effects = """[{"effect":"invert"}]"""), "7"))
        assertNull(craftVideoGradeContext(sequence(effects = """[{"effect":"vignette"}]"""), "7"))
        assertNull(craftVideoGradeContext(sequence(effects = """[{"effect":"noise"}]"""), "7"))
        assertNull(craftVideoGradeContext(sequence(effects = """[{"effect":"lumetri"}]"""), "7"))
        assertNull(craftVideoGradeContext(sequence(effects = """[{"effect":"levels"}]"""), "7"))
        assertNull(craftVideoGradeContext(sequence(effects = "null"), "7"))
        assertNull(craftVideoGradeContext(sequence(selection = "[9,10]"), "7"))
        assertNull(craftVideoGradeContext(sequence(locked = true), "7"))
    }

    @Test
    fun neutralStaleOutOfRangeAndWrongPlayheadAreRejected() {
        val context = craftVideoGradeContext(sequence(), "7")!!
        fun plan(draft: CraftVideoGradeDraft, rev: String = "7", time: Long = 200, target: CraftClip = clip) =
            craftVideoGradePlan(context, rev, listOf(target), time, draft)
        assertNull(plan(CraftVideoGradeDraft("9")))
        assertNull(plan(CraftVideoGradeDraft("9", brightness = -101)))
        assertNull(plan(CraftVideoGradeDraft("9", saturation = 201)))
        assertNull(plan(CraftVideoGradeDraft("9", blur = 101)))
        assertNull(plan(CraftVideoGradeDraft("9", sharpen = -1)))
        assertNull(plan(CraftVideoGradeDraft("9", invert = 101)))
        assertNull(plan(CraftVideoGradeDraft("9", vignette = -101)))
        assertNull(plan(CraftVideoGradeDraft("9", noise = 101)))
        assertNull(plan(CraftVideoGradeDraft("9", exposureTenths = -51)))
        assertNull(plan(CraftVideoGradeDraft("9", temperature = 101)))
        assertNull(plan(CraftVideoGradeDraft("9", tint = -101)))
        assertNull(plan(CraftVideoGradeDraft("9", highlights = 101)))
        assertNull(plan(CraftVideoGradeDraft("9", shadows = -101)))
        assertNull(plan(CraftVideoGradeDraft("9", whites = 101)))
        assertNull(plan(CraftVideoGradeDraft("9", blacks = -101)))
        assertNull(plan(CraftVideoGradeDraft("9", vibrance = 101)))
        assertNull(plan(CraftVideoGradeDraft("9", inputBlack = 200, inputWhite = 200)))
        assertNull(plan(CraftVideoGradeDraft("9", inputBlack = -1)))
        assertNull(plan(CraftVideoGradeDraft("9", levelGamma = 301)))
        assertNull(plan(CraftVideoGradeDraft("9", outputWhite = 256)))
        assertNull(plan(CraftVideoGradeDraft("9", look = 9)))
        assertNull(plan(CraftVideoGradeDraft("9", look = 1, lookStrength = 201)))
        assertNull(plan(CraftVideoGradeDraft("9", brightness = 1), rev = "8"))
        assertNull(plan(CraftVideoGradeDraft("9", brightness = 1), time = 600))
        assertNull(plan(CraftVideoGradeDraft("9", brightness = 1), target = clip.copy(trackEnabled = false)))
        assertNotNull(plan(CraftVideoGradeDraft("9", saturation = 100, contrast = 1)))
    }

    @Test
    fun blurAndSharpenCoexistWithColorInOneOrderedDraft() {
        val context = craftVideoGradeContext(sequence(), "7")!!
        val draft = CraftVideoGradeDraft("9", brightness = 5, saturation = 140, blur = 25, sharpen = 30)
        val plan = craftVideoGradePlan(context, "7", listOf(clip), 200, draft)!!
        assertEquals(
            listOf("brightness_contrast", "brightness_contrast", "brightness_contrast", "proc_amp", "proc_amp",
                "gaussian_blur", "gaussian_blur", "sharpen", "sharpen"),
            plan.map { it.parameters["effect"]!!.jsonPrimitive.content },
        )
        assertEquals("blurriness", plan[6].parameters["param"]!!.jsonPrimitive.content)
        assertEquals(25, plan[6].parameters["value"]!!.jsonPrimitive.int)
        assertEquals("amount", plan[8].parameters["param"]!!.jsonPrimitive.content)
        assertEquals(30, plan[8].parameters["value"]!!.jsonPrimitive.int)
        val blurOnly = craftVideoGradePlan(context, "7", listOf(clip), 200, CraftVideoGradeDraft("9", blur = 1))!!
        assertEquals(listOf("effects.apply", "effects.setParam"), blurOnly.map { it.command })
        assertEquals("gaussian_blur", blurOnly.first().parameters["effect"]!!.jsonPrimitive.content)
    }

    @Test
    fun blackAndWhiteAndPartialInvertShareTheDraft() {
        val context = craftVideoGradeContext(sequence(), "7")!!
        val plan = craftVideoGradePlan(context, "7", listOf(clip), 200,
            CraftVideoGradeDraft("9", brightness = 10, blackAndWhite = true, invert = 30))!!
        assertEquals(listOf("brightness_contrast", "brightness_contrast", "brightness_contrast",
            "black_white", "invert", "invert"), plan.map { it.parameters["effect"]!!.jsonPrimitive.content })
        assertEquals("blend", plan.last().parameters["param"]!!.jsonPrimitive.content)
        assertEquals(70, plan.last().parameters["value"]!!.jsonPrimitive.int)
        val full = craftVideoGradePlan(context, "7", listOf(clip), 200, CraftVideoGradeDraft("9", invert = 100))!!
        assertEquals(0, full.last().parameters["value"]!!.jsonPrimitive.int)
        val monochrome = craftVideoGradePlan(context, "7", listOf(clip), 200, CraftVideoGradeDraft("9", blackAndWhite = true))!!
        assertEquals(listOf("effects.apply"), monochrome.map { it.command })
    }

    @Test
    fun vignetteAndNoiseJoinTheSameDraftAndSetExplicitNativeAmounts() {
        val context = craftVideoGradeContext(sequence(), "7")!!
        val plan = craftVideoGradePlan(context, "7", listOf(clip), 200,
            CraftVideoGradeDraft("9", brightness = 5, vignette = -10, noise = 25))!!
        assertEquals(listOf("effects.apply", "effects.setParam", "effects.setParam", "effects.apply", "effects.setParam", "effects.apply", "effects.setParam"), plan.map { it.command })
        assertEquals(listOf("vignette", "vignette", "noise", "noise"), plan.takeLast(4).map { it.parameters["effect"]!!.jsonPrimitive.content })
        assertEquals(-10, plan[4].parameters["value"]!!.jsonPrimitive.int)
        assertEquals(25, plan[6].parameters["value"]!!.jsonPrimitive.int)
    }

    @Test
    fun lumetriValuesAndOtherTabsShareOnePreviewPlan() {
        val context = craftVideoGradeContext(sequence(), "7")!!
        val light = CraftVideoGradeDraft("9", brightness = 5, exposureTenths = 15, highlights = 8, shadows = -5)
        val color = light.copy(temperature = -12, tint = 4)
        val detail = color.copy(noise = 25)
        assertEquals(15, detail.exposureTenths)
        assertEquals(-12, detail.temperature)
        assertEquals(8, detail.highlights)
        val plan = craftVideoGradePlan(context, "7", listOf(clip), 200, detail)!!
        val lumetri = plan.filter { it.parameters["effect"]!!.jsonPrimitive.content == "lumetri" }
        assertEquals(1, lumetri.count { it.command == "effects.apply" })
        val values = lumetri.filter { it.command == "effects.setParam" }.associate {
            it.parameters["param"]!!.jsonPrimitive.content to it.parameters["value"]!!.jsonPrimitive.double
        }
        assertEquals(mapOf("exposure" to 1.5, "temperature" to -12.0, "tint" to 4.0,
            "highlights" to 8.0, "shadows" to -5.0), values)
        assertTrue(plan.any { it.parameters["effect"]!!.jsonPrimitive.content == "noise" })
    }

    @Test
    fun filmLookIsOneBoundedNativeChoiceAndNonePreservesOtherEdits() {
        val context = craftVideoGradeContext(sequence(), "7")!!
        val draft = CraftVideoGradeDraft("9", look = 7, exposureTenths = 10, noise = 5)
        val plan = craftVideoGradePlan(context, "7", listOf(clip), 200, draft)!!
        assertEquals(1, plan.count { it.command == "effects.apply" && it.parameters["effect"]!!.jsonPrimitive.content == "lumetri" })
        assertEquals(7, plan.single { it.parameters["param"]?.jsonPrimitive?.content == "look" }.parameters["value"]!!.jsonPrimitive.int)
        val withoutLook = draft.copy(look = 0)
        assertEquals(10, withoutLook.exposureTenths)
        assertEquals(5, withoutLook.noise)
        assertTrue(craftVideoGradePlan(context, "7", listOf(clip), 200, withoutLook)!!.none { it.parameters["param"]?.jsonPrimitive?.content == "look" })
        assertNull(craftVideoGradePlan(context, "7", listOf(clip), 200, CraftVideoGradeDraft("9", look = 0)))
    }

    @Test
    fun zeroStrengthRetainsLookWithoutAddingAnEffectAndPreservesPeers() {
        val context = craftVideoGradeContext(sequence(), "7")!!
        val draft = CraftVideoGradeDraft("9", look = 3, lookStrength = 0, brightness = 10)
        val plan = craftVideoGradePlan(context, "7", listOf(clip), 200, draft)!!
        assertTrue(plan.none { it.parameters["effect"]!!.jsonPrimitive.content == "lumetri" })
        assertTrue(plan.any { it.parameters["effect"]!!.jsonPrimitive.content == "brightness_contrast" })
        val neutral = draft.copy(brightness = 0)
        assertEquals(3, neutral.look)
        assertEquals(emptyList(), craftVideoGradePlan(context, "7", listOf(clip), 200, neutral))
        val state = CraftWorkspaceState(photo = false, revision = "7", clips = listOf(clip), time = 200,
            videoGradeContext = context, videoGradeDraft = neutral, previewReady = true)
        assertFalse(craftGradeAllowsApply(state))
        assertTrue(craftGradeAllowsApply(state.copy(videoGradeDraft = draft)))
        assertFalse(craftGradeAllowsApply(state.copy(videoGradeDraft = draft, revision = "8")))
        val restored = neutral.copy(lookStrength = 35)
        val reenabled = craftVideoGradePlan(context, "7", listOf(clip), 200, restored)!!
        assertEquals(3, reenabled.single { it.parameters["param"]?.jsonPrimitive?.content == "look" }.parameters["value"]!!.jsonPrimitive.int)
        assertEquals(35, reenabled.single { it.parameters["param"]?.jsonPrimitive?.content == "look_intensity" }.parameters["value"]!!.jsonPrimitive.int)
        val switchedToNone = restored.copy(look = 0)
        assertEquals(35, switchedToNone.lookStrength)
        assertEquals(emptyList(), craftVideoGradePlan(context, "7", listOf(clip), 200, switchedToNone))
    }

    @Test
    fun whitesBlacksAndVibranceJoinTheSameNativeLumetriDraft() {
        val context = craftVideoGradeContext(sequence(), "7")!!
        val light = CraftVideoGradeDraft("9", whites = 24, blacks = -12, look = 3)
        val color = light.copy(vibrance = 37)
        val plan = craftVideoGradePlan(context, "7", listOf(clip), 200, color)!!
        assertEquals(1, plan.count { it.command == "effects.apply" && it.parameters["effect"]!!.jsonPrimitive.content == "lumetri" })
        val params = plan.filter { it.command == "effects.setParam" }.associate {
            it.parameters["param"]!!.jsonPrimitive.content to it.parameters["value"]!!.jsonPrimitive.int
        }
        assertEquals(mapOf("whites" to 24, "blacks" to -12, "vibrance" to 37, "look" to 3, "look_intensity" to 100), params)
        assertEquals(24, color.whites)
        assertEquals(-12, color.blacks)
    }

    @Test
    fun levelsJoinTheSameDraftWithoutHiddenNonNeutralDefaults() {
        val context = craftVideoGradeContext(sequence(), "7")!!
        val draft = CraftVideoGradeDraft("9", brightness = 5, inputBlack = 15, inputWhite = 230,
            levelGamma = 120, outputBlack = 8, outputWhite = 220, look = 3)
        val plan = craftVideoGradePlan(context, "7", listOf(clip), 200, draft)!!
        val levels = plan.filter { it.parameters["effect"]!!.jsonPrimitive.content == "levels" }
        assertEquals(1, levels.count { it.command == "effects.apply" })
        val params = levels.filter { it.command == "effects.setParam" }.associate {
            it.parameters["param"]!!.jsonPrimitive.content to it.parameters["value"]!!.jsonPrimitive.int
        }
        assertEquals(mapOf("in_black" to 15, "in_white" to 230, "gamma" to 120,
            "out_black" to 8, "out_white" to 220), params)
        assertTrue(plan.any { it.parameters["effect"]!!.jsonPrimitive.content == "lumetri" })
        val neutral = draft.copy(inputBlack = 0, inputWhite = 255, levelGamma = 100, outputBlack = 0, outputWhite = 255)
        assertTrue(craftVideoGradePlan(context, "7", listOf(clip), 200, neutral)!!.none { it.parameters["effect"]!!.jsonPrimitive.content == "levels" })
        assertEquals(3, neutral.look)
        assertEquals(5, neutral.brightness)
        assertNotNull(craftVideoGradePlan(context, "7", listOf(clip), 200, draft.copy(outputBlack = 255, outputWhite = 0)))
    }

    @Test fun secondaryColorUsesNativeLumetriAndOnlyChangedCorrections() {
        val context = craftVideoGradeContext(sequence(), "7")!!
        val band = CraftVideoHsl(hue = 30, radius = 12, shift = -8, saturation = 133, tint = -22)
        val draft = CraftVideoGradeDraft("9", look = 1, fadedFilm = 18, hsl = band)
        val plan = assertNotNull(craftVideoGradePlan(context, "7", listOf(clip), 200, draft))
        assertEquals(1, plan.count { it.command == "effects.apply" })
        val values = plan.drop(1).associate {
            it.parameters.getValue("param").jsonPrimitive.content to it.parameters.getValue("value").jsonPrimitive
        }
        assertEquals(JsonPrimitive(true), values["hsl_on"])
        assertEquals(30, values.getValue("hsl_hue").int)
        assertEquals(12, values.getValue("hsl_hue_range").int)
        assertEquals(-8, values.getValue("hsl_hue_shift").int)
        assertEquals(133, values.getValue("hsl_sat").int)
        assertEquals(-22, values.getValue("hsl_tint").int)
        assertEquals(18, values.getValue("faded_film").int)
        assertFalse("hsl_temp" in values)
        assertEquals(draft.copy(hsl = null), draft.resetPage(VideoGradePage.HSL))
        assertEquals(CraftVideoGradeDraft("9", hsl = band), draft.resetPage(VideoGradePage.FILM))
    }

    @Test fun rejectsInvalidAndNeutralSecondaryCorrections() {
        val context = craftVideoGradeContext(sequence(), "7")!!
        val band = CraftVideoHsl(temperature = 1)
        for (bad in listOf(CraftVideoHsl(hue = 30), band.copy(hue = 361), band.copy(radius = 0),
            band.copy(shift = -181), band.copy(saturation = 201), band.copy(temperature = -101), band.copy(tint = 101))) {
            assertNull(craftVideoGradePlan(context, "7", listOf(clip), 200, CraftVideoGradeDraft("9", hsl = bad)))
        }
        assertNull(craftVideoGradePlan(context, "7", listOf(clip), 200, CraftVideoGradeDraft("9", fadedFilm = 101)))
    }

    @Test fun repeatedGradesTargetOnlyTheAppendedInstance() {
        val existing = """[{"effect":"lumetri","enabled":false},{"effect":"brightness_contrast","enabled":true},
            {"effect":"motion"},{"effect":"opacity"},{"effect":"time_remap"}]"""
        val context = assertNotNull(craftVideoGradeContext(sequence(effects = existing), "7"))
        assertEquals(5, craftVideoEffectInsertionIndex(context.effectIds))
        assertEquals(4, craftVideoEffectInsertionIndex(listOf("motion", "opacity", "time_remap", "lumetri")))
        assertEquals(1, craftVideoEffectInsertionIndex(listOf("crop")))
        val draft = CraftVideoGradeDraft("9", brightness = 4, exposureTenths = 10, hsl = CraftVideoHsl(shift = 10))
        val plan = assertNotNull(craftVideoGradePlan(context, "7", listOf(clip), 200, draft))
        val selectors = plan.filter { it.command == "effects.setParam" }.map { it.parameters.getValue("effect").jsonPrimitive.int }
        assertEquals(listOf(5, 5, 6, 6, 6, 6, 6), selectors)
        val full = context.copy(effectIds = List(255) { "lumetri" })
        assertNull(craftVideoGradePlan(full, "7", listOf(clip), 200, draft))
    }
}

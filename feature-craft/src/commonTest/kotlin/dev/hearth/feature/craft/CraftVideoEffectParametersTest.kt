package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftVideoEffectParametersTest {
    private val amount = """{"id":"amount","label":"Split amount","type":"float","min":0,"max":100,"unit":"px"}"""
    private val info = """{"id":"rgb_split","kind":"Video","paramInfo":[$amount,{"id":"mode","type":"choice"}]}"""
    private fun ranges(raw: String) = craftVideoEffectRanges(Json.parseToJsonElement(raw).jsonObject)
    private val look = CraftVideoLook("rgb_split", "RGB split", "Lights", controls = ranges(info))
    private val stack = """[
        {"effect":"motion","enabled":true},
        {"effect":"rgb_split","enabled":true,"params":{"amount":{"value":"Float(9.0)","keyframes":0}}},
        {"effect":"rgb_split","enabled":true,"params":{"amount":{"value":"Float(33.5)","keyframes":0}}}
    ]"""
    private fun context(raw: String = stack) =
        CraftVideoEffectStackContext("11", "15", "V2", 0, 100, Json.parseToJsonElement(raw).jsonArray)

    private fun index(params: JsonObject, raw: String = stack) =
        craftVideoStackCommandIndex("effects.setParam", context(raw), params, listOf(look))

    @Test fun nativeRangesRequireKnownEffectsWithFiniteDistinctBounds() {
        assertEquals(listOf(CraftVideoEffectRange("amount", "Split amount", 0.0, 100.0, "px")), ranges(info))
        for (invalid in listOf(
            info.replace("Video", "Audio"),
            info.replace("rgb_split", "motion"),
            info.replace("rgb_split", "unknown"),
            info.replace("100", "0"),
            info.replace("100", "1e400"),
            info.replace("100", "\"100\""),
            info.replace(amount, "$amount,$amount"),
        )) assertTrue(ranges(invalid).isEmpty(), invalid)
    }

    @Test fun targetsTheExactNativeInstanceEvenWhenEffectsRepeat() {
        val axes = craftVideoEffectAxes(context(), 2, listOf(look))
        assertEquals(33.5, axes.single().saved)
        assertEquals(9.0, craftVideoEffectAxes(context(), 1, listOf(look)).single().saved)
        val adjustment = craftVideoEffectAdjustment(15, 2, "amount", 9.0)
        assertEquals(2, index(adjustment))
        assertNull(index(craftVideoEffectAdjustment(15, 1, "amount", 9.0))) // No change.
        assertTrue(craftVideoEffectAxes(context(), 2, listOf(look, look)).isEmpty())
        assertTrue(craftVideoEffectAxes(context(), 2, emptyList()).isEmpty())
    }

    @Test fun rejectsDisabledAnimatedMissingAndIllTypedValues() {
        val edit = craftVideoEffectAdjustment(15, 2, "amount", 12.0)
        for (invalid in listOf(
            stack.replace("true", "false"),
            stack.replace("keyframes\":0", "keyframes\":1"),
            stack.replace("keyframes\":0", "keyframes\":\"0\""),
            stack.replace("amount", "other"),
            stack.replace("33.5", "101.0"),
            stack.replace("33.5", "NaN"),
            stack.replace("Float", "Choice"),
        )) assertNull(index(edit, invalid), invalid)
    }

    @Test fun checksClipIndexAndNumericRangeWithoutAllowingExtraKeys() {
        val edit = craftVideoEffectAdjustment(15, 2, "amount", 100.0)
        assertEquals(2, index(edit))
        for (bad in listOf(
            "clip" to JsonPrimitive(14),
            "effect" to JsonPrimitive(0),
            "effect" to JsonPrimitive("2"),
            "effect" to JsonPrimitive(3),
            "value" to JsonPrimitive("100"),
            "value" to JsonPrimitive(101),
            "value" to JsonPrimitive(-0.1),
            "param" to JsonPrimitive("mode"),
            "mask" to JsonPrimitive(0),
            "keyframe" to JsonPrimitive(true),
        )) assertNull(index(JsonObject(edit + bad)))
        assertNull(craftVideoStackCommandIndex("effects.remove", context(), edit, listOf(look)))
        assertNull(craftVideoStackCommandIndex("effects.unknown", context(), edit, listOf(look)))
    }

    @Test fun creativeEffectsCanBeManagedWithoutAnAvailableSliderDefinition() {
        val clip = CraftClip("15", "clip", "V2", 0, 100, selected = true, enabled = true, trackLocked = false, trackEnabled = true)
        val params = Json.parseToJsonElement(craftVideoEffectRemoveParameters("15", 2)!!).jsonObject
        for (command in craftVideoEffectStackCommands) {
            assertEquals(2, craftVideoStackCommandIndex(command, context(), params, emptyList()))
        }
        assertTrue(craftVideoEffectRemoveValid(context(), "11", listOf(clip), 25, 2))
        assertTrue(craftVideoEffectResetValid(context(), "11", listOf(clip), 25, 2))
        assertFalse(craftVideoEffectRemoveValid(context(), "11", listOf(clip), 25, 0))
        assertFalse(craftVideoEffectRemoveValid(context(), "12", listOf(clip), 25, 2))
    }
}

package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftClipToggleContextTest {
    private val frame = 8_467_200_000L
    private val clip = CraftClip("9", "clip", "V1", 0, frame * 10, selected = true,
        enabled = true, trackLocked = false, trackEnabled = true)
    private fun sequence(link: String = "null", locked: Boolean = false, enabled: Boolean = true,
                         transitions: String = "[]", audioItems: String = "[]") = Json.parseToJsonElement("""{
      "selection":[9],"transitionSelection":[],"gapSelection":null,
      "settings":{"frame_rate":{"num":30,"den":1}},
      "video":[{"locked":$locked,"enabled":true,"transitions":$transitions,"items":[
        {"clip":9,"start":0,"duration":${frame * 10},"enabled":$enabled,"link":$link}]}],
      "audio":[{"items":$audioItems}]
    }""").jsonObject

    @Test fun onlyAnUnlinkedUnlockedVideoClipOnItsFrameCanBeToggled() {
        val context = craftClipToggleContext(sequence(), "7")!!
        val raw = """{"clips":[9]}"""
        assertTrue(craftClipToggleValid(context, "7", listOf(clip), frame, raw))
        assertFalse(craftClipToggleValid(context, "8", listOf(clip), frame, raw))
        assertFalse(craftClipToggleValid(context, "7", listOf(clip.copy(enabled = false)), frame, raw))
        assertFalse(craftClipToggleValid(context, "7", listOf(clip.copy(trackLocked = true)), frame, raw))
        assertFalse(craftClipToggleValid(context, "7", listOf(clip), frame * 10, raw))
        assertFalse(craftClipToggleValid(context, "7", listOf(clip), frame + 1, raw))
        assertFalse(craftClipToggleValid(context, "7", listOf(clip), frame, """{"clips":[9,10]}"""))
        assertFalse(craftClipToggleValid(context, "7", listOf(clip), frame, """{"clips":[9],"linked":true}"""))
        assertNull(craftClipToggleContext(sequence(link = "3"), "7"))
        assertNull(craftClipToggleContext(sequence(locked = true), "7"))
        assertNull(craftClipToggleContext(sequence(transitions = """[{"start":0,"duration":1}]"""), "7"))
        assertNull(craftClipToggleContext(sequence(audioItems = """[{"clip":9}]"""), "7"))
    }

    @Test fun disabledClipCanBeExplicitlyReviewedForEnabling() {
        val context = craftClipToggleContext(sequence(enabled = false), "7")!!
        assertTrue(craftClipToggleValid(context, "7", listOf(clip.copy(enabled = false)), frame, """{"clips":[9]}"""))
    }
}

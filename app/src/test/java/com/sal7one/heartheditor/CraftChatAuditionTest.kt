package com.sal7one.heartheditor

import dev.hearth.core.automation.CraftProposedEdit
import dev.hearth.feature.craft.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class CraftChatAuditionTest {
    private val second = 254_016_000_000L
    private val sound = CraftClip("7", "Music", "A2", second, 20 * second,
        selected = true, enabled = true, trackLocked = false, trackEnabled = true,
        gainSnapshot = CraftClipGainSnapshot("7", -3f, false))
    private val current = CraftWorkspaceState(
        projectId = "edit", photo = false, revision = "2", clips = listOf(sound),
        time = 4 * second, duration = 21 * second, sampleRate = 48_000,
        previewReady = true, timelineSeekReady = true,
        tools = listOf(CraftTool(CRAFT_CLIP_GAIN_COMMAND, "Gain", "Audio", "", "{}", true, null, true)),
    )
    private fun gain(clip: Int = 7, mode: String = "set") = CraftProposedEdit(CRAFT_CLIP_GAIN_COMMAND, buildJsonObject {
        putJsonArray("clips") { add(clip) }
        put("mode", mode)
        put("db", -14)
    })

    @Test fun usesTheReviewedMixWithoutStagingOrCommittingIt() {
        val request = requireNotNull(chatAudition(current, listOf(gain()), "live", 7))
        assertEquals(request, chatAudition(current.copy(previewReady = false), listOf(gain()), "live", 7))
        assertEquals(4 * second, request.start)
        assertEquals(14 * second, request.end)
        assertEquals("live", request.session)
        val params = Json.parseToJsonElement(request.json).jsonArray.single().jsonObject.getValue("params").jsonObject
        assertEquals(-14.0, params.getValue("db").jsonPrimitive.double, 0.0)
        assertEquals("[7]", params.getValue("clips").toString())
        assertEquals(0, current.draftCount)
        assertTrue(current.stagedTools.isEmpty())
    }

    @Test fun withholdsAmbiguousOrUnplayablePreviews() {
        for (commands in listOf(listOf(gain(8)), listOf(gain(mode = "adjust")), listOf(gain(), gain()))) {
            assertNull(chatAudition(current, commands, "live", 7))
        }
        for (state in listOf(
            current.copy(clips = listOf(sound.copy(track = "V1"))),
            current.copy(clips = listOf(sound.copy(trackLocked = true))),
            current.copy(gainAuditionActive = true),
            current.copy(draftCount = 1),
            current.copy(time = 0),
        )) assertNull(chatAudition(state, listOf(gain()), "live", 7))
    }
}

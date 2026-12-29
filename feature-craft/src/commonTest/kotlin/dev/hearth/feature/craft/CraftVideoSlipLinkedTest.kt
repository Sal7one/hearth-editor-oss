package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftVideoSlipLinkedTest {
    private val frame = 8_467_200_000L
    private val video = CraftClip("9", "movie", "V1", frame * 3, frame * 60,
        selected = true, speed = 1.0, reverse = false, enabled = true, trackLocked = false, trackEnabled = true, linkId = 7)
    private val sound = video.copy(id = "11", track = "A2", selected = false)
    private val source = """
        "item":4,"link":7,"start":${video.start},"duration":${video.duration},"enabled":true,
        "sourceIn":${frame * 20},"sourceOut":${frame * 80},"speed":1.0,"reverse":false
    """.trimIndent()
    private fun snapshot(
        audio: String = source,
        pair: String = """{"video":9,"audio":11}""",
        locked: Boolean = false,
        transitions: String = "[]",
        extra: String = "",
    ) = Json.parseToJsonElement("""{
        "root":{"children":[{"item":4,"type":"Movie","duration":${frame * 100}}]},
        "sequence":{"settings":{"frame_rate":{"num":30,"den":1}},
        "selection":[9],"transitionSelection":[],"gapSelection":null,"hearthTrimPair":$pair,
        "video":[{"locked":false,"enabled":true,"transitions":[],"items":[{"clip":9,"frameHold":false,$source}]}],
        "audio":[{"locked":false,"enabled":true,"transitions":[],"items":[$extra]},
                 {"locked":$locked,"enabled":true,"transitions":$transitions,"items":[{"clip":11,$audio}]}]}}
    """).jsonObject

    @Test fun synchronizedSoundFollowsASingleSlipWithinTheSharedSourceWindow() {
        val context = assertNotNull(craftVideoSlipContext(snapshot(), "7"))
        assertEquals("11", context.trim.audioPartnerId)
        assertEquals("A2", context.audioTrack)
        assertEquals(7L, context.linkId)
        val clips = listOf(video, sound)
        for (frames in -21..21) {
            val draft = CraftVideoSlipDraft("9", frames)
            val available = craftVideoSlipPlan(context, "7", clips, frame * 4, draft)
            assertEquals(frames != 0 && frames in -20..20, available)
            if (available) {
                // Sending a second audio slip would apply the delta twice.
                val params = assertNotNull(craftVideoSlipParams(draft))
                assertEquals("""{"clip":9,"deltaFrames":$frames}""", params)
                assertEquals(draft, craftVideoSlipDraft(params, "9"))
            }
        }
    }

    @Test fun rejectMissingNativeProofAndInconsistentSourceOrTiming() {
        for (invalid in listOf(
            snapshot(pair = "null"), snapshot(pair = """{"video":9,"audio":12}"""),
            snapshot(locked = true), snapshot(transitions = "[{}]"), snapshot(extra = """{"clip":15,"link":7}"""),
            snapshot(audio = source.replace("\"sourceIn\":${frame * 20}", "\"sourceIn\":0")),
            snapshot(audio = source.replace("\"sourceOut\":${frame * 80}", "\"sourceOut\":${frame * 81}")),
            snapshot(audio = source.replace("\"start\":${video.start}", "\"start\":0")),
            snapshot(audio = source.replace("\"duration\":${video.duration}", "\"duration\":1")),
            snapshot(audio = source.replace("\"item\":4", "\"item\":5")),
            snapshot(audio = source.replace("\"link\":7", "\"link\":8")),
            snapshot(audio = source.replace("\"enabled\":true", "\"enabled\":false")),
            snapshot(audio = source.replace("\"speed\":1.0", "\"speed\":0.5")),
            snapshot(audio = source.replace("\"reverse\":false", "\"reverse\":true")),
        )) assertNull(craftVideoSlipContext(invalid, "7"))
    }

    @Test fun failClosedWhenThePartnerOrSelectionChangesBeforeApply() {
        val context = assertNotNull(craftVideoSlipContext(snapshot(), "7"))
        val draft = CraftVideoSlipDraft("9", 1)
        fun valid(vararg clips: CraftClip) = craftVideoSlipPlan(context, "7", clips.toList(), video.start, draft)
        assertTrue(valid(video, sound))
        assertFalse(valid(video))
        assertFalse(valid(video, sound, sound.copy(id = "99")))
        assertFalse(valid(video.copy(linkId = null), sound))
        for (changed in listOf(sound.copy(id = "8"), sound.copy(track = "A1"), sound.copy(linkId = 9),
            sound.copy(start = 0), sound.copy(duration = frame), sound.copy(trackLocked = true),
            sound.copy(trackEnabled = false), sound.copy(enabled = false), sound.copy(selected = true),
            sound.copy(speed = 2.0), sound.copy(reverse = true))) assertFalse(valid(video, changed))
        val clips = listOf(video, sound)
        assertFalse(craftVideoSlipPlan(context, "8", clips, video.start, draft))
        assertFalse(craftVideoSlipPlan(context, "7", clips, video.start + video.duration, draft))
        assertFalse(craftVideoSlipPlan(craftVideoAnimationSource(snapshot(), "7"), "7", clips, video.start, draft))
    }
}

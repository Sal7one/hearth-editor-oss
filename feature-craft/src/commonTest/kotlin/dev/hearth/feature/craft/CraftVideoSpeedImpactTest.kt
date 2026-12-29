package dev.hearth.feature.craft

import kotlin.test.*

class CraftVideoSpeedImpactTest {
    private val frame = 8_467_200_000L
    private fun inspection(next: Long = frame * 180, link: String = "null", locked: Boolean = false): String = """{
      "revision":4,"activeSequence":23,"sequence":{
        "id":23,"settings":{"frame_rate":{"num":30,"den":1}},"selection":[100],"transitionSelection":[],"gapSelection":null,
        "video":[{"enabled":true,"locked":$locked,"transitions":[],"items":[
          {"clip":100,"start":0,"duration":${frame * 90},"enabled":true,"frameHold":false,"link":$link,"sourceIn":0,"sourceOut":${frame * 90}},
          {"clip":102,"start":$next,"duration":$frame}
        ]}],"audio":[]
      }
    }"""

    @Test
    fun exactSlowFastAndNeighborClamping() {
        val base = assertNotNull(craftVideoSpeedImpactSnapshot(inspection(), "100"))
        val slow = assertNotNull(craftVideoSpeedImpact(base, "4", 50f, false))
        assertEquals(frame * 90, slow.beforeDuration)
        assertEquals(frame * 180, slow.proposedDuration)
        assertFalse(slow.clippedByNext)
        val fast = assertNotNull(craftVideoSpeedImpact(base, "4", 200f, false))
        assertEquals(frame * 45, fast.proposedDuration)
        assertFalse(fast.clippedByNext)
        val blocked = assertNotNull(craftVideoSpeedImpactSnapshot(inspection(next = frame * 100), "100"))
        val limited = assertNotNull(craftVideoSpeedImpact(blocked, "4", 50f, false))
        assertEquals(frame * 100, limited.proposedDuration)
        assertTrue(limited.clippedByNext)
    }

    @Test
    fun refusesWrongContextInvalidTargetsAndRipple() {
        val base = assertNotNull(craftVideoSpeedImpactSnapshot(inspection(), "100"))
        assertNull(craftVideoSpeedImpact(base, "5", 200f, false))
        assertNull(craftVideoSpeedImpact(base, "4", 200f, true))
        assertNull(craftVideoSpeedImpact(base, "4", Float.NaN, false))
        assertNull(craftVideoSpeedImpact(base, "4", 0f, false))
        assertNull(craftVideoSpeedImpactSnapshot(inspection(link = "15"), "100"))
        assertNull(craftVideoSpeedImpactSnapshot(inspection(locked = true), "100"))
        assertNull(craftVideoSpeedImpactSnapshot(inspection().replace("\"frameHold\":false", "\"frameHold\":true"), "100"))
        assertNull(craftVideoSpeedImpactSnapshot(inspection().replace("\"transitions\":[]", "\"transitions\":[{}]"), "100"))
        assertNull(craftVideoSpeedImpactSnapshot(inspection().replace("\"num\":30", "\"num\":29"), "100"))
        assertNull(craftVideoSpeedImpactSnapshot(inspection().replace("\"start\":0", "\"start\":1"), "100"))
        assertNull(craftVideoSpeedImpactSnapshot(inspection(), "102"))
        assertNull(craftVideoSpeedImpactSnapshot(inspection().replace("\"selection\":[100]", "\"selection\":[100,102]"), "100"))
        assertNull(craftVideoSpeedImpactSnapshot(inspection().replace("\"sourceOut\":${frame * 90}", "\"sourceOut\":0"), "100"))
        assertNull(craftVideoSpeedImpact(base.copy(start = Long.MAX_VALUE - 2), "4", 100f, false))
    }

    @Test
    fun nativeMinimumFrameIsAppliedForVeryShortSourceSpans() {
        val base = CraftVideoSpeedImpactSnapshot("4", "1", 0, frame, 1, frame, Long.MAX_VALUE / 4)
        assertEquals(frame, assertNotNull(craftVideoSpeedImpact(base, "4", 400f, false)).proposedDuration)
    }

    @Test
    fun reviewedSpeedClampsPreviewInsideProposedClipAndRefusesRipple() {
        val base = assertNotNull(craftVideoSpeedImpactSnapshot(inspection(), "100"))
        val clip = CraftClip("100", "clip", "V1", 0, frame * 90, selected = true, speed = 1.0, reverse = false,
            enabled = true, trackLocked = false, trackEnabled = true)
        val fast = """{"clips":[100],"speed":200,"reverse":false,"ripple":false}"""
        val review = assertNotNull(craftVideoSpeedReview(base, "4", listOf(clip), frame * 80, fast))
        assertEquals(frame * 45, review.impact.proposedDuration)
        assertEquals(frame * 44, review.reviewTime)
        assertNull(craftVideoSpeedReview(base, "4", listOf(clip), frame * 80, fast.replace("\"ripple\":false", "\"ripple\":true")))
        assertNull(craftVideoSpeedReview(base, "4", listOf(clip.copy(trackLocked = true)), frame * 80, fast))
        assertNull(craftVideoSpeedReview(base, "4", listOf(clip), frame * 80 + 1, fast))
    }

    private fun pair(
        speed: Double = 1.0, audioNext: Int = 180, videoNext: Int = 180,
        sourceIn: Long = 0L, offset: Long = 0L, locked: Boolean = false,
    ): String {
        val duration = (frame * 90 / speed).toLong()
        return """{"revision":4,"activeSequence":23,"sequence":{
            "id":23,"settings":{"frame_rate":{"num":30,"den":1}},"selection":[100],"transitionSelection":[],"gapSelection":null,
            "video":[{"enabled":true,"locked":false,"transitions":[],"items":[
              {"clip":100,"item":5,"start":0,"duration":$duration,"enabled":true,"frameHold":false,"link":7,
               "speed":$speed,"reverse":false,"sourceIn":0,"sourceOut":${frame*90}},
              {"clip":102,"start":${frame*videoNext},"duration":$frame,"link":null}
            ]}],"audio":[{"enabled":true,"locked":$locked,"transitions":[],"items":[
              {"clip":101,"item":5,"start":$offset,"duration":$duration,"enabled":true,"link":7,
               "speed":$speed,"reverse":false,"sourceIn":$sourceIn,"sourceOut":${frame*90}},
              {"clip":103,"start":${frame*audioNext},"duration":$frame,"link":null}
            ]}]}}"""
    }

    @Test fun linkedRetimingExplicitlyTargetsBothMembersAndCanReturnToNormal() {
        for (speed in listOf(1.0, 2.0)) {
            val base = assertNotNull(craftVideoSpeedImpactSnapshot(pair(speed), "100"))
            val clip = CraftClip("100", "video", "V1", 0, base.duration, selected = true, speed = speed, reverse = false,
                enabled = true, trackLocked = false, trackEnabled = true)
            val audio = clip.copy(id = "101", track = "A1", selected = false)
            val draft = assertNotNull(craftClipSpeedDraft(clip.id, speed, false, null, base.audioPartnerId))
            val params = draft.parameters(if (speed == 1.0) 200f else 100f)
            val review = assertNotNull(craftVideoSpeedReview(base, "4", listOf(clip, audio), frame, params))
            assertEquals(101L, review.draft.audioPartnerId)
            assertEquals(frame * (if (speed == 1.0) 45 else 90), review.impact.proposedDuration)
            assertNull(craftVideoSpeedReview(base, "4", listOf(clip, audio.copy(trackLocked = true)), frame, params))
            assertNull(craftVideoSpeedReview(base, "4", listOf(clip, audio), frame, params.replace("[100,101]", "[100]")))
            assertNull(craftVideoSpeedReview(base, "4", listOf(clip, audio), frame, params.replace("[100,101]", "[100,103]")))
        }
    }

    @Test fun unrelatedTransitionsOnEitherLaneDoNotBlockLinkedSpeed() {
        fun fade(clip: String, at: Long = frame * 180) =
            """"transitions":[{"from":null,"to":$clip,"start":$at,"duration":$frame}]"""
        val clear = pair().replaceFirst(""""transitions":[]""", fade("102"))
            .replaceFirst(""""transitions":[]""", fade("103"))
        val base = assertNotNull(craftVideoSpeedImpactSnapshot(clear, "100"))
        assertEquals(frame * 180, assertNotNull(craftVideoSpeedImpact(base, "4", 50f, false)).proposedDuration)
        for (bad in listOf(
            clear.replace(fade("102"), fade("100")),
            clear.replace(fade("103"), fade("101")),
            clear.replace(fade("102"), fade("102", frame * 179)),
            clear.replace(fade("103"), fade("103", 0)),
            clear.replace(fade("103"), fade("999")),
            clear.replace(fade("103"), fade("null")),
        )) assertNull(craftVideoSpeedImpactSnapshot(bad, "100"))
    }

    @Test fun aDissolveEarlierInTheTimelineDoesNotBlockLaterLinkedClips() {
        val start = frame * 3
        val transition = """{"from":98,"to":99,"start":$frame,"duration":${frame * 2}}"""
        val timeline = pair(offset = start)
            .replaceFirst(""""transitions":[]""", """"transitions":[$transition]""")
            .replaceFirst(""""clip":100,"item":5,"start":0""", """
                "clip":98,"start":0,"duration":${frame * 2},"link":null},
                {"clip":99,"start":${frame * 2},"duration":$frame,"link":null},
                {"clip":100,"item":5,"start":$start""")
        val base = assertNotNull(craftVideoSpeedImpactSnapshot(timeline, "100"))
        assertEquals(start, base.start)
        assertEquals(101L, base.audioPartnerId)
        assertNotNull(craftVideoSpeedImpact(base, "4", 200f, false))
    }

    @Test fun rejectsUnsafePartnersAndDifferentLaneClamps() {
        for (inspection in listOf(pair(offset = frame), pair(sourceIn = frame), pair(locked = true),
            pair().replace(""""clip":101,"item":5""", """"clip":101,"item":6"""),
            pair().replace(""""link":null""", """"link":7"""))) {
            assertNull(craftVideoSpeedImpactSnapshot(inspection, "100"))
        }
        for (inspection in listOf(pair(audioNext = 100), pair(videoNext = 100))) {
            val base = assertNotNull(craftVideoSpeedImpactSnapshot(inspection, "100"))
            assertNull(craftVideoSpeedImpact(base, "4", 50f, false))
            assertNotNull(craftVideoSpeedImpact(base, "4", 200f, false))
        }
        val equal = assertNotNull(craftVideoSpeedImpactSnapshot(pair(audioNext = 100, videoNext = 100), "100"))
        assertTrue(assertNotNull(craftVideoSpeedImpact(equal, "4", 50f, false)).clippedByNext)
    }
}

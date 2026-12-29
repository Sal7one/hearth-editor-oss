package com.sal7one.heartheditor

import dev.hearth.core.automation.*
import org.junit.Assert.*
import org.junit.Test

class CraftLaunchReviewTest {
    private val story = BragStory(listOf("Question?", "Reveal", "One", "Two", "Try it"), "polished")
    private val frame = 8_475_667_200L
    private val cues = (0L..4L).joinToString(",", "[", "]") { i ->
        """{"start":${i*frame*60},"end":${(i+1)*frame*60},"review":${(i*60+30)*frame}}"""
    }

    @Test fun sceneReviewChangesOnlyThePreviewTick() {
        val launch = CraftLaunchReview.read(story, cues, frame)
        val step = CraftAgentStep("launch_story", "Launch", 1.0, true, listOf(story.edit(7uL)))
        val timeline = CraftTimeline(3uL, 0, frame,
            listOf(CraftTimelineClip(1, "V1", 0, frame*300, 1.0, false, emptySet(), null)), sequenceId = 7uL)
        val plan = CraftTimelineAssistantPlan("project", "session", "hash", timeline, listOf(step), emptyList(), launch = launch)
        assertTrue(plan.strict)
        assertTrue(plan.commands(emptyList()).isEmpty())
        for (i in 0..4) {
            val focused = plan.copy(launch = launch.copy(focus = i))
            assertEquals((i*60+30)*frame, focused.previewTick(listOf(0)))
            assertEquals(step.edits, focused.commands(listOf(0)))
            assertTrue(focused.ranges(listOf(0)).isEmpty())
        }
    }

    @Test fun rejectsMissingOffGridOrNonContiguousNativeRanges() {
        for (bad in listOf("[]", cues.replaceFirst(":0,", ":1,"),
            cues.replaceFirst(":${frame*60},", ":${frame*61},"),
            cues.replaceFirst(":${frame*30}", ":${frame*60}"))) {
            assertTrue(runCatching { CraftLaunchReview.read(story, bad, frame) }.isFailure)
        }
    }
}

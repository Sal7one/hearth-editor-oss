package dev.hearth.feature.craft

import kotlin.test.*

class CraftTimelineStripsTest {
    @Test
    fun scheduleOnlyVisibleRowsAndClipsAtExclusiveBoundaries() {
        val rows = listOf(
            listOf(CraftClip("1", "v", "V2", 0, 100)),
            listOf(
                CraftClip("2", "left", "V1", 0, 20),
                CraftClip("3", "visible", "V1", 20, 40),
                CraftClip("4", "right", "V1", 60, 40),
            ),
            listOf(CraftClip("5", "sfx", "A1", 25, 2), CraftClip("6", "music", "A1", 30, 70)),
        )
        assertEquals(listOf("3"), timelineStripTargets(rows, 100, 20, 60, 44, 88, 44, 5))
        assertEquals(listOf("3", "6"), timelineStripTargets(rows, 100, 20, 60, 44, 89, 44, 5))
        assertTrue(timelineStripTargets(rows, 100, 20, 20, 44, 90, 44, 0).isEmpty())
    }

    @Test
    fun boundWorkAndYieldToForegroundActions() {
        val clips = List(80) { CraftClip(it.toString(), "v", "V1", it * 10L, 10L) }
        assertEquals(TIMELINE_STRIP_LIMIT, timelineStripTargets(listOf(clips), 800, 0, 800, 0, 44, 44, 0).size)
        val idle = CraftWorkspaceState(photo = false, panel = CraftPanel.TIMELINE)
        assertTrue(idle.timelineStripsAllowed())
        for (state in listOf(
            idle.copy(playing = true), idle.copy(previewBusy = true), idle.copy(busy = true),
            idle.copy(timelineSeekReady = false), idle.copy(exportActive = true), idle.copy(draftCount = 1),
            idle.copy(gainAuditionActive = true), idle.copy(panel = CraftPanel.EXPORT), idle.copy(photo = true),
        )) assertFalse(state.timelineStripsAllowed())
    }
}

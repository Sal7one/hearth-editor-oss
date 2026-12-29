package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CraftVideoClearTest {
    private val trim = CraftVideoTrimContext("5", "7", "V1", 10, 50, 10)
    private val context = CraftVideoMoveContext(trim, listOf(CraftVideoMoveNeighbor(8, 80, 30)))
    private val clip = CraftClip("7", "clip", "V1", 10, 50, selected = true, speed = 1.0, reverse = false,
        enabled = true, trackLocked = false, trackEnabled = true)

    @Test fun `only current selected unlocked clip at playhead can be cleared`() {
        assertTrue(craftVideoClearValid(context, "5", listOf(clip), 20))
        assertFalse(craftVideoClearValid(context, "6", listOf(clip), 20))
        assertFalse(craftVideoClearValid(context, "5", listOf(clip), 60))
        assertFalse(craftVideoClearValid(context, "5", listOf(clip.copy(trackLocked = true)), 20))
        assertFalse(craftVideoClearValid(context, "5", listOf(clip, clip.copy(id = "8")), 20))
        assertFalse(craftVideoClearValid(null, "5", listOf(clip), 20))
    }

    @Test fun `native clear targets exactly one explicit clip`() {
        val params = craftVideoClearParams("7")!!
        assertTrue(craftVideoClearParamsValid("7", params))
        assertFalse(craftVideoClearParamsValid("8", params))
        assertFalse(craftVideoClearParamsValid("7", """{"clips":[7,8]}"""))
        assertFalse(craftVideoClearParamsValid("7", """{"clips":[7],"other":true}"""))
    }
}

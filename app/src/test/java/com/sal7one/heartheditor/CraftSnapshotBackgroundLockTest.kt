package com.sal7one.heartheditor

import dev.hearth.feature.craft.CraftWorkspaceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CraftSnapshotBackgroundLockTest {
    @Test
    fun detectsPhotoshopBackgroundPositionLockEvenWhenAllLockIsFalse() {
        val raw =
            """
            {
              "width": 54,
              "height": 62,
              "revision": 3,
              "canUndo": true,
              "canRedo": false,
              "activeLayer": 1,
              "selectedLayers": [1],
              "layers": [
                {
                  "id": 1,
                  "name": "Background",
                  "kind": "Pixel",
                  "visible": true,
                  "opacity": 1.0,
                  "blend": "Normal",
                  "linkGroup": null,
                  "hearthPositionLocked": true,
                  "hearthAllLocked": false
                }
              ]
            }
            """.trimIndent()

        val state = CraftWorkspaceState(photo = true).withSnapshot(raw)
        assertEquals(1, state.layers.size)
        val bg = state.layers.single()
        assertTrue("Background must report isBackground=true", bg.isBackground)
        assertTrue("Background must report positionLocked=true", bg.positionLocked)
        assertTrue("Background must report locked=true", bg.locked)
        assertEquals(null, state.photoLayerTranslateContext)
    }

    @Test
    fun unlockedLayerFromBackgroundAllowsFullPositioning() {
        val raw =
            """
            {
              "width": 1024,
              "height": 1024,
              "revision": 4,
              "canUndo": true,
              "canRedo": false,
              "activeLayer": 1,
              "selectedLayers": [1],
              "layers": [
                {
                  "id": 1,
                  "name": "Layer 0",
                  "kind": "Pixel",
                  "visible": true,
                  "opacity": 1.0,
                  "blend": "Normal",
                  "linkGroup": null,
                  "hearthPositionLocked": false,
                  "hearthAllLocked": false
                }
              ]
            }
            """.trimIndent()

        val state = CraftWorkspaceState(photo = true).withSnapshot(raw)
        val layer = state.layers.single()
        assertFalse(layer.isBackground)
        assertFalse(layer.positionLocked)
        assertFalse(layer.locked)
        assertEquals("1", state.photoLayerTranslateContext?.target?.layer?.id)
    }
}

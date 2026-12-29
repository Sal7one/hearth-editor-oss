package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.*

class CraftVideoParameterDraftTest {
    private val opacity = CraftVideoParameterKey("42", CraftVideoProperty.OPACITY)
    private val rotation = CraftVideoParameterKey("42", CraftVideoProperty.ROTATION)
    private val scale = CraftVideoParameterKey("42", CraftVideoProperty.SCALE)
    private val position = CraftVideoParameterKey("42", CraftVideoProperty.POSITION)

    @Test
    fun typedControlsRequireExactlyOneSelectedTarget() {
        val first = CraftClip("42", "First", "V1", 0, 100, selected = true)
        val second = CraftClip("43", "Second", "V1", 100, 100, selected = false)
        assertTrue(craftVideoParameterSingleSelection(listOf(first, second), "42"))
        assertFalse(craftVideoParameterSingleSelection(listOf(first, second.copy(selected = true)), "42"))
        assertFalse(craftVideoParameterSingleSelection(listOf(first.copy(selected = false), second), "42"))
        assertFalse(craftVideoParameterSingleSelection(listOf(first, second), "43"))
    }

    @Test
    fun replacingOneParameterKeepsPeersAndStableNativeOrder() {
        var drafts: Map<CraftVideoParameterKey, CraftVideoParameterValue> = emptyMap()
        drafts = craftVideoParameterPut(drafts, opacity, CraftVideoParameterValue.Opacity(50f))!!
        drafts = craftVideoParameterPut(drafts, rotation, CraftVideoParameterValue.Rotation(90f))!!
        drafts = craftVideoParameterPut(drafts, scale, CraftVideoParameterValue.Scale(125f))!!
        drafts = craftVideoParameterPut(drafts, position, CraftVideoParameterValue.Position(CraftVideoPosition(10.0, 20.0)))!!
        drafts = craftVideoParameterPut(drafts, rotation, CraftVideoParameterValue.Rotation(45f))!!
        assertEquals(listOf(opacity, rotation, scale, position), drafts.keys.toList())
        assertEquals(CraftVideoParameterValue.Opacity(50f), drafts[opacity])
        assertEquals(CraftVideoParameterValue.Rotation(45f), drafts[rotation])
        assertEquals(CraftVideoParameterValue.Scale(125f), drafts[scale])
        assertEquals(CraftVideoParameterValue.Position(CraftVideoPosition(10.0, 20.0)), drafts[position])
        assertTrue(craftVideoParameterDraftsCompatible("42", 4, drafts))
        val native = drafts.map { (key, value) -> craftVideoParameterParams(key, value)!! }
        assertEquals(listOf("opacity", "rotation", "scale", "position"),
            native.map { it.getValue("param").jsonPrimitive.content })
        assertEquals(listOf(10.0, 20.0), native.last().getValue("value").jsonArray.map { it.jsonPrimitive.double })
    }

    @Test
    fun removingOnePropertyLeavesOtherDraftsIntact() {
        val drafts = linkedMapOf<CraftVideoParameterKey, CraftVideoParameterValue>(
            opacity to CraftVideoParameterValue.Opacity(30f),
            rotation to CraftVideoParameterValue.Rotation(20f),
            scale to CraftVideoParameterValue.Scale(80f),
        )
        val remaining = craftVideoParameterRemove(drafts, rotation)
        assertEquals(listOf(opacity, scale), remaining.keys.toList())
        assertEquals(3, drafts.size, "removal must not mutate the original projection")
        assertTrue(craftVideoParameterDraftsCompatible("42", 2, remaining))
    }

    @Test
    fun invalidValuesDifferentTargetsAndUnrelatedDraftsAreRejected() {
        val drafts = craftVideoParameterPut(emptyMap(), opacity, CraftVideoParameterValue.Opacity(50f))!!
        assertNull(craftVideoParameterPut(drafts, CraftVideoParameterKey("43", CraftVideoProperty.SCALE), CraftVideoParameterValue.Scale(100f)))
        assertNull(craftVideoParameterPut(drafts, rotation, CraftVideoParameterValue.Opacity(30f)))
        assertNull(craftVideoParameterPut(drafts, scale, CraftVideoParameterValue.Scale(Float.NaN)))
        assertNull(craftVideoParameterPut(drafts, position, CraftVideoParameterValue.Position(CraftVideoPosition(1000001.0, 0.0))))
        assertNull(craftVideoParameterParams(CraftVideoParameterKey("0", CraftVideoProperty.OPACITY), CraftVideoParameterValue.Opacity(30f)))
        assertFalse(craftVideoParameterDraftsCompatible("42", 2, drafts), "a generic or structural peer is unsafe")
        assertFalse(craftVideoParameterDraftsCompatible("43", 1, drafts))
        assertFalse(craftVideoParameterDraftsCompatible("42", -1, emptyMap()))
    }

    @Test
    fun committedValuesRequireSelectedEnabledUnlockedStaticClip() {
        val clip = CraftClip(
            id = "42", name = "Clip", track = "V1", start = 0, duration = 100, selected = true,
            opacitySnapshot = CraftVideoOpacitySnapshot(70f, false),
            rotationSnapshot = CraftVideoRotationSnapshot(25f, false),
            scaleSnapshot = CraftVideoScaleSnapshot(120f, false, true),
            positionSnapshot = CraftVideoPositionSnapshot(CraftVideoPosition(50.0, 60.0), false),
            enabled = true, trackLocked = false, trackEnabled = true,
        )
        assertEquals(CraftVideoParameterValue.Opacity(70f), craftVideoParameterBase(opacity, clip))
        assertEquals(CraftVideoParameterValue.Rotation(25f), craftVideoParameterBase(rotation, clip))
        assertNotNull(craftVideoParameterBase(scale, clip))
        assertNotNull(craftVideoParameterBase(position, clip))
        assertNull(craftVideoParameterBase(opacity, clip.copy(selected = false)))
        assertNull(craftVideoParameterBase(opacity, clip.copy(enabled = false)))
        assertNull(craftVideoParameterBase(opacity, clip.copy(trackLocked = true)))
        assertNull(craftVideoParameterBase(opacity, clip.copy(trackEnabled = null)))
        assertNull(craftVideoParameterBase(opacity, clip.copy(opacitySnapshot = CraftVideoOpacitySnapshot(70f, true))))
        assertNull(craftVideoParameterBase(scale, clip.copy(scaleSnapshot = CraftVideoScaleSnapshot(120f, false, false))))
        assertNull(craftVideoParameterBase(position, clip.copy(positionSnapshot = CraftVideoPositionSnapshot(CraftVideoPosition(Double.NaN, 0.0), false))))
    }
}

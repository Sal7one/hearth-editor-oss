package dev.hearth.feature.craft

import dev.hearth.core.model.AppLanguage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhotoDocumentInfoTest {
    private fun tool(id: String, enabled: Boolean = true) = CraftTool(
        id = id,
        title = id,
        category = "Image",
        path = id,
        parameters = "{}",
        enabled = enabled,
        reason = null,
        previewable = true,
    )

    @Test
    fun `guideMode next cycles through every mode and returns to OFF`() {
        val expected = listOf(
            PhotoCanvasGuideMode.OFF,
            PhotoCanvasGuideMode.THIRDS,
            PhotoCanvasGuideMode.GOLDEN,
            PhotoCanvasGuideMode.GRID,
            PhotoCanvasGuideMode.CROSSHAIR,
            PhotoCanvasGuideMode.SAFE_MARGINS,
        )
        var current = PhotoCanvasGuideMode.OFF
        val visited = mutableListOf<PhotoCanvasGuideMode>()
        repeat(expected.size) {
            visited += current
            current = current.next()
        }
        assertEquals(expected, visited)
        assertEquals(PhotoCanvasGuideMode.OFF, current)
    }

    @Test
    fun `guideModeLabel provides distinct trilingual labels for every mode`() {
        listOf(AppLanguage.EN, AppLanguage.AR, AppLanguage.ZH).forEach { lang ->
            val state = CraftWorkspaceState(language = lang)
            val labels = PhotoCanvasGuideMode.entries.map { state.guideModeLabel(it) }
            assertEquals(PhotoCanvasGuideMode.entries.size, labels.distinct().size, "Duplicate labels for $lang")
            assertTrue(labels.all { it.isNotBlank() }, "Blank label for $lang")
        }
    }

    @Test
    fun `nextZoomPreset steps cleanly through Fit 150 250 400 and wraps`() {
        assertEquals(listOf("Fit" to 1f, "150%" to 1.5f, "250%" to 2.5f, "400%" to 4f), photoZoomPresets)
        assertEquals(1.5f, nextZoomPreset(1f))
        assertEquals(2.5f, nextZoomPreset(1.5f))
        assertEquals(4f, nextZoomPreset(2.5f))
        assertEquals(1f, nextZoomPreset(4f))

        // Intermediate and spring-jitter scales advance predictably
        assertEquals(1f, nextZoomPreset(0.5f))
        assertEquals(1.5f, nextZoomPreset(0.99f))
        assertEquals(1.5f, nextZoomPreset(1.02f))
        assertEquals(2.5f, nextZoomPreset(1.48f))
        assertEquals(2.5f, nextZoomPreset(2.0f))
        assertEquals(4f, nextZoomPreset(2.49f))
        assertEquals(1f, nextZoomPreset(3.98f))
        assertEquals(1f, nextZoomPreset(5.5f))

        val en = CraftWorkspaceState(language = AppLanguage.EN)
        assertEquals("Fit", photoZoomPresetLabel(1f, en))
        assertEquals("150%", photoZoomPresetLabel(1.5f, en))
        assertEquals("250%", photoZoomPresetLabel(2.5f, en))
        assertEquals("400%", photoZoomPresetLabel(4f, en))
    }

    @Test
    fun `photoFittedCanvasRect centers fitted image inside letterbox and rejects empty bounds`() {
        val landscape = photoFittedCanvasRect(400f, 400f, 1000, 500)
        assertNotNull(landscape)
        assertEquals(0f, landscape.left)
        assertEquals(100f, landscape.top)
        assertEquals(400f, landscape.width)
        assertEquals(200f, landscape.height)

        val portrait = photoFittedCanvasRect(400f, 400f, 500, 1000)
        assertNotNull(portrait)
        assertEquals(100f, portrait.left)
        assertEquals(0f, portrait.top)
        assertEquals(200f, portrait.width)
        assertEquals(400f, portrait.height)

        assertNull(photoFittedCanvasRect(0f, 400f, 100, 100))
        assertNull(photoFittedCanvasRect(400f, 400f, 0, 100))
    }

    @Test
    fun `summarizePhotoDocument formats standard dimensions megapixels and aspect ratios`() {
        val fullHd = summarizePhotoDocument(CraftWorkspaceState(width = 1920, height = 1080))
        assertEquals(1920, fullHd.width)
        assertEquals(1080, fullHd.height)
        assertEquals("16:9", fullHd.aspectRatioLabel)
        assertEquals("2.07 MP", fullHd.megapixels)

        val banner = summarizePhotoDocument(CraftWorkspaceState(width = 1500, height = 500))
        assertEquals("3:1", banner.aspectRatioLabel)
        assertEquals("0.75 MP", banner.megapixels)

        val igPortrait = summarizePhotoDocument(CraftWorkspaceState(width = 1080, height = 1350))
        assertEquals("4:5", igPortrait.aspectRatioLabel)
        assertEquals("1.46 MP", igPortrait.megapixels)

        val square = summarizePhotoDocument(CraftWorkspaceState(width = 512, height = 512))
        assertEquals("1:1", square.aspectRatioLabel)
        assertEquals("0.26 MP", square.megapixels)

        assertEquals("3:2", summarizePhotoDocument(CraftWorkspaceState(width = 1500, height = 1000)).aspectRatioLabel)
        assertEquals("4:3", summarizePhotoDocument(CraftWorkspaceState(width = 1600, height = 1200)).aspectRatioLabel)
        assertEquals("9:16", summarizePhotoDocument(CraftWorkspaceState(width = 1080, height = 1920)).aspectRatioLabel)
        assertEquals("16:9", summarizePhotoDocument(CraftWorkspaceState(width = 1366, height = 768)).aspectRatioLabel)

        val emptySize = summarizePhotoDocument(CraftWorkspaceState(width = 0, height = 0))
        assertEquals("—", emptySize.aspectRatioLabel)
        assertEquals("0.00 MP", emptySize.megapixels)
    }

    @Test
    fun `summarizePhotoDocument handles empty layer stack cleanly`() {
        val summary = summarizePhotoDocument(
            CraftWorkspaceState(
                width = 1920,
                height = 1080,
                layers = emptyList(),
            ),
        )
        assertEquals(0, summary.layerCount)
        assertEquals(0, summary.visibleLayers)
        assertEquals(0, summary.hiddenLayers)
        assertFalse(summary.hasTransparencyRisk)
        assertTrue(summary.layerTypeCounts.isEmpty())
        assertNull(summary.activeLayerName)
        assertNull(summary.activeLayerType)
        assertFalse(summary.hasSelection)
    }

    @Test
    fun `summarizePhotoDocument breaks down mixed visible hidden locked background and selection state`() {
        val layers = listOf(
            CraftLayer(id = "1", name = "Background", type = "Pixel", visible = true, isBackground = true),
            CraftLayer(id = "2", name = "Retouch", type = "Raster", visible = true),
            CraftLayer(id = "3", name = "Badge", type = "Shape", visible = true, selected = true),
            CraftLayer(id = "4", name = "Headline", type = "Type", visible = false),
            CraftLayer(id = "5", name = "Logo Vector", type = "Smart Object", visible = true),
            CraftLayer(id = "6", name = "Curves", type = "Adjustment", visible = false),
        )
        val summary = summarizePhotoDocument(
            CraftWorkspaceState(
                width = 1920,
                height = 1080,
                layers = layers,
                photoSelectionContext = PhotoCraftSelectionContext(hasSelection = true),
            ),
        )
        assertEquals(6, summary.layerCount)
        assertEquals(4, summary.visibleLayers)
        assertEquals(2, summary.hiddenLayers)
        assertTrue(summary.hasTransparencyRisk)
        assertEquals(
            mapOf(
                "Pixel" to 2,
                "Shape" to 1,
                "Type" to 1,
                "Smart Object" to 1,
                "Adjustment" to 1,
            ),
            summary.layerTypeCounts,
        )
        assertEquals("Badge", summary.activeLayerName)
        assertEquals("Shape", summary.activeLayerType)
        assertTrue(summary.hasSelection)
    }

    @Test
    fun `summarizePhotoDocument detects transparency risk from unlock background tool and clears selection on deselect`() {
        val withUnlockTool = summarizePhotoDocument(
            CraftWorkspaceState(
                width = 800,
                height = 600,
                layers = listOf(CraftLayer(id = "1", name = "Layer 0", type = "Pixel", isBackground = false)),
                tools = listOf(tool("layer.new.layerFromBackground", enabled = true)),
                photoSelectionContext = PhotoCraftSelectionContext(hasSelection = true),
                stagedTools = setOf("select.deselect"),
            ),
        )
        assertTrue(withUnlockTool.hasTransparencyRisk)
        assertFalse(withUnlockTool.hasSelection)

        val unlocked = summarizePhotoDocument(
            CraftWorkspaceState(
                width = 800,
                height = 600,
                layers = listOf(CraftLayer(id = "1", name = "Layer 0", type = "Pixel", isBackground = false)),
                tools = listOf(tool("layer.new.layerFromBackground", enabled = false)),
            ),
        )
        assertFalse(unlocked.hasTransparencyRisk)
    }
}

package dev.hearth.feature.craft

import dev.hearth.core.model.AppLanguage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PhotoHistorySheetTest {
    private fun tool(
        id: String,
        title: String = id,
        enabled: Boolean = true,
    ) = CraftTool(
        id = id,
        title = title,
        category = "Image",
        path = id,
        parameters = "{}",
        enabled = enabled,
        reason = null,
        previewable = true,
    )

    @Test
    fun `summarizePhotoHistory parses numeric prefixed and invalid revision strings safely`() {
        assertEquals(0L, summarizePhotoHistory(CraftWorkspaceState(revision = "0")).revisionNumber)
        assertEquals(1L, summarizePhotoHistory(CraftWorkspaceState(revision = "1")).revisionNumber)
        assertEquals(42L, summarizePhotoHistory(CraftWorkspaceState(revision = "42")).revisionNumber)
        assertEquals(17L, summarizePhotoHistory(CraftWorkspaceState(revision = "  17  ")).revisionNumber)
        assertEquals(9L, summarizePhotoHistory(CraftWorkspaceState(revision = "rev-9")).revisionNumber)
        assertEquals(23L, summarizePhotoHistory(CraftWorkspaceState(revision = "#23")).revisionNumber)
        assertEquals(0L, summarizePhotoHistory(CraftWorkspaceState(revision = "-4")).revisionNumber)
        assertEquals(0L, summarizePhotoHistory(CraftWorkspaceState(revision = "")).revisionNumber)
        assertEquals(0L, summarizePhotoHistory(CraftWorkspaceState(revision = "   ")).revisionNumber)
        assertEquals(0L, summarizePhotoHistory(CraftWorkspaceState(revision = "initial")).revisionNumber)
    }

    @Test
    fun `summarizePhotoHistory resolves tool catalog titles and strips trailing ellipsis`() {
        val state = CraftWorkspaceState(
            tools = listOf(
                tool("filter.blur.gaussianBlur", title = "Gaussian Blur…"),
                tool("image.adjustments.curves", title = "Curves..."),
                tool("image.adjustments.exposure", title = "Exposure"),
                tool("layer.translate", title = "   "),
            ),
            stagedTools = linkedSetOf(
                "filter.blur.gaussianBlur",
                "image.adjustments.curves",
                "image.adjustments.exposure",
                "layer.translate",
            ),
        )

        val summary = summarizePhotoHistory(state)
        assertEquals(
            listOf(
                PhotoHistoryStepItem("filter.blur.gaussianBlur", "Gaussian Blur", removable = true),
                PhotoHistoryStepItem("image.adjustments.curves", "Curves", removable = true),
                PhotoHistoryStepItem("image.adjustments.exposure", "Exposure", removable = true),
                PhotoHistoryStepItem("layer.translate", "Move Layer", removable = true),
            ),
            summary.stagedSteps,
        )
    }

    @Test
    fun `summarizePhotoHistory formats known and arbitrary fallback command IDs cleanly`() {
        val state = CraftWorkspaceState(
            language = AppLanguage.EN,
            stagedTools = linkedSetOf(
                "hearth.place",
                "edit.transform",
                "layer.translate",
                "filter.blur.gaussianBlur",
                "image.adjustments.hueSaturation",
                "edit.transform.rotate90Cw",
                "image.mode.cmyk",
                "custom.smart_sharpen",
                "filter.motion-blur",
                "layer.new.SVGExport",
            ),
        )

        val summary = summarizePhotoHistory(state)
        assertEquals(
            listOf(
                "Place Image",
                "Free Transform",
                "Move Layer",
                "Gaussian Blur",
                "Hue Saturation",
                "Rotate 90 CW",
                "CMYK",
                "Smart Sharpen",
                "Motion Blur",
                "SVG Export",
            ),
            summary.stagedSteps.map { it.displayName },
        )
        assertTrue(summary.stagedSteps.all { it.removable })
    }

    @Test
    fun `summarizePhotoHistory provides trilingual fallback labels for core photo commands`() {
        val coreCommands = listOf("hearth.place", "edit.transform", "layer.translate", "image.crop", "type.create")
        val byLanguage = listOf(AppLanguage.EN, AppLanguage.AR, AppLanguage.ZH).associateWith { lang ->
            summarizePhotoHistory(
                CraftWorkspaceState(
                    language = lang,
                    stagedTools = coreCommands.toCollection(linkedSetOf()),
                )
            ).stagedSteps.map { it.displayName }
        }

        byLanguage.forEach { (lang, labels) ->
            assertEquals(coreCommands.size, labels.size, "Missing labels for $lang")
            assertTrue(labels.all { it.isNotBlank() }, "Blank label found for $lang")
            assertEquals(labels.size, labels.distinct().size, "Duplicate labels found for $lang")
        }
        assertTrue(byLanguage[AppLanguage.EN] != byLanguage[AppLanguage.AR])
        assertTrue(byLanguage[AppLanguage.EN] != byLanguage[AppLanguage.ZH])
    }

    @Test
    fun `summarizePhotoHistory handles empty drafts vs multi-step drafts and skips blank IDs`() {
        val emptySummary = summarizePhotoHistory(
            CraftWorkspaceState(
                revision = "3",
                stagedTools = emptySet(),
            )
        )
        assertEquals(3L, emptySummary.revisionNumber)
        assertTrue(emptySummary.stagedSteps.isEmpty())

        val multiSummary = summarizePhotoHistory(
            CraftWorkspaceState(
                revision = "5",
                tools = listOf(tool("image.adjustments.vibrance", title = "Vibrance…")),
                stagedTools = linkedSetOf("hearth.place", "", "  ", "image.adjustments.vibrance", "paint.stroke"),
            )
        )
        assertEquals(5L, multiSummary.revisionNumber)
        assertEquals(3, multiSummary.stagedSteps.size)
        assertEquals(
            listOf("hearth.place", "image.adjustments.vibrance", "paint.stroke"),
            multiSummary.stagedSteps.map { it.commandId },
        )
        assertEquals(
            listOf("Place Image", "Vibrance", "Brush Stroke"),
            multiSummary.stagedSteps.map { it.displayName },
        )
    }

    @Test
    fun `summarizePhotoHistory detects locked background from layers or enabled unlock tool`() {
        val emptyDoc = summarizePhotoHistory(CraftWorkspaceState())
        assertEquals(0, emptyDoc.layerCount)
        assertFalse(emptyDoc.hasLockedBackground)

        val lockedByLayerFlag = summarizePhotoHistory(
            CraftWorkspaceState(
                layers = listOf(
                    CraftLayer(id = "1", name = "Background", type = "Pixel", isBackground = true),
                    CraftLayer(id = "2", name = "Overlay", type = "Pixel", isBackground = false),
                ),
            )
        )
        assertEquals(2, lockedByLayerFlag.layerCount)
        assertTrue(lockedByLayerFlag.hasLockedBackground)

        val lockedByTool = summarizePhotoHistory(
            CraftWorkspaceState(
                layers = listOf(CraftLayer(id = "1", name = "Layer 0", type = "Pixel", isBackground = false)),
                tools = listOf(tool("layer.new.layerFromBackground", title = "Layer From Background", enabled = true)),
            )
        )
        assertEquals(1, lockedByTool.layerCount)
        assertTrue(lockedByTool.hasLockedBackground)

        val unlocked = summarizePhotoHistory(
            CraftWorkspaceState(
                layers = listOf(CraftLayer(id = "1", name = "Layer 0", type = "Pixel", isBackground = false)),
                tools = listOf(tool("layer.new.layerFromBackground", title = "Layer From Background", enabled = false)),
            )
        )
        assertEquals(1, unlocked.layerCount)
        assertFalse(unlocked.hasLockedBackground)
    }

    @Test
    fun `summarizePhotoHistory preserves committed and draft undo redo flags accurately`() {
        val initial = summarizePhotoHistory(CraftWorkspaceState())
        assertFalse(initial.canUndo)
        assertFalse(initial.canRedo)
        assertFalse(initial.canUndoDraft)
        assertFalse(initial.canRedoDraft)

        val committedHistory = summarizePhotoHistory(
            CraftWorkspaceState(
                revision = "8",
                canUndo = true,
                canRedo = true,
                canUndoDraft = false,
                canRedoDraft = false,
            )
        )
        assertEquals(8L, committedHistory.revisionNumber)
        assertTrue(committedHistory.canUndo)
        assertTrue(committedHistory.canRedo)
        assertFalse(committedHistory.canUndoDraft)
        assertFalse(committedHistory.canRedoDraft)

        val draftHistory = summarizePhotoHistory(
            CraftWorkspaceState(
                revision = "8",
                canUndo = true,
                canRedo = false,
                canUndoDraft = true,
                canRedoDraft = true,
                draftCount = 2,
                stagedTools = linkedSetOf("edit.transform", "layer.translate"),
            )
        )
        assertTrue(draftHistory.canUndo)
        assertFalse(draftHistory.canRedo)
        assertTrue(draftHistory.canUndoDraft)
        assertTrue(draftHistory.canRedoDraft)
        assertEquals(2, draftHistory.stagedSteps.size)
    }
}

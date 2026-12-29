package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class PhotoCraftSelectionActionsTest {
    private val raw = """{"hasSelection":true,"quickMask":false,"layerMaskView":null,
      "channels":{"compositeVisible":true,"target":{"kind":"composite"}}}"""
    private fun parse(value: String) = Json.parseToJsonElement(value).jsonObject
    private fun tool(id: String, enabled: Boolean = true, previewable: Boolean = true) =
        CraftTool(id, id, "Select", "", "{}", enabled, null, previewable)

    @Test
    fun selectionRequiresProvenCompositeViewAndKnownMaskState() {
        assertEquals(PhotoCraftSelectionContext(true), photoCraftSelectionContext(parse(raw)))
        assertEquals(PhotoCraftSelectionContext(false), photoCraftSelectionContext(parse(raw.replace("\"hasSelection\":true", "\"hasSelection\":false"))))
        listOf(raw.replace("\"quickMask\":false", "\"quickMask\":true"),
            raw.replace("\"layerMaskView\":null", "\"layerMaskView\":{}"),
            raw.replace("\"compositeVisible\":true", "\"compositeVisible\":false"),
            raw.replace("\"kind\":\"composite\"", "\"kind\":\"mask\""),
            raw.replace("\"hasSelection\":true,", ""))
            .forEach { assertNull(photoCraftSelectionContext(parse(it))) }
    }

    @Test
    fun actionsRespectSelectionAvailabilityAndDraftIsolation() {
        val state = CraftWorkspaceState(photoSelectionContext = PhotoCraftSelectionContext(true),
            tools = listOf(tool("select.all"), tool("select.deselect")))
        assertTrue(photoSelectionActionAllowed(state, "select.all"))
        assertTrue(photoSelectionActionAllowed(state, "select.deselect"))
        assertFalse(photoSelectionActionAllowed(state.copy(photoSelectionContext = PhotoCraftSelectionContext(false)), "select.deselect"))
        assertFalse(photoSelectionActionAllowed(state.copy(draftCount = 1), "select.all"))
        assertFalse(photoSelectionActionAllowed(state.copy(previewBusy = true), "select.all"))
        assertFalse(photoSelectionActionAllowed(state.copy(canvasGeometryStable = false), "select.all"))
        assertFalse(photoSelectionActionAllowed(state.copy(tools = listOf(tool("select.all", previewable = false))), "select.all"))
        assertFalse(photoSelectionActionAllowed(state, "select.inverse"))
    }
}

package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals

class CraftToolChooserModelTest {
    private fun tool(id: String, enabled: Boolean = true, path: String = "Filter / Blur") =
        CraftTool(id, "Tool $id", "Filter", path, "{}", enabled, null, true)

    @Test
    fun selectedAndEditedToolsAreVisibleBeforeTheRemainingRegistry() {
        val tools = (1..20).map { tool("filter.$it") }
        val shown = craftCuratedTools(tools, "filter.19", setOf("filter.18", "filter.19"))
        assertEquals(listOf("filter.19", "filter.18"), shown.take(2).map { it.id })
        assertEquals(9, shown.size)
        assertEquals(9, shown.map { it.id }.distinct().size)
    }

    @Test
    fun disabledEditedToolIsStillVisibleAndAvailabilityIsNotChanged() {
        val tools = listOf(tool("available"), tool("staged", enabled = false))
        val shown = craftCuratedTools(tools, null, setOf("staged"))
        assertEquals(listOf("staged", "available"), shown.map { it.id })
        assertEquals(false, shown.first().enabled)
        assertEquals(emptyList(), craftCuratedTools(tools, null, emptySet(), 0))
    }

    @Test
    fun editedFilterAndSearchComposeWithoutLosingTheOriginalOrder() {
        val blur = tool("blur", path = "Filter / Blur")
        val sharpen = tool("sharpen", path = "Filter / Sharpen")
        val other = tool("other", path = "Filter / Blur")
        val tools = listOf(blur, sharpen, other)
        assertEquals(
            listOf("blur"),
            craftPickerTools(tools, "Blur", "  BLUR ", setOf("blur", "sharpen"), true)
                .map { it.id },
        )
        assertEquals(
            listOf("blur", "sharpen", "other"),
            craftPickerTools(tools, null, "", emptySet(), false).map { it.id },
        )
        assertEquals(emptyList(), craftPickerTools(tools, null, "", emptySet(), true))
    }

    @Test
    fun missingPathUsesTheOriginalCategoryForGrouping() {
        val tool = tool("exposure", path = "")
        assertEquals("Filter", craftToolGroup(tool))
        assertEquals(listOf(tool), craftPickerTools(listOf(tool), "Filter", "", emptySet(), false))
    }
}

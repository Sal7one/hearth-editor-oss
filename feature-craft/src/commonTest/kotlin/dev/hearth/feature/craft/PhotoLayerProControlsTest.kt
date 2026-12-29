package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PhotoLayerProControlsTest {
    private val pixelLayer = CraftLayer(id = "1", name = "Hero Cutout", type = "Pixel")
    private val rasterLayer = CraftLayer(id = "2", name = "Painted Sky", type = "Raster")
    private val shapeLayer = CraftLayer(id = "3", name = "Badge Pill", type = "Shape")
    private val typeLayer = CraftLayer(id = "4", name = "Arabic Headline", type = "Type")
    private val textAliasLayer = CraftLayer(id = "5", name = "Subtitle Copy", type = "Text")
    private val smartLayer = CraftLayer(id = "6", name = "SVG Logo", type = "Smart Object")
    private val adjustmentLayer = CraftLayer(id = "7", name = "Warm Curves", type = "Adjustment")
    private val groupLayer = CraftLayer(id = "8", name = "Foreground Group", type = "Group")
    private val fillLayer = CraftLayer(id = "9", name = "Backdrop Fill", type = "Fill")

    private val mixedStack = listOf(
        pixelLayer,
        rasterLayer,
        shapeLayer,
        typeLayer,
        textAliasLayer,
        smartLayer,
        adjustmentLayer,
        groupLayer,
        fillLayer,
    )

    @Test fun `every PhotoLayerTypeFilter variant matches only its layer kinds`() {
        assertEquals(
            mixedStack.map { it.id },
            filterVisiblePhotoLayers(mixedStack, PhotoLayerTypeFilter.ALL, "").map { it.id },
        )
        assertEquals(
            listOf("1", "2"),
            filterVisiblePhotoLayers(mixedStack, PhotoLayerTypeFilter.PIXEL, "").map { it.id },
        )
        assertEquals(
            listOf("3"),
            filterVisiblePhotoLayers(mixedStack, PhotoLayerTypeFilter.SHAPE, "").map { it.id },
        )
        assertEquals(
            listOf("4", "5"),
            filterVisiblePhotoLayers(mixedStack, PhotoLayerTypeFilter.TEXT, "").map { it.id },
        )
        assertEquals(
            listOf("6"),
            filterVisiblePhotoLayers(mixedStack, PhotoLayerTypeFilter.SMART, "").map { it.id },
        )
        assertEquals(
            listOf("7"),
            filterVisiblePhotoLayers(mixedStack, PhotoLayerTypeFilter.ADJUSTMENT, "").map { it.id },
        )
        assertEquals(
            listOf("8"),
            filterVisiblePhotoLayers(mixedStack, PhotoLayerTypeFilter.GROUP, "").map { it.id },
        )
    }

    @Test fun `type matching handles case variations and SmartObject alias`() {
        assertTrue(matchesPhotoLayerFilter(CraftLayer("10", "A", "pixel"), PhotoLayerTypeFilter.PIXEL, ""))
        assertTrue(matchesPhotoLayerFilter(CraftLayer("11", "B", " RASTER "), PhotoLayerTypeFilter.PIXEL, ""))
        assertTrue(matchesPhotoLayerFilter(CraftLayer("12", "C", "shape"), PhotoLayerTypeFilter.SHAPE, ""))
        assertTrue(matchesPhotoLayerFilter(CraftLayer("13", "D", "TYPE"), PhotoLayerTypeFilter.TEXT, ""))
        assertTrue(matchesPhotoLayerFilter(CraftLayer("14", "E", "SmartObject"), PhotoLayerTypeFilter.SMART, ""))
        assertTrue(matchesPhotoLayerFilter(CraftLayer("15", "F", "smart"), PhotoLayerTypeFilter.SMART, ""))
        assertTrue(matchesPhotoLayerFilter(CraftLayer("16", "G", "adjustment"), PhotoLayerTypeFilter.ADJUSTMENT, ""))
        assertTrue(matchesPhotoLayerFilter(CraftLayer("17", "H", "group"), PhotoLayerTypeFilter.GROUP, ""))
        assertFalse(matchesPhotoLayerFilter(fillLayer, PhotoLayerTypeFilter.PIXEL, ""))
        assertFalse(matchesPhotoLayerFilter(fillLayer, PhotoLayerTypeFilter.ADJUSTMENT, ""))
    }

    @Test fun `search query is case-insensitive, trimmed, and combines with type filter`() {
        assertTrue(matchesPhotoLayerFilter(pixelLayer, PhotoLayerTypeFilter.ALL, "hero"))
        assertTrue(matchesPhotoLayerFilter(pixelLayer, PhotoLayerTypeFilter.ALL, "  CUTOUT  "))
        assertFalse(matchesPhotoLayerFilter(pixelLayer, PhotoLayerTypeFilter.ALL, "badge"))
        // Search query matches layer name, not blend mode or label metadata
        assertFalse(matchesPhotoLayerFilter(pixelLayer, PhotoLayerTypeFilter.ALL, "normal"))

        // Combined query + type filter
        val multiNamed = listOf(
            CraftLayer("20", "Card Shadow", "Pixel"),
            CraftLayer("21", "Card Frame", "Shape"),
            CraftLayer("22", "Card Title", "Type"),
            CraftLayer("23", "Other Frame", "Shape"),
        )
        assertEquals(
            listOf("20", "21", "22"),
            filterVisiblePhotoLayers(multiNamed, PhotoLayerTypeFilter.ALL, "CARD").map { it.id },
        )
        assertEquals(
            listOf("21"),
            filterVisiblePhotoLayers(multiNamed, PhotoLayerTypeFilter.SHAPE, "card").map { it.id },
        )
        assertEquals(
            emptyList(),
            filterVisiblePhotoLayers(multiNamed, PhotoLayerTypeFilter.SMART, "card"),
        )
        // Whitespace-only query acts as empty query
        assertEquals(
            listOf("21", "23"),
            filterVisiblePhotoLayers(multiNamed, PhotoLayerTypeFilter.SHAPE, "   ").map { it.id },
        )
    }

    @Test fun `computePhotoLayerStackStats tallies visible, hidden, groups, and locked layers`() {
        assertEquals(
            PhotoLayerStackStats(total = 0, visible = 0, hidden = 0, groups = 0, locked = 0),
            computePhotoLayerStackStats(emptyList()),
        )

        val complexStack = listOf(
            CraftLayer("1", "UI Group", "Group", visible = true, locked = false),
            CraftLayer("2", "Headline", "Type", depth = 1, visible = true, locked = true),
            CraftLayer("3", "Badge", "Shape", depth = 1, visible = false, positionLocked = true),
            CraftLayer("4", "FX Group", "Group", visible = false, locked = false),
            CraftLayer("5", "Warmth", "Adjustment", depth = 1, visible = false, locked = false),
            CraftLayer("6", "SVG Crest", "Smart Object", visible = true, locked = false),
            CraftLayer("7", "Background", "Pixel", visible = true, isBackground = true),
        )
        val stats = computePhotoLayerStackStats(complexStack)
        assertEquals(7, stats.total)
        assertEquals(4, stats.visible)
        assertEquals(3, stats.hidden)
        assertEquals(2, stats.groups)
        assertEquals(3, stats.locked)
        assertEquals(stats.total, stats.visible + stats.hidden)
    }

    @Test fun `resolvePhotoLayerProQuickChips respects enabledCmds and active layer kind`() {
        val allCmds = setOf(
            PHOTO_CMD_CONVERT_TO_SMART_OBJECT,
            PHOTO_CMD_SMART_OBJECT_TO_LAYERS,
            PHOTO_CMD_LOCK_LAYERS,
            PHOTO_CMD_GROUP_LAYERS,
            PHOTO_CMD_UNGROUP_LAYERS,
            PHOTO_CMD_LAYER_VIA_COPY,
            PHOTO_CMD_IMAGE_REVEAL_ALL,
        )

        // Empty enabledCmds yields no chips
        assertTrue(resolvePhotoLayerProQuickChips(pixelLayer, emptySet(), hasSelection = true).isEmpty())

        // Null activeLayer still exposes document-level Reveal All when enabled, and hides layer-scoped chips
        assertEquals(
            listOf(PHOTO_CMD_IMAGE_REVEAL_ALL),
            resolvePhotoLayerProQuickChips(null, allCmds, hasSelection = true).map { it.commandId },
        )

        // Regular unlocked Pixel layer without selection: Smart Object, Lock, Group, Reveal All
        val pixelChips = resolvePhotoLayerProQuickChips(pixelLayer, allCmds, hasSelection = false)
        assertEquals(
            listOf(
                PHOTO_CMD_CONVERT_TO_SMART_OBJECT,
                PHOTO_CMD_LOCK_LAYERS,
                PHOTO_CMD_GROUP_LAYERS,
                PHOTO_CMD_IMAGE_REVEAL_ALL,
            ),
            pixelChips.map { it.commandId },
        )
        assertFalse(pixelChips.first { it.commandId == PHOTO_CMD_LOCK_LAYERS }.selected)
        assertEquals("Lock Layer", pixelChips.first { it.commandId == PHOTO_CMD_LOCK_LAYERS }.labelEn)

        // Active selection enables Layer via Copy chip
        val pixelWithSelection = resolvePhotoLayerProQuickChips(pixelLayer, allCmds, hasSelection = true)
        assertTrue(pixelWithSelection.any { it.commandId == PHOTO_CMD_LAYER_VIA_COPY })

        // Already a Smart Object: offers Unpack Smart instead of Convert to Smart Object
        val smartChips = resolvePhotoLayerProQuickChips(smartLayer, allCmds)
        assertFalse(smartChips.any { it.commandId == PHOTO_CMD_CONVERT_TO_SMART_OBJECT })
        assertTrue(smartChips.any { it.commandId == PHOTO_CMD_SMART_OBJECT_TO_LAYERS })

        // Locked Group layer: offers Unlock (selected=true) and Ungroup (not Group)
        val lockedGroup = groupLayer.copy(locked = true)
        val groupChips = resolvePhotoLayerProQuickChips(lockedGroup, allCmds)
        val lockChip = groupChips.first { it.commandId == PHOTO_CMD_LOCK_LAYERS }
        assertTrue(lockChip.selected)
        assertEquals("Unlock Layer", lockChip.labelEn)
        assertTrue(groupChips.any { it.commandId == PHOTO_CMD_UNGROUP_LAYERS })
        assertFalse(groupChips.any { it.commandId == PHOTO_CMD_GROUP_LAYERS })

        // Background layer hides Lock & Group (CraftLayersPanel shows Unlock BG instead)
        val bgLayer = CraftLayer("0", "Background", "Pixel", locked = true, isBackground = true)
        val bgChips = resolvePhotoLayerProQuickChips(bgLayer, allCmds)
        assertFalse(bgChips.any { it.commandId == PHOTO_CMD_LOCK_LAYERS })
        assertFalse(bgChips.any { it.commandId == PHOTO_CMD_GROUP_LAYERS })
        assertTrue(bgChips.any { it.commandId == PHOTO_CMD_CONVERT_TO_SMART_OBJECT })
        assertTrue(bgChips.any { it.commandId == PHOTO_CMD_IMAGE_REVEAL_ALL })

        // Dispatch mapping matches CraftViewModel routing (LayerCommand for image.revealAll, Run for others)
        assertEquals(
            CraftAction.LayerCommand(PHOTO_CMD_IMAGE_REVEAL_ALL, "{}"),
            buildPhotoLayerProAction(pixelChips.first { it.commandId == PHOTO_CMD_IMAGE_REVEAL_ALL }),
        )
        assertEquals(
            CraftAction.Run(PHOTO_CMD_CONVERT_TO_SMART_OBJECT),
            buildPhotoLayerProAction(pixelChips.first { it.commandId == PHOTO_CMD_CONVERT_TO_SMART_OBJECT }),
        )
        assertEquals(
            CraftAction.Run(PHOTO_CMD_LOCK_LAYERS),
            buildPhotoLayerProAction(pixelChips.first { it.commandId == PHOTO_CMD_LOCK_LAYERS }),
        )
    }

    @Test fun searchIncludesNestedLayersThenRestoresCollapsedStack() {
        val layers = listOf(
            groupLayer.copy(expanded = false),
            groupLayer.copy(id = "10", depth = 1, expanded = false),
            typeLayer.copy(depth = 2, selected = true, visible = false),
            pixelLayer.copy(depth = 1),
            shapeLayer,
        )
        fun rows(kind: PhotoLayerTypeFilter, query: String) =
            filterVisiblePhotoLayers(layers, kind, query).map { it.id }
        assertEquals(listOf("8", "3"), rows(PhotoLayerTypeFilter.ALL, ""))
        assertEquals(listOf("4"), rows(PhotoLayerTypeFilter.ALL, " headline "))
        assertEquals(listOf("4"), rows(PhotoLayerTypeFilter.TEXT, ""))
        assertEquals(listOf("8", "3"), rows(PhotoLayerTypeFilter.ALL, "   "))
        assertTrue(layers[2].selected)
        assertFalse(layers[0].expanded)
    }

    @Test fun countsTrackTheQueryAcrossKindsIncludingCollapsedChildren() {
        val layers = listOf(groupLayer.copy(expanded = false), typeLayer.copy(depth = 1), textAliasLayer, pixelLayer)
        val query = " HEADLINE "
        val counts = photoLayerFilterCounts(layers, query)
        assertEquals(1, counts[PhotoLayerTypeFilter.TEXT])
        assertEquals(0, counts[PhotoLayerTypeFilter.PIXEL])
        for (kind in PhotoLayerTypeFilter.entries) {
            assertEquals(filterVisiblePhotoLayers(layers, kind, query).size, counts[kind])
        }
    }
}

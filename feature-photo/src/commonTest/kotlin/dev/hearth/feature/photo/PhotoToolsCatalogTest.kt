package dev.hearth.feature.photo

import dev.hearth.core.model.AppLanguage
import dev.hearth.editor.core.PhotoFilterKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhotoToolsCatalogTest {
    @Test
    fun searchMatchesIntentWordsInAnyOrderWithoutInventingAFeature() {
        assertEquals(listOf("crop"), ids("half crop"))
        assertEquals(listOf("black-and-white"), ids("  WHITE & bLaCk  "))
        assertEquals(listOf("export"), ids("remove GPS"))
        assertEquals(listOf("export"), ids("WEBP quality"))
        assertEquals(listOf("crop"), ids("rotate flip"))
        assertEquals(emptyList(), ids("straighten"))
        assertEquals(emptyList(), ids("tilt degrees"))
        assertEquals(emptyList(), ids("OCR scan text"))
    }

    @Test
    fun translatedSearchSupportsArabicVariantsAndEnglishFallback() {
        assertEquals(listOf("black-and-white"), ids("أَسْوَد", AppLanguage.AR))
        assertEquals(listOf("exposure"), ids("سُطُوع", AppLanguage.AR))
        assertEquals(listOf("exposure"), ids("Exposure", AppLanguage.AR))
        assertEquals(listOf("compare"), ids("测量 距离", AppLanguage.ZH))
        assertEquals(listOf("export"), ids("PNG", AppLanguage.ZH))
    }

    @Test
    fun categoryAndSearchIntersectAndUnavailableVideoDoesNotAppear() {
        val geometry = photoToolsMatching("", AppLanguage.EN, false, PhotoToolCategory.GEOMETRY)
        assertEquals(listOf("crop", "resize"), geometry.map { it.id })
        assertEquals(
            emptyList(),
            photoToolsMatching("PNG", AppLanguage.EN, false, PhotoToolCategory.GEOMETRY),
        )
        assertTrue(photoToolsMatching("timeline", AppLanguage.EN, false).isEmpty())
        assertEquals(listOf("use-in-video"), ids("timeline", videoAvailable = true))
    }

    @Test
    fun busyOrUnfinishedDraftRefusesEvenAPreviouslyRenderedSelection() {
        for (entry in PHOTO_TOOLS_CATALOG) {
            assertNull(photoToolSelection(entry.id, true, false, true))
            assertNull(photoToolSelection(entry.id, false, true, true))
        }
        assertNull(photoToolSelection("use-in-video", false, false, false))
        assertNull(photoToolSelection("invented-tool", false, false, true))
    }

    @Test
    fun adjustmentDestinationsStartAtZeroWithoutSavingOrPreviewingAnEffect() {
        val clean = PhotoAdjustmentDraft("project", "revision")
        val selectedKinds = PHOTO_TOOLS_CATALOG.mapNotNull { entry ->
            (photoToolSelection(entry.id, false, false, false) as? PhotoToolDestination.Adjustment)
                ?.kind
        }
        assertEquals(BASE_ADJUST_KINDS.toSet(), selectedKinds.toSet())
        assertEquals(selectedKinds.size, selectedKinds.toSet().size)
        assertFalse(PhotoFilterKind.GRAYSCALE in selectedKinds)
        selectedKinds.forEach { kind ->
            val selected = clean.select(kind)
            assertEquals(kind, selected.kind)
            assertFalse(selected.dirty)
            assertNull(selected.edit)
            assertEquals(0, selected.amount)
            assertTrue(selected.belongsTo("project", "revision"))
        }
        assertEquals(
            PhotoToolDestination.ColorFilter,
            photoToolSelection("black-and-white", false, false, false),
        )
    }

    @Test
    fun everyPageSelectionResolvesToAnExistingOwnedRoute() {
        val destinations = PHOTO_TOOLS_CATALOG.mapNotNull {
            (photoToolSelection(it.id, false, false, true) as? PhotoToolDestination.Page)?.page
        }
        assertEquals(
            setOf(
                PhotoPage.CROP,
                PhotoPage.LAYERS,
                PhotoPage.COMPARE,
                PhotoPage.EXPORT,
                PhotoPage.USE_IN_VIDEO,
            ),
            destinations.toSet(),
        )
        assertEquals(PhotoToolDestination.Resize, photoToolSelection("resize", false, false, false))
        assertNotNull(photoToolSelection("compare", false, false, false))
    }

    private fun ids(
        query: String,
        language: AppLanguage = AppLanguage.EN,
        videoAvailable: Boolean = false,
    ): List<String> = photoToolsMatching(query, language, videoAvailable).map { it.id }
}

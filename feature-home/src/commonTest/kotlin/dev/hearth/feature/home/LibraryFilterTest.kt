package dev.hearth.feature.home

import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.MediaProjectKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LibraryFilterTest {
    private val projects =
        listOf(
            HomeProject("new-photo", "Market.JPG", MediaProjectKind.PHOTO, ""),
            HomeProject("video", "Market walk", MediaProjectKind.VIDEO, ""),
            HomeProject("arabic", "سوق الجمعة", MediaProjectKind.PHOTO, ""),
            HomeProject("chinese", "周末市场", MediaProjectKind.VIDEO, ""),
        )

    @Test
    fun queryAndMediaTypeIntersectWithoutReorderingOrChangingRecords() {
        assertEquals(listOf(projects[0]), LibraryFilter.PHOTOS.apply(projects, "  MARKET  "))
        assertEquals(listOf(projects[1]), LibraryFilter.VIDEOS.apply(projects, "market"))
        assertEquals(listOf(projects[0], projects[1]), LibraryFilter.ALL.apply(projects, "market"))
        assertEquals(projects, LibraryFilter.ALL.apply(projects, " \t "))
    }

    @Test
    fun searchPreservesUnicodeProjectNames() {
        assertEquals(listOf(projects[2]), LibraryFilter.ALL.apply(projects, "الجمعة"))
        assertEquals(listOf(projects[3]), LibraryFilter.ALL.apply(projects, "市场"))
        assertEquals(emptyList(), LibraryFilter.PHOTOS.apply(projects, "市场"))
        assertEquals(emptyList(), LibraryFilter.ALL.apply(projects, "missing"))
    }

    @Test
    fun savedFilterRestoresByNameWithSafeFallback() {
        LibraryFilter.entries.forEach { assertEquals(it, LibraryFilter.restore(it.name)) }
        assertEquals(LibraryFilter.ALL, LibraryFilter.restore("removed-filter"))
        assertEquals(LibraryFilter.ALL, LibraryFilter.restore(""))
    }

    @Test
    fun localizedCountsHandleArabicDualAndEnglishSingular() {
        assertEquals("1 project needs attention", HomeCopy.forLanguage(AppLanguage.EN).attention(1))
        assertEquals(
            "مشروعان يحتاجان إلى مراجعة",
            HomeCopy.forLanguage(AppLanguage.AR).attention(2),
        )
        assertEquals("٣ مشاريع", HomeCopy.forLanguage(AppLanguage.AR).projectCount(3))
        assertEquals("12 个项目", HomeCopy.forLanguage(AppLanguage.ZH).projectCount(12))
    }

    @Test
    fun savedDocumentDetailsUseLocaleAndKeepArabicMediaTimeLtr() {
        assertEquals("1 edit · saved", HomeProjectDetails.photo(1, AppLanguage.EN))
        assertEquals("تعديلان · محفوظ", HomeProjectDetails.photo(2, AppLanguage.AR))
        assertEquals("0 项修改 · 已保存", HomeProjectDetails.photo(0, AppLanguage.ZH))
        assertEquals(
            "\u20661:12\u2069 · محفوظ",
            HomeProjectDetails.video(72_000_000, AppLanguage.AR),
        )
    }

    @Test
    fun invalidDocumentCountsAreNotPresentedAsSavedValues() {
        assertFailsWith<IllegalArgumentException> { HomeProjectDetails.photo(-1, AppLanguage.EN) }
        assertFailsWith<IllegalArgumentException> { HomeProjectDetails.video(-1, AppLanguage.EN) }
    }
}

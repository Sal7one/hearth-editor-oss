package com.sal7one.heartheditor

import dev.hearth.core.model.AppLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JobsRepositoryStatusTest {
    @Test
    fun startupWithoutRepositoryShowsLoadingInsteadOfEmptyHistory() {
        val state = jobsRepositoryStatus(false, null, AppLanguage.EN)
        assertTrue(state.loading)
        assertNull(state.error)
        assertFalse(state.canRetryLoad)
    }

    @Test
    fun unavailableRepositoryShowsErrorInsteadOfInfiniteLoading() {
        val state = jobsRepositoryStatus(false, "SQLite open failed", AppLanguage.EN)
        assertFalse(state.loading)
        assertNotNull(state.error)
        assertTrue(state.error!!.contains("library did not open"))
        assertTrue(state.error!!.contains("SQLite open failed"))
        assertTrue(state.canRetryLoad)
    }

    @Test
    fun availableRepositoryShowsRealHistoryEvenDuringSeparateProjectLoad() {
        assertEquals(
            JobsRepositoryStatus(false, null, false),
            jobsRepositoryStatus(true, "stale error", AppLanguage.EN),
        )
    }

    @Test
    fun unavailableRepositoryErrorIsLocalized() {
        val arabic = jobsRepositoryStatus(false, "IO failure", AppLanguage.AR).error
        val chinese = jobsRepositoryStatus(false, "IO failure", AppLanguage.ZH).error
        assertTrue(arabic!!.contains("المكتبة"))
        assertTrue(chinese!!.contains("媒体库"))
        assertTrue(arabic.contains("IO failure"))
        assertTrue(chinese.contains("IO failure"))
    }
}

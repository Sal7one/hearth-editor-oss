package com.sal7one.heartheditor

import org.junit.Assert.*
import org.junit.Test

class CraftTraceStorageLimitTest {
    @Test fun rejectsOverflowAndKeepsExactLimitUsable() {
        val limit = CraftTraceStorageLimit.MAX_BYTES
        assertTrue(CraftTraceStorageLimit.canAppend(limit - 2, 2))
        assertFalse(CraftTraceStorageLimit.canAppend(limit - 2, 3))
        assertFalse(CraftTraceStorageLimit.canAppend(limit + 1, 0))
        assertFalse(CraftTraceStorageLimit.canAppend(Long.MAX_VALUE, Int.MAX_VALUE))
        assertFalse(CraftTraceStorageLimit.canAppend(-1, 1))
        assertFalse(CraftTraceStorageLimit.canAppend(0, -1))
    }
}

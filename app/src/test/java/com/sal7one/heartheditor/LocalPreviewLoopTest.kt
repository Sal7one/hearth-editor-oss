package com.sal7one.heartheditor

import dev.hearth.core.ai.models.LocalPreviewVerdict
import dev.hearth.core.ai.models.LocalPreviewVerdict.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LocalPreviewLoopTest {
    private fun compare(vararg answers: LocalPreviewVerdict, manual: Boolean? = null) = runBlocking {
        val remaining = answers.iterator()
        val evaluations = mutableListOf<Pair<String, String>>()
        val result = reviewLocalRenders(
            "original", "proposal", CraftAssistantBackend.EMBEDDING_GEMMA, manual,
            variant = { if (it) "stronger" else "gentler" }, render = { it },
        ) { a, b -> evaluations += a to b; remaining.next() }
        assertFalse(remaining.hasNext())
        assertEquals("original" to "proposal", evaluations.first())
        result
    }

    @Test fun clearMatchStopsWithoutTryingAnotherEdit() {
        assertFalse(compare(AFTER).first.triedVariant)
    }

    @Test fun uncertaintyNeedsTwoWinsBeforeReplacingThePreview() {
        assertNull(compare(UNCERTAIN, AFTER, UNCERTAIN).second)
        assertEquals("stronger", compare(UNCERTAIN, AFTER, AFTER).second)
        assertEquals("gentler", compare(BEFORE, AFTER, AFTER).second)
    }

    @Test fun manualRetryStillRequiresImprovement() {
        assertNull(compare(AFTER, BEFORE, manual = true).second)
        assertEquals("gentler", compare(AFTER, AFTER, AFTER, manual = false).second)
    }
}

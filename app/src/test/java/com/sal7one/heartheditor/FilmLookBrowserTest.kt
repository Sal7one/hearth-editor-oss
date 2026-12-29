package com.sal7one.heartheditor

import dev.hearth.core.automation.*
import dev.hearth.feature.craft.CraftVideoGradeContext
import org.junit.Assert.*
import org.junit.Test

class FilmLookBrowserTest {
    private val target = FilmLookTarget("project", "private-session", "sequence",
        CraftVideoGradeContext("82", "1", "V1", 0, 100, listOf("lumetri")), 1, false)

    @Test fun rankingOffersOnlyTheEightLooksAndAnAbstention() {
        val request = filmLookRequest(target, "cold and blue", "request", false)
        assertEquals(9, request.candidates.size)
        assertEquals(CraftFilmLook.entries.map { it.wireId } + "keep_current", request.candidates.map { it.id })
        assertFalse(request.context.toString().contains(target.session))
        assertFalse(request.context.toString().contains("lumetri"))
        assertTrue(runCatching { filmLookRequest(target, "", "request", false) }.isFailure)
        assertTrue(filmLookRequest(target, "", "request", true).instruction.isNotBlank())
        assertTrue(runCatching { filmLookRequest(target, "a".repeat(161), "request", false) }.isFailure)
    }

    @Test fun rankingPreservesEveryAlternativeAndHonorsAbstention() {
        val answer = DecisionResult(requestId = "request", projectId = "project", baseRevision = "82",
            backend = DecisionBackendInfo("local", "a".repeat(40), "b".repeat(64), "cpu", "test"),
            scoreKind = "cosine_similarity", elapsedMs = 9,
            ranked = listOf(DecisionScore("keep_current", .8), DecisionScore("night", .7), DecisionScore("warm_film", .4)))
        assertNull(filmRanking(answer).pick)
        val result = filmRanking(answer.copy(selectedCandidateId = "night"))
        assertEquals(CraftFilmLook.NIGHT, result.pick)
        assertEquals(listOf(CraftFilmLook.NIGHT, CraftFilmLook.WARM_FILM), result.ordered.take(2))
        assertEquals(8, result.ordered.distinct().size)
    }
}

package com.sal7one.heartheditor

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class D3ModelOperationLimiterTest {
    @Test fun blockedCleanupDoesNotStopIndependentWorkAndNeverAdmitsUnboundedRetries() {
        val downloads = D3ModelOperationLimiter(2)
        val verification = D3ModelOperationLimiter(1)
        val entered = CountDownLatch(2)
        val release = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val first = pool.submit { downloads.run { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) } }
            // The first simulated provider remains blocked while a second obtains its own slot.
            val second = pool.submit { downloads.run { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) } }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            assertEquals("verified", verification.run { "verified" })
            var openedThirdSocket = false
            val failure = runCatching { downloads.run { openedThirdSocket = true } }.exceptionOrNull()
            assertTrue(failure is IllegalStateException)
            assertTrue(failure?.message.orEmpty().contains("still finishing"))
            assertFalse(openedThirdSocket)
            release.countDown()
            first.get(5, TimeUnit.SECONDS)
            second.get(5, TimeUnit.SECONDS)
            assertEquals("retry", downloads.run { "retry" })
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test fun throwingOperationReleasesOnlyItsOwnSlot() {
        val limiter = D3ModelOperationLimiter(1)
        assertTrue(runCatching { limiter.run { error("provider failure") } }.isFailure)
        assertEquals(42, limiter.run { 42 })
    }
}

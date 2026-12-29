package com.sal7one.heartheditor

import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class CraftProjectOwnershipTest {
    private fun path() = "/test/hearth/${UUID.randomUUID()}"

    @Test
    fun replacementWaitsForOldNativeTeardown() = runBlocking {
        val path = path()
        val old = CraftProjectOwnership.acquire(path)
        val teardownStarted = CompletableDeferred<Unit>()
        val finishTeardown = CompletableDeferred<Unit>()
        var stopped = false
        old.bindTeardown({ stopped = true }, {
            teardownStarted.complete(Unit)
            finishTeardown.await()
        })
        val retiring = old.retire()
        assertTrue(stopped)
        teardownStarted.await()
        val waiterStarted = CompletableDeferred<Unit>()
        val replacement = async {
            waiterStarted.complete(Unit)
            CraftProjectOwnership.acquire(path)
        }
        waiterStarted.await()
        assertFalse(replacement.isCompleted)
        finishTeardown.complete(Unit)
        withTimeout(5_000) { retiring.await() }
        val acquired = withTimeout(5_000) { replacement.await() }
        withTimeout(5_000) { acquired.retire().await() }
    }

    @Test
    fun cancellationOfWaiterDoesNotStrandOwnership() = runBlocking {
        val path = path()
        val current = CraftProjectOwnership.acquire(path)
        val started = CompletableDeferred<Unit>()
        val waiter = async { started.complete(Unit); CraftProjectOwnership.acquire(path) }
        started.await()
        waiter.cancelAndJoin()
        current.retire().await()
        val next = withTimeout(5_000) { CraftProjectOwnership.acquire(path) }
        next.retire().await()
    }

    @Test
    fun retirementIsIdempotentAndIndependentProjectsCanOpen() = runBlocking {
        val first = CraftProjectOwnership.acquire(path())
        val second = withTimeout(5_000) { CraftProjectOwnership.acquire(path()) }
        val retirement = first.retire()
        assertSame(retirement, first.retire())
        withTimeout(5_000) { retirement.await(); second.retire().await() }
    }

    @Test
    fun failedTeardownKeepsProjectUnavailable() = runBlocking {
        val path = path()
        val lease = CraftProjectOwnership.acquire(path)
        lease.bindTeardown({}, { error("Native disposal failed") })
        try { lease.retire().await(); fail("Expected failure") } catch (_: IllegalStateException) {}
        val started = CompletableDeferred<Unit>()
        val replacement = async { started.complete(Unit); CraftProjectOwnership.acquire(path) }
        started.await()
        assertFalse(replacement.isCompleted)
        replacement.cancelAndJoin()
    }
}

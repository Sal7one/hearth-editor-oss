package dev.hearth.craft

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class CraftSessionGateTest {
    @Test
    fun nestedOperationsAreReentrantAndForeignEnginesAreRejected() = runBlocking {
        val gate = CraftSessionGate {}
        val other = CraftSessionGate {}
        val result = gate.transaction {
            val a = gate.call { 10 }
            val b = gate.transaction { gate.call { 20 } }
            try {
                other.transaction { fail("Different-engine nesting should fail") }
            } catch (_: IllegalStateException) {}
            a + b
        }
        assertEquals(30, result)
        gate.closeAndAwait()
        other.closeAndAwait()
    }

    @Test
    fun exclusiveTransactionPreventsAnotherCallerFromEntering() = runBlocking {
        val gate = CraftSessionGate {}
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val waiting = CompletableDeferred<Unit>()
        val first = async {
            gate.transaction {
                entered.complete(Unit)
                release.await()
            }
        }
        entered.await()
        val second = async {
            waiting.complete(Unit)
            gate.call { 42 }
        }
        waiting.await()
        assertFalse(second.isCompleted)
        release.complete(Unit)
        withTimeout(5_000) { first.await(); assertEquals(42, second.await()) }
        gate.closeAndAwait()
    }

    @Test
    fun closeRejectsNewWorkAndWaitsForAnInFlightNativeCall() = runBlocking {
        val disposed = AtomicBoolean(false)
        val gate = CraftSessionGate { disposed.set(true) }
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val call = async {
            gate.call {
                entered.complete(Unit)
                release.await()
                42
            }
        }
        entered.await()
        gate.close()
        try {
            gate.call { fail("A closing session admitted new work") }
            fail("Expected a closed session")
        } catch (_: IllegalStateException) {}
        assertFalse(disposed.get())
        val closed = async { gate.closeAndAwait() }
        assertFalse(closed.isCompleted)
        release.countDown()
        withTimeout(5_000) { assertEquals(42, call.await()); closed.await() }
        assertTrue(disposed.get())
    }

    @Test
    fun escapedLeaseCannotTouchSessionAfterTransactionEnds() = runBlocking {
        val gate = CraftSessionGate {}
        val proceed = CompletableDeferred<Unit>()
        val independent = SupervisorJob()
        lateinit var escaped: kotlinx.coroutines.Deferred<Boolean>
        gate.transaction {
            val scope = CoroutineScope(currentCoroutineContext() + independent + Dispatchers.Default)
            escaped = scope.async {
                proceed.await()
                try { gate.call { true }; true } catch (_: IllegalStateException) { false }
            }
        }
        proceed.complete(Unit)
        assertFalse(withTimeout(5_000) { escaped.await() })
        independent.cancel()
        gate.closeAndAwait()
    }

    @Test
    fun transactionDrainsEscapedNativeCallBeforeReleasingOwnership() = runBlocking {
        val gate = CraftSessionGate {}
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val independent = SupervisorJob()
        val transaction = async {
            gate.transaction {
                val scope = CoroutineScope(currentCoroutineContext() + independent + Dispatchers.Default)
                scope.async {
                    gate.call {
                        entered.complete(Unit)
                        release.await()
                    }
                }
                entered.await()
            }
        }
        entered.await()
        val next = async { gate.call { 42 } }
        assertFalse(transaction.isCompleted)
        assertFalse(next.isCompleted)
        release.countDown()
        withTimeout(5_000) { transaction.await(); assertEquals(42, next.await()) }
        independent.cancel()
        gate.closeAndAwait()
    }

    @Test
    fun awaitingCloseInsideTransactionFailsWithoutClosingSession() = runBlocking {
        val gate = CraftSessionGate {}
        gate.transaction {
            try { gate.closeAndAwait(); fail("Expected rejection") } catch (_: IllegalStateException) {}
            assertEquals(7, gate.call { 7 })
        }
        gate.closeAndAwait()
    }
}

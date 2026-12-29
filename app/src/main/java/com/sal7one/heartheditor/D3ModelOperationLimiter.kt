package com.sal7one.heartheditor

import java.util.concurrent.Semaphore

internal class D3ModelOperationCapacityException :
    IllegalStateException("A previous model operation is still finishing; try again later.")

/**
 * Never wait behind an unresponsive provider. A slot remains held until its worker actually
 * returns, including stream cleanup; cancellation alone does not claim resources are closed.
 */
internal class D3ModelOperationLimiter(maxConcurrent: Int) {
    private val slots = Semaphore(maxConcurrent.also { require(it > 0) })

    fun <T> run(block: () -> T): T {
        if (!slots.tryAcquire()) throw D3ModelOperationCapacityException()
        try { return block() } finally { slots.release() }
    }
}

package com.sal7one.heartheditor

import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

/** Non-waiting process-local gate. It cannot exclude writers that do not participate. */
internal class LegacyWriterGate {
    private val monitor = Any()
    private var writers = 0
    private var exclusive = false

    fun beginWriter(): Closeable {
        synchronized(monitor) {
            check(!exclusive) { "The legacy project library is temporarily in use" }
            writers++
        }
        val closed = AtomicBoolean(false)
        return Closeable {
            if (closed.compareAndSet(false, true)) synchronized(monitor) {
                check(writers > 0)
                writers--
            }
        }
    }

    fun tryExclusive(): Closeable? {
        synchronized(monitor) {
            if (exclusive || writers != 0) return null
            exclusive = true
        }
        val closed = AtomicBoolean(false)
        return Closeable {
            if (closed.compareAndSet(false, true)) synchronized(monitor) { exclusive = false }
        }
    }
}

/**
 * Migration cannot acquire exclusive ownership yet: some legacy writer paths and external-writer
 * exclusion remain unproven. Instrumented writes behave exactly as before while this gate is off.
 */
internal object LegacyWriterOwnership {
    private const val COMPLETE_WRITER_COVERAGE_VERIFIED = false
    private val gate = LegacyWriterGate()

    fun beginWriter(): Closeable = gate.beginWriter()

    inline fun <T> withWriter(block: () -> T): T = beginWriter().use { block() }

    fun tryMigrationLease(): Closeable? =
        if (COMPLETE_WRITER_COVERAGE_VERIFIED) gate.tryExclusive() else null
}

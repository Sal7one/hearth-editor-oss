package com.sal7one.heartheditor

import dev.hearth.craft.CraftEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex

/** Process-wide ownership of a canonical project directory, including native session teardown. */
internal object CraftProjectOwnership {
    internal class Entry(val key: String) {
        val lock = Mutex()
        var references = 0 // Includes both active holders and suspended acquirers.
    }

    private val monitor = Any()
    private val entries = mutableMapOf<String, Entry>()
    private val retirementScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * [canonicalProjectDirectory] must be the same canonical absolute path for every VM and open
     * route. Call directly in the owning coroutine and store the returned lease before suspending.
     * Acquisition is cancellable and removes cancelled waiters from the registry.
     */
    suspend fun acquire(canonicalProjectDirectory: String): Lease {
        require(canonicalProjectDirectory.startsWith('/') && canonicalProjectDirectory.isNotBlank())
        val entry = synchronized(monitor) {
            entries.getOrPut(canonicalProjectDirectory) { Entry(canonicalProjectDirectory) }
                .also { it.references++ }
        }
        var locked = false
        try {
            entry.lock.lock()
            locked = true
            currentCoroutineContext().ensureActive()
            return Lease(entry)
        } catch (failure: Throwable) {
            if (locked) entry.lock.unlock()
            forget(entry)
            throw failure
        }
    }

    private fun forget(entry: Entry) {
        synchronized(monitor) {
            entry.references--
            check(entry.references >= 0)
            if (entry.references == 0) entries.remove(entry.key, entry)
        }
    }

    internal class Lease internal constructor(private val entry: Entry) {
        private val monitor = Any()
        private var stopAdmission: (() -> Unit)? = null
        private var awaitTeardown: (suspend () -> Unit)? = null
        private var retirement: Deferred<Unit>? = null

        /** Bind before exposing or opening the engine, with no suspension after construction. */
        fun bind(engine: CraftEngine) = bindTeardown(engine::close, engine::closeAndAwait)

        internal fun bindTeardown(stop: () -> Unit, await: suspend () -> Unit) {
            synchronized(monitor) {
                check(retirement == null && awaitTeardown == null) { "Project lease already bound or retiring" }
                stopAdmission = stop
                awaitTeardown = await
            }
        }

        /**
         * Reject new engine calls immediately and retire independently of the ViewModel lifecycle.
         * Repeated calls return the same completion. If teardown fails, ownership is retained.
         * An unbound lease can be retired when engine construction fails.
         */
        fun retire(): Deferred<Unit> = synchronized(monitor) {
            retirement?.let { return@synchronized it }
            try {
                stopAdmission?.invoke()
            } catch (failure: Throwable) {
                return@synchronized CompletableDeferred<Unit>().also {
                    it.completeExceptionally(failure)
                    retirement = it
                }
            }
            val await = awaitTeardown
            retirementScope.async {
                await?.invoke() // Failure deliberately keeps the project locked.
                entry.lock.unlock()
                forget(entry)
            }.also { retirement = it }
        }
    }
}

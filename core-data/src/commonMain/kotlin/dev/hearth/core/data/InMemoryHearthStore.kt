package dev.hearth.core.data

import kotlinx.coroutines.Dispatchers

/**
 * In-memory implementation uses exactly the same validation/state machine as the SQLite adapter.
 */
class InMemoryHearthStore : HearthStore {
    private val delegate = RepositoryStore(MemoryRecordStorage(), emptyList(), Dispatchers.Default)
    override val repositories: HearthRepositories
        get() = delegate.repositories

    override suspend fun close(): DataResult<Unit> = delegate.close()
}

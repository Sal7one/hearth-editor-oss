package dev.hearth.core.data

interface HearthStore {
    val repositories: HearthRepositories

    suspend fun close(): DataResult<Unit>
}

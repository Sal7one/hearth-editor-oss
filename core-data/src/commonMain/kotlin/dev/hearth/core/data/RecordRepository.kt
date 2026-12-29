package dev.hearth.core.data

import dev.hearth.core.model.*
import kotlinx.coroutines.flow.StateFlow

/**
 * Flows change only after storage commits. Removing an index never deletes document or media files.
 */
interface RecordRepository<T : IdentifiedRecord> {
    val records: StateFlow<List<T>>

    suspend fun get(id: String): DataResult<T>

    suspend fun upsert(record: T): DataResult<T>

    suspend fun delete(id: String): DataResult<Unit>
}

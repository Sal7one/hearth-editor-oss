package dev.hearth.core.data

internal interface RecordStorage {
    fun readAll(): List<StoredRecord>

    /** All mutations commit or none do. Expected payloads are checked in the same transaction. */
    fun apply(mutations: List<StorageMutation>)

    fun close()
}

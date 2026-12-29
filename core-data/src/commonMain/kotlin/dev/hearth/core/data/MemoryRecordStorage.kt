package dev.hearth.core.data

internal class MemoryRecordStorage : RecordStorage {
    private var rows = emptyMap<Pair<String, String>, StoredRecord>()

    override fun readAll(): List<StoredRecord> = rows.values.toList()

    override fun apply(mutations: List<StorageMutation>) {
        val next = rows.toMutableMap()
        for (mutation in mutations) when (mutation) {
            is StorageMutation.Put -> {
                val key = mutation.record.collection to mutation.record.id
                val old = next[key]
                if (
                    mutation.requireAbsent && old != null ||
                        mutation.expectedPayload != null && old?.payload != mutation.expectedPayload
                ) {
                    fail(DataErrorCode.CONFLICT, "Record changed before commit")
                }
                next[key] = mutation.record
            }
            is StorageMutation.Delete -> {
                val key = mutation.collection to mutation.id
                if (
                    mutation.expectedPayload != null &&
                        next[key]?.payload != mutation.expectedPayload
                ) {
                    fail(DataErrorCode.CONFLICT, "Record changed before deletion")
                }
                next.remove(key)
            }
        }
        rows = next
    }

    override fun close() = Unit
}

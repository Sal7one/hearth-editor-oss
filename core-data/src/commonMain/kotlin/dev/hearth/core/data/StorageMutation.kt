package dev.hearth.core.data

internal sealed interface StorageMutation {
    data class Put(
        val record: StoredRecord,
        val expectedPayload: String? = null,
        val requireAbsent: Boolean = false,
    ) : StorageMutation

    data class Delete(val collection: String, val id: String, val expectedPayload: String? = null) :
        StorageMutation
}

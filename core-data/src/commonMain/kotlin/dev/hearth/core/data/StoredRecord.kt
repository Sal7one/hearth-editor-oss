package dev.hearth.core.data

/**
 * Internal row format is versioned by the platform store, not the authoritative editor document.
 */
internal data class StoredRecord(val collection: String, val id: String, val payload: String)

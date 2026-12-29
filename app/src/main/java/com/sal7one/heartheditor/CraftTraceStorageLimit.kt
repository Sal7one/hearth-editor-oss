package com.sal7one.heartheditor

/** Bounded local trace storage; reaching the cap rejects further records without deleting data. */
internal object CraftTraceStorageLimit {
    const val MAX_BYTES: Long = 64L * 1024 * 1024

    fun canAppend(existingBytes: Long, additionalBytes: Int): Boolean =
        existingBytes in 0..MAX_BYTES && additionalBytes >= 0 &&
            additionalBytes.toLong() <= MAX_BYTES - existingBytes
}

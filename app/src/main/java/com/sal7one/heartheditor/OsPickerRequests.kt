package com.sal7one.heartheditor

/**
 * One bounded Activity Result request. No bitmap, native handle or provider bytes enter saved
 * state.
 */
internal enum class OsPickerKind {
    PHOTO_IMPORT,
    VIDEO_IMPORT,
    FILE_IMPORT,
    PROJECT_IMPORT,
    PHOTO_EXPORT,
    PROJECT_EXPORT,
    AUDIO_IMPORT,
    VIDEO_CLIP_IMPORT,
}

internal enum class OsPickerPhase {
    PREPARED,
    LAUNCHED,
    RETURNED,
}

internal data class OsPickerRequest(
    val id: String,
    val kind: OsPickerKind,
    val originGeneration: Long,
    val phase: OsPickerPhase = OsPickerPhase.PREPARED,
    val fileName: String = "",
    val resultUri: String = "",
    val originKey: String = "",
) {
    init {
        require(Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}").matches(id))
        require(originGeneration >= 0)
        require(fileName.length <= 256 && fileName.none(Char::isISOControl))
        require(resultUri.length <= 8192 && resultUri.none(Char::isISOControl))
        require(originKey.length <= 2048 && originKey.none(Char::isISOControl))
        require((phase == OsPickerPhase.RETURNED) == resultUri.isNotEmpty())
        require(phase != OsPickerPhase.RETURNED || resultUri.startsWith("content://"))
    }

    fun encode() =
        arrayListOf(
            id,
            kind.name,
            originGeneration.toString(),
            phase.name,
            fileName,
            resultUri,
            originKey,
        )

    fun matchesOrigin(currentGeneration: Long, currentOriginKey: String = originKey) =
        kind == OsPickerKind.PHOTO_EXPORT ||
            kind == OsPickerKind.PROJECT_EXPORT ||
            originGeneration == currentGeneration && originKey == currentOriginKey

    companion object {
        fun restore(value: List<String>?): OsPickerRequest? =
            runCatching {
                    require(value != null && value.size == 7)
                    OsPickerRequest(
                        value[0],
                        OsPickerKind.valueOf(value[1]),
                        value[2].toLong(),
                        OsPickerPhase.valueOf(value[3]),
                        value[4],
                        value[5],
                        value[6],
                    )
                }
                .getOrNull()
    }
}

/** Callback identity is request-specific, so an old delivery cannot consume a new request. */
internal class OsPickerRequests(initial: List<String>? = null) {
    var pending: OsPickerRequest? = OsPickerRequest.restore(initial)
        private set

    fun begin(request: OsPickerRequest): Boolean {
        if (pending != null || request.phase != OsPickerPhase.PREPARED) return false
        pending = request
        return true
    }

    fun launched(id: String): Boolean {
        val current = pending ?: return false
        if (current.id != id || current.phase != OsPickerPhase.PREPARED) return false
        pending = current.copy(phase = OsPickerPhase.LAUNCHED)
        return true
    }

    fun returned(id: String, uri: String): Boolean {
        val current = pending ?: return false
        if (current.id != id || current.phase != OsPickerPhase.LAUNCHED) return false
        pending = current.copy(phase = OsPickerPhase.RETURNED, resultUri = uri)
        return true
    }

    fun remove(id: String): OsPickerRequest? {
        val current = pending ?: return null
        if (current.id != id) return null
        pending = null
        return current
    }
}

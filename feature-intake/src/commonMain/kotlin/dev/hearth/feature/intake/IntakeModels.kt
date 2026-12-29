package dev.hearth.feature.intake

enum class IntakeMode {
    VIDEO_AUDIO,
    AUDIO,
    VIDEO,
}

/** Provider data is supplied by the application adapter; the UI never fabricates metadata. */
data class IntakeMedia(
    val title: String,
    val subtitle: String = "",
    val source: String = "",
    val detail: String = "",
)

data class IntakeFormat(
    val id: String,
    val title: String,
    val detail: String,
    val estimatedSize: String? = null,
    val mode: IntakeMode = IntakeMode.VIDEO_AUDIO,
    val warning: String? = null,
)

internal fun isWebUrl(value: String): Boolean {
    val trimmed = value.trim()
    val authority =
        when {
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed.drop(8)
                trimmed.startsWith("http://", ignoreCase = true) -> trimmed.drop(7)
                else -> return false
            }
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
    return authority.isNotBlank() && trimmed.none { it.isWhitespace() || it.isISOControl() }
}

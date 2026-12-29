package dev.hearth.core.common

object RelativeAssetPath {
    fun isSafe(value: String): Boolean =
        value.isNotBlank() &&
            !value.startsWith('/') &&
            ':' !in value &&
            '\\' !in value &&
            value.split('/').none { it.isBlank() || it == "." || it == ".." }
}

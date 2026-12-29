package dev.hearth.core.model

internal fun requireId(value: String) {
    require(value.isNotBlank() && value.length <= 128 && '\u0000' !in value) { "Invalid record ID" }
}

internal fun requireRelativePath(value: String) {
    require(
        value.isNotBlank() &&
            !value.startsWith('/') &&
            ':' !in value &&
            '\\' !in value &&
            '\u0000' !in value &&
            value.split('/').none { it.isEmpty() || it == "." || it == ".." }
    ) {
        "Expected a relative local path"
    }
}

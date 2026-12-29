package dev.hearth.feature.workflows

/** Preserve microsecond precision without rounding long timestamps through floating point. */
internal fun formatWorkflowTime(microseconds: Long): String {
    require(microseconds >= 0)
    val whole = microseconds / 1_000_000
    val fraction = (microseconds % 1_000_000).toString().padStart(6, '0').trimEnd('0')
    return if (fraction.isEmpty()) whole.toString() else "$whole.$fraction"
}

/** Keep times, sizes and identifiers readable inside an RTL sentence without mirroring them. */
internal fun isolateStudioValue(value: String): String = "\u2066$value\u2069"

internal fun validStudioName(value: String): Boolean =
    value.trim().let { it.isNotEmpty() && it.length <= 1024 }

internal fun templateDimension(value: String): Int? = value.toIntOrNull()?.takeIf { it in 1..32768 }

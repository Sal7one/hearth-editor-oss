package dev.hearth.core.common

/** UI formatting only; editor time remains signed integer microseconds. */
object MediaTime {
    fun clock(microseconds: Long, hundredths: Boolean = false): String {
        val safe = microseconds.coerceAtLeast(0)
        val seconds = safe / 1_000_000
        val minutes = seconds / 60
        val base = "$minutes:${(seconds % 60).toString().padStart(2, '0')}"
        return if (hundredths) "$base.${((safe % 1_000_000) / 10_000).toString().padStart(2, '0')}"
        else base
    }

    fun seconds(text: String): Long? {
        if (!Regex("[0-9]+(?:\\.[0-9]{1,6})?").matches(text.trim())) return null
        val parts = text.trim().split('.')
        val whole = parts[0].toLongOrNull() ?: return null
        if (whole > Long.MAX_VALUE / 1_000_000) return null
        val fraction = parts.getOrNull(1)?.padEnd(6, '0')?.toLong() ?: 0
        val base = whole * 1_000_000
        return if (base > Long.MAX_VALUE - fraction) null else base + fraction
    }
}

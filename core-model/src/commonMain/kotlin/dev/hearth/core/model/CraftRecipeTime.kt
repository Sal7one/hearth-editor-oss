package dev.hearth.core.model

/** FilmCraft time entry. Twelve decimal places can represent each native tick when rounded back. */
object CraftRecipeTime {
    const val TICKS_PER_SECOND = 254_016_000_000L
    const val MAX_TICKS = 86_400L * TICKS_PER_SECOND

    // Reduce 254016000000 / 10^12 before multiplying the fractional digits.
    private const val FRACTION_MULTIPLIER = 15_876L
    private const val FRACTION_DIVISOR = 62_500L
    private const val FRACTION_DIGITS = 12

    fun parseSeconds(value: String): Long? {
        if (value.length > 24) return null
        val normalized = buildString {
            value.trim().forEach { char ->
                append(
                    if (char == ',' || char == '٫') '.'
                    else char.digitToIntOrNull()?.digitToChar() ?: char
                )
            }
        }
        val pieces = normalized.split('.', limit = 3)
        val whole = pieces.first().ifEmpty { "0" }
        val fraction = pieces.getOrNull(1).orEmpty()
        if (
            normalized.isEmpty() ||
                normalized == "." ||
                pieces.size > 2 ||
                whole.any { it !in '0'..'9' } ||
                fraction.any { it !in '0'..'9' } ||
                fraction.length > FRACTION_DIGITS
        )
            return null
        val seconds = whole.toLongOrNull()?.takeIf { it <= 86_400L } ?: return null
        val fractionalTicks =
            (fraction.padEnd(FRACTION_DIGITS, '0').toLong() * FRACTION_MULTIPLIER +
                FRACTION_DIVISOR / 2) / FRACTION_DIVISOR
        return (seconds * TICKS_PER_SECOND + fractionalTicks).takeIf { it <= MAX_TICKS }
    }

    fun formatSeconds(ticks: Long): String {
        require(ticks in 0..MAX_TICKS)
        val seconds = ticks / TICKS_PER_SECOND
        var remainder = ticks % TICKS_PER_SECOND
        if (remainder == 0L) return seconds.toString()
        val fraction =
            buildString {
                    repeat(FRACTION_DIGITS) {
                        remainder *= 10
                        append(remainder / TICKS_PER_SECOND)
                        remainder %= TICKS_PER_SECOND
                    }
                }
                .trimEnd('0')
        return "$seconds.$fraction"
    }
}

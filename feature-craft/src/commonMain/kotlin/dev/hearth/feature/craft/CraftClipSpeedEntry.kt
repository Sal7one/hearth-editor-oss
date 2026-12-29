package dev.hearth.feature.craft

import kotlin.math.roundToLong

internal enum class SpeedEntry { PERCENT, FRAMES }

internal fun speedEntryLabel(percent: Float): String {
    val hundredths = (percent * 100.0).roundToLong()
    return "${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')}".trimEnd('0').trimEnd('.')
}

/** The end is exclusive. A partial final frame still occupies one picture on the timeline. */
internal fun CraftVideoSpeedImpact.frameCount(frame: Long): Long = (proposedDuration - 1) / frame + 1

/** Convert a requested length to a constant native Speed/Duration parameter.
 * Check the serialized float using the same timing review as Preview and Apply.
 * A rounded-down rate can otherwise add one visible frame or trim the source at the next cut.
 */
internal fun CraftVideoSpeedImpactSnapshot.speedForFrames(revision: String, frames: Long): Float? {
    if (minDuration <= 0 || frames !in 1L..(Long.MAX_VALUE / 4 / minDuration)) return null
    val ticks = frames * minDuration
    val ratio = sourceLength.toDouble() / ticks * 100.0
    if (ratio !in 25.0..400.0) return null
    val rate = ratio.toFloat()
    for (candidate in listOf(rate, Float.fromBits(rate.toBits() + 1))) {
        val impact = craftVideoSpeedImpact(this, revision, candidate, false) ?: continue
        if (!impact.clippedByNext && impact.frameCount(minDuration) == frames) return candidate
    }
    return null
}

/** Allowed target length using 25–400% speed, including the paired audio lane if present. */
internal fun CraftVideoSpeedImpactSnapshot.frameBounds(): LongRange? {
    if (start < 0 || minDuration <= 0 || sourceLength !in 1L..(Long.MAX_VALUE / 4)) return null
    val next = minOf(nextStart, pair?.nextStart ?: nextStart)
    if (next <= start) return null
    val first = (sourceLength - 1) / minDuration / 4 + 1
    val last = minOf(next - start, sourceLength * 4) / minDuration
    return (first..last).takeUnless { it.isEmpty() }
}

/** The tighter of the two lanes wins. Never fill past a linked sound cut. */
internal fun CraftVideoSpeedImpactSnapshot.nextCutFrames(revision: String): Long? {
    val limit = minOf(nextStart, pair?.nextStart ?: nextStart)
    if (start < 0 || limit <= start || limit == Long.MAX_VALUE / 4 || minDuration <= 0) return null
    val length = limit - start
    if (length % minDuration != 0L) return null
    val frames = length / minDuration
    return frames.takeIf { speedForFrames(revision, it) != null }
}

internal fun CraftVideoSpeedImpactSnapshot.entryRate(revision: String, mode: SpeedEntry, raw: String): Float? {
    if (raw.length !in 1..14 || raw.any { !it.isDigit() && it !in ".,٫،" }) return null
    val number = normalizeDigitsAndUnits(raw).replace(',', '.')
    val rate = when (mode) {
        SpeedEntry.FRAMES -> speedForFrames(revision, number.toLongOrNull() ?: return null)
        SpeedEntry.PERCENT -> {
            if (number.substringAfter('.', "").length > 2) return null
            number.toFloatOrNull()
        }
    } ?: return null
    val impact = craftVideoSpeedImpact(this, revision, rate, false) ?: return null
    return rate.takeUnless { impact.clippedByNext }
}

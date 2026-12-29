package dev.hearth.feature.craft

/** A frame inside the clip where interpolated values differ from both endpoints. */
internal fun CraftVideoTrimContext.motionReviewTick(): Long? {
    val frame = ticksPerFrame
    if (frame <= 0 || start < 0 || duration <= 0 || duration > (1L shl 53) || start > Long.MAX_VALUE / 4 - duration ||
        start % frame != 0L || duration % frame != 0L || duration / frame < 3) return null
    return start + (duration / frame / 2) * frame
}

/** Motion presets only change the scale and position draft. FilmCraft evaluates the keyframes. */
internal enum class VideoCameraPreset(val en: String, val ar: String, val zh: String) {
    NONE("None", "بدون", "无"),
    SLOW("Slow push", "تقريب هادئ", "缓慢推近"),
    PUSH("Push in", "تقريب", "推近"),
    LEFT("Drift left", "انزلاق يسارًا", "向左滑动"),
    RIGHT("Drift right", "انزلاق يمينًا", "向右滑动"),
    UP("Rise", "صعود", "上移"),
    DOWN("Drop", "هبوط", "下移");

    fun applyTo(draft: CraftVideoGradeDraft, width: Int, height: Int): CraftVideoGradeDraft {
        val dx = (width / 20).coerceIn(1, 200)
        val dy = (height / 20).coerceIn(1, 200)
        return draft.copy(
            zoom = if (this == NONE) CraftVideoZoom.NONE else CraftVideoZoom.IN,
            zoomAmount = when (this) { NONE -> 0; SLOW -> 8; PUSH -> 28; else -> 18 },
            panX = when (this) { LEFT -> -dx; RIGHT -> dx; else -> 0 },
            panY = when (this) { UP -> -dy; DOWN -> dy; else -> 0 },
        )
    }
}

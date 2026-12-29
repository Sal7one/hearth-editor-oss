package dev.hearth.feature.craft

import kotlinx.serialization.json.*

const val CRAFT_VIDEO_TITLE_COMMAND = "graphics.newText"
const val CRAFT_VIDEO_STYLED_TITLE_COMMAND = "hearth.video.styledTitle"
private const val TITLE_TICKS_PER_SECOND = 254_016_000_000L

data class CraftVideoTitleSpan(val start: Long, val duration: Long)
data class CraftVideoTitleTrack(val enabled: Boolean, val locked: Boolean, val spans: List<CraftVideoTitleSpan>)
data class CraftVideoTitleContext(
    val revision: String,
    val sequenceId: String,
    val time: Long,
    val ticksPerFrame: Long,
    val width: Int,
    val height: Int,
    val selection: List<String>,
    val tracks: List<CraftVideoTitleTrack>,
)
enum class CraftVideoTitleStyle(val nativeName: String) {
    REGULAR("Regular"), MEDIUM("Medium"), SEMIBOLD("SemiBold"), BOLD("Bold"), ITALIC("Italic"),
}
enum class CraftVideoTitleColor(val hex: String) {
    WHITE("#FFFFFF"), BLACK("#000000"), RED("#FF5050"), AMBER("#FFC44D"), BLUE("#55A9FF"),
}

data class CraftVideoTitleDraft(
    val text: String, val frames: Int, val x: Int, val y: Int, val size: Int,
    /** Null pair is point text; a positive pair is a native wrapping paragraph box. */
    val boxWidth: Int? = null, val boxHeight: Int? = null,
    val vertical: Boolean = false,
    val style: CraftVideoTitleStyle = CraftVideoTitleStyle.REGULAR,
    val color: CraftVideoTitleColor = CraftVideoTitleColor.WHITE,
    val background: Boolean = false,
)
data class CraftVideoTitlePlan(
    val draft: CraftVideoTitleDraft,
    /** Zero-based FilmCraft track; equal to track count means the engine must create a new one. */
    val trackIndex: Int,
    val createsTrack: Boolean,
    val start: Long,
    val end: Long,
    val parameters: JsonObject,
    val command: String = CRAFT_VIDEO_TITLE_COMMAND,
)

private fun JsonObject.titleLong(key: String): Long? =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
private fun JsonObject.titleFlag(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/** Exact native sequence topology, including every video track across the proposed title span. */
fun craftVideoTitleContext(sequence: JsonObject?, revision: String): CraftVideoTitleContext? {
    if (sequence == null || revision.toULongOrNull() == null) return null
    val id = sequence.titleLong("id")?.takeIf { it > 0 } ?: return null
    val time = sequence.titleLong("playhead")?.takeIf { it >= 0 } ?: return null
    if ((sequence["transitionSelection"] as? JsonArray)?.isNotEmpty() != false || sequence["gapSelection"] !is JsonNull) return null
    val selection = (sequence["selection"] as? JsonArray)?.map {
        (it as? JsonPrimitive)?.takeUnless { value -> value.isString }?.longOrNull?.takeIf { value -> value > 0 }?.toString() ?: return null
    } ?: return null
    if (selection.distinct().size != selection.size || selection.size > 256) return null
    val settings = sequence["settings"] as? JsonObject ?: return null
    val width = settings.titleLong("width")?.takeIf { it in 1..32768 }?.toInt() ?: return null
    val height = settings.titleLong("height")?.takeIf { it in 1..32768 }?.toInt() ?: return null
    val frame = craftVideoTransitionContext(sequence, revision)?.ticksPerFrame ?: return null
    if (frame <= 0 || time % frame != 0L) return null
    val video = sequence["video"] as? JsonArray ?: return null
    if (video.size > 100) return null
    val tracks = video.map { element ->
        val track = element as? JsonObject ?: return null
        val enabled = track.titleFlag("enabled") ?: return null
        val locked = track.titleFlag("locked") ?: return null
        val items = track["items"] as? JsonArray ?: return null
        if (items.size > 4096) return null
        val spans = items.map { item ->
            val obj = item as? JsonObject ?: return null
            val start = obj.titleLong("start")?.takeIf { it >= 0 } ?: return null
            val duration = obj.titleLong("duration")?.takeIf { it > 0 } ?: return null
            if (start > Long.MAX_VALUE - duration) return null
            CraftVideoTitleSpan(start, duration)
        }
        if (spans.zipWithNext().any { (a, b) -> a.start + a.duration > b.start }) return null
        CraftVideoTitleTrack(enabled, locked, spans)
    }
    return CraftVideoTitleContext(revision, id.toString(), time, frame, width, height, selection, tracks)
}

/** Predict the engine's automatic track selection; refuse invisible or covered title spans. */
fun craftVideoTitlePlan(context: CraftVideoTitleContext?, revision: String, draft: CraftVideoTitleDraft): CraftVideoTitlePlan? {
    if (context == null || context.revision != revision || context.sequenceId.toLongOrNull()?.let { it > 0 } != true ||
        context.ticksPerFrame <= 0 || context.time < 0 || context.time % context.ticksPerFrame != 0L ||
        draft.frames !in 1..300 || draft.size !in 8..256 || draft.x !in 0..context.width || draft.y !in 0..context.height) return null
    if ((draft.boxWidth == null) != (draft.boxHeight == null)) return null
    if (draft.vertical && draft.boxWidth != null) return null
    if (draft.boxWidth != null && (draft.boxWidth !in 1..context.width || draft.boxHeight!! !in 1..context.height)) return null
    if (draft.text.isBlank() || draft.text.encodeToByteArray().size > 2048 || draft.text.count { it == '\n' } >= 8 ||
        draft.text.any { (it.code < 32 && it != '\n' && it != '\t') || it.code == 127 }) return null
    if (context.ticksPerFrame > Long.MAX_VALUE / draft.frames) return null
    val duration = context.ticksPerFrame * draft.frames
    val tickLimit = Long.MAX_VALUE / 4 // FilmCraft Tick::MAX.
    if (duration > tickLimit || context.time > tickLimit - duration) return null
    val end = context.time + duration
    if (context.tracks.size > 100 || context.tracks.any { track ->
        track.spans.size > 4096 || track.spans.any { it.start < 0 || it.duration <= 0 || it.start > Long.MAX_VALUE - it.duration } ||
            track.spans.zipWithNext().any { (a, b) -> a.start + a.duration > b.start }
    }) return null
    fun overlaps(span: CraftVideoTitleSpan) = span.start < end && context.time < span.start + span.duration
    val topAtStart = context.tracks.indexOfLast { track -> track.spans.any { context.time >= it.start && context.time < it.start + it.duration } } + 1
    val candidate = (topAtStart until context.tracks.size).firstOrNull { index ->
        !context.tracks[index].locked && context.tracks[index].spans.none(::overlaps)
    } ?: context.tracks.size
    val topOverlap = context.tracks.indexOfLast { it.spans.any(::overlaps) }
    if (candidate <= topOverlap || (candidate < context.tracks.size && !context.tracks[candidate].enabled)) return null
    val seconds = duration.toDouble() / TITLE_TICKS_PER_SECOND.toDouble()
    // FilmCraft clamps `seconds` to at least 0.01 before rounding to frames.
    if (!seconds.isFinite() || seconds !in 0.01..300.0) return null
    val create = buildJsonObject {
        put("text", draft.text); put("newClip", true); put("time", context.time)
        put("seconds", seconds); put("track", candidate); put("size", draft.size)
        put("font", "Inter"); put("fontStyle", draft.style.nativeName)
        put("position", buildJsonArray { add(draft.x); add(draft.y) })
        if (draft.boxWidth != null && draft.boxHeight != null) put("box", buildJsonArray { add(draft.boxWidth); add(draft.boxHeight) })
        if (draft.vertical) put("vertical", true)
    }
    val styled = draft.color != CraftVideoTitleColor.WHITE || draft.background
    val params = if (styled) buildJsonObject {
        put("create", create); put("fill", draft.color.hex); put("background", draft.background)
    } else create
    return CraftVideoTitlePlan(draft, candidate, candidate == context.tracks.size, context.time, end, params,
        if (styled) CRAFT_VIDEO_STYLED_TITLE_COMMAND else CRAFT_VIDEO_TITLE_COMMAND)
}

/** Each layout uses a real FilmCraft paragraph box. Its origin is the top left, not the center. */
internal enum class TitleLayout(val en: String, val ar: String, val zh: String) {
    HEADLINE("Headline", "عنوان رئيسي", "标题"),
    LOWER_THIRD("Lower third", "شريط سفلي", "下三分之一"),
    CAPTION("Subtitle", "ترجمة", "字幕"),
    LABEL("Label", "شارة", "标签"),
    QUOTE("Quote", "اقتباس", "引语"),
}

internal fun CraftVideoTitleContext.titleLayout(layout: TitleLayout, text: String, frames: Int): CraftVideoTitleDraft {
    val w = if (layout == TitleLayout.LABEL) width * 3 / 5 else width * 7 / 8
    val h = when (layout) {
        TitleLayout.HEADLINE, TitleLayout.QUOTE -> height / 3
        TitleLayout.LOWER_THIRD -> height / 5
        TitleLayout.LABEL, TitleLayout.CAPTION -> height / 6
    }
    val y = when (layout) {
        TitleLayout.HEADLINE, TitleLayout.QUOTE -> (height - h) / 2
        TitleLayout.LABEL -> height / 12
        TitleLayout.LOWER_THIRD, TitleLayout.CAPTION -> height - h - height / 12
    }
    val size = minOf(height, width) / when (layout) {
        TitleLayout.HEADLINE -> 9
        TitleLayout.LOWER_THIRD -> 14
        TitleLayout.CAPTION -> 19
        TitleLayout.LABEL -> 16
        TitleLayout.QUOTE -> 15
    }
    return CraftVideoTitleDraft(
        text, frames, width / 16, y.coerceAtMost(height - 1), size.coerceIn(8, 256),
        boxWidth = w.coerceAtLeast(1), boxHeight = h.coerceAtLeast(1),
        style = when (layout) {
            TitleLayout.HEADLINE, TitleLayout.LABEL -> CraftVideoTitleStyle.BOLD
            TitleLayout.LOWER_THIRD -> CraftVideoTitleStyle.SEMIBOLD
            TitleLayout.CAPTION -> CraftVideoTitleStyle.MEDIUM
            TitleLayout.QUOTE -> CraftVideoTitleStyle.ITALIC
        },
        color = when (layout) {
            TitleLayout.LABEL -> CraftVideoTitleColor.AMBER
            TitleLayout.QUOTE -> CraftVideoTitleColor.BLUE
            else -> CraftVideoTitleColor.WHITE
        },
        background = layout in listOf(TitleLayout.LOWER_THIRD, TitleLayout.LABEL, TitleLayout.CAPTION),
    )
}

/** Round to the nearest sequence frame, rejecting presets longer than the reviewed span. */
internal fun CraftVideoTitleContext.titleFrames(seconds: Int): Int? {
    if (ticksPerFrame <= 0 || seconds !in 1..300) return null
    val ticks = seconds * TITLE_TICKS_PER_SECOND
    val remainder = ticks % ticksPerFrame
    val count = ticks / ticksPerFrame + if (remainder >= ticksPerFrame - remainder) 1 else 0
    return count.takeIf { it in 1..300 }?.toInt()
}

internal fun CraftVideoTitleContext.remainingTitleFrames(): Int? {
    if (ticksPerFrame <= 0 || time < 0) return null
    val span = tracks.firstOrNull()?.spans?.firstOrNull {
        it.start >= 0 && time >= it.start && time - it.start < it.duration
    } ?: return null
    val remaining = (span.duration - (time - span.start)) / ticksPerFrame
    return remaining.takeIf { it in 1..300 }?.toInt()
}

internal fun CraftVideoTitleContext.initialTitle(): CraftVideoTitleDraft {
    val frames = minOf(titleFrames(3) ?: 300, remainingTitleFrames() ?: 300)
    return titleLayout(TitleLayout.HEADLINE, "", frames)
}

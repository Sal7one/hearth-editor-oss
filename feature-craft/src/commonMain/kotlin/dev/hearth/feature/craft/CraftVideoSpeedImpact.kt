package dev.hearth.feature.craft

import kotlinx.serialization.json.*
import kotlin.math.roundToLong

private const val FILMCRAFT_TICKS_PER_SECOND = 254_016_000_000L
private const val FILMCRAFT_SPEED_TICK_MAX = Long.MAX_VALUE / 4

/** A synchronized pair is sent to FilmCraft explicitly so the linked-selection toggle cannot desync it. */
data class CraftVideoSpeedPair(
    val audioId: Long,
    val audioTrack: String,
    val nextStart: Long,
    val sourceItem: Long,
    val sourceIn: Long,
    val speed: Double,
    val reverse: Boolean,
)

/** Facts needed for FilmCraft's non-ripple `set_speed_group` duration calculation. */
data class CraftVideoSpeedImpactSnapshot(
    val revision: String,
    val clipId: String,
    val start: Long,
    val duration: Long,
    val sourceLength: Long,
    val minDuration: Long,
    val nextStart: Long,
    val pair: CraftVideoSpeedPair? = null,
    val curveMovie: Boolean = false,
) {
    val audioPartnerId: Long? get() = pair?.audioId
}

data class CraftVideoSpeedImpact(
    val beforeDuration: Long,
    val proposedDuration: Long,
    val clippedByNext: Boolean,
)

data class CraftVideoSpeedReview(val draft: CraftClipSpeedDraft, val impact: CraftVideoSpeedImpact, val reviewTime: Long)

/** Single inspected non-ripple video target; choose a frame still inside the proposed clip. */
fun craftVideoSpeedReview(snapshot: CraftVideoSpeedImpactSnapshot?, revision: String, clips: List<CraftClip>, time: Long, raw: String): CraftVideoSpeedReview? {
    snapshot ?: return null
    val clip = clips.singleOrNull { it.selected && it.id == snapshot.clipId } ?: return null
    if (clips.count { it.selected } != 1 || !clip.track.startsWith("V") || clip.start != snapshot.start ||
        clip.duration != snapshot.duration || clip.enabled != true || clip.trackLocked != false || clip.trackEnabled != true ||
        snapshot.minDuration <= 0 || snapshot.start % snapshot.minDuration != 0L || time % snapshot.minDuration != 0L ||
        !craftVideoClipContains(clip.start, clip.duration, time)) return null
    snapshot.pair?.let { pair ->
        val audio = clips.singleOrNull { it.id == pair.audioId.toString() } ?: return null
        if (audio.track != pair.audioTrack || audio.start != clip.start || audio.duration != clip.duration ||
            audio.enabled != true || audio.trackLocked != false || audio.trackEnabled != true ||
            audio.speed != pair.speed || clip.speed != pair.speed ||
            audio.reverse != pair.reverse || clip.reverse != pair.reverse) return null
    }
    val draft = craftClipSpeedDraft(clip.id, clip.speed, clip.reverse, raw, snapshot.audioPartnerId) ?: return null
    val impact = craftVideoSpeedImpact(snapshot, revision, draft.speedPercent, draft.ripple) ?: return null
    if (impact.proposedDuration <= 0 || snapshot.start > Long.MAX_VALUE - impact.proposedDuration) return null
    val lastFrame = ((snapshot.start + impact.proposedDuration - 1) / snapshot.minDuration) * snapshot.minDuration
    return CraftVideoSpeedReview(draft, impact, minOf(time, lastFrame))
}

/** Only an explicitly selected video with zero or one synchronized sound partner is accepted. */
fun craftVideoSpeedImpactSnapshot(raw: String, clipId: String): CraftVideoSpeedImpactSnapshot? {
    if (raw.length > 1_048_576 || raw.encodeToByteArray().size > 1_048_576) return null
    return runCatching {
        val root = Json.parseToJsonElement(raw).jsonObject
        fun integer(obj: JsonObject, key: String): Long {
            val v = obj[key] as? JsonPrimitive ?: error("Missing $key")
            require(!v.isString)
            return requireNotNull(v.longOrNull)
        }
        fun flag(obj: JsonObject, key: String): Boolean {
            val v = obj[key] as? JsonPrimitive ?: error("Missing $key")
            require(!v.isString)
            return requireNotNull(v.booleanOrNull)
        }
        fun speed(item: JsonObject) = requireNotNull((item["speed"] as? JsonPrimitive)
            ?.takeUnless { it.isString }?.doubleOrNull?.takeIf { it in 0.25..4.0 })
        // Non-ripple speed changes leave all other clips in place. Check the entire range
        // the selected clip could grow into, and reject transitions attached at either edge.
        fun requireClearSpeedRange(track: JsonObject, items: JsonArray, id: Long, start: Long, next: Long) {
            val transitions = track["transitions"] as? JsonArray ?: error("Missing transitions")
            if (transitions.isEmpty()) return
            require(transitions.size <= 4096)
            val ids = items.mapTo(mutableSetOf()) { integer(it.jsonObject, "clip") }
            require(ids.size == items.size)
            for (entry in transitions) {
                val transition = entry.jsonObject
                fun endpoint(key: String): Long? = if (transition[key] is JsonNull) null
                    else integer(transition, key).also { require(it != id && it in ids) }
                require(endpoint("from") != endpoint("to"))
                val at = integer(transition, "start")
                val length = integer(transition, "duration")
                require(at >= 0 && length > 0 && at <= Long.MAX_VALUE - length)
                require(at + length <= start || at >= next)
            }
        }
        val requested = clipId.toLongOrNull()?.takeIf { it > 0 } ?: error("Invalid clip")
        val revision = root["revision"] as? JsonPrimitive ?: error("Missing revision")
        require(!revision.isString && revision.content.toULongOrNull() != null)
        val sequence = root["sequence"] as? JsonObject ?: error("Missing sequence")
        val active = integer(root, "activeSequence")
        require(active > 0 && integer(sequence, "id") == active)
        val selection = sequence["selection"] as? JsonArray ?: error("Missing selection")
        val selected = selection.singleOrNull() as? JsonPrimitive ?: error("Select one clip")
        require(!selected.isString && selected.longOrNull == requested)
        require((sequence["transitionSelection"] as? JsonArray)?.isEmpty() == true && sequence["gapSelection"] is JsonNull)
        val rate = ((sequence["settings"] as? JsonObject)?.get("frame_rate") as? JsonObject)
            ?: error("Missing sequence frame rate")
        val numerator = integer(rate, "num")
        val denominator = integer(rate, "den")
        require(numerator in 1L..2_400_000L && denominator in 1L..10_000L &&
            numerator >= denominator && numerator <= denominator * 240)
        // Exact frame boundaries are required to review a frame inside the proposed clip.
        val ticks = FILMCRAFT_TICKS_PER_SECOND * denominator
        require(ticks % numerator == 0L)
        val frame = ticks / numerator
        require(frame > 0)
        val tracks = sequence["video"] as? JsonArray ?: error("Missing video tracks")
        val audio = sequence["audio"] as? JsonArray ?: error("Missing audio tracks")
        require(tracks.size + audio.size <= 128)
        var found: CraftVideoSpeedImpactSnapshot? = null
        var partner: CraftClipLinkMember? = null
        var count = 0
        var seen = 0
        for ((video, entry) in tracks.map { true to it } + audio.map { false to it }) {
            val track = entry as? JsonObject ?: error("Invalid track")
            val items = track["items"] as? JsonArray ?: error("Missing items")
            count += items.size
            require(count <= 4096)
            var priorEnd = 0L
            for ((index, value) in items.withIndex()) {
                val item = value as? JsonObject ?: error("Invalid clip")
                val id = integer(item, "clip")
                val start = integer(item, "start")
                val duration = integer(item, "duration")
                require(id > 0 && start >= priorEnd && duration > 0 && start <= Long.MAX_VALUE - duration)
                priorEnd = start + duration
                if (id != requested && id.toString() != partner?.clipId) continue
                require(flag(track, "enabled") && !flag(track, "locked") && flag(item, "enabled"))
                val next = items.getOrNull(index + 1)?.let {
                    integer(it as? JsonObject ?: error("Invalid next clip"), "start")
                } ?: FILMCRAFT_SPEED_TICK_MAX
                require(start % frame == 0L && start <= FILMCRAFT_SPEED_TICK_MAX && priorEnd <= FILMCRAFT_SPEED_TICK_MAX &&
                    next in priorEnd..FILMCRAFT_SPEED_TICK_MAX && FILMCRAFT_SPEED_TICK_MAX - start >= frame)
                requireClearSpeedRange(track, items, id, start, next)
                if (!video) {
                    val base = requireNotNull(found)
                    require(id != requested && start == base.start && duration == base.duration)
                    found = base.copy(pair = CraftVideoSpeedPair(
                        id, requireNotNull(partner).track, next, integer(item, "item"),
                        integer(item, "sourceIn"), speed(item), flag(item, "reverse"),
                    ))
                    continue
                }
                seen++
                require(id == requested && !flag(item, "frameHold"))
                if (item["link"] !is JsonNull) {
                    val group = requireNotNull(craftClipUnlinkContext(sequence, revision.content))
                    require(group.members.size == 2)
                    val sound = group.members.single { it.track.startsWith("A") }
                    val other = sound.inspectedItem
                    require(integer(item, "item") > 0 && integer(item, "item") == integer(other, "item"))
                    require(integer(item, "sourceIn") == integer(other, "sourceIn"))
                    require(integer(item, "sourceOut") == integer(other, "sourceOut"))
                    require(speed(item) == speed(other) && flag(item, "reverse") == flag(other, "reverse"))
                    if ("frameHold" in other) require(!flag(other, "frameHold"))
                    partner = sound
                }
                val sourceIn = integer(item, "sourceIn")
                val sourceOut = integer(item, "sourceOut")
                require(sourceIn >= 0 && sourceOut > sourceIn)
                found = CraftVideoSpeedImpactSnapshot(revision.content, clipId, start, duration,
                    sourceOut - sourceIn, frame, next, curveMovie = speedCurveMovie(root, item, sourceOut, frame))
            }
        }
        require(seen == 1 && (partner == null || found?.pair != null))
        requireNotNull(found)
    }.getOrNull()
}

/** Mirrors FilmCraft's positive f64 round, minimum-frame, timeline-room and next-neighbor clamps. */
fun craftVideoSpeedImpact(
    snapshot: CraftVideoSpeedImpactSnapshot,
    revision: String,
    percent: Float,
    ripple: Boolean,
): CraftVideoSpeedImpact? {
    if (revision != snapshot.revision || ripple || !percent.isFinite() || percent !in 25f..400f ||
        snapshot.clipId.toLongOrNull()?.let { it > 0 } != true || snapshot.start < 0 ||
        snapshot.duration <= 0 || snapshot.sourceLength <= 0 || snapshot.minDuration <= 0 ||
        snapshot.start > FILMCRAFT_SPEED_TICK_MAX || snapshot.duration > FILMCRAFT_SPEED_TICK_MAX - snapshot.start ||
        snapshot.nextStart < snapshot.start + snapshot.duration ||
        snapshot.nextStart > FILMCRAFT_SPEED_TICK_MAX || FILMCRAFT_SPEED_TICK_MAX - snapshot.start < snapshot.minDuration) return null
    // Float is serialized as its decimal spelling in the native JSON command.
    val speed = percent.toString().toDoubleOrNull()?.div(100.0) ?: return null
    val sourceDuration = (snapshot.sourceLength.toDouble() / speed).roundToLong()
    val room = FILMCRAFT_SPEED_TICK_MAX - snapshot.start
    val requested = sourceDuration.coerceAtMost(room).coerceAtLeast(snapshot.minDuration)
    val available = snapshot.nextStart - snapshot.start
    val proposed = requested.coerceAtMost(available)
    snapshot.pair?.let {
        // FilmCraft clamps each lane independently. Reject any edit that would separate the ends.
        if (it.nextStart !in (snapshot.start + snapshot.duration)..FILMCRAFT_SPEED_TICK_MAX ||
            requested.coerceAtMost(it.nextStart - snapshot.start) != proposed) return null
    }
    return CraftVideoSpeedImpact(snapshot.duration, proposed, requested > available)
}

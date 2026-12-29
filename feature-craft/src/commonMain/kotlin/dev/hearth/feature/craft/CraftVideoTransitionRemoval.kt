package dev.hearth.feature.craft

import kotlinx.serialization.json.*

const val CRAFT_REMOVE_VIDEO_TRANSITION = "sequence.removeTransition"

data class CraftRemovableTransition(val id: Long, val start: Long, val duration: Long, val effect: String, val native: JsonObject, val cut: Long)
data class CraftTransitionRemovalContext(
    val revision: String, val clipId: String, val track: String, val clipStart: Long, val clipDuration: Long,
    val frame: Long, val transitions: List<CraftRemovableTransition>,
)

/** Native transition IDs are global: reject duplicates on any video/audio track. */
fun craftTransitionRemovalContext(sequence: JsonObject?, revision: String): CraftTransitionRemovalContext? {
    if (sequence == null) return null
    val timing = craftVideoTransitionContext(sequence, revision) ?: return null
    fun JsonObject.number(key: String) = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
    fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
    fun JsonElement?.optionalId(): Long? = when (this) {
        is JsonNull -> null
        is JsonPrimitive -> takeUnless { isString }?.longOrNull?.takeIf { it > 0 } ?: error("Invalid transition endpoint")
        else -> error("Missing transition endpoint")
    }
    return runCatching {
        val selected = (sequence["selection"] as? JsonArray)?.singleOrNull() as? JsonPrimitive ?: error("Select one clip")
        val clipId = selected.takeUnless { it.isString }?.longOrNull?.takeIf { it > 0 } ?: error("Invalid selected clip")
        require((sequence["transitionSelection"] as? JsonArray)?.isEmpty() == true && sequence["gapSelection"] is JsonNull)
        val video = sequence["video"] as? JsonArray ?: error("Missing tracks")
        val audio = sequence["audio"] as? JsonArray ?: error("Missing audio tracks")
        require(video.size + audio.size <= 128)
        val ids = mutableSetOf<Long>()
        var found: CraftTransitionRemovalContext? = null
        var clipCount = 0
        var transitionCount = 0
        (video.mapIndexed { index, value -> Triple(true, index, value) } + audio.mapIndexed { index, value -> Triple(false, index, value) }).forEach { (isVideo, trackIndex, entry) ->
            val track = entry as? JsonObject ?: error("Invalid track")
            val items = track["items"] as? JsonArray ?: error("Missing clips")
            val inspectedItems = items.map { it as? JsonObject ?: error("Invalid clip") }
            val clipIds = inspectedItems.map { it.number("clip")?.takeIf { id -> id > 0 } ?: error("Invalid clip ID") }
            require(clipIds.toSet().size == clipIds.size)
            val selectedItem = inspectedItems.filter { it.number("clip") == clipId }
            clipCount += selectedItem.size
            val transitions = track["transitions"] as? JsonArray ?: error("Missing transitions")
            val attached = mutableListOf<CraftRemovableTransition>()
            transitions.forEach { value ->
                require(++transitionCount <= 4096)
                val transition = value as? JsonObject ?: error("Invalid transition")
                val id = transition.number("id")?.takeIf { it > 0 } ?: error("Invalid transition ID")
                require(ids.add(id))
                val from = transition["from"].optionalId()
                val to = transition["to"].optionalId()
                if (isVideo && selectedItem.size == 1 && (from == clipId || to == clipId)) {
                    require((from == null || from in clipIds) && (to == null || to in clipIds) && (from == null || to == null || from != to))
                    val start = transition.number("start")?.takeIf { it >= 0 } ?: error("Invalid transition start")
                    val duration = transition.number("duration")?.takeIf { it > 0 } ?: error("Invalid transition duration")
                    require(start <= Long.MAX_VALUE - duration && start % timing.ticksPerFrame == 0L && duration >= timing.ticksPerFrame)
                    val effect = (transition["effect"] as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() && it.content.length <= 128 }?.content ?: error("Invalid transition effect")
                    val endpoint = inspectedItems.single { it.number("clip") == (to ?: from) }
                    val endpointStart = endpoint.number("start")?.takeIf { it >= 0 } ?: error("Invalid endpoint")
                    val endpointDuration = endpoint.number("duration")?.takeIf { it > 0 && endpointStart <= Long.MAX_VALUE - it } ?: error("Invalid endpoint")
                    val cut = if (to != null) endpointStart else endpointStart + endpointDuration
                    attached += CraftRemovableTransition(id, start, duration, effect, transition, cut)
                    require(attached.size <= 32)
                }
            }
            if (selectedItem.isNotEmpty()) {
                require(isVideo && selectedItem.size == 1 && track.flag("locked") == false && track.flag("enabled") == true)
                val item = selectedItem.single()
                require(item.flag("enabled") == true)
                val start = item.number("start")?.takeIf { it >= 0 } ?: error("Invalid clip start")
                val duration = item.number("duration")?.takeIf { it > 0 && start <= Long.MAX_VALUE - it } ?: error("Invalid clip duration")
                found = CraftTransitionRemovalContext(revision, clipId.toString(), "V${trackIndex + 1}", start, duration, timing.ticksPerFrame, attached)
            }
        }
        require(clipCount == 1)
        requireNotNull(found)
    }.getOrNull()
}

fun craftTransitionRemoveValid(context: CraftTransitionRemovalContext?, revision: String, clips: List<CraftClip>, time: Long, id: Long): Boolean {
    if (context == null || context.revision != revision || context.frame <= 0 || time < 0 || time % context.frame != 0L) return false
    val clip = clips.singleOrNull { it.selected } ?: return false
    if (clip.id != context.clipId || clip.track != context.track || clip.start != context.clipStart || clip.duration != context.clipDuration ||
        clip.enabled != true || clip.trackEnabled != true || clip.trackLocked != false) return false
    val transition = context.transitions.singleOrNull { it.id == id } ?: return false
    return transition.start >= 0 && transition.duration > 0 && transition.start <= Long.MAX_VALUE - transition.duration &&
        time in transition.start until transition.start + transition.duration
}

fun craftTransitionRemoveParams(id: Long): String? = id.takeIf { it > 0 }?.let {
    buildJsonObject { put("transitions", buildJsonArray { add(it) }) }.toString()
}

fun craftTransitionRemoveId(raw: String): Long? {
    val params = parseCraftParameters(raw) ?: return null
    if (params.keys != setOf("transitions")) return null
    return ((params["transitions"] as? JsonArray)?.singleOrNull() as? JsonPrimitive)
        ?.takeUnless { it.isString }?.longOrNull?.takeIf { it > 0 }
}

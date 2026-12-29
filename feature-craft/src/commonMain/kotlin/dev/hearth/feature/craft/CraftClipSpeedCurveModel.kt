package dev.hearth.feature.craft

import kotlinx.serialization.json.*

/** Speed-graph vertices in playback order. Rust owns the actual source-time mapping. */
internal enum class CraftSpeedCurve(val id: String, private val extrema: List<Int>) {
    RISE("slow_fast", listOf(-1, 1)),
    FALL("fast_slow", listOf(1, -1)),
    PULSE("pulse", listOf(-1, 1, -1)),
    DIP("dip", listOf(1, -1, 1));

    fun speeds(strength: Int): List<Int> {
        require(strength in 1..95)
        return extrema.map { 100 + it * strength }
    }

    fun label(state: CraftWorkspaceState): String = when (this) {
        RISE -> state.text("Rise", "تسارع", "加速")
        FALL -> state.text("Fall", "تباطؤ", "减速")
        PULSE -> state.text("Pulse", "ذروة", "波峰")
        DIP -> state.text("Dip", "انخفاض", "波谷")
    }
}

/** Exclude stills, generated nests and unknown media without narrowing constant speed edits. */
internal fun speedCurveMovie(view: JsonObject, clip: JsonObject, sourceOut: Long, frame: Long): Boolean {
    val id = (clip["item"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: return false
    if (id <= 0) return false
    val bins = ArrayDeque<JsonObject>()
    bins.add(view["root"] as? JsonObject ?: return false)
    var found = false
    var count = 0
    while (bins.isNotEmpty()) {
        val children = bins.removeLast()["children"] as? JsonArray ?: return false
        count += children.size
        if (count > 10_000) return false
        for (child in children) {
            val entry = child as? JsonObject ?: return false
            if ("item" !in entry) bins.add(entry)
            else if (entry["item"] == JsonPrimitive(id)) {
                val duration = (entry["duration"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: return false
                if (found || entry["type"] != JsonPrimitive("Movie") || entry["offline"] == JsonPrimitive(true) ||
                    duration <= 0 || sourceOut - duration > frame / 2) return false
                found = true
            }
        }
    }
    return found
}

/** Both the inspector and chat must start a new timeline edit on an idle, committed sequence. */
fun CraftWorkspaceState.acceptsVideoEdit() =
    !photo && !busy && !playing && !previewBusy && timelineSeekReady && !exportActive && !exportSaving &&
        !gainAuditionActive && draftCount == 0 && stagedTools.isEmpty() && videoParameterDrafts.isEmpty() &&
        videoGradeDraft == null && videoCropDraft == null && videoTitleDraft == null &&
        (activeVideoSequenceId?.toLongOrNull() ?: 0L) > 0

/** Shared target check for chat and the inspector. FilmCraft rechecks the project before editing. */
fun CraftWorkspaceState.curveEligible(): Boolean {
    val snapshot = videoSpeedImpact ?: return false
    val video = clips.singleOrNull { it.selected } ?: return false
    fun ready(clip: CraftClip) = clip.enabled == true && clip.trackEnabled == true && clip.trackLocked == false &&
        clip.start == snapshot.start && clip.duration == snapshot.duration && clip.speed == 1.0 && clip.reverse == false
    if (photo || (video.id.toLongOrNull() ?: 0) <= 0 || revision != snapshot.revision || !snapshot.curveMovie || video.id != snapshot.clipId ||
        !video.track.startsWith("V") || !ready(video) || snapshot.sourceLength != snapshot.duration ||
        snapshot.start < 0 || snapshot.duration <= 0 || snapshot.minDuration <= 0 || snapshot.start % snapshot.minDuration != 0L ||
        (snapshot.duration - 1) / snapshot.minDuration + 1 !in 3L..3600L) return false
    val pair = snapshot.pair ?: return video.linkId == null
    val audio = clips.singleOrNull { it.id == pair.audioId.toString() } ?: return false
    return video.linkId != null && video.linkId == audio.linkId && audio.track == pair.audioTrack &&
        pair.speed == 1.0 && !pair.reverse && ready(audio)
}

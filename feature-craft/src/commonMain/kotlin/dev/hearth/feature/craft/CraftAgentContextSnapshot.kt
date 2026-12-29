package dev.hearth.feature.craft

/** A coarse, local-only description. It is not an authorization or a native revision check. */
data class CraftAgentContextSnapshot(
    val schemaVersion: Int = 1,
    val editor: CraftAgentEditor,
    val panel: CraftAgentPanel,
    val canvas: CraftAgentCanvas?,
    val readiness: CraftAgentReadiness,
    val selection: CraftAgentSelection,
    val timeline: CraftAgentTimeline?,
    val availablePreviewTools: Int?,
)

enum class CraftAgentEditor { PHOTO, VIDEO }
enum class CraftAgentPanel { ADJUST, CROP, PAINT, SELECT, LAYERS, TIMELINE, AUDIO, TEXT, TOOLS, EXPORT }
enum class CraftAgentSelection { NONE, ONE_PHOTO_LAYER, ONE_VIDEO_CLIP, ONE_AUDIO_CLIP, ONE_OTHER_CLIP, MULTIPLE, UNKNOWN }
data class CraftAgentCanvas(val width: Int, val height: Int)
data class CraftAgentTimeline(val positionTicks: Long?, val durationTicks: Long?, val playing: Boolean, val seekReady: Boolean)
data class CraftAgentReadiness(
    val busy: Boolean,
    val previewBusy: Boolean,
    val previewReady: Boolean,
    val hasDraft: Boolean,
    val canUndo: Boolean,
    val canRedo: Boolean,
)

private const val AGENT_MAX_ITEMS = 256
private const val AGENT_MAX_DIMENSION = 32768
// FilmCraft uses 254,016,000,000 ticks per second; cap reported durations at 24 hours.
private const val AGENT_MAX_TIMELINE_TICKS = 21_946_982_400_000_000L

/**
 * Explicit allowlist, not a serializer for [CraftWorkspaceState]. Never copy names, IDs,
 * paths, tool parameters, arbitrary strings, pixels, model input, error text or content.
 * Oversized collections and out-of-range values become unknown; no truncated count is
 * presented as complete. The caller must obtain a fresh authoritative native context and
 * revalidate the user's reviewed candidate before applying anything.
 */
fun craftAgentContextSnapshot(state: CraftWorkspaceState): CraftAgentContextSnapshot {
    val selection = if (state.photo) {
        if (state.layers.size > AGENT_MAX_ITEMS) CraftAgentSelection.UNKNOWN
        else when (state.layers.count { it.selected }) {
            0 -> CraftAgentSelection.NONE
            1 -> CraftAgentSelection.ONE_PHOTO_LAYER
            else -> CraftAgentSelection.MULTIPLE
        }
    } else {
        if (state.clips.size > AGENT_MAX_ITEMS) CraftAgentSelection.UNKNOWN
        else {
            val selected = state.clips.filter { it.selected }
            when (selected.size) {
                0 -> CraftAgentSelection.NONE
                1 -> when (selected.single().track.firstOrNull()) {
                    'V' -> CraftAgentSelection.ONE_VIDEO_CLIP
                    'A' -> CraftAgentSelection.ONE_AUDIO_CLIP
                    else -> CraftAgentSelection.ONE_OTHER_CLIP
                }
                else -> CraftAgentSelection.MULTIPLE
            }
        }
    }
    val canvas = if (state.width in 1..AGENT_MAX_DIMENSION && state.height in 1..AGENT_MAX_DIMENSION)
        CraftAgentCanvas(state.width, state.height) else null
    val timeline = if (state.photo) null else {
        val duration = state.duration.takeIf { it in 0..AGENT_MAX_TIMELINE_TICKS }
        val position = state.time.takeIf { duration != null && it in 0..duration }
        CraftAgentTimeline(position, duration, state.playing, state.timelineSeekReady)
    }
    return CraftAgentContextSnapshot(
        editor = if (state.photo) CraftAgentEditor.PHOTO else CraftAgentEditor.VIDEO,
        panel = when (state.panel) {
            CraftPanel.ADJUST -> CraftAgentPanel.ADJUST
            CraftPanel.CROP -> CraftAgentPanel.CROP
            CraftPanel.PAINT -> CraftAgentPanel.PAINT
            CraftPanel.SELECT -> CraftAgentPanel.SELECT
            CraftPanel.LAYERS -> CraftAgentPanel.LAYERS
            CraftPanel.TIMELINE -> CraftAgentPanel.TIMELINE
            CraftPanel.AUDIO -> CraftAgentPanel.AUDIO
            CraftPanel.TEXT -> CraftAgentPanel.TEXT
            CraftPanel.TOOLS -> CraftAgentPanel.TOOLS
            CraftPanel.EXPORT -> CraftAgentPanel.EXPORT
        },
        canvas = canvas,
        readiness = CraftAgentReadiness(state.busy, state.previewBusy, state.previewReady,
            state.draftCount > 0, state.canUndo, state.canRedo),
        selection = selection,
        timeline = timeline,
        availablePreviewTools = if (state.tools.size <= AGENT_MAX_ITEMS)
            state.tools.count { it.enabled && it.previewable } else null,
    )
}

/** Flat JSON for a local ranking request; it contains only the snapshot's allowlisted facts. */
fun craftAgentContextJson(snapshot: CraftAgentContextSnapshot): kotlinx.serialization.json.JsonObject =
    kotlinx.serialization.json.buildJsonObject {
        put("editor", kotlinx.serialization.json.JsonPrimitive(snapshot.editor.name))
        put("panel", kotlinx.serialization.json.JsonPrimitive(snapshot.panel.name))
        put("selection", kotlinx.serialization.json.JsonPrimitive(snapshot.selection.name))
        snapshot.canvas?.let {
            put("width", kotlinx.serialization.json.JsonPrimitive(it.width))
            put("height", kotlinx.serialization.json.JsonPrimitive(it.height))
        }
        snapshot.timeline?.let {
            it.positionTicks?.let { value -> put("positionTicks", kotlinx.serialization.json.JsonPrimitive(value)) }
            it.durationTicks?.let { value -> put("durationTicks", kotlinx.serialization.json.JsonPrimitive(value)) }
            put("playing", kotlinx.serialization.json.JsonPrimitive(it.playing))
            put("seekReady", kotlinx.serialization.json.JsonPrimitive(it.seekReady))
        }
        snapshot.readiness.let {
            put("busy", kotlinx.serialization.json.JsonPrimitive(it.busy))
            put("previewBusy", kotlinx.serialization.json.JsonPrimitive(it.previewBusy))
            put("previewReady", kotlinx.serialization.json.JsonPrimitive(it.previewReady))
            put("hasDraft", kotlinx.serialization.json.JsonPrimitive(it.hasDraft))
            put("canUndo", kotlinx.serialization.json.JsonPrimitive(it.canUndo))
            put("canRedo", kotlinx.serialization.json.JsonPrimitive(it.canRedo))
        }
        snapshot.availablePreviewTools?.let { put("availablePreviewTools", kotlinx.serialization.json.JsonPrimitive(it)) }
    }

package dev.hearth.feature.craft

/** FilmCraft destinations that are safe to open from a suggestion. */
enum class CraftTimelinePanelId(override val id: String, override val description: String) : CraftPanelSuggestion {
    TRIM("panel.trim", "Open the selected video clip's start and end trim controls"),
    LOOK("panel.look", "Open video effects and color controls for the selected video clip"),
    SOUND("panel.sound", "Open audio gain, fades, and track controls for the selected audio clip"),
    TITLES("panel.titles", "Open title controls while editing the selected timeline range"),
}

/** Clip placement is a half-open range in FilmCraft ticks. The app also binds the native session. */
data class CraftTimelinePanelOfferBasis(
    override val projectId: String,
    override val revision: String,
    val panel: CraftPanel,
    val sequenceId: String,
    val clipId: String,
    val track: String,
    val start: Long,
    val endExclusive: Long,
    val sourceIn: Long?,
    val sourceOut: Long?,
    val sequenceDuration: Long,
    override val candidates: List<CraftTimelinePanelId>,
) : CraftPanelOfferBasis<CraftTimelinePanelId>

typealias CraftTimelinePanelRanking = CraftPanelRanking<CraftTimelinePanelOfferBasis, CraftTimelinePanelId>

fun craftTimelinePanelOfferBasis(state: CraftWorkspaceState): CraftTimelinePanelOfferBasis? {
    if (state.photo || state.projectId.isBlank() || state.revision.toULongOrNull() == null ||
        state.busy || state.playing || state.previewBusy || !state.timelineSeekReady || state.gainAuditionActive ||
        state.exportActive || state.draftCount != 0 || state.stagedTools.isNotEmpty() ||
        state.panel != CraftPanel.TIMELINE || state.selectedTool != null
    ) return null

    val sequenceId = state.activeVideoSequenceId?.takeIf { it.toULongOrNull() != null } ?: return null
    val selected = state.clips.filter { it.selected }
    // A linked picture and audio row can share FilmCraft's one selected clip ID.
    val clip = selected.filter { it.track.startsWith("V") }.ifEmpty { selected }.singleOrNull() ?: return null
    if (clip.id.toLongOrNull()?.let { it > 0 } != true || selected.any { it.id != clip.id } ||
        clip.start < 0 || clip.start >= state.duration || clip.duration !in 1L..(state.duration - clip.start)
    ) return null

    val end = clip.start + clip.duration
    val titleContext = state.videoTitleContext?.takeIf { it.revision == state.revision }
    val previewable = state.tools.filter { it.enabled && it.previewable }.map { it.id }.toSet()
    val editable = clip.enabled == true && clip.trackEnabled == true && clip.trackLocked == false
    val picture = clip.track.startsWith("V")
    val candidates = buildList {
        if (editable && picture && CRAFT_VIDEO_TRIM_COMMAND in previewable &&
            craftVideoTrimPlan(
                state.videoTrimContext, state.revision, state.clips,
                CraftVideoTrimDraft(clip.id, CraftVideoTrimEdge.START, 1),
            ) != null
        ) add(CraftTimelinePanelId.TRIM)
        if (editable && picture && "effects.apply" in previewable && "effects.setParam" in previewable)
            add(CraftTimelinePanelId.LOOK)
        if (editable && clip.track.startsWith("A") && state.time in clip.start until end &&
            canSuggestSound(state, clip, end, previewable)
        ) add(CraftTimelinePanelId.SOUND)
        if (state.time in clip.start until end && CRAFT_VIDEO_TITLE_COMMAND in previewable &&
            canSuggestTitles(state, clip, titleContext)
        ) add(CraftTimelinePanelId.TITLES)
    }
    if (candidates.isEmpty()) return null

    val sourceIn = state.videoSlipContext?.takeIf { source ->
        val trim = source.trim
        trim.revision == state.revision && trim.clipId == clip.id && trim.track == clip.track &&
            trim.start == clip.start && trim.duration == clip.duration &&
            source.sourceIn in 0L..(Long.MAX_VALUE - clip.duration)
    }?.sourceIn
    return CraftTimelinePanelOfferBasis(
        projectId = state.projectId,
        revision = state.revision,
        panel = state.panel,
        sequenceId = sequenceId,
        clipId = clip.id,
        track = clip.track,
        start = clip.start,
        endExclusive = end,
        sourceIn = sourceIn,
        sourceOut = sourceIn?.plus(clip.duration),
        sequenceDuration = state.duration,
        candidates = candidates,
    )
}

private fun canSuggestSound(state: CraftWorkspaceState, clip: CraftClip, endExclusive: Long, previewable: Set<String>): Boolean {
    if (!state.gainAuditionExperimentalAvailable) return false
    val firstSample = craftGainSampleAtTick(state.time, state.sampleRate) ?: return false
    val lastSample = craftGainSampleAtTick(endExclusive, state.sampleRate) ?: return false
    if (lastSample <= firstSample) return false
    val gain = clip.gainSnapshot
    if (CRAFT_CLIP_GAIN_COMMAND in previewable && gain != null && gain.clipId == clip.id && !gain.trackMuted) return true
    val track = state.audioTrackMuteContext ?: return false
    return CRAFT_AUDIO_TRACK_MUTE_COMMAND in previewable && craftAudioTrackMuteValid(
        track, state.revision, state.clips, state.time, craftAudioTrackMuteParameters(track),
    )
}

private fun canSuggestTitles(state: CraftWorkspaceState, clip: CraftClip, context: CraftVideoTitleContext?): Boolean {
    if (context == null || context.time != state.time || context.selection != listOf(clip.id) ||
        context.ticksPerFrame <= 0
    ) return false
    // The title command accepts spans of at least 0.01 seconds, including at high frame rates.
    val probeFrames = ((2_540_160_000L - 1) / context.ticksPerFrame + 1).coerceIn(1, 300).toInt()
    return craftVideoTitlePlan(
        context, state.revision, CraftVideoTitleDraft("Title", probeFrames, context.width / 2, context.height / 2, 100),
    ) != null
}

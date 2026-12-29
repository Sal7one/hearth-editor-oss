package dev.hearth.editor.core

/** Presence only: a read-only survey does not replay or reconcile legacy history. */
enum class LegacyCompanionPresence { ABSENT, PRESENT, UNKNOWN }

enum class LegacyCraftBlocker {
    NATIVE_CONVERSION_NOT_IMPLEMENTED,
    SOURCE_ASSETS_NOT_VERIFIED,
    RENDERED_OUTPUT_PARITY_NOT_VERIFIED,
    EDITABLE_HISTORY_PARITY_NOT_VERIFIED,
    PHOTO_EDITS_NOT_MAPPED,
    VIDEO_TIMELINE_NOT_MAPPED,
    CHECKPOINT_OR_JOURNAL_NOT_RECONCILED,
    INTERRUPTED_MIRROR_WRITE_POSSIBLE,
}

/** Counts describe the observed mirror only; they do not describe any un-replayed journal. */
data class LegacyCraftCompatibilityReport(
    val sourceKind: ProjectKind,
    val assetCount: Int,
    val appliedPhotoEditKinds: Map<PhotoEditKind, Int>,
    val redoPhotoEditCount: Int,
    val timelineTrackCount: Int,
    val timelineClipCount: Int,
    val hasVideoHistory: Boolean,
    val checkpoint: LegacyCompanionPresence,
    val journal: LegacyCompanionPresence,
    val interruptedMirror: LegacyCompanionPresence,
    val blockers: Set<LegacyCraftBlocker>,
)

/**
 * Honest preflight only. Never executes or authorizes a conversion: native state/history semantics,
 * source assets and decoded output still require proof, including for an unedited project.
 */
fun legacyCraftCompatibility(
    project: EditorProject,
    checkpoint: LegacyCompanionPresence,
    journal: LegacyCompanionPresence,
    interruptedMirror: LegacyCompanionPresence,
): LegacyCraftCompatibilityReport {
    project.validate()
    val blockers = mutableSetOf(
        LegacyCraftBlocker.NATIVE_CONVERSION_NOT_IMPLEMENTED,
        LegacyCraftBlocker.SOURCE_ASSETS_NOT_VERIFIED,
        LegacyCraftBlocker.RENDERED_OUTPUT_PARITY_NOT_VERIFIED,
        LegacyCraftBlocker.EDITABLE_HISTORY_PARITY_NOT_VERIFIED,
    )
    if (project.photoEdits.isNotEmpty() || project.redoEdits.isNotEmpty()) blockers += LegacyCraftBlocker.PHOTO_EDITS_NOT_MAPPED
    if (project.tracks.isNotEmpty() || project.videoHistory != null) blockers += LegacyCraftBlocker.VIDEO_TIMELINE_NOT_MAPPED
    if (checkpoint != LegacyCompanionPresence.ABSENT || journal != LegacyCompanionPresence.ABSENT)
        blockers += LegacyCraftBlocker.CHECKPOINT_OR_JOURNAL_NOT_RECONCILED
    if (interruptedMirror != LegacyCompanionPresence.ABSENT) blockers += LegacyCraftBlocker.INTERRUPTED_MIRROR_WRITE_POSSIBLE
    return LegacyCraftCompatibilityReport(
        project.kind, project.assets.size, project.photoEdits.groupingBy { it.kind }.eachCount(),
        project.redoEdits.size, project.tracks.size, project.tracks.sumOf { it.clips.size },
        project.videoHistory != null, checkpoint, journal, interruptedMirror, blockers.toSet(),
    )
}

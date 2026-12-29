package dev.hearth.editor.core

/** A copy of original media, not a converted project or retained editing history. */
sealed interface LegacyOriginalPhotoCopyEligibility {
    data class Eligible(val assetId: String, val relativePath: String) : LegacyOriginalPhotoCopyEligibility
    data class Blocked(val reasons: Set<LegacyOriginalPhotoCopyBlocker>) : LegacyOriginalPhotoCopyEligibility
}

enum class LegacyOriginalPhotoCopyBlocker {
    NOT_A_PHOTO,
    LEGACY_HISTORY_OR_EDITS_PRESENT,
    MULTIPLE_OR_UNSUPPORTED_ASSETS,
    UNRESOLVED_CHECKPOINT_OR_JOURNAL,
    MIRROR_RECOVERY_MAY_BE_PENDING,
}

/**
 * Deliberately narrow preliminary check only. An eligible source still needs asset ownership,
 * copy/integrity verification, native import and decoded-output evidence; it is not a migration.
 */
fun legacyOriginalPhotoCopyEligibility(
    project: EditorProject,
    checkpoint: LegacyCompanionPresence,
    journal: LegacyCompanionPresence,
    interruptedMirror: LegacyCompanionPresence,
): LegacyOriginalPhotoCopyEligibility {
    project.validate()
    val reasons = mutableSetOf<LegacyOriginalPhotoCopyBlocker>()
    if (project.kind != ProjectKind.PHOTO) reasons += LegacyOriginalPhotoCopyBlocker.NOT_A_PHOTO
    if (project.photoEdits.isNotEmpty() || project.redoEdits.isNotEmpty() || project.photoUndoGroups != null ||
        project.photoRedoGroups != null || project.tracks.isNotEmpty() || project.videoHistory != null)
        reasons += LegacyOriginalPhotoCopyBlocker.LEGACY_HISTORY_OR_EDITS_PRESENT
    val asset = project.assets.singleOrNull()
    if (asset == null || asset.kind != AssetKind.PHOTO || asset.linkedPhoto != null ||
        asset.relativePath.split('/').let { it.size != 2 || it.first() != "assets" ||
            !it.last().matches(Regex("[A-Za-z0-9._-]{1,255}")) })
        reasons += LegacyOriginalPhotoCopyBlocker.MULTIPLE_OR_UNSUPPORTED_ASSETS
    if (checkpoint != LegacyCompanionPresence.ABSENT || journal != LegacyCompanionPresence.ABSENT)
        reasons += LegacyOriginalPhotoCopyBlocker.UNRESOLVED_CHECKPOINT_OR_JOURNAL
    if (interruptedMirror != LegacyCompanionPresence.ABSENT)
        reasons += LegacyOriginalPhotoCopyBlocker.MIRROR_RECOVERY_MAY_BE_PENDING
    if (reasons.isNotEmpty()) return LegacyOriginalPhotoCopyEligibility.Blocked(reasons.toSet())
    return LegacyOriginalPhotoCopyEligibility.Eligible(requireNotNull(asset).id, asset.relativePath)
}

package com.sal7one.heartheditor

import android.graphics.Bitmap
import dev.hearth.core.model.UserPreferences
import dev.hearth.editor.core.EditorProject

internal data class EditorSessionState(
    val projects: List<EditorProject> = emptyList(),
    val project: EditorProject? = null,
    val image: Bitmap? = null,
    val loading: Boolean = true,
    val working: String? = null,
    val projectError: String? = null,
    val recoveryIssues: List<ProjectLoadIssue> = emptyList(),
    val preservedVersions: List<RecoveryVersion> = emptyList(),
    val preferences: UserPreferences = UserPreferences(),
    /** Changes only when the user explicitly discards a tool draft. */
    val draftGeneration: Int = 0,
) {
    val busy: Boolean
        get() = loading || working != null
}

package com.sal7one.heartheditor

import dev.hearth.editor.core.EditorProject

internal data class ProjectLoadIssue(val id: String, val message: String)

internal data class ProjectScan(
    val projects: List<EditorProject>,
    val issues: List<ProjectLoadIssue>,
)

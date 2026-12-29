package dev.hearth.feature.workflows

import dev.hearth.core.model.MediaProjectKind
import dev.hearth.core.model.ProposalDecision
import dev.hearth.core.model.WorkflowStep

sealed interface StudioAction {
    data object Back : StudioAction

    data class SaveTemplate(
        val name: String,
        val kind: MediaProjectKind,
        val width: Int,
        val height: Int,
    ) : StudioAction

    data class DeleteTemplate(val id: String) : StudioAction

    data class SaveWorkflow(val name: String, val steps: List<WorkflowStep>) : StudioAction

    data class DeleteWorkflow(val id: String) : StudioAction

    data class OpenWorkflow(val id: String) : StudioAction

    data object OpenWorkflows : StudioAction

    data class Review(val id: String, val decision: ProposalDecision) : StudioAction
}

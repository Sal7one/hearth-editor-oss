package dev.hearth.core.data

import dev.hearth.core.model.*

data class HearthRepositories(
    val projects: RecordRepository<ProjectSummary>,
    val preferences: PreferencesRepository,
    val jobs: JobRepository,
    val presets: RecordRepository<ExportPreset>,
    val templates: RecordRepository<ProjectTemplate>,
    val workflows: RecordRepository<WorkflowDefinition>,
    val proposals: ProposalRepository,
    val craftRecipes: RecordRepository<SavedCraftRecipe>,
)

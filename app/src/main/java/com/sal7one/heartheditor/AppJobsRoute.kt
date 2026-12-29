package com.sal7one.heartheditor

import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import dev.hearth.core.data.HearthRepositories
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.JobState
import dev.hearth.core.navigation.Screen
import dev.hearth.feature.export.*

@Composable
internal fun AppJobsRoute(
    repositories: HearthRepositories?,
    language: AppLanguage,
    model: EditorViewModel,
) {
    val session = model.session.collectAsState().value
    val repositoryOpenError = model.repositoryOpenError.collectAsState().value
    val jobs =
        if (repositories == null) emptyList() else repositories.jobs.records.collectAsState().value
    val events =
        if (repositories == null) emptyList() else repositories.jobs.events.collectAsState().value
    var expandedId by rememberSaveable { mutableStateOf<String?>(null) }
    val availableProjectIds = session.projects.map { it.id }.toSet()
    val repositoryStatus = jobsRepositoryStatus(repositories != null, repositoryOpenError, language)
    val openableIds =
        jobs
            .filter {
                it.state == JobState.SUCCEEDED &&
                    it.projectId != null &&
                    it.projectId in availableProjectIds
            }
            .map { it.id }
            .toSet()
    JobsScreen(
        JobsState(
            language = language,
            jobs = jobs,
            events = events,
            expandedJobId = expandedId,
            openableIds = openableIds,
            loading = repositoryStatus.loading,
            error = repositoryStatus.error,
            canRetryLoad = repositoryStatus.canRetryLoad,
        ),
        { action ->
            when (action) {
                JobsAction.Back,
                JobsAction.Home -> model.root(Screen.HOME)
                JobsAction.Agents -> model.root(Screen.AGENTIC_STUDIO)
                JobsAction.Library -> model.root(Screen.LIBRARY)
                JobsAction.Settings -> model.navigate(Screen.SETTINGS)
                JobsAction.Refresh -> if (repositoryStatus.canRetryLoad) model.retryRepositoryOpen()
                is JobsAction.Open ->
                    if (action.id in openableIds)
                        jobs.firstOrNull { it.id == action.id }?.projectId?.let(model::openProject)
                is JobsAction.Details ->
                    expandedId = if (expandedId == action.id) null else action.id
                else -> Unit
            }
        },
        Modifier.safeDrawingPadding(),
    )
}

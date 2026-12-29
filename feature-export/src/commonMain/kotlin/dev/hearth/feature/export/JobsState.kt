package dev.hearth.feature.export

import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.JobEvent
import dev.hearth.core.model.JobRecord

data class JobsState(
    val language: AppLanguage = AppLanguage.EN,
    val jobs: List<JobRecord> = emptyList(),
    val events: List<JobEvent> = emptyList(),
    val expandedJobId: String? = null,
    val openableIds: Set<String> = emptySet(),
    val cancellableIds: Set<String> = emptySet(),
    val retryableIds: Set<String> = emptySet(),
    val progressKnownIds: Set<String> = emptySet(),
    val runsInBackground: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
    val canRetryLoad: Boolean = false,
)

sealed interface JobsAction {
    data object Back : JobsAction

    data object Settings : JobsAction

    data object Home : JobsAction

    data object Agents : JobsAction

    data object Library : JobsAction

    data object Refresh : JobsAction

    data class Cancel(val id: String) : JobsAction

    data class Retry(val id: String) : JobsAction

    data class Open(val id: String) : JobsAction

    data class Details(val id: String) : JobsAction
}

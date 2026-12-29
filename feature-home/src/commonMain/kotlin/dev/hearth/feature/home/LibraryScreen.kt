package dev.hearth.feature.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlinx.coroutines.launch

@Composable
fun LibraryScreen(
    state: HomeState,
    onAction: (HomeAction) -> Unit,
    modifier: Modifier = Modifier,
    thumbnail: @Composable (String, Modifier) -> Unit,
    onReviewLegacy: (() -> Unit)? = null,
) {
    val copy = HomeCopy.forLanguage(state.language)
    var savedFilter by rememberSaveable { mutableStateOf(LibraryFilter.ALL.name) }
    val filter = LibraryFilter.restore(savedFilter)
    val projects = remember(state.projects, state.query, filter) { filter.apply(state.projects, state.query) }
    val columns = if (LocalDensity.current.fontScale > 1.35f) 1 else 2
    val listState = rememberLazyListState()
    val searchFocus = remember { FocusRequester() }
    val searchPosition = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    HearthScaffold(modifier, bottomBar = { HomeBottomBar(2, copy, onAction) }) {
        LazyColumn(
            Modifier.fillMaxSize().hearthTag("library.content"),
            state = listState,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "search_header") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    HomeHeader(
                        copy,
                        { onAction(HomeAction.Settings) },
                        {
                            searchFocus.requestFocus()
                            scope.launch { searchPosition.bringIntoView() }
                        },
                    )
                    Text(
                        copy.library,
                        style = HearthType.title,
                        color = HearthColors.textPrimary,
                        modifier = Modifier.semantics { heading() },
                    )
                    HearthTextField(
                        state.query,
                        { onAction(HomeAction.Search(it)) },
                        label = copy.search,
                        modifier =
                            Modifier.fillMaxWidth()
                                .hearthTag("library.search")
                                .focusRequester(searchFocus)
                                .bringIntoViewRequester(searchPosition),
                    )
                    LibraryFilterBar(filter, copy) { savedFilter = it.name }
                    Text(
                        copy.projectCount(projects.size),
                        style = HearthType.caption,
                        color = HearthColors.textSecondary,
                        modifier = Modifier.hearthTag("library.result_count"),
                    )
                }
            }
            if (state.recoveryCount > 0)
                item(key = "recovery") {
                    ProjectAttentionCard(state.recoveryCount, copy) {
                        onAction(HomeAction.Recovery)
                    }
                }
            if (projects.isEmpty())
                item(key = "empty") {
                    LibraryEmptyState(
                        state.projects.isEmpty(),
                        copy,
                        onAction,
                    ) {
                        savedFilter = LibraryFilter.ALL.name
                        onAction(HomeAction.Search(""))
                    }
                }
            items(projects.chunked(columns), key = { "projects.${it.first().id}" }) { row ->
                Row(Modifier.fillMaxWidth().animateItem(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { project ->
                        RecentProjectCard(
                            project,
                            copy,
                            { onAction(HomeAction.Open(project.id)) },
                            Modifier.weight(1f),
                            thumbnail,
                        )
                    }
                    if (row.size < columns) Spacer(Modifier.weight(1f))
                }
            }
            item(key = "studio") {
                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    QuickActionCard(
                        copy.templates,
                        HearthIconName.Library,
                        HearthColors.photo,
                        { onAction(HomeAction.Templates) },
                        Modifier.weight(1f).hearthTag("library.templates"),
                    )
                    QuickActionCard(
                        copy.workflows,
                        HearthIconName.Adjust,
                        HearthColors.video,
                        { onAction(HomeAction.Workflows) },
                        Modifier.weight(1f).hearthTag("library.workflows"),
                    )
                }
            }
            if (projects.isNotEmpty())
                item(key = "browse") {
                    HearthButton(
                        copy.browseFiles,
                        { onAction(HomeAction.BrowseFiles) },
                        Modifier.fillMaxWidth().hearthTag("library.browse_files"),
                        icon = HearthIconName.Folder,
                        variant = HearthButtonVariant.Secondary,
                    )
                }
            if (state.editableProjectsAvailable)
                item(key = "open_editable") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        HearthButton(
                            copy.openEditableProject,
                            { onAction(HomeAction.OpenEditableProject) },
                            Modifier.fillMaxWidth().hearthTag("library.open_editable_project"),
                            icon = HearthIconName.Library,
                            variant = HearthButtonVariant.Quiet,
                            compact = true,
                        )
                        Text(
                            copy.openEditableProjectHint,
                            style = HearthType.caption,
                            color = HearthColors.textTertiary,
                        )
                    }
                }
            if (onReviewLegacy != null)
                item(key = "legacy_craft_review") {
                    HearthButton(
                        when (state.language) {
                            dev.hearth.core.model.AppLanguage.AR -> "مراجعة نقل مشروع قديم"
                            dev.hearth.core.model.AppLanguage.ZH -> "检查旧项目迁移状态"
                            else -> "Review legacy project migration"
                        },
                        onReviewLegacy,
                        Modifier.fillMaxWidth().hearthTag("library.legacy_migration_review"),
                        variant = HearthButtonVariant.Quiet,
                        compact = true,
                    )
                }
        }
    }
}

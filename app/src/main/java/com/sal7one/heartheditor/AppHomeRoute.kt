package com.sal7one.heartheditor

import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthButton
import androidx.compose.ui.Modifier
import dev.hearth.core.model.MediaProjectKind
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.navigation.Screen
import dev.hearth.editor.core.ProjectKind
import dev.hearth.feature.home.*

@Composable
internal fun AppHomeRoute(
    session: EditorSessionState,
    screen: Screen,
    onPhoto: () -> Unit,
    onVideo: () -> Unit,
    onBrowseFiles: () -> Unit,
    model: EditorViewModel,
    craft: CraftViewModel,
    craftProjects: List<CraftProject>,
    craftIncidents: List<CraftProjectIncident>,
) {
    var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var showCraftRecovery by remember { mutableStateOf(false) }
    var showLegacySurvey by remember { mutableStateOf(false) }
    fun text(en: String, ar: String, zh: String) = when(session.preferences.language) {
        AppLanguage.AR -> ar
        AppLanguage.ZH -> zh
        else -> en
    }
    val language = session.preferences.language
    val projects =
        remember(craftProjects, session.projects, language) {
            val savedLabel = when (language) {
                AppLanguage.AR -> "محفوظ"
                AppLanguage.ZH -> "已保存"
                else -> "Saved"
            }
            craftProjects.map {
                HomeProject(
                    it.id,
                    it.title,
                    if (it.photo) MediaProjectKind.PHOTO else MediaProjectKind.VIDEO,
                    savedLabel,
                )
            } + session.projects.map { project ->
                HomeProject(
                    project.id,
                    project.title,
                    if (project.kind == ProjectKind.PHOTO) MediaProjectKind.PHOTO
                    else MediaProjectKind.VIDEO,
                    if (project.kind == ProjectKind.PHOTO)
                        HomeProjectDetails.photo(project.photoEdits.size, language)
                    else
                        HomeProjectDetails.video(
                            project.tracks
                                .flatMap { it.clips }
                                .maxOfOrNull { it.startUs + it.durationUs } ?: 0,
                            language,
                        ),
                )
            }
        }
    val recoveryCount =
        remember(session.recoveryIssues, session.preservedVersions, craftIncidents) {
            (session.recoveryIssues.map { it.id } + session.preservedVersions.map { it.projectId })
                .toSet()
                .size + craftIncidents.size
        }
    val state =
        HomeState(
            projects,
            language,
            query,
            recoveryCount,
            BuildConfig.PROJECT_BUNDLE_AVAILABLE,
        )
    val action: (HomeAction) -> Unit = {
        when (it) {
            HomeAction.Photo -> onPhoto()
            is HomeAction.CreateBlankCanvas -> craft.createBlankPhotoCanvas(it.spec)
            HomeAction.Video -> onVideo()
            HomeAction.BrowseFiles -> onBrowseFiles()
            HomeAction.OpenEditableProject -> model.prepareImportPicker(OsPickerKind.PROJECT_IMPORT)
            HomeAction.Link -> model.navigate(Screen.LINK_INTAKE)
            HomeAction.Recovery -> if (craftIncidents.isEmpty()) model.navigate(Screen.RECOVERY) else showCraftRecovery = true
            HomeAction.Settings -> model.navigate(Screen.SETTINGS)
            HomeAction.Library -> model.root(Screen.LIBRARY)
            HomeAction.Agents -> model.root(Screen.AGENTIC_STUDIO)
            HomeAction.Home -> model.root(Screen.HOME)
            HomeAction.Jobs -> model.root(Screen.JOBS)
            HomeAction.Templates -> model.navigate(Screen.TEMPLATES)
            HomeAction.Workflows -> model.navigate(Screen.WORKFLOWS)
            is HomeAction.Open -> if(craftProjects.any{item->item.id==it.id})craft.open(it.id) else model.openProject(it.id)
            is HomeAction.Search -> query = it.query
        }
    }
    val thumbnail: @Composable (String, Modifier) -> Unit = { id, modifier ->
        val native=craftProjects.firstOrNull{it.id==id}
        if(native!=null)CraftProjectThumbnail(native,craft.store,modifier)
        else ProjectThumbnail(session.projects.firstOrNull { it.id == id }, model.projectStore, modifier)
    }
    if (screen == Screen.LIBRARY)
        LibraryScreen(state, action, Modifier.safeDrawingPadding(), thumbnail = thumbnail,
            onReviewLegacy = if (session.projects.isNotEmpty()) ({ showLegacySurvey = true }) else null)
    else HomeScreen(state, action, Modifier.safeDrawingPadding(), thumbnail = thumbnail)
    if (showCraftRecovery) AlertDialog(
        onDismissRequest = { showCraftRecovery = false },
        title = { Text(text("Project recovery", "استعادة المشاريع", "项目恢复")) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            craftIncidents.forEach { issue -> Text("${issue.title ?: issue.directoryName}: ${issue.message}") }
        } },
        confirmButton = { HearthButton(text("Close", "إغلاق", "关闭"), { showCraftRecovery = false }) },
        dismissButton = { HearthButton(text("Other recovery", "استعادة أخرى", "其他恢复"), { showCraftRecovery = false; model.navigate(Screen.RECOVERY) }) },
    )
    if (showLegacySurvey) LegacyCraftSurveyDialog(
        session.projects, session.preferences.language, onClose = { showLegacySurvey = false },
    )
}

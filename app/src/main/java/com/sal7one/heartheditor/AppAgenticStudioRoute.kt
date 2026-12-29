package com.sal7one.heartheditor

import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import dev.hearth.core.data.DataResult
import dev.hearth.core.data.HearthRepositories
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.CraftRecipeCollection
import dev.hearth.core.model.SavedCraftRecipe
import dev.hearth.core.navigation.Screen
import dev.hearth.feature.workflows.AgenticStudioAction
import dev.hearth.feature.workflows.AgenticStudioScreen
import dev.hearth.feature.workflows.AgenticStudioUiState
import dev.hearth.feature.workflows.AgenticTargetProject
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

@Composable
internal fun AppAgenticStudioRoute(
    repositories: HearthRepositories?,
    language: AppLanguage,
    model: EditorViewModel,
    craft: CraftViewModel,
    craftProjects: List<CraftProject>,
    onOpenAiModels: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val emptyRecipes = remember { MutableStateFlow<List<SavedCraftRecipe>>(emptyList()) }
    val allRecipes by (repositories?.craftRecipes?.records ?: emptyRecipes).collectAsState()
    val savedWorkflows =
        remember(allRecipes) {
            allRecipes
                .filter { it.collection == CraftRecipeCollection.WORKFLOW }
                .sortedByDescending { it.updatedAtEpochMs }
        }
    val svgConfig by craft.workshopCredentials.unlimitedSvg.collectAsState()
    val svgLocal by UnlimitedSvgLocalStore.state.collectAsState()
    val layerGenConfig by craft.workshopCredentials.layerGen.collectAsState()
    val cloudProviders by craft.workshopCredentials.configured.collectAsState()
    val session by craft.workshopUi.collectAsState()
    val selected = session.cloudModel?.takeIf { it.provider in cloudProviders && it.genUi }
    var choosingModel by remember { mutableStateOf(false) }
    val aiDownloads by AiModelDownloads.state.collectAsState()
    val d3LocalReady = CraftAssistantBackend.entries.any {
        aiDownloads.status(it) != CraftAssistantModelStatus.MISSING && craft.canRankLooks(it)
    }
    val targets =
        remember(craftProjects) {
            val format = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
            craftProjects.map { AgenticTargetProject(it.id, it.title, it.photo, format.format(java.util.Date(it.updated))) }
        }

    val uiState =
        AgenticStudioUiState(
            language = language,
            savedWorkflows = savedWorkflows,
            targetProjects = targets,
            svgServerConfigured = svgConfig.isReady(svgLocal.installed),
            svgServerLabel = svgConfig.activeLabel(svgLocal.installed),
            cloudConfiguredCount = cloudProviders.size,
            cloudModelLabel = selected?.let { "${it.provider.label} · ${it.name}" },
            d3LocalReady = d3LocalReady,
            layerGenConfigured = layerGenConfig.configured,
            layerGenLabel = layerGenConfig.hostLabel,
        )

    AgenticStudioScreen(
        onProductDemo = { craft.demoDirector.open() },
        state = uiState,
        onAction = { action ->
            when (action) {
                AgenticStudioAction.Home -> model.root(Screen.HOME)
                AgenticStudioAction.Library -> model.root(Screen.LIBRARY)
                AgenticStudioAction.Jobs -> model.root(Screen.JOBS)
                AgenticStudioAction.Settings -> model.navigate(Screen.SETTINGS)
                AgenticStudioAction.OpenAiModels -> onOpenAiModels()
                AgenticStudioAction.ChooseChatModel -> choosingModel = true
                is AgenticStudioAction.AskProject -> craft.askProject(action.projectId, action.text, selected)
                is AgenticStudioAction.OpenChat -> craft.openWithChat(action.projectId)
                is AgenticStudioAction.ImportChat -> craft.importWithChat(action.photo)
                is AgenticStudioAction.RunOnProject ->
                    craft.openWithWorkshopRecipe(action.projectId, action.title, action.recipe)
                is AgenticStudioAction.ImportAndRun ->
                    craft.importWithWorkshopRecipe(action.photo, action.title, action.recipe)
                is AgenticStudioAction.SaveCustomWorkflow -> {
                    val repo = repositories?.craftRecipes
                    if (repo == null) {
                        model.message(
                            aiText(
                                language,
                                "Storage is still opening. Try saving again in a moment.",
                                "جارٍ فتح التخزين. أعد المحاولة بعد لحظة.",
                                "存储仍在打开中，请稍后再试。",
                            )
                        )
                    } else {
                        scope.launch {
                            val id = action.existingId
                            if (id != null && repo.records.value.none {
                                    it.id == id && it.collection == CraftRecipeCollection.WORKFLOW &&
                                        it.recipe.kind == action.recipe.kind
                                }) {
                                model.message(aiText(language, "That workflow is no longer available.",
                                    "لم يعد سير العمل متاحًا.", "该工作流已不可用。"))
                                return@launch
                            }
                            val record =
                                SavedCraftRecipe(
                                    id = id ?: "agent-" + UUID.randomUUID().toString(),
                                    name = action.name.trim().take(100),
                                    collection = CraftRecipeCollection.WORKFLOW,
                                    recipe = action.recipe,
                                    updatedAtEpochMs = System.currentTimeMillis(),
                                )
                            when (val result = repo.upsert(record)) {
                                is DataResult.Success ->
                                    model.message(
                                        aiText(
                                            language,
                                            "Saved agent workflow “${record.name}”.",
                                            "تم حفظ سير العمل «${record.name}».",
                                            "已保存智能体工作流“${record.name}”。",
                                        )
                                    )
                                is DataResult.Failure ->
                                    model.message(
                                        result.error.message.ifBlank {
                                            aiText(
                                                language,
                                                "Could not save custom workflow.",
                                                "تعذّر حفظ سير العمل المخصّص.",
                                                "无法保存自定义工作流。",
                                            )
                                        }
                                    )
                            }
                        }
                    }
                }
                is AgenticStudioAction.DeleteCustomWorkflow -> {
                    val repo = repositories?.craftRecipes ?: return@AgenticStudioScreen
                    scope.launch {
                        when (val result = repo.delete(action.id)) {
                            is DataResult.Success ->
                                model.message(
                                    aiText(
                                        language,
                                        "Removed custom workflow.",
                                        "تم حذف سير العمل المخصّص.",
                                        "已移除自定义工作流。",
                                    )
                                )
                            is DataResult.Failure ->
                                model.message(
                                    result.error.message.ifBlank {
                                        aiText(
                                            language,
                                            "Could not remove workflow.",
                                            "تعذّر حذف سير العمل.",
                                            "无法移除工作流。",
                                        )
                                    }
                                )
                        }
                    }
                }
            }
        },
        modifier = Modifier.safeDrawingPadding(),
    )
    if (choosingModel) WorkshopModelPicker(
        craft, selected, CraftAssistantBackend.D3_EDGE, language, { choosingModel = false }, onOpenAiModels,
        studio = true,
    )
}

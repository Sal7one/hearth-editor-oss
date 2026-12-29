package com.sal7one.heartheditor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import dev.hearth.core.automation.TemplateCandidate
import dev.hearth.core.data.HearthRepositories
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.CraftEditRecipe
import dev.hearth.core.model.CraftRecipeCollection
import dev.hearth.core.model.MediaProjectKind
import dev.hearth.core.model.ProjectTemplate
import dev.hearth.core.navigation.Screen
import dev.hearth.core.ui.*
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.ProjectKind
import dev.hearth.feature.workflows.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun AppStudioRoute(
    screen: Screen,
    repositories: HearthRepositories?,
    language: AppLanguage,
    onAction: (StudioAction) -> Unit,
    workflowId: String? = null,
    error: String? = null,
    projects: List<EditorProject> = emptyList(),
    templateApply: TemplateApplyAdapter? = null,
    onApplyTemplate: (templateId: String, reviewed: TemplateCandidate) -> Unit = { _, _ -> },
    craftProjects: List<CraftProject> = emptyList(),
    onUseRecipe: (String, String, CraftEditRecipe) -> Unit = { _, _, _ -> },
) {
    if (repositories == null) {
        val opening = error == null
        val title =
            when (language) {
                AppLanguage.EN -> if (opening) "Opening studio…" else "Studio unavailable"
                AppLanguage.AR -> if (opening) "جارٍ فتح الاستوديو…" else "الاستوديو غير متاح"
                AppLanguage.ZH -> if (opening) "正在打开工作区…" else "工作区不可用"
            }
        val detail =
            error
                ?: when (language) {
                    AppLanguage.EN -> "Opening your saved plans and templates."
                    AppLanguage.AR -> "جارٍ فتح الخطط والقوالب المحفوظة."
                    AppLanguage.ZH -> "正在打开已保存的计划和模板。"
                }
        HearthScaffold(
            Modifier.safeDrawingPadding(),
            topBar = {
                HearthTopBar(title, onBack = { onAction(StudioAction.Back) })
            },
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                HearthEmptyState(title, detail, HearthIconName.Library)
            }
        }
        return
    }
    val templates by repositories.templates.records.collectAsState()
    val workflows by repositories.workflows.records.collectAsState()
    val proposals by repositories.proposals.records.collectAsState()
    var recipeLibrary by remember { mutableStateOf(false) }
    var chosenRecipe by remember { mutableStateOf<Pair<String, CraftEditRecipe>?>(null) }
    val category =
        if (screen == Screen.TEMPLATES) CraftRecipeCollection.TEMPLATE
        else CraftRecipeCollection.WORKFLOW
    fun tr(en: String, ar: String, zh: String) = aiText(language, en, ar, zh)
    val recipeEntry: @Composable () -> Unit = {
        HearthButton(
            if (category == CraftRecipeCollection.TEMPLATE)
                tr("Craft templates", "قوالب Craft", "Craft 模板")
            else tr("Craft workflows", "سير عمل Craft", "Craft 工作流"),
            { recipeLibrary = true },
            Modifier.fillMaxWidth().hearthTag("studio.craft_recipes"),
            icon = HearthIconName.Library,
        )
    }
    when (screen) {
        Screen.TEMPLATES ->
            TemplatesScreen(
                templates,
                onAction,
                language = language,
                photoTargets =
                    templateApply?.let {
                        projects
                            .filter { it.kind == ProjectKind.PHOTO }
                            .map { TemplateTarget(it.id, it.title) }
                    },
                reviewState = { templateId, projectId, attempt ->
                    templateReview(
                        templateApply,
                        templates.firstOrNull { it.id == templateId },
                        projectId,
                        attempt,
                    )
                },
                onApply = { templateId, reviewed ->
                    onApplyTemplate(templateId, reviewed.candidate)
                },
                recipeLibrary = recipeEntry,
            )
        Screen.AUTOMATION_REVIEW -> AutomationReviewScreen(proposals, onAction, language = language)
        Screen.WORKFLOW_DETAIL ->
            WorkflowDetailScreen(
                workflows.firstOrNull { it.id == workflowId },
                onAction,
                language = language,
            )
        else ->
            WorkflowsScreen(workflows, onAction, language = language, recipeLibrary = recipeEntry)
    }
    if (recipeLibrary)
        WorkshopRecipeLibrary(
            repositories.craftRecipes,
            language,
            category,
            null,
            { recipeLibrary = false },
        ) { title, recipe ->
            recipeLibrary = false
            chosenRecipe = title to recipe
        }
    chosenRecipe?.let { (title, recipe) ->
        val targets = craftProjects.filter { it.photo == (recipe.kind == MediaProjectKind.PHOTO) }
        HearthSheet(
            tr("Choose a project", "اختر مشروعًا", "选择项目"),
            { chosenRecipe = null },
            tr("Close", "إغلاق", "关闭"),
            height = HearthSheetHeight.Full,
            dismissOnDrag = false,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (targets.isEmpty())
                    Text(
                        tr(
                            "Open a compatible Craft project to preview this recipe.",
                            "افتح مشروع Craft متوافقًا لمعاينة الوصفة.",
                            "打开兼容的 Craft 项目以预览配方。",
                        ),
                        style = HearthType.body,
                        color = HearthColors.textSecondary,
                    )
                targets.forEach { target ->
                    HearthButton(
                        target.title,
                        {
                            chosenRecipe = null
                            onUseRecipe(target.id, title, recipe)
                        },
                        Modifier.fillMaxWidth(),
                        variant = HearthButtonVariant.Secondary,
                    )
                }
            }
        }
    }
}

/**
 * Loads one template review on a worker. Preview bitmaps are small and left to the garbage
 * collector, so a frame drawn during a key change never touches a recycled bitmap.
 */
@Composable
private fun templateReview(
    adapter: TemplateApplyAdapter?,
    template: ProjectTemplate?,
    projectId: String,
    attempt: Int,
): TemplateReviewUi {
    val state by
        produceState<TemplateReviewUi>(
            TemplateReviewUi.Loading,
            adapter,
            template,
            projectId,
            attempt,
        ) {
            if (adapter == null || template == null) {
                value = TemplateReviewUi.Unavailable
                return@produceState
            }
            value = TemplateReviewUi.Loading
            value =
                try {
                    when (
                        val result =
                            withContext(Dispatchers.IO) { adapter.review(template, projectId) }
                    ) {
                        is TemplateReviewResult.Ready ->
                            TemplateReviewUi.Ready(
                                result.candidate,
                                result.projectTitle,
                                result.before.asImageBitmap(),
                                result.after.asImageBitmap(),
                            )
                        is TemplateReviewResult.Blocked ->
                            TemplateReviewUi.Blocked(result.reason, result.projectTitle)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    TemplateReviewUi.Failed(failure.message ?: failure.toString())
                }
        }
    return state
}

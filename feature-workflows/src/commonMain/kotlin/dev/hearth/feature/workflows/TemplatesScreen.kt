package dev.hearth.feature.workflows

import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.hearth.core.automation.TemplateBlock
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.MediaProjectKind
import dev.hearth.core.model.ProjectTemplate
import dev.hearth.core.ui.HearthEmptyState
import dev.hearth.core.ui.HearthIconName

/**
 * [reviewState] loads the proposed change for one template and photo; [attempt] increases when the
 * person asks to review again. [onApply] receives only a current, reviewed
 * [TemplateReviewUi.Ready].
 */
@Composable
fun TemplatesScreen(
    templates: List<ProjectTemplate>,
    onAction: (StudioAction) -> Unit,
    modifier: Modifier = Modifier,
    language: AppLanguage = AppLanguage.EN,
    photoTargets: List<TemplateTarget>? = null,
    reviewState:
        @Composable
        (templateId: String, projectId: String, attempt: Int) -> TemplateReviewUi =
        { _, _, _ ->
            TemplateReviewUi.Unavailable
        },
    onApply: (templateId: String, reviewed: TemplateReviewUi.Ready) -> Unit = { _, _ -> },
    recipeLibrary: (@Composable () -> Unit)? = null,
) {
    val strings = StudioStrings(language)
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var chooseFor by rememberSaveable { mutableStateOf<String?>(null) }
    var reviewTemplate by rememberSaveable { mutableStateOf<String?>(null) }
    var reviewProject by rememberSaveable { mutableStateOf<String?>(null) }
    // The revision first shown for this review; a later mismatch is stale, never silently
    // refreshed.
    var reviewedRevision by rememberSaveable { mutableStateOf<Long?>(null) }
    var attempt by rememberSaveable { mutableIntStateOf(0) }
    StudioScreen(
        strings.templates,
        strings.templateHeading,
        strings.templateDescription,
        "templates.list",
        language,
        { onAction(StudioAction.Back) },
        modifier,
    ) {
        recipeLibrary?.let { item("craft-templates") { it() } }
        if (templates.isEmpty())
            item("empty") {
                HearthEmptyState(strings.noTemplates, strings.templateEmpty, HearthIconName.Library)
            }
        items(templates, key = { "template:${it.id}" }) { template ->
            TemplatePresetCard(
                template,
                strings,
                { deleteId = template.id },
                if (photoTargets != null && template.kind == MediaProjectKind.PHOTO) {
                    { chooseFor = template.id }
                } else null,
            )
        }
        item("editor") {
            TemplateEditor(strings) { name, kind, width, height ->
                onAction(StudioAction.SaveTemplate(name, kind, width, height))
            }
        }
    }
    templates
        .firstOrNull { it.id == deleteId }
        ?.let { template ->
            StudioDeleteDialog(
                template.name,
                strings,
                language,
                {
                    onAction(StudioAction.DeleteTemplate(template.id))
                    deleteId = null
                },
                { deleteId = null },
            )
        }
    templates
        .firstOrNull { it.id == chooseFor }
        ?.let { template ->
            TemplateTargetDialog(
                template.name,
                photoTargets.orEmpty(),
                strings,
                { target ->
                    chooseFor = null
                    reviewTemplate = template.id
                    reviewProject = target.projectId
                    reviewedRevision = null
                    attempt++
                },
                { chooseFor = null },
            )
        }
    val template = templates.firstOrNull { it.id == reviewTemplate }
    val projectId = reviewProject
    if (template != null && projectId != null) {
        val loaded = reviewState(template.id, projectId, attempt)
        LaunchedEffect(loaded) {
            if (loaded is TemplateReviewUi.Ready && reviewedRevision == null)
                reviewedRevision = loaded.candidate.baseRevision
        }
        val first = reviewedRevision
        val shown =
            if (
                loaded is TemplateReviewUi.Ready &&
                    first != null &&
                    first != loaded.candidate.baseRevision
            )
                TemplateReviewUi.Blocked(
                    TemplateBlock.StaleRevision(first, loaded.candidate.baseRevision),
                    loaded.projectTitle,
                )
            else loaded
        val close = {
            reviewTemplate = null
            reviewProject = null
            reviewedRevision = null
        }
        TemplateReviewDialog(
            template.name,
            template.canvas,
            shown,
            strings,
            { ready ->
                close()
                onApply(template.id, ready)
            },
            {
                reviewedRevision = null
                attempt++
            },
            close,
        )
    }
}

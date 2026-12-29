package dev.hearth.feature.workflows

import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.CraftRecipeTool
import dev.hearth.core.model.MediaProjectKind

internal enum class AgenticFilter { ALL, PHOTO, VIDEO, SAVED }

internal enum class WorkflowLaunch {
    PREVIEW, VECTOR, SETUP, REPAIR;

    fun label(language: AppLanguage) = when (this) {
        PREVIEW -> agenticText(language, "Preview", "معاينة", "预览")
        VECTOR -> agenticText(language, "Vectorize", "تحويل إلى SVG", "矢量化")
        SETUP -> agenticText(language, "Set up SVG", "إعداد SVG", "设置 SVG")
        REPAIR -> agenticText(language, "Fix steps", "تصحيح الخطوات", "修正步骤")
    }
}

internal fun AgenticWorkflowCardModel.launchMode(svgConfigured: Boolean): WorkflowLaunch = when {
    recipe.hasUnsupportedVectorSteps() -> WorkflowLaunch.REPAIR
    recipe.steps.none { it.tool == CraftRecipeTool.PHOTO_VECTORIZE } -> WorkflowLaunch.PREVIEW
    !svgConfigured -> WorkflowLaunch.SETUP
    else -> WorkflowLaunch.VECTOR
}

internal fun visibleWorkflows(
    cards: List<AgenticWorkflowCardModel>,
    filter: AgenticFilter,
    query: String,
    pinned: List<String>,
    svgConfigured: Boolean,
): List<AgenticWorkflowCardModel> {
    val words = query.trim().split(' ').filter { it.isNotEmpty() }
    return cards.filter { card ->
        when (filter) {
            AgenticFilter.ALL -> true
            AgenticFilter.PHOTO -> card.kind == MediaProjectKind.PHOTO
            AgenticFilter.VIDEO -> card.kind == MediaProjectKind.VIDEO
            AgenticFilter.SAVED -> card.isCustom
        }
    }.filter { card ->
        words.all { word ->
            card.title.contains(word, ignoreCase = true) ||
                card.tagline.contains(word, ignoreCase = true) ||
                card.engineBadge.contains(word, ignoreCase = true) ||
                card.nodes.any { node ->
                    node.title.contains(word, ignoreCase = true) || node.subtitle.contains(word, ignoreCase = true)
                } ||
                card.recipe.steps.any { step ->
                    step.tool.wireId.contains(word, ignoreCase = true) ||
                        step.text?.contains(word, ignoreCase = true) == true ||
                        step.option?.contains(word, ignoreCase = true) == true
                }
        }
    }.sortedWith(
        compareByDescending<AgenticWorkflowCardModel> { it.id in pinned }
            .thenBy { it.launchMode(svgConfigured) in listOf(WorkflowLaunch.SETUP, WorkflowLaunch.REPAIR) }
    )
}

internal fun List<AgenticTargetProject>.projectChoices(
    kind: MediaProjectKind?,
    query: String,
): List<AgenticTargetProject> {
    val name = query.trim()
    return filter {
        (kind == null || it.photo == (kind == MediaProjectKind.PHOTO)) && it.title.contains(name, ignoreCase = true)
    }
}

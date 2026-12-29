package dev.hearth.feature.workflows

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.hearth.core.automation.TemplateBlock
import dev.hearth.core.automation.TemplateCandidate
import dev.hearth.core.model.CanvasSpec
import dev.hearth.core.ui.*

/** A photo project that a template may be applied to. */
data class TemplateTarget(val projectId: String, val title: String)

/** One template review, loaded by the host. Apply is offered only for a current [Ready] state. */
sealed interface TemplateReviewUi {
    data object Unavailable : TemplateReviewUi

    data object Loading : TemplateReviewUi

    class Ready(
        val candidate: TemplateCandidate,
        val projectTitle: String,
        val before: ImageBitmap,
        val after: ImageBitmap,
    ) : TemplateReviewUi

    data class Blocked(val reason: TemplateBlock, val projectTitle: String) : TemplateReviewUi

    data class Failed(val message: String) : TemplateReviewUi
}

@Composable
internal fun TemplateTargetDialog(
    templateName: String,
    targets: List<TemplateTarget>,
    strings: StudioStrings,
    onChoose: (TemplateTarget) -> Unit,
    onDismiss: () -> Unit,
) {
    HearthSheet(
        title = strings.chooseTemplatePhoto,
        onDismissRequest = onDismiss,
        closeLabel = strings.close,
        height = HearthSheetHeight.Half,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(isolateStudioValue(templateName), style = HearthType.body)
            if (targets.isEmpty()) Text(strings.noTemplatePhotos, style = HearthType.body)
            targets.forEach { target ->
                HearthButton(
                    isolateStudioValue(target.title),
                    { onChoose(target) },
                    Modifier.fillMaxWidth().hearthTag("templates.target.${target.projectId}"),
                    icon = HearthIconName.Photo,
                    variant = HearthButtonVariant.Secondary,
                )
            }
        }
    }
}

@Composable
internal fun TemplateReviewDialog(
    templateName: String,
    canvas: CanvasSpec?,
    state: TemplateReviewUi,
    strings: StudioStrings,
    onApply: (TemplateReviewUi.Ready) -> Unit,
    onReviewAgain: () -> Unit,
    onDismiss: () -> Unit,
) {
    val action =
        when {
            state is TemplateReviewUi.Ready ->
                HearthAction(
                    "templates.apply",
                    strings.applyTemplate,
                    HearthIconName.Check,
                    { onApply(state) },
                )
            state is TemplateReviewUi.Failed ||
                (state is TemplateReviewUi.Blocked && state.reason.isStale) ->
                HearthAction(
                    "templates.review-again",
                    strings.reviewAgain,
                    HearthIconName.Refresh,
                    onReviewAgain,
                )
            else -> null
        }
    HearthSheet(
        title = strings.reviewTemplateTitle,
        onDismissRequest = onDismiss,
        closeLabel = strings.close,
        height = HearthSheetHeight.Full,
        primaryAction = action,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (state) {
                TemplateReviewUi.Unavailable ->
                    Text(strings.templateApplyUnavailable, style = HearthType.body)
                TemplateReviewUi.Loading -> {
                    HearthProgress(
                        strings.preparingTemplatePreview,
                        null,
                        isolateStudioValue(templateName),
                        Modifier.fillMaxWidth(),
                    )
                }
                is TemplateReviewUi.Ready -> ReadyReview(templateName, canvas, state, strings)
                is TemplateReviewUi.Blocked -> {
                    Text(
                        strings.templateOnPhoto(templateName, state.projectTitle),
                        style = HearthType.body,
                    )
                    Text(
                        strings.blocked(state.reason),
                        style = HearthType.body,
                        color = HearthColors.textPrimary,
                    )
                }
                is TemplateReviewUi.Failed -> Text(state.message, style = HearthType.body)
            }
        }
    }
}

@Composable
private fun ReadyReview(
    templateName: String,
    canvas: CanvasSpec?,
    state: TemplateReviewUi.Ready,
    strings: StudioStrings,
) {
    val candidate = state.candidate
    Text(strings.templateOnPhoto(templateName, state.projectTitle), style = HearthType.body)
    TemplatePreviewComparison(state, strings)
    Text(
        strings.cropSummary(
            candidate.aspectWidth,
            candidate.aspectHeight,
            candidate.before.width,
            candidate.before.height,
            candidate.after.width,
            candidate.after.height,
        ),
        style = HearthType.body,
        color = HearthColors.textPrimary,
    )
    canvas?.let { Text(strings.noResize(it.width, it.height), style = HearthType.caption) }
    Text(strings.undoRemovesTemplate, style = HearthType.caption)
    Text(strings.basedOnRevision(candidate.baseRevision), style = HearthType.caption)
}

@Composable
private fun TemplatePreviewComparison(state: TemplateReviewUi.Ready, strings: StudioStrings) {
    if (LocalDensity.current.fontScale >= 1.5f) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PreviewTile(strings.currentPhoto, state.before, Modifier.fillMaxWidth())
            PreviewTile(strings.afterTemplate, state.after, Modifier.fillMaxWidth())
        }
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PreviewTile(strings.currentPhoto, state.before, Modifier.weight(1f))
            PreviewTile(strings.afterTemplate, state.after, Modifier.weight(1f))
        }
    }
}

@Composable
private fun PreviewTile(label: String, image: ImageBitmap, modifier: Modifier) {
    Column(
        modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().heightIn(max = 160.dp), contentAlignment = Alignment.Center) {
            Image(image, null, Modifier.fillMaxWidth(), contentScale = ContentScale.Fit)
        }
        Text(label, style = HearthType.caption)
    }
}

internal val TemplateBlock.isStale: Boolean
    get() =
        this is TemplateBlock.StaleRevision ||
            this == TemplateBlock.PreviewChanged ||
            this == TemplateBlock.TemplateChanged

package com.sal7one.heartheditor

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import dev.hearth.core.navigation.Screen
import dev.hearth.editor.core.DocumentCommand
import dev.hearth.editor.core.SetBlackAndWhite
import dev.hearth.editor.core.timelineSequencePlan
import dev.hearth.feature.photo.*

@Composable
internal fun AppPhotoRoute(
    session: EditorSessionState,
    screen: Screen,
    model: EditorViewModel,
    onExport: () -> Unit,
) {
    val project = checkNotNull(session.project)
    val bitmap = checkNotNull(session.image)
    val adjustment by model.photoAdjustmentRender.collectAsState()
    val state =
        PhotoState(
            project,
            bitmap.width,
            bitmap.height,
            session.busy,
            session.preferences.showGrid,
            session.preferences.snapToGrid,
            session.preferences.language,
            session.draftGeneration,
            documentRevision = ProjectRevision.of(project),
            previewImage = adjustment.takeIf { it.base == project }?.image?.asImageBitmap(),
            previewPending = adjustment.base == project && adjustment.pending,
            previewError = adjustment.takeIf { it.base == project }?.error,
            projectBundleAvailable = BuildConfig.PROJECT_BUNDLE_AVAILABLE,
            layerIntakeAvailable = true,
            layerBoxes = androidx.compose.runtime.remember(project) { model.layerBoxes(project) },
            videoTargets =
                session.projects
                    .filter { it.kind == dev.hearth.editor.core.ProjectKind.VIDEO }
                    .map { video ->
                        VideoTarget(
                            video.id,
                            video.title,
                            runCatching { video.timelineSequencePlan().durationUs }.getOrNull(),
                        )
                    },
            videoInsertAvailable = BuildConfig.VIDEO_TRIM_AVAILABLE,
            exportEstimate =
                model.photoExportEstimate
                    .collectAsState()
                    .value
                    ?.takeIf { it.project == project }
                    ?.estimate,
        )
    val pickLayer = rememberPhotoLayerPicker(project, model)
    val action: (PhotoAction) -> Unit = {
        when (it) {
            PhotoAction.Back -> model.back()
            PhotoAction.Undo -> model.changePhoto(project, DocumentCommand.UndoPhotoEdit)
            PhotoAction.Redo -> model.changePhoto(project, DocumentCommand.RedoPhotoEdit)
            PhotoAction.SaveImage -> onExport()
            PhotoAction.ShareImage -> model.sharePhoto(project)
            is PhotoAction.SaveImageAs -> model.preparePhotoExportPicker(project, it.settings)
            is PhotoAction.ShareImageAs -> model.sharePhoto(project, it.settings)
            is PhotoAction.EstimateExport -> model.estimatePhotoExport(project, it.settings)
            PhotoAction.SaveProject -> model.prepareProjectBundlePicker(project)
            is PhotoAction.Edit -> model.changePhoto(project, DocumentCommand.AddPhotoEdit(it.edit))
            is PhotoAction.PreviewAdjustment -> model.previewPhotoAdjustment(project, it.edit)
            is PhotoAction.PreviewDocument ->
                model.previewPhotoDocument(project, it.document, screen)
            is PhotoAction.ApplyBaseDraft ->
                model.applyPhotoDraft(project, it.command, onComplete = it.onComplete) {
                    if (it.closeCrop) model.navigate(Screen.PHOTO, project.id)
                }
            is PhotoAction.ApplyLayerDraft ->
                model.applyPhotoDraft(project, it.command, it.baseRevision, it.onComplete)
            is PhotoAction.ApplyAdjustment ->
                model.changePhoto(project, DocumentCommand.AddPhotoEdit(it.edit)) {
                    model.draftChanged(false)
                }
            is PhotoAction.SetBlackAndWhite ->
                model.changePhoto(project, SetBlackAndWhite(it.enabled))
            is PhotoAction.ApplyCrop ->
                model.changePhoto(project, DocumentCommand.AddPhotoEdit(it.edit)) {
                    model.draftChanged(false)
                    model.navigate(Screen.PHOTO, project.id)
                }
            is PhotoAction.ApplyResize ->
                model.changePhoto(project, DocumentCommand.AddPhotoEdit(it.edit)) {
                    model.draftChanged(false)
                }
            is PhotoAction.DraftChanged ->
                if (
                    model.navigation.value.current.screen == screen &&
                        model.navigation.value.current.projectId == project.id
                )
                    model.draftChanged(it.dirty)
            PhotoAction.AddLayer -> pickLayer()
            is PhotoAction.ChangeLayer -> model.changePhoto(project, it.command)
            is PhotoAction.AddTextLayer -> model.addTextLayer(project, it.style)
            is PhotoAction.AddToVideo ->
                model.addPhotoToVideo(project, it.targetProjectId, it.linked)
            is PhotoAction.Page ->
                model.navigate(
                    when (it.page) {
                        PhotoPage.EDITOR -> Screen.PHOTO
                        PhotoPage.CROP -> Screen.PHOTO_CROP
                        PhotoPage.LAYERS -> Screen.PHOTO_LAYERS
                        PhotoPage.EXPORT -> Screen.PHOTO_EXPORT
                        PhotoPage.USE_IN_VIDEO -> Screen.PHOTO_TO_VIDEO
                        PhotoPage.COMPARE -> Screen.PHOTO_COMPARE
                    },
                    project.id,
                )
        }
    }
    val image: @Composable (Modifier) -> Unit = { modifier ->
        val displayed =
            adjustment.takeIf { screen != Screen.PHOTO_CROP && it.base == project }?.image ?: bitmap
        Image(displayed.asImageBitmap(), project.title, modifier, contentScale = ContentScale.Fit)
    }
    val pages = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val previousPhotoGeneration =
        rememberSaveable(project.id) { mutableIntStateOf(state.draftGeneration) }
    LaunchedEffect(screen, project.id, state.draftGeneration) {
        if (screen == Screen.PHOTO && previousPhotoGeneration.intValue != state.draftGeneration) {
            pages.removeState(
                photoPageStateKey(Screen.PHOTO, project.id, previousPhotoGeneration.intValue)
            )
            previousPhotoGeneration.intValue = state.draftGeneration
        }
    }
    // Crop only exists while its draft is active. Leaving it disposes the saveable draft,
    // so Discard cannot resurrect an old selection when Crop is opened again.
    if (screen == Screen.PHOTO_CROP) {
        PhotoCropScreen(state, action, image = image)
    } else {
        pages.SaveableStateProvider(photoPageStateKey(screen, project.id, state.draftGeneration)) {
            when (screen) {
                Screen.PHOTO_LAYERS -> PhotoLayersScreen(state, action, image = image)
                Screen.PHOTO_EXPORT -> PhotoExportScreen(state, action, image = image)
                Screen.PHOTO_TO_VIDEO -> PhotoToVideoScreen(state, action, image = image)
                else -> PhotoEditorScreen(state, action, image = image)
            }
        }
    }
}

/** A discarded photo draft must not restore from the previous page's saveable bucket. */
internal fun photoPageStateKey(screen: Screen, projectId: String, draftGeneration: Int): String =
    if (screen == Screen.PHOTO) "${screen.name}.$projectId.draft$draftGeneration"
    else "${screen.name}.$projectId"

package com.sal7one.heartheditor

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import dev.hearth.editor.core.ProjectBundleFormat

/** A new request gets a new saved registry key; callbacks close over that exact request ID. */
@Composable
internal fun OsPickerLauncher(request: OsPickerRequest?, model: EditorViewModel) {
    if (request == null) return
    key(request.id) {
        val contract = remember(request.id) { EditorPickerContract(request.kind, request.fileName) }
        val launcher =
            rememberLauncherForActivityResult(contract) { uri ->
                model.receivePickerResult(request.id, uri)
            }
        LaunchedEffect(request.id) {
            if (model.markPickerLaunched(request.id)) {
                try {
                    launcher.launch(Unit)
                } catch (error: Exception) {
                    model.pickerLaunchFailed(request.id, error.message)
                }
            }
        }
    }
}

private class EditorPickerContract(private val kind: OsPickerKind, private val name: String) :
    ActivityResultContract<Unit, Uri?>() {
    private val media = ActivityResultContracts.PickVisualMedia()
    private val file = ActivityResultContracts.OpenDocument()
    private val photo = ActivityResultContracts.CreateDocument("image/png")
    private val project = ActivityResultContracts.CreateDocument(ProjectBundleFormat.MIMETYPE)

    override fun createIntent(context: Context, input: Unit): Intent =
        when (kind) {
            OsPickerKind.PHOTO_IMPORT ->
                media.createIntent(
                    context,
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                )
            OsPickerKind.VIDEO_IMPORT,
            OsPickerKind.VIDEO_CLIP_IMPORT ->
                media.createIntent(
                    context,
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly),
                )
            OsPickerKind.FILE_IMPORT ->
                file.createIntent(
                    context,
                    if (BuildConfig.PROJECT_BUNDLE_AVAILABLE)
                        arrayOf(
                            "image/*",
                            "video/*",
                            ProjectBundleFormat.MIMETYPE,
                            "application/octet-stream",
                            "application/zip",
                        )
                    else arrayOf("image/*", "video/*"),
                )
            OsPickerKind.PROJECT_IMPORT ->
                file.createIntent(
                    context,
                    arrayOf(
                        ProjectBundleFormat.MIMETYPE,
                        "application/octet-stream",
                        "application/zip",
                    ),
                )
            // The suggested name's extension carries the chosen format's MIME type.
            OsPickerKind.PHOTO_EXPORT ->
                ActivityResultContracts.CreateDocument(
                        dev.hearth.feature.photo.PhotoExportFormat.forFileName(name)?.mimeType
                            ?: "image/png"
                    )
                    .createIntent(context, name)
            OsPickerKind.PROJECT_EXPORT -> project.createIntent(context, name)
            OsPickerKind.AUDIO_IMPORT -> file.createIntent(context, arrayOf("audio/*"))
        }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        when (kind) {
            OsPickerKind.PHOTO_IMPORT,
            OsPickerKind.VIDEO_IMPORT,
            OsPickerKind.VIDEO_CLIP_IMPORT -> media.parseResult(resultCode, intent)
            OsPickerKind.FILE_IMPORT,
            OsPickerKind.PROJECT_IMPORT -> file.parseResult(resultCode, intent)
            OsPickerKind.PHOTO_EXPORT -> photo.parseResult(resultCode, intent)
            OsPickerKind.PROJECT_EXPORT -> project.parseResult(resultCode, intent)
            OsPickerKind.AUDIO_IMPORT -> file.parseResult(resultCode, intent)
        }
}

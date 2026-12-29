package com.sal7one.heartheditor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.hearth.editor.core.EditorProject

/**
 * The P03 “Add” image picker. It is registered by the Layers route itself rather than as a shared
 * [OsPickerKind]. The project and document shown when the picker opened are captured so a late
 * result cannot add an image to a different project or a newer edit on the same route.
 */
@Composable
internal fun rememberPhotoLayerPicker(project: EditorProject, model: EditorViewModel): () -> Unit {
    val shown by rememberUpdatedState(project)
    var pendingId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingHash by rememberSaveable { mutableStateOf<String?>(null) }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            val id = pendingId
            val hash = pendingHash
            pendingId = null
            pendingHash = null
            if (uri != null) {
                if (id == shown.id && hash == ProjectRevision.of(shown))
                    model.addPhotoLayer(shown, uri)
                else
                    model.message(
                        "This photo changed while the image picker was open. Choose it again."
                    )
            }
        }
    return {
        pendingId = shown.id
        pendingHash = ProjectRevision.of(shown)
        try {
            launcher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        } catch (error: Exception) {
            pendingId = null
            pendingHash = null
            model.message(error.message ?: "No photo picker is available")
        }
    }
}

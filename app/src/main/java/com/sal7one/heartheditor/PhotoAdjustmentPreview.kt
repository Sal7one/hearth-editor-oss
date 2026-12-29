package com.sal7one.heartheditor

import android.graphics.Bitmap
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.PhotoEdit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

/** Platform bitmap adapter for the bounded whole-document temporary preview queue. */
internal class PhotoAdjustmentPreview(
    scope: CoroutineScope,
    pipeline: PhotoPipeline,
    isCurrent: (EditorProject) -> Boolean,
) {
    private val queue = LatestPhotoPreview(scope, isCurrent, pipeline::render, Bitmap::recycle)
    val state: StateFlow<PhotoDraftFrame<Bitmap>> = queue.state

    fun clear() = queue.clear()

    fun stop() = queue.stop()

    fun reject(reason: String) = queue.reject(reason)

    fun requestDocument(base: EditorProject, document: EditorProject?) =
        queue.request(base, document)

    fun request(base: EditorProject, edit: PhotoEdit?) =
        queue.request(base, edit?.let { base.addPhotoEdit(it) })
}

package com.sal7one.heartheditor

import android.graphics.Bitmap
import dev.hearth.core.model.AppLanguage
import dev.hearth.editor.core.EditorProject
import dev.hearth.feature.photo.PhotoExportEstimate
import dev.hearth.feature.photo.PhotoExportSettings
import dev.hearth.feature.photo.PhotoExportTarget
import java.io.OutputStream
import java.util.concurrent.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Measures the P05 size line by encoding the displayed render once per choice, into a counter
 * rather than a file. Only one measurement runs; a newer choice or an export cancels it. The number
 * excludes the few hundred bytes of copied camera metadata.
 */
internal class PhotoExportEstimator(
    private val scope: CoroutineScope,
    private val encoder: PhotoExportEncoder = PhotoExportEncoder(),
) {
    data class Entry(val project: EditorProject, val estimate: PhotoExportEstimate)

    private val mutableState = MutableStateFlow<Entry?>(null)
    val state: StateFlow<Entry?> = mutableState.asStateFlow()
    private var job: Job? = null

    /** [image] must be the unrecycled render of [project] that the editor is showing. */
    fun request(project: EditorProject, image: Bitmap, settings: PhotoExportSettings) {
        val target =
            settings.target(image.width, image.height) as? PhotoExportTarget.Pixels ?: return
        val current = mutableState.value
        if (current?.project == project && current.estimate.matches(settings, target)) return
        job?.cancel()
        val pending = Entry(project, PhotoExportEstimate.pending(settings, target))
        mutableState.value = pending
        job =
            scope.launch(Dispatchers.Default) {
                var measured: Long? = null
                try {
                    val cancelled = { !isActive }
                    val pixels = encoder.prepare(image, target, settings.format, cancelled)
                    try {
                        val counter = CountingOutputStream(cancelled)
                        encoder.compress(pixels, settings, counter)
                        measured = counter.count
                    } finally {
                        if (pixels !== image) pixels.recycle()
                    }
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    // No number is better than a guessed one; the size line stays hidden.
                } finally {
                    val bytes = measured?.takeIf { it > 0 }
                    mutableState.compareAndSet(
                        pending,
                        bytes?.let { pending.copy(estimate = pending.estimate.copy(bytes = it)) },
                    )
                }
            }
    }

    /** Frees the CPU and memory for an export; a finished measurement stays valid. */
    fun cancel() {
        job?.cancel()
        job = null
        if (mutableState.value?.estimate?.bytes == null) mutableState.value = null
    }

    private class CountingOutputStream(private val cancelled: () -> Boolean) : OutputStream() {
        var count = 0L
            private set

        override fun write(b: Int) {
            if (cancelled()) throw CancellationException("Size estimate cancelled")
            count++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (cancelled()) throw CancellationException("Size estimate cancelled")
            count += len
        }
    }
}

/** The completion message names the format, the exact pixels and what happened to GPS. */
internal fun photoExportedMessage(language: AppLanguage, encoded: EncodedPhotoExport): String {
    fun text(en: String, ar: String, zh: String) =
        when (language) {
            AppLanguage.EN -> en
            AppLanguage.AR -> ar
            AppLanguage.ZH -> zh
        }
    val format = encoded.settings.format.label
    val size = "${encoded.width} × ${encoded.height}"
    val base =
        text(
            "Photo exported as $format · $size",
            "صُدِّرت الصورة بصيغة $format · $size",
            "照片已导出为 $format · $size",
        )
    val metadata = encoded.metadata ?: return base
    val location =
        when {
            encoded.settings.removeLocation -> text("GPS removed", "أُزيل موقع GPS", "已移除 GPS")
            metadata.locationTags > 0 -> text("GPS kept", "بقي موقع GPS", "已保留 GPS")
            else -> text("the original has no GPS", "لا يحوي الأصل موقع GPS", "原图没有 GPS")
        }
    return "$base · $location"
}

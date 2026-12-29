package com.sal7one.heartheditor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import dev.hearth.core.ui.HearthMediaKind
import dev.hearth.core.ui.HearthThumbnailSlot
import dev.hearth.editor.core.AssetKind
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.ProjectAsset
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Bounded 16 MiB cache shared by Home project cards and V05 media tiles. */
private object ThumbnailCache : LruCache<String, Bitmap>(16 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
}

/** Full-resolution photo rendering is expensive; never start several card renders together. */
private val editedPhotoGate = Semaphore(1)

@Composable
internal fun ProjectThumbnail(
    project: EditorProject?,
    store: ProjectStore,
    modifier: Modifier = Modifier,
) {
    val asset = project?.assets?.firstOrNull()
    if (project != null && asset?.kind == AssetKind.PHOTO && project.photoEdits.isNotEmpty())
        EditedPhotoThumbnail(project, store, modifier)
    else if (project != null && asset != null)
        ProjectAssetThumbnail(project, asset, store, modifier)
    else
        HearthThumbnailSlot(
            if (project?.kind == dev.hearth.editor.core.ProjectKind.PHOTO) HearthMediaKind.Photo
            else HearthMediaKind.Video,
            project?.title.orEmpty(),
            modifier,
        )
}

/** Home and Library show the saved photo result, while V05 still shows the original asset. */
@Composable
private fun EditedPhotoThumbnail(
    project: EditorProject,
    store: ProjectStore,
    modifier: Modifier,
) {
    val key = "${project.id}:rendered:${ProjectRevision.of(project)}"
    val bitmap by
        produceState<Bitmap?>(ThumbnailCache.get(key), key) {
            if (value == null)
                value =
                    withContext(Dispatchers.IO) {
                        editedPhotoGate.withPermit {
                            ThumbnailCache.get(key)?.let {
                                return@withPermit it
                            }
                            var full: Bitmap? = null
                            var thumbnail: Bitmap? = null
                            var published = false
                            try {
                                full = PhotoPipeline(store).render(project)
                                currentCoroutineContext().ensureActive()
                                val edge = maxOf(full.width, full.height)
                                thumbnail =
                                    if (edge <= 720) full
                                    else {
                                        val scale = 720f / edge
                                        Bitmap.createScaledBitmap(
                                            full,
                                            (full.width * scale).roundToInt().coerceAtLeast(1),
                                            (full.height * scale).roundToInt().coerceAtLeast(1),
                                            true,
                                        )
                                    }
                                currentCoroutineContext().ensureActive()
                                ThumbnailCache.put(key, thumbnail)
                                published = true
                                thumbnail
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                null
                            } finally {
                                if (full !== thumbnail || !published) full?.recycle()
                                if (!published && thumbnail !== full) thumbnail?.recycle()
                            }
                        }
                    }
        }
    HearthThumbnailSlot(
        HearthMediaKind.Photo,
        project.title,
        modifier,
        bitmap?.let { frame ->
            {
                Image(
                    frame.asImageBitmap(),
                    null,
                    Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
        },
    )
}

/** Resolves only a project-owned asset; failed decode leaves a labelled kind placeholder. */
@Composable
internal fun ProjectAssetThumbnail(
    project: EditorProject,
    asset: ProjectAsset,
    store: ProjectStore,
    modifier: Modifier = Modifier,
) {
    val key = "${project.id}:${asset.id}"
    val bitmap by
        produceState<Bitmap?>(ThumbnailCache.get(key), key) {
            if (value == null)
                value =
                    withContext(Dispatchers.IO) {
                        try {
                            val file = store.assetFile(project, asset)
                            if (!file.isFile) return@withContext null
                            when (asset.kind) {
                                AssetKind.PHOTO -> {
                                    val bounds =
                                        BitmapFactory.Options().apply {
                                            inJustDecodeBounds = true
                                        }
                                    BitmapFactory.decodeFile(file.path, bounds)
                                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0)
                                        return@withContext null
                                    var sample = 1
                                    while (
                                        maxOf(bounds.outWidth, bounds.outHeight) / sample > 720
                                    ) sample *= 2
                                    BitmapFactory.decodeFile(
                                        file.path,
                                        BitmapFactory.Options().apply { inSampleSize = sample },
                                    )
                                }
                                AssetKind.VIDEO -> {
                                    val retriever = MediaMetadataRetriever()
                                    try {
                                        retriever.setDataSource(file.path)
                                        retriever.getScaledFrameAtTime(
                                            0,
                                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                                            640,
                                            360,
                                        )
                                    } finally {
                                        retriever.release()
                                    }
                                }
                                AssetKind.AUDIO -> null
                            }.also { decoded ->
                                decoded?.let { ThumbnailCache.put(key, it) }
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            null
                        }
                    }
        }
    val kind =
        when (asset.kind) {
            AssetKind.PHOTO -> HearthMediaKind.Photo
            AssetKind.VIDEO -> HearthMediaKind.Video
            AssetKind.AUDIO -> HearthMediaKind.Audio
        }
    val image: (@Composable BoxScope.() -> Unit)? = bitmap?.let { frame ->
        {
            Image(
                frame.asImageBitmap(),
                null,
                Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
    HearthThumbnailSlot(kind, asset.displayName, modifier, image)
}

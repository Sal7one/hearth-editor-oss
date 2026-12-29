package com.sal7one.heartheditor

import android.graphics.Bitmap
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*
import dev.hearth.feature.compare.*
import java.io.File
import kotlinx.coroutines.*

private data class LoadedComparison(val session: ComparisonSession, val a: Bitmap, val b: Bitmap?)

@Composable
internal fun AppCompareRoute(
    editor: EditorSessionState,
    onBack: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val project = checkNotNull(editor.project)
    val photo = checkNotNull(editor.image)
    val files =
        remember(project.id) {
            ComparisonSessionFiles(context.filesDir, project.id, AndroidAtomicFiles)
        }
    val persistence = remember(files) { ComparisonPersistence(files) }
    val save by persistence.status.collectAsState()
    val scope = rememberCoroutineScope()
    var shown by remember(files) { mutableStateOf<LoadedComparison?>(null) }
    var loadError by remember(files) { mutableStateOf<String?>(null) }
    var loadAttempt by remember(files) { mutableIntStateOf(0) }
    var busy by rememberSaveable(project.id) { mutableStateOf(false) }
    var preparationJob by remember(files) { mutableStateOf<Job?>(null) }
    var gestureActive by remember(files) { mutableStateOf(false) }
    var pendingSlot by rememberSaveable(project.id) { mutableStateOf<String?>(null) }
    var pendingFile by rememberSaveable(project.id) { mutableStateOf<String?>(null) }
    var deliveredUri by rememberSaveable(project.id) { mutableStateOf<String?>(null) }
    var deliveredSlot by rememberSaveable(project.id) { mutableStateOf<String?>(null) }
    val language = editor.preferences.language
    fun t(en: String, ar: String, zh: String) =
        when (language) {
            AppLanguage.EN -> en
            AppLanguage.AR -> ar
            AppLanguage.ZH -> zh
        }
    val latestBack by rememberUpdatedState(onBack)
    DisposableEffect(persistence) { onDispose { persistence.close() } }

    suspend fun snapshot(): ComparisonPreview =
        withContext(Dispatchers.IO) {
            val coroutine = currentCoroutineContext()
            val file =
                files.stage("png", coroutine::ensureActive) { output ->
                    check(photo.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                        "Cannot copy the committed photo for comparison"
                    }
                }
            try {
                ComparisonImageLoader.read(
                    file,
                    project.title,
                    t("Photo snapshot", "نسخة من الصورة", "照片快照"),
                )
            } catch (error: Throwable) {
                files.discard(file)
                throw error
            }
        }

    fun change(transform: (ComparisonSession) -> ComparisonSession, persist: Boolean = true) {
        if (persist && gestureActive) return
        val current = shown ?: return
        val next = transform(current.session)
        if (next != current.session) {
            shown = current.copy(session = next)
            if (persist) persistence.submit(next)
        }
    }

    LaunchedEffect(files, loadAttempt) {
        loadError = null
        try {
            val loaded =
                withContext(Dispatchers.IO) {
                    val saved = files.read()
                    if (saved == null) {
                        val first = snapshot()
                        val session = ComparisonSession(project.id, first.image)
                        try {
                            files.save(session)
                            LoadedComparison(session, first.bitmap, null)
                        } catch (error: Throwable) {
                            files.discard(files.imageFile(first.image))
                            first.bitmap.recycle()
                            throw error
                        }
                    } else {
                        val a =
                            ComparisonImageLoader.read(
                                files.imageFile(saved.imageA),
                                saved.imageA.title,
                                saved.imageA.provenance,
                            )
                        try {
                            val b =
                                saved.imageB?.let {
                                    ComparisonImageLoader.read(
                                        files.imageFile(it),
                                        it.title,
                                        it.provenance,
                                    )
                                }
                            check(
                                a.image.width == saved.imageA.width &&
                                    a.image.height == saved.imageA.height &&
                                    (b == null ||
                                        b.image.width == saved.imageB?.width &&
                                            b.image.height == saved.imageB?.height)
                            ) {
                                "A saved comparison image's dimensions changed"
                            }
                            LoadedComparison(saved, a.bitmap, b?.bitmap)
                        } catch (error: Throwable) {
                            a.bitmap.recycle()
                            throw error
                        }
                    }
                }
            shown = loaded
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            loadError = error.message ?: error.toString()
        }
    }

    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            val target = pendingSlot
            pendingSlot = null
            if (uri == null || target == null) {
                busy = false
                pendingFile = null
            } else {
                deliveredUri = uri.toString()
                deliveredSlot = target
            }
        }
    val pick: (CompareSlot) -> Unit = { slot ->
        if (!busy) {
            busy = true
            pendingSlot = slot.name
            pendingFile = shown?.session?.image(slot)?.fileName
            try {
                launcher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            } catch (error: Exception) {
                busy = false
                pendingSlot = null
                pendingFile = null
                onMessage(error.message ?: "No image picker is available")
            }
        }
    }

    LaunchedEffect(deliveredUri, shown != null) {
        val raw = deliveredUri ?: return@LaunchedEffect
        val slot = deliveredSlot?.let { CompareSlot.valueOf(it) } ?: return@LaunchedEffect
        val current = shown ?: return@LaunchedEffect
        val task = currentCoroutineContext()[Job]
        preparationJob = task
        var staged: File? = null
        var accepted = false
        try {
            check(current.session.image(slot)?.fileName == pendingFile) {
                "This comparison image changed while the picker was open. Choose it again."
            }
            val preview =
                withContext(Dispatchers.IO) {
                    val uri = android.net.Uri.parse(raw)
                    val coroutine = currentCoroutineContext()
                    val title =
                        runCatching {
                                context.contentResolver
                                    .query(
                                        uri,
                                        arrayOf(OpenableColumns.DISPLAY_NAME),
                                        null,
                                        null,
                                        null,
                                    )
                                    ?.use { cursor ->
                                        if (cursor.moveToFirst()) cursor.getString(0) else null
                                    }
                            }
                            .getOrNull() ?: "Image ${slot.name}"
                    val file =
                        files.stage("image", coroutine::ensureActive) { out ->
                            val input =
                                context.contentResolver.openInputStream(uri)
                                    ?: error("The image provider returned no data")
                            input.use { stream ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    coroutine.ensureActive()
                                    val length = stream.read(buffer)
                                    if (length < 0) break
                                    out.write(buffer, 0, length)
                                }
                            }
                        }
                    staged = file
                    ComparisonImageLoader.read(
                        file,
                        title,
                        t("Local image · static preview", "صورة محلية · عرض ثابت", "本地图片 · 静态预览"),
                    )
                }
            val active = checkNotNull(shown)
            val next = active.session.replace(slot, preview.image)
            shown =
                if (slot == CompareSlot.A) active.copy(session = next, a = preview.bitmap)
                else active.copy(session = next, b = preview.bitmap)
            persistence.submit(next)
            accepted = true
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            onMessage(error.message ?: error.toString())
        } finally {
            if (!accepted)
                staged?.let { withContext(NonCancellable + Dispatchers.IO) { files.discard(it) } }
            busy = false
            deliveredUri = null
            deliveredSlot = null
            pendingFile = null
            if (preparationJob === task) preparationJob = null
        }
    }

    val back: () -> Unit = {
        if (!busy)
            scope.launch {
                busy = true
                try {
                    persistence.flush()
                    latestBack()
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    onMessage(error.message ?: error.toString())
                } finally {
                    busy = false
                }
            }
    }
    BackHandler { if (shown == null) latestBack() else back() }
    val loaded = shown
    if (loaded == null)
        Column(
            Modifier.fillMaxSize()
                .background(HearthColors.background)
                .safeDrawingPadding()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                t("Compare images", "مقارنة الصور", "图片对比"),
                style = HearthType.title,
                color = HearthColors.textPrimary,
            )
            Text(
                loadError
                    ?: t(
                        "Preparing a frozen photo copy…",
                        "تجهيز نسخة ثابتة من الصورة…",
                        "正在准备固定照片副本…",
                    ),
                style = HearthType.body,
                color = HearthColors.textSecondary,
            )
            if (loadError != null)
                HearthButton(
                    t("Retry opening comparison", "إعادة فتح المقارنة", "重试打开对比"),
                    { loadAttempt++ },
                )
            HearthButton(
                t("Back to photo", "العودة للصورة", "返回照片"),
                latestBack,
                variant = HearthButtonVariant.Secondary,
            )
        }
    else
        ComparisonScreen(
            loaded.session,
            loaded.a.asImageBitmap(),
            loaded.b?.asImageBitmap(),
            language,
            { change(it) },
            pick,
            onRefreshPhoto = {
                if (!busy)
                    scope.launch {
                        busy = true
                        val task = currentCoroutineContext()[Job]
                        preparationJob = task
                        var preview: ComparisonPreview? = null
                        var accepted = false
                        try {
                            preview = snapshot()
                            val active = checkNotNull(shown)
                            val next = active.session.replace(CompareSlot.A, preview.image)
                            shown = active.copy(session = next, a = preview.bitmap)
                            persistence.submit(next)
                            accepted = true
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                            onMessage(error.message ?: error.toString())
                        } finally {
                            if (!accepted)
                                preview?.let {
                                    withContext(NonCancellable + Dispatchers.IO) {
                                        files.discard(files.imageFile(it.image))
                                        it.bitmap.recycle()
                                    }
                                }
                            busy = false
                            if (preparationJob === task) preparationJob = null
                        }
                    }
            },
            onBack = back,
            deviceLogicalDpi = context.resources.displayMetrics.densityDpi,
            busy = busy,
            saving = save.saving,
            error = save.error,
            onRetrySave = { shown?.let { persistence.submit(it.session) } },
            gestureActive = gestureActive,
            onGestureChange = { transform ->
                gestureActive = true
                change(transform, persist = false)
            },
            onGestureFinished = { completed ->
                gestureActive = false
                if (completed) shown?.let { persistence.submit(it.session) }
            },
            onCancelPreparation = preparationJob?.let { job -> { job.cancel() } },
            onLeaveWithoutSaving = {
                if (save.error != null && !save.saving && !busy)
                    scope.launch {
                        busy = true
                        withContext(Dispatchers.IO) {
                            shown?.session?.let { s ->
                                listOfNotNull(s.imageA, s.imageB).forEach {
                                    runCatching { files.discard(files.imageFile(it)) }
                                }
                            }
                        }
                        latestBack()
                    }
            },
        )
}

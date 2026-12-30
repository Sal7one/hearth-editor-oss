package com.sal7one.heartheditor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import java.io.File

@Composable
internal fun CraftPickerLauncher(model: CraftViewModel, legacy: EditorViewModel) {
    val request by model.picker.collectAsState()
    val pickerRecovery by model.pickerRecovery.collectAsState()
    val pickerLanguage by model.pickerLanguage.collectAsState()
    val publication by model.publication.collectAsState()
    val auxPicker by model.auxPicker.collectAsState()
    val batch by model.batchPicker.collectAsState()
    var batchLaunch by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val batchLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        model.batchPickerDone(batchLaunch, uris)
        batchLaunch = null
    }
    LaunchedEffect(batch?.token) {
        val request = batch ?: return@LaunchedEffect
        if (batchLaunch != request.token) {
            batchLaunch = request.token
            try {
                batchLauncher.launch(arrayOf("image/*"))
            } catch (e: android.content.ActivityNotFoundException) {
                model.batchPickerDone(batchLaunch, emptyList(), e.message ?: "No image picker available")
                batchLaunch = null
            }
        }
    }
    var pickerToken by
        androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var pickerLaunch by
        androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var publishToken by
        androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var auxLaunchId by
        androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var auxKind by
        androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val auxLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val kind = auxKind?.let { runCatching { CraftAuxiliaryImport.valueOf(it) }.getOrNull() }
            auxKind = null
            if (kind != null) model.auxPickerDone(kind, uri)
        }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            model.pickerDone(pickerToken, uri, legacy::receiveSharedBundle)
            pickerToken = null
        }
    val multiPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        model.pickerManyDone(pickerToken, uris, legacy::receiveSharedBundle)
        pickerToken = null
    }
    val publisher =
        rememberLauncherForActivityResult(
            object : ActivityResultContracts.CreateDocument("*/*") {
                override fun createIntent(context: android.content.Context, input: String) =
                    super.createIntent(context, input)
                        .setType(publication?.mime ?: "application/octet-stream")
            }
        ) { uri ->
            publishToken?.let { model.published(it, uri) }
            publishToken = null
        }
    LaunchedEffect(request?.launchId) {
        request?.let {
            if (pickerLaunch != it.launchId) {
                pickerLaunch = it.launchId
                pickerToken = it.token
                val types = when (it.kind) {
                    CraftPendingPickerKind.ADD_OVERLAY -> arrayOf("image/*", "video/*")
                    CraftPendingPickerKind.ADD_SOUNDTRACK -> arrayOf("audio/*")
                    else -> when (it.photo) {
                        true -> arrayOf("image/*", "application/octet-stream")
                        false -> arrayOf("video/*", "audio/*")
                        null -> arrayOf("image/*", "video/*", "audio/*", "application/octet-stream")
                    }
                }
                if (it.kind == CraftPendingPickerKind.ADD_ANY) multiPicker.launch(types) else picker.launch(types)
            }
        }
    }
    LaunchedEffect(publication?.token) {
        publication?.let {
            if (publishToken != it.token) {
                publishToken = it.token
                try {
                    publisher.launch(it.name)
                } catch (failure: RuntimeException) {
                    if (failure is kotlinx.coroutines.CancellationException) throw failure
                    publishToken = null
                    model.published(it.token, null, failure.message ?: "Could not open the save picker")
                }
            }
        }
    }
    LaunchedEffect(auxPicker?.launchId) {
        auxPicker?.let { req ->
            if (auxLaunchId != req.launchId) {
                auxLaunchId = req.launchId
                auxKind = req.kind.name
                val types = when (req.kind) {
                    CraftAuxiliaryImport.SVG -> arrayOf("image/svg+xml", "application/xml", "text/xml")
                    CraftAuxiliaryImport.FONT -> arrayOf("font/*", "application/x-font-ttf", "application/x-font-otf", "application/octet-stream", "*/*")
                    CraftAuxiliaryImport.BRUSH_IMAGE -> arrayOf("image/*", "application/octet-stream")
                    CraftAuxiliaryImport.BRUSH_ABR -> arrayOf("application/octet-stream", "*/*")
                }
                auxLauncher.launch(types)
            }
        }
    }
    pickerRecovery?.let { recovery ->
        AlertDialog(
            onDismissRequest = model::pickerRecoveryLater,
            title = { Text(recovery.title.resolve(pickerLanguage)) },
            text = { Text(recovery.message.resolve(pickerLanguage)) },
            confirmButton = {
                when {
                    recovery.canResume -> HearthButton(
                        CraftPickerText("Resume", "استئناف", "继续").resolve(pickerLanguage),
                        { model.pickerRecoveryResume(legacy::receiveSharedBundle) },
                    )
                    recovery.canChooseAgain -> HearthButton(
                        CraftPickerText("Choose again", "اختر مرة أخرى", "重新选择").resolve(pickerLanguage),
                        model::pickerRecoveryChooseAgain,
                    )
                    else -> HearthButton(CraftPickerText("OK", "حسناً", "确定").resolve(pickerLanguage), model::pickerRecoveryLater)
                }
            },
            dismissButton = {
                if (recovery.canClear)
                    HearthButton(
                        if (recovery.record?.phase == CraftPendingPickerPhase.PROCESSING)
                            CraftPickerText("I checked · clear", "تحققت · إزالة", "已检查 · 清除").resolve(pickerLanguage)
                        else CraftPickerText("Discard request", "تجاهل الطلب", "放弃请求").resolve(pickerLanguage),
                        model::pickerRecoveryClear,
                        variant = HearthButtonVariant.Quiet,
                    )
                else HearthButton(CraftPickerText("Later", "لاحقاً", "稍后").resolve(pickerLanguage), model::pickerRecoveryLater, variant = HearthButtonVariant.Quiet)
            },
        )
    }
}

/** Bounded 12 MiB thumbnail cache so Home and Library cards never re-decode on scroll. */
private object CraftThumbnailCache :
    android.util.LruCache<String, android.graphics.Bitmap>(12 * 1024 * 1024) {
    override fun sizeOf(key: String, value: android.graphics.Bitmap) = value.allocationByteCount
}

@Composable
internal fun CraftProjectThumbnail(
    project: CraftProject,
    store: CraftProjectStore,
    modifier: androidx.compose.ui.Modifier,
) {
    val cacheKey = "${project.id}:${project.updated}"
    val cached = remember(cacheKey) { CraftThumbnailCache.get(cacheKey)?.asImageBitmap() }
    val image by
        produceState<androidx.compose.ui.graphics.ImageBitmap?>(cached, cacheKey) {
            if (value == null) {
                value =
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        val file = File(store.directory(project.id), "thumbnail.png")
                        if (!file.isFile) return@withContext null
                        val opts =
                            android.graphics.BitmapFactory.Options().apply {
                                inSampleSize = 2
                                inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
                            }
                        android.graphics.BitmapFactory.decodeFile(file.absolutePath, opts)
                            ?.also { CraftThumbnailCache.put(cacheKey, it) }
                            ?.asImageBitmap()
                    }
            }
        }
    image?.let {
        androidx.compose.foundation.Image(
            it,
            null,
            modifier,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
        )
    }
}

package com.sal7one.heartheditor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.JobState
import dev.hearth.core.model.MediaProjectKind
import dev.hearth.core.navigation.Screen
import dev.hearth.feature.intake.*
import java.net.URI

@Composable
internal fun AppIntakeRoute(
    screen: Screen,
    language: AppLanguage,
    onBack: () -> Unit,
    onLinkForm: () -> Unit,
    onImportPhoto: () -> Unit,
    onImportVideo: () -> Unit,
    url: String,
    onUrl: (String) -> Unit,
    coordinator: IntakeCoordinator,
    onNavigate: (Screen) -> Unit,
    onOpenProject: (String) -> Unit,
    onLibrary: () -> Unit,
    onJobs: () -> Unit,
    onJobId: (String) -> Unit,
) {
    var mode by rememberSaveable { mutableStateOf(IntakeMode.VIDEO_AUDIO) }
    var handledTerminalJobId by rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val ui by coordinator.ui.collectAsState()
    val probe = ui.probe
    val media =
        probe
            ?.takeIf {
                screen != Screen.LINK_INTAKE || ui.requestUrl == url.trim()
            }
            ?.let {
                IntakeMedia(
                    title = it.title,
                    subtitle = "Direct MP4 file · duration checked after download",
                    source = URI(it.url).host.orEmpty(),
                    detail = it.estimatedBytes?.let(::sizeLabel).orEmpty(),
                )
            }
    LaunchedEffect(ui.job?.id) { ui.job?.id?.let(onJobId) }
    LaunchedEffect(screen, ui.duplicateRoutePending, ui.job?.state, ui.job?.id, ui.error) {
        when {
            screen == Screen.LINK_INTAKE && ui.duplicateRoutePending -> {
                coordinator.consumeDuplicateRoute()
                onNavigate(Screen.EXISTING_COPY)
            }
            screen == Screen.DOWNLOAD &&
                ui.job?.state == JobState.SUCCEEDED &&
                ui.job?.id != handledTerminalJobId -> {
                handledTerminalJobId = ui.job?.id
                onNavigate(Screen.READY)
            }
            screen == Screen.DOWNLOAD &&
                ui.job?.state in setOf(JobState.FAILED, JobState.INTERRUPTED) &&
                ui.job?.id != handledTerminalJobId -> {
                handledTerminalJobId = ui.job?.id
                onNavigate(Screen.LINK_ERROR)
            }
            screen == Screen.DOWNLOAD && ui.job == null && ui.error != null ->
                onNavigate(Screen.LINK_ERROR)
        }
    }
    if (!BuildConfig.DIRECT_LINK_AVAILABLE) {
        if (screen != Screen.LINK_INTAKE) {
            UnavailableIntakeRoute(
                screen,
                language,
                onBack,
                onLinkForm,
                onImportPhoto,
                onImportVideo,
            )
            return
        }
        LinkIntakeScreen(
            LinkIntakeState(language, url, mode),
            { action ->
                when (action) {
                    LinkIntakeAction.Back -> onBack()
                    is LinkIntakeAction.ChangeUrl -> onUrl(action.value)
                    LinkIntakeAction.Paste -> onUrl(readClipboard(context))
                    is LinkIntakeAction.SelectMode -> mode = action.mode
                    LinkIntakeAction.ImportLocalPhoto -> onImportPhoto()
                    LinkIntakeAction.ImportLocalVideo -> onImportVideo()
                    else -> Unit
                }
            },
            Modifier.safeDrawingPadding(),
        )
        return
    }
    when (screen) {
        Screen.LINK_INTAKE ->
            LinkIntakeScreen(
                LinkIntakeState(
                    language = language,
                    url = url,
                    mode = mode,
                    media = media,
                    resolvedUrl = ui.requestUrl,
                    formats =
                        if (probe == null) emptyList()
                        else
                            listOf(
                                IntakeFormat(
                                    IntakeCoordinator.FORMAT_ID,
                                    "Direct MP4 · original file",
                                    "The file served by this HTTPS address; no conversion",
                                    probe.estimatedBytes?.let(::sizeLabel),
                                    IntakeMode.VIDEO_AUDIO,
                                )
                            ),
                    selectedFormatId = ui.selectedFormatId,
                    destination = "Hearth library · private project copy",
                    providerAvailable = true,
                    providerDetail =
                        when (language) {
                            AppLanguage.EN ->
                                "Direct HTTPS MP4 files only. Video-page links are not supported in this build."
                            AppLanguage.AR ->
                                "ملفات MP4 المباشرة عبر HTTPS فقط. روابط صفحات الفيديو غير مدعومة في هذا الإصدار."
                            AppLanguage.ZH -> "仅支持 HTTPS 直链 MP4 文件；此版本不支持视频网页链接。"
                        },
                    resolving = ui.resolving,
                    error = ui.error,
                ),
                { action ->
                    when (action) {
                        LinkIntakeAction.Back -> onBack()
                        is LinkIntakeAction.ChangeUrl -> {
                            coordinator.invalidate()
                            onUrl(action.value)
                        }
                        LinkIntakeAction.Paste -> {
                            coordinator.invalidate()
                            onUrl(readClipboard(context))
                        }
                        LinkIntakeAction.Resolve -> coordinator.resolve(url)
                        is LinkIntakeAction.SelectMode -> mode = action.mode
                        is LinkIntakeAction.SelectFormat -> coordinator.selectFormat(action.id)
                        LinkIntakeAction.Download -> {
                            if (coordinator.startDownload()) onNavigate(Screen.DOWNLOAD)
                        }
                        LinkIntakeAction.ImportLocalPhoto -> onImportPhoto()
                        LinkIntakeAction.ImportLocalVideo -> onImportVideo()
                        else -> Unit
                    }
                },
                Modifier.safeDrawingPadding(),
            )
        Screen.EXISTING_COPY -> {
            val existing = ui.duplicateProjectId
            if (existing == null || media == null)
                UnavailableIntakeRoute(
                    screen,
                    language,
                    onBack,
                    onLinkForm,
                    onImportPhoto,
                    onImportVideo,
                )
            else
                ExistingCopyScreen(
                    ExistingCopyState(
                        language,
                        media,
                        "The project's original file was checked against its saved SHA-256.",
                        verified = true,
                        canDownloadAgain = true,
                        duplicateDetail = "A new download creates a separate project.",
                    ),
                    { action ->
                        when (action) {
                            ExistingCopyAction.Back -> onLinkForm()
                            ExistingCopyAction.UseCopy -> onNavigate(Screen.READY)
                            ExistingCopyAction.DownloadAgain -> {
                                coordinator.selectFormat(IntakeCoordinator.FORMAT_ID)
                                if (coordinator.startDownload()) onNavigate(Screen.DOWNLOAD)
                                else if (coordinator.ui.value.error != null)
                                    onNavigate(Screen.LINK_ERROR)
                            }
                            ExistingCopyAction.ShowInLibrary -> onLibrary()
                        }
                    },
                    Modifier.safeDrawingPadding(),
                )
        }
        Screen.DOWNLOAD -> {
            val job = ui.job
            if (job == null || media == null)
                UnavailableIntakeRoute(
                    screen,
                    language,
                    onBack,
                    onLinkForm,
                    onImportPhoto,
                    onImportVideo,
                )
            else
                DownloadScreen(
                    DownloadState(
                        language,
                        job,
                        media,
                        ui.stage,
                        progressKnown = ui.totalBytes?.let { it > 0 } == true,
                        transferDetail =
                            if (ui.bytes > 0)
                                sizeLabel(ui.bytes) +
                                    (ui.totalBytes?.let { " of " + sizeLabel(it) } ?: "")
                            else null,
                        canCancel = ui.cancelAllowed,
                        canRetry =
                            job.state in setOf(JobState.FAILED, JobState.INTERRUPTED) &&
                                ui.requestUrl != null,
                        runsInBackground = false,
                    ),
                    { action ->
                        when (action) {
                            DownloadAction.Back -> onBack()
                            DownloadAction.Cancel -> coordinator.cancelDownload()
                            DownloadAction.Retry -> coordinator.startDownload()
                            DownloadAction.OpenJobs -> onJobs()
                        }
                    },
                    Modifier.safeDrawingPadding(),
                )
        }
        Screen.READY -> {
            val id = ui.projectId ?: ui.duplicateProjectId
            if (id == null || media == null)
                UnavailableIntakeRoute(
                    screen,
                    language,
                    onBack,
                    onLinkForm,
                    onImportPhoto,
                    onImportVideo,
                )
            else
                ReadyScreen(
                    ReadyState(
                        language,
                        media,
                        verified = true,
                        kind = MediaProjectKind.VIDEO,
                        canUseAudio = false,
                        canAddToProject = false,
                    ),
                    { action ->
                        when (action) {
                            ReadyAction.Back -> onBack()
                            ReadyAction.Edit -> onOpenProject(id)
                            ReadyAction.KeepInLibrary -> onLibrary()
                            else -> Unit
                        }
                    },
                    Modifier.safeDrawingPadding(),
                )
        }
        Screen.LINK_ERROR -> {
            val detail = ui.error ?: ui.job?.error
            if (detail == null)
                UnavailableIntakeRoute(
                    screen,
                    language,
                    onBack,
                    onLinkForm,
                    onImportPhoto,
                    onImportVideo,
                )
            else
                LinkErrorScreen(
                    LinkErrorState(
                        language,
                        url,
                        "The MP4 import stopped",
                        "No project was reported as ready. The source message is below.",
                        detail,
                        canRetry = probe != null,
                    ),
                    { action ->
                        when (action) {
                            LinkErrorAction.Back -> onLinkForm()
                            is LinkErrorAction.ChangeUrl -> {
                                coordinator.invalidate()
                                onUrl(action.value)
                            }
                            LinkErrorAction.Retry -> {
                                if (coordinator.startDownload()) onNavigate(Screen.DOWNLOAD)
                            }
                            LinkErrorAction.CopyError -> {
                                val clipboard =
                                    context.getSystemService(Context.CLIPBOARD_SERVICE)
                                        as ClipboardManager
                                clipboard.setPrimaryClip(
                                    ClipData.newPlainText("Import error", detail)
                                )
                            }
                            LinkErrorAction.OpenBrowser ->
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(probe?.url ?: url))
                                    )
                                }
                            else -> Unit
                        }
                    },
                    Modifier.safeDrawingPadding(),
                )
        }
        else ->
            UnavailableIntakeRoute(
                screen,
                language,
                onBack,
                onLinkForm,
                onImportPhoto,
                onImportVideo,
            )
    }
}

private fun readClipboard(context: Context): String {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    return clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
}

private fun sizeLabel(bytes: Long): String = "%.1f MiB".format(bytes / 1_048_576.0)

@Composable
private fun UnavailableIntakeRoute(
    screen: Screen,
    language: AppLanguage,
    onBack: () -> Unit,
    onLinkForm: () -> Unit,
    onPhoto: () -> Unit,
    onVideo: () -> Unit,
) {
    IntakeUnavailableScreen(
        kind =
            when (screen) {
                Screen.EXISTING_COPY -> UnavailableIntakeKind.EXISTING_COPY
                Screen.DOWNLOAD -> UnavailableIntakeKind.DOWNLOAD
                Screen.READY -> UnavailableIntakeKind.READY
                else -> UnavailableIntakeKind.LINK_ERROR
            },
        language = language,
        onBack = onBack,
        onLinkForm = onLinkForm,
        onPhoto = onPhoto,
        onVideo = onVideo,
        modifier = Modifier.safeDrawingPadding(),
    )
}

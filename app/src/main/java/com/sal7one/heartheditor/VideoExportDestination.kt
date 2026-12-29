package com.sal7one.heartheditor

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.ExportConfiguration
import dev.hearth.core.model.ExportFormat
import dev.hearth.core.ui.*
import dev.hearth.feature.export.*
import dev.hearth.feature.video.VideoWorkspaceState

/** X01 adapts the already-rendered file; configuration controls cannot imply a second render. */
@Composable
internal fun VideoExportDestination(
    state: VideoWorkspaceState,
    canExport: Boolean,
    hasOriginal: Boolean,
    mediaStore: Boolean,
    showDetails: Boolean,
    onToggleDetails: () -> Unit,
    onBack: () -> Unit,
    onExport: () -> Unit,
    onShare: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    preview: @Composable () -> Unit,
) {
    val l = state.language
    val audibleA1 = state.audioClip?.outsideOutput == false
    Column(modifier) {
        ExportScreen(
            ExportState(
                language = l,
                projectTitle = state.title,
                configuration =
                    ExportConfiguration(
                        ExportFormat.MP4,
                        includeAudio = state.hasAudio != false || audibleA1,
                    ),
                // V1 plus the saved A1 clip when it is heard inside the rendered output.
                trackCount = if (audibleA1) 2 else 1,
                details =
                    l.videoCopy(
                        "Rendered MP4 · original framing · fixed encoding",
                        "MP4 معالج · تأطير المصدر · ترميز ثابت",
                        "已渲染 MP4 · 原始画幅 · 固定编码",
                    ),
                destination =
                    if (mediaStore) "Movies/Hearth"
                    else
                        l.videoCopy(
                            "Choose a document after Export",
                            "اختر مستندًا بعد التصدير",
                            "导出后选择文档",
                        ),
                canExport = canExport,
                exporting = state.busy,
                showDetails = showDetails,
                canChooseDestination = false,
                canConfigureAudio = false,
                runsInBackground = false,
                unavailableReason =
                    when {
                        state.supportedVideoDraft ->
                            l.videoCopy(
                                "Save or cancel your preview before exporting.",
                                "احفظ المعاينة أو ألغها قبل التصدير.",
                                "导出前请保存或取消预览。",
                            )
                        !canExport && state.previewRendering ->
                            l.videoCopy(
                                "Preparing the saved video automatically…",
                                "جارٍ إعداد الفيديو المحفوظ تلقائيًا…",
                                "正在自动准备已保存的视频…",
                            )
                        !canExport && !state.canTrim ->
                            l.videoCopy(
                                "Video rendering is not included in this build.",
                                "معالجة الفيديو غير متاحة في هذا الإصدار.",
                                "此版本不包含视频渲染。",
                            )
                        !canExport ->
                            l.videoCopy(
                                "Saved video preview is unavailable. Return to the timeline to retry.",
                                "معاينة الفيديو المحفوظ غير متاحة. ارجع إلى الخط الزمني لإعادة المحاولة.",
                                "已保存视频的预览不可用。请返回时间线重试。",
                            )
                        !mediaStore ->
                            l.videoCopy(
                                "The provider receives a copy; interrupted copies may be visible until cleanup.",
                                "يتلقى الموفر نسخة؛ قد تظهر النسخ غير المكتملة حتى التنظيف.",
                                "提供程序接收副本；中断的副本可能在清理前可见。",
                            )
                        else -> null
                    },
            ),
            onAction = { action ->
                when (action) {
                    ExportAction.Back -> onBack()
                    ExportAction.Export -> if (canExport && !state.busy) onExport()
                    ExportAction.ToggleDetails -> onToggleDetails()
                    // Every unsupported encoding/destination choice is visibly disabled in the
                    // state.
                    else -> Unit
                }
            },
            modifier = Modifier.weight(1f),
            preview = {
                Box(Modifier.fillMaxSize()) {
                    preview()
                    HearthBadge(
                        if (state.renderedPreview)
                            l.videoCopy("Rendered preview", "معاينة معالجة", "渲染预览")
                        else l.videoCopy("Original preview", "معاينة الأصل", "原始预览"),
                        Modifier.align(Alignment.TopStart).padding(8.dp),
                        HearthIconName.Video,
                        HearthColors.video,
                    )
                }
            },
        )
        // Keep errors verbatim and retry available for the same intact artifact.
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!canExport && state.previewRendering)
                HearthProgress(
                    l.videoCopy(
                        "Preparing saved video…",
                        "جارٍ إعداد الفيديو المحفوظ…",
                        "正在准备已保存的视频…",
                    ),
                    state.previewProgress,
                )
            state.previewError?.let { message ->
                HearthFeedback(message, tone = HearthFeedbackTone.Error)
                HearthButton(
                    l.videoCopy("Back to timeline", "العودة إلى الخط الزمني", "返回时间线"),
                    onBack,
                    variant = HearthButtonVariant.Quiet,
                    compact = true,
                    enabled = !state.busy,
                )
            }
            HearthButton(
                if (canExport) l.videoCopy("Share rendered MP4", "مشاركة ملف MP4", "分享已渲染 MP4")
                else l.videoCopy("Share original video", "مشاركة الفيديو الأصلي", "分享原始视频"),
                onShare,
                Modifier.fillMaxWidth(),
                icon = HearthIconName.Share,
                variant = HearthButtonVariant.Secondary,
                enabled = (canExport || hasOriginal) && !state.busy,
                compact = true,
            )
            if (!canExport && hasOriginal)
                Text(
                    l.videoCopy(
                        "Shares the imported video without edits.",
                        "يشارك الفيديو المستورد دون تعديلات.",
                        "分享未经编辑的导入视频。",
                    ),
                    style = HearthType.caption,
                    color = HearthColors.textSecondary,
                )
            state.working?.let {
                HearthProgress(it, state.progress)
                HearthButton(
                    if (state.cancelling) l.videoCopy("Cancelling…", "جارٍ الإلغاء…", "正在取消…")
                    else l.videoCopy("Cancel", "إلغاء", "取消"),
                    onCancel,
                    variant = HearthButtonVariant.Danger,
                    compact = true,
                    enabled = !state.cancelling,
                )
            }
            state.message?.let {
                Text(it, style = HearthType.caption, color = HearthColors.textSecondary)
            }
            state.error?.let { HearthFeedback(it, tone = HearthFeedbackTone.Error) }
        }
    }
}

private fun AppLanguage.videoCopy(en: String, ar: String, zh: String) =
    when (this) {
        AppLanguage.EN -> en
        AppLanguage.AR -> ar
        AppLanguage.ZH -> zh
    }

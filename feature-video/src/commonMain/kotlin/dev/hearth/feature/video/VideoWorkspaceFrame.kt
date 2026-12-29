package dev.hearth.feature.video

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** Shared V01–V06 shell. Native playback and authoritative timeline are supplied as real slots. */
@Composable
internal fun VideoWorkspaceFrame(
    state: VideoWorkspaceState,
    onAction: (VideoWorkspaceAction) -> Unit,
    modifier: Modifier = Modifier,
    preview: @Composable () -> Unit,
    timeline: @Composable () -> Unit,
    footer: @Composable () -> Unit = {},
    inspector: @Composable ColumnScope.() -> Unit,
) {
    val l = state.language
    val large = LocalDensity.current.fontScale >= 1.5f
    BoxWithConstraints(modifier.fillMaxSize().background(HearthColors.background)) {
        val landscape = maxWidth > maxHeight && maxWidth >= 650.dp && !large
        var preferredPreviewHeight by rememberSaveable(state.title) { mutableFloatStateOf(260f) }
        var previewExpanded by rememberSaveable(state.title) { mutableStateOf(true) }
        Column {
            HearthTopBar(
                state.title,
                if (state.supportedVideoDraft)
                    l.videoText("Unsaved video preview", "معاينة فيديو غير محفوظة", "视频预览未保存")
                else if (state.sequenceMode)
                    l.videoText("Saved timeline", "خط زمني محفوظ", "时间线已保存")
                else if (state.savedRange) l.videoText("Saved range", "نطاق محفوظ", "范围已保存")
                else l.videoText("Unsaved trim", "قص غير محفوظ", "裁剪未保存"),
                onBack = { onAction(VideoWorkspaceAction.Back) },
                backLabel = l.videoText("Back", "رجوع", "返回"),
                actions =
                    listOf(
                        HearthAction(
                            "undo",
                            l.videoText("Undo", "تراجع", "撤销"),
                            HearthIconName.Undo,
                            { onAction(VideoWorkspaceAction.Undo) },
                            enabled = state.canUndo && !state.busy,
                        ),
                        HearthAction(
                            "redo",
                            l.videoText("Redo", "إعادة", "重做"),
                            HearthIconName.Redo,
                            { onAction(VideoWorkspaceAction.Redo) },
                            enabled = state.canRedo && !state.busy,
                        ),
                        HearthAction(
                            "export",
                            l.videoText("Export", "تصدير", "导出"),
                            HearthIconName.Export,
                            { onAction(VideoWorkspaceAction.Page(VideoPage.EXPORT)) },
                            enabled = !state.busy && !state.supportedVideoDraft,
                            emphasized = true,
                        ),
                    ),
            )
            @Composable
            fun ViewerControls() {
                HearthMediaLtr {
                    HearthTransport(
                        videoTime(state.playheadUs),
                        state.sourceDurationUs?.let(::videoTime) ?: "—",
                        state.playing,
                        { onAction(VideoWorkspaceAction.PlayPause) },
                        HearthTransportLabels(
                            l.videoText("Play", "تشغيل", "播放"),
                            l.videoText("Pause", "إيقاف مؤقت", "暂停"),
                            l.videoText("Back one second", "الرجوع ثانية", "后退一秒"),
                            l.videoText("Forward one second", "التقدم ثانية", "前进一秒"),
                        ),
                        enabled = state.playerReady,
                        onPrevious = {
                            onAction(
                                VideoWorkspaceAction.Seek(
                                    (state.playheadUs - 1_000_000).coerceAtLeast(0)
                                )
                            )
                        },
                        onNext = {
                            onAction(
                                VideoWorkspaceAction.Seek(
                                    (state.playheadUs + 1_000_000).coerceAtMost(
                                        state.sourceDurationUs ?: 0
                                    )
                                )
                            )
                        },
                    )
                }
                Text(
                    if (state.temporaryPreview)
                        l.videoText(
                            "Temporary preview · Save to keep, Cancel to restore",
                            "معاينة مؤقتة · احفظ للاحتفاظ أو ألغِ للاستعادة",
                            "临时预览 · 保存以保留，取消以还原",
                        )
                    else if (state.supportedVideoDraft)
                        l.videoText(
                            "Unsaved fields · saved video shown",
                            "حقول غير محفوظة · يُعرض الفيديو المحفوظ",
                            "字段尚未保存 · 正显示已保存视频",
                        )
                    else if (state.renderedPreview)
                        l.videoText(
                            "Rendered preview · same file for export",
                            "معاينة معالجة · ملف التصدير نفسه",
                            "渲染预览 · 导出使用同一文件",
                        )
                    else if (state.sequenceMode)
                        l.videoText(
                            "Saved timeline · preparing its preview",
                            "خط زمني محفوظ · جارٍ إعداد المعاينة",
                            "已保存时间线 · 正在准备预览",
                        )
                    else
                        l.videoText(
                            "Original preview · seeking is approximate",
                            "معاينة الأصل · التنقل تقريبي",
                            "原始预览 · 定位为近似位置",
                        ),
                    style = HearthType.caption,
                    color = HearthColors.textTertiary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
                if (state.previewRendering)
                    HearthProgress(
                        if (state.supportedVideoDraft)
                            l.videoText(
                                "Preparing temporary preview…",
                                "جارٍ إعداد المعاينة المؤقتة…",
                                "正在准备临时预览…",
                            )
                        else
                            l.videoText(
                                "Preparing saved preview…",
                                "جارٍ إعداد المعاينة المحفوظة…",
                                "正在准备已保存预览…",
                            ),
                        state.previewProgress,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                state.previewError?.let { message ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                        HearthFeedback(message, tone = HearthFeedbackTone.Error)
                        HearthButton(
                            l.videoText("Retry preview", "إعادة محاولة المعاينة", "重试预览"),
                            { onAction(VideoWorkspaceAction.RetryPreview) },
                            variant = HearthButtonVariant.Quiet,
                            compact = true,
                            enabled = !state.busy,
                        )
                    }
                }
            }
            @Composable
            fun Tools() {
                timeline()
                HorizontalDivider(color = HearthColors.line)
                Column(
                    Modifier.fillMaxWidth().background(HearthColors.surface1).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = inspector,
                )
            }
            @Composable
            fun Status() {
                if (
                    state.working != null ||
                        !state.message.isNullOrBlank() ||
                        !state.error.isNullOrBlank()
                ) {
                    HorizontalDivider(color = HearthColors.line)
                    Box(
                        Modifier.fillMaxWidth().background(HearthColors.surface1).semantics {
                            liveRegion = LiveRegionMode.Polite
                        }
                    ) {
                        VideoWorkStatus(
                            state,
                            onAction,
                            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
            }
            BoxWithConstraints(Modifier.weight(1f)) {
                val range = hearthPreviewHeightRange(maxHeight)
                @Composable
                fun Preview() {
                    if (previewExpanded) {
                        Box(
                            Modifier.fillMaxWidth()
                                .height(preferredPreviewHeight.coerceIn(range).dp)
                                .hearthTag("video.preview")
                        ) {
                            preview()
                        }
                        HearthPreviewResizeHandle(
                            preferredPreviewHeight,
                            range,
                            { preferredPreviewHeight = it },
                            l.videoText(
                                "Preview · drag to resize",
                                "المعاينة · اسحب لتغيير الحجم",
                                "预览 · 拖动调整大小",
                            ),
                            l.videoText("Smaller preview", "تصغير المعاينة", "缩小预览"),
                            l.videoText("Larger preview", "تكبير المعاينة", "放大预览"),
                            Modifier.hearthTag("video.preview.resize"),
                        )
                    }
                }
                @Composable
                fun Visibility() {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        HearthChip(
                            if (previewExpanded)
                                l.videoText("Hide preview", "إخفاء المعاينة", "隐藏预览")
                            else l.videoText("Show preview", "إظهار المعاينة", "显示预览"),
                            selected = !previewExpanded,
                            onClick = { previewExpanded = !previewExpanded },
                            icon = HearthIconName.Video,
                        )
                    }
                }
                if (landscape)
                    Row(Modifier.fillMaxSize()) {
                        Column(Modifier.weight(1f)) {
                            Preview()
                            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                                Visibility()
                                ViewerControls()
                            }
                        }
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                            Tools()
                            Status()
                        }
                    }
                else
                    Column(Modifier.fillMaxSize()) {
                        Preview()
                        Column(
                            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                        ) {
                            Visibility()
                            ViewerControls()
                            Tools()
                            Status()
                        }
                    }
            }
            footer()
        }
    }
}

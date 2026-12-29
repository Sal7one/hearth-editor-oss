package dev.hearth.feature.video

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** V01: real one-clip range today; unsupported track kinds are navigable configuration forms. */
@Composable
fun TimelineScreen(
    state: VideoWorkspaceState,
    onAction: (VideoWorkspaceAction) -> Unit,
    modifier: Modifier = Modifier,
    preview: @Composable () -> Unit,
    timeline: @Composable () -> Unit,
    addFocusRequester: FocusRequester? = null,
) {
    val l = state.language
    val rangeIssues =
        state.sourceDurationUs?.let {
            if (state.canTrim && !state.rangeValid)
                videoTrimInputIssues(state.startText, state.endText, it)
            else null
        }
    fun issueText(issue: VideoTrimInputIssue?): String? =
        when (issue) {
            VideoTrimInputIssue.FORMAT ->
                l.videoText(
                    "Use 0–9 and up to six decimal places",
                    "استخدم الأرقام 0–9 وحتى ست خانات عشرية",
                    "请使用 0–9 和最多六位小数",
                )
            VideoTrimInputIssue.START_AT_SOURCE_END ->
                l.videoText(
                    "Start must be before the source ends",
                    "يجب أن تكون البداية قبل نهاية المصدر",
                    "开始时间须早于片源结束时间",
                )
            VideoTrimInputIssue.END_BEFORE_START ->
                l.videoText(
                    "End must be after start",
                    "يجب أن تكون النهاية بعد البداية",
                    "结束时间须晚于开始时间",
                )
            VideoTrimInputIssue.END_AFTER_SOURCE ->
                l.videoText(
                    "End cannot exceed the source length",
                    "لا يمكن أن تتجاوز النهاية مدة المصدر",
                    "结束时间不能超过片源时长",
                )
            null -> null
        }
    VideoWorkspaceFrame(
        state,
        onAction,
        modifier,
        preview,
        timeline,
        footer = {
            HearthActionToolbar(
                listOf(
                    HearthAction(
                        "add",
                        l.videoText("Add", "إضافة", "添加"),
                        HearthIconName.Add,
                        { onAction(VideoWorkspaceAction.Page(VideoPage.ADD_MEDIA)) },
                        emphasized = true,
                        focusRequester = addFocusRequester,
                    ),
                    HearthAction(
                        "audio",
                        l.videoText("Audio", "صوت", "音频"),
                        HearthIconName.Audio,
                        { onAction(VideoWorkspaceAction.Page(VideoPage.AUDIO_SELECTED)) },
                    ),
                    HearthAction(
                        "image",
                        l.videoText("Overlay", "تراكب", "叠加"),
                        HearthIconName.Photo,
                        { onAction(VideoWorkspaceAction.Page(VideoPage.OVERLAY_SELECTED)) },
                    ),
                    HearthAction(
                        "text",
                        l.videoText("Text", "نص", "文字"),
                        HearthIconName.Text,
                        { onAction(VideoWorkspaceAction.Page(VideoPage.TEXT_SELECTED)) },
                    ),
                    HearthAction(
                        "captions",
                        l.videoText("Captions", "ترجمة نصية", "字幕"),
                        HearthIconName.Captions,
                        {},
                        enabled = false,
                    ),
                )
            )
        },
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                state.sourceTitle,
                style = HearthType.headline,
                color = HearthColors.textPrimary,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            HearthIconButton(
                HearthIconName.Volume,
                l.videoText("Video clip audio", "صوت مقطع الفيديو", "视频片段音频"),
                { onAction(VideoWorkspaceAction.Page(VideoPage.VIDEO_CLIP_AUDIO)) },
            )
            if (!state.sequenceMode)
                HearthIconButton(
                    HearthIconName.Range,
                    l.videoText("Precise range", "نطاق دقيق", "精确范围"),
                    { onAction(VideoWorkspaceAction.TogglePrecise) },
                    selected = state.preciseRange,
                )
        }
        SequenceLane(state, onAction)
        AudioTrackLane(state, onAction)
        SelectedClipEditor(state, onAction)
        if (state.sequenceMode) {
            if (state.canTrim)
                HearthButton(
                    l.videoText(
                        "Prepare saved video for export",
                        "إعداد الفيديو المحفوظ للتصدير",
                        "准备已保存视频以供导出",
                    ),
                    { onAction(VideoWorkspaceAction.RenderTimeline) },
                    Modifier.fillMaxWidth(),
                    icon = HearthIconName.Play,
                    enabled =
                        !state.busy &&
                            !state.supportedVideoDraft &&
                            !state.previewRendering &&
                            !state.renderedPreview,
                    compact = true,
                )
            else
                VideoDraftNotice(
                    l,
                    l.videoText(
                        "Timeline rendering is not included in this build.",
                        "معالجة الخط الزمني غير متاحة في هذا الإصدار.",
                        "此版本不包含时间线渲染。",
                    ),
                )
            return@VideoWorkspaceFrame
        }
        if (state.preciseRange || !state.rangeValid && state.sourceDurationUs != null) {
            HearthValueField(
                state.startText,
                { onAction(VideoWorkspaceAction.StartText(it)) },
                l.videoText("Start (seconds)", "البداية (بالثواني)", "开始（秒）"),
                Modifier.fillMaxWidth(),
                enabled = state.canTrim && !state.busy && state.clipEdit?.dirty != true,
                error = issueText(rangeIssues?.start),
            )
            HearthValueField(
                state.endText,
                { onAction(VideoWorkspaceAction.EndText(it)) },
                l.videoText("End (seconds)", "النهاية (بالثواني)", "结束（秒）"),
                Modifier.fillMaxWidth(),
                enabled = state.canTrim && !state.busy && state.clipEdit?.dirty != true,
                error = issueText(rangeIssues?.end),
            )
            Text(
                l.videoText(
                    "0–9, decimal point, up to six decimal places",
                    "الأرقام 0–9 ونقطة عشرية، حتى ست خانات",
                    "使用 0–9 和小数点，最多六位小数",
                ),
                style = HearthType.caption,
                color = HearthColors.textTertiary,
            )
            if (
                state.canTrim &&
                    !state.rangeValid &&
                    state.sourceDurationUs != null &&
                    rangeIssues?.start == null &&
                    rangeIssues?.end == null
            )
                HearthFeedback(
                    l.videoText(
                        "Enter decimal seconds (up to six places). End must be after start and within the source length.",
                        "أدخل الثواني العشرية (حتى ست خانات). يجب أن تكون النهاية بعد البداية وضمن مدة المصدر.",
                        "输入小数秒（最多六位）。结束时间须晚于开始时间，且不超过片源时长。",
                    ),
                    tone = HearthFeedbackTone.Error,
                )
        }
        if (state.canTrim)
            HearthButton(
                l.videoText("Save trim", "حفظ القص", "保存裁剪"),
                { onAction(VideoWorkspaceAction.RenderTrim) },
                Modifier.fillMaxWidth(),
                icon = HearthIconName.Check,
                enabled =
                    state.rangeValid &&
                        !state.busy &&
                        !state.savedRange &&
                        state.clipEdit?.dirty != true,
                compact = true,
            )
        else
            VideoDraftNotice(
                l,
                l.videoText(
                    "Trim rendering is not included in this build.",
                    "معالجة القص غير متاحة في هذا الإصدار.",
                    "此版本不包含裁剪渲染。",
                ),
            )
        if (!state.savedRange)
            HearthButton(
                l.videoText("Cancel trim", "إلغاء القص", "取消裁剪"),
                { onAction(VideoWorkspaceAction.DiscardTrimDraft) },
                Modifier.fillMaxWidth(),
                variant = HearthButtonVariant.Quiet,
                enabled = !state.busy,
                compact = true,
            )
    }
}

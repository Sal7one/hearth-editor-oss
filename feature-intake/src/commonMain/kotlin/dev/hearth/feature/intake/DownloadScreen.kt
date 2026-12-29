package dev.hearth.feature.intake

import androidx.compose.foundation.layout.*
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.JobState
import dev.hearth.core.ui.*
import kotlin.math.roundToInt

@Composable
fun DownloadScreen(
    state: DownloadState,
    onAction: (DownloadAction) -> Unit,
    modifier: Modifier = Modifier,
    preview: (@Composable () -> Unit)? = null,
) {
    val l = state.language
    val active = state.job.state == JobState.RUNNING || state.job.state == JobState.QUEUED
    IntakeFrame(
        if (active) l.copy("Downloading", "جارٍ التنزيل", "正在下载")
        else l.copy("Download", "التنزيل", "下载"),
        l.copy("Back", "رجوع", "返回"),
        { onAction(DownloadAction.Back) },
        modifier,
        close = false,
        footer = {
            if (LocalDensity.current.fontScale >= 1.5f) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (state.canCancel && active)
                        IntakeButton(
                            l.copy("Cancel", "إلغاء", "取消"),
                            { onAction(DownloadAction.Cancel) },
                            Modifier.fillMaxWidth(),
                            danger = true,
                        )
                    if (state.canRetry && state.job.state.isTerminal)
                        IntakeButton(
                            l.copy("Try again", "إعادة المحاولة", "重试"),
                            { onAction(DownloadAction.Retry) },
                            Modifier.fillMaxWidth(),
                            HearthIconName.Refresh,
                        )
                    IntakeButton(
                        l.copy("View jobs", "عرض المهام", "查看任务"),
                        { onAction(DownloadAction.OpenJobs) },
                        Modifier.fillMaxWidth(),
                        HearthIconName.Jobs,
                        primary = true,
                    )
                }
            } else
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (state.canCancel && active)
                        IntakeButton(
                            l.copy("Cancel", "إلغاء", "取消"),
                            { onAction(DownloadAction.Cancel) },
                            Modifier.weight(1f),
                            danger = true,
                        )
                    if (state.canRetry && state.job.state.isTerminal)
                        IntakeButton(
                            l.copy("Try again", "إعادة المحاولة", "重试"),
                            { onAction(DownloadAction.Retry) },
                            Modifier.weight(1f),
                            HearthIconName.Refresh,
                        )
                    IntakeButton(
                        l.copy("View jobs", "عرض المهام", "查看任务"),
                        { onAction(DownloadAction.OpenJobs) },
                        Modifier.weight(1.6f),
                        HearthIconName.Jobs,
                        primary = true,
                    )
                }
        },
    ) {
        IntakeMediaCard(state.media, hero = true, preview = preview)
        Row(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.progressKnown)
                Text(
                    "${(state.job.progress * 100).roundToInt()}%",
                    style = HearthType.displayXL,
                    color = HearthColors.textPrimary,
                )
            else if (active) IntakeSpinner()
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(state.stage, style = HearthType.title, color = HearthColors.textPrimary)
                state.timeRemaining?.let {
                    Text(it, style = HearthType.body, color = HearthColors.textSecondary)
                }
            }
        }
        if (state.progressKnown)
            LinearProgressIndicator(
                progress = { state.job.progress.toFloat() },
                modifier =
                    Modifier.fillMaxWidth().height(8.dp).semantics {
                        progressBarRangeInfo =
                            ProgressBarRangeInfo(state.job.progress.toFloat(), 0f..1f)
                    },
                color = HearthColors.ember,
                trackColor = HearthColors.surface3,
            )
        else if (active)
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(6.dp),
                color = HearthColors.ember,
                trackColor = HearthColors.surface3,
            )
        state.transferDetail?.let {
            HearthMediaLtr {
                Text(it, style = HearthType.numeric, color = HearthColors.textSecondary)
            }
        }
        state.job.error?.let { IntakeNotice(it, HearthIconName.Error, HearthColors.danger) }
        if (state.steps.isNotEmpty())
            IntakeCard {
                state.steps.forEach { step ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        when (step.status) {
                            IntakeStepStatus.COMPLETE ->
                                HearthIcon(HearthIconName.Check, null, tint = HearthColors.success)
                            IntakeStepStatus.ACTIVE -> IntakeSpinner()
                            IntakeStepStatus.FAILED ->
                                HearthIcon(HearthIconName.Error, null, tint = HearthColors.danger)
                            IntakeStepStatus.WAITING ->
                                HearthIcon(
                                    HearthIconName.History,
                                    null,
                                    tint = HearthColors.textTertiary,
                                )
                        }
                        Text(
                            step.title,
                            style = HearthType.body,
                            color =
                                if (step.status == IntakeStepStatus.WAITING)
                                    HearthColors.textTertiary
                                else HearthColors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        step.detail?.let {
                            Text(it, style = HearthType.caption, color = HearthColors.textTertiary)
                        }
                    }
                }
            }
        if (state.runsInBackground)
            IntakeNotice(
                l.copy(
                    "You can leave this screen. Follow progress in Jobs.",
                    "يمكنك مغادرة هذه الشاشة ومتابعة التقدم في المهام.",
                    "您可以离开此页面，在任务中查看进度。",
                ),
                HearthIconName.Jobs,
            )
        else if (active)
            IntakeNotice(
                l.copy(
                    "Keep Hearth open while this download finishes.",
                    "أبقِ Hearth مفتوحًا حتى ينتهي التنزيل.",
                    "请保持 Hearth 打开直到下载完成。",
                ),
                HearthIconName.Info,
            )
    }
}

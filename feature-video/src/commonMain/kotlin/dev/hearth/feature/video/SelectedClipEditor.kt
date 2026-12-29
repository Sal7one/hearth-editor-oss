package dev.hearth.feature.video

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** Draft fields for one selected V1 clip. Only Save sends a document command. */
@Composable
internal fun SelectedClipEditor(
    state: VideoWorkspaceState,
    onAction: (VideoWorkspaceAction) -> Unit,
) {
    val edit = state.clipEdit ?: return
    val l = state.language
    val enabled = edit.enabled && !state.busy
    HearthCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    edit.title,
                    style = HearthType.headline,
                    color = HearthColors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                HearthIconButton(
                    HearthIconName.Close,
                    l.videoText("Close clip editor", "إغلاق محرر المقطع", "关闭片段编辑器"),
                    { onAction(VideoWorkspaceAction.DismissClipEditor) },
                    enabled = !state.busy,
                )
            }
            Text(
                if (edit.dirty)
                    l.videoText("Unsaved clip draft", "مسودة مقطع غير محفوظة", "片段草稿尚未保存")
                else l.videoText("Saved clip", "مقطع محفوظ", "片段已保存"),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            if (edit.still) {
                HearthValueField(
                    edit.holdText,
                    { onAction(VideoWorkspaceAction.StillDurationText(it)) },
                    l.videoText("Photo duration (seconds)", "مدة الصورة (بالثواني)", "照片时长（秒）"),
                    Modifier.fillMaxWidth(),
                    enabled = enabled,
                    error =
                        if (!edit.valid)
                            l.videoText(
                                "Enter 0.1 to 60 seconds",
                                "أدخل من 0.1 إلى 60 ثانية",
                                "请输入 0.1 至 60 秒",
                            )
                        else null,
                )
            } else {
                val issues =
                    edit.sourceDurationUs?.let {
                        videoTrimInputIssues(edit.startText, edit.endText, it)
                    }
                HearthValueField(
                    edit.startText,
                    { onAction(VideoWorkspaceAction.ClipStartText(it)) },
                    l.videoText("Source start (seconds)", "بداية المصدر (بالثواني)", "片源开始（秒）"),
                    Modifier.fillMaxWidth(),
                    enabled = enabled && edit.sourceDurationUs != null,
                    error =
                        issues?.start?.let {
                            l.videoText(
                                "Start must be inside the source",
                                "يجب أن تكون البداية ضمن المصدر",
                                "开始时间须在片源范围内",
                            )
                        },
                )
                HearthValueField(
                    edit.endText,
                    { onAction(VideoWorkspaceAction.ClipEndText(it)) },
                    l.videoText("Source end (seconds)", "نهاية المصدر (بالثواني)", "片源结束（秒）"),
                    Modifier.fillMaxWidth(),
                    enabled = enabled && edit.sourceDurationUs != null,
                    error =
                        issues?.end?.let {
                            l.videoText(
                                "End must follow start and fit the source",
                                "يجب أن تكون النهاية بعد البداية وضمن المصدر",
                                "结束须晚于开始且在片源范围内",
                            )
                        },
                )
                Text(
                    edit.sourceDurationUs?.let {
                        l.videoText(
                            "Source: ${audioSeconds(it)}",
                            "المصدر: ${audioSeconds(it)}",
                            "片源：${audioSeconds(it)}",
                        )
                    }
                        ?: l.videoText(
                            "Reading the selected source…",
                            "جارٍ قراءة المصدر المحدد…",
                            "正在读取所选片源…",
                        ),
                    style = HearthType.caption,
                    color = HearthColors.textTertiary,
                )
            }
            Text(
                l.videoText(
                    "Later V1 clips move to close the gap. A1 keeps its timeline position.",
                    "تتحرك مقاطع V1 التالية لسد الفراغ. يحتفظ A1 بموقعه في الخط الزمني.",
                    "后续 V1 片段会移动以消除空隙。A1 保持其时间线位置。",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            HearthButton(
                if (edit.still) l.videoText("Save photo duration", "حفظ مدة الصورة", "保存照片时长")
                else l.videoText("Save clip trim", "حفظ قص المقطع", "保存片段裁剪"),
                { onAction(VideoWorkspaceAction.CommitClipEdit) },
                Modifier.fillMaxWidth(),
                icon = HearthIconName.Check,
                enabled = enabled && edit.valid && edit.dirty,
                compact = true,
            )
            if (edit.dirty)
                HearthButton(
                    l.videoText("Cancel clip changes", "إلغاء تعديلات المقطع", "取消片段更改"),
                    { onAction(VideoWorkspaceAction.DiscardClipEdit) },
                    Modifier.fillMaxWidth(),
                    variant = HearthButtonVariant.Quiet,
                    enabled = !state.busy,
                    compact = true,
                )
        }
    }
}

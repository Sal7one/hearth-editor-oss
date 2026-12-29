package dev.hearth.feature.video

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.hearth.core.ui.*

/** V04 text styling form. A local draft is never drawn over or described as rendered media. */
@Composable
fun TextSelectedScreen(
    state: VideoWorkspaceState,
    draft: TextDraft,
    onAction: (VideoWorkspaceAction) -> Unit,
    modifier: Modifier = Modifier,
    preview: @Composable () -> Unit,
    timeline: @Composable () -> Unit,
) {
    val l = state.language
    fun change(value: TextDraft) = onAction(VideoWorkspaceAction.TextChanged(value))
    VideoWorkspaceFrame(state, onAction, modifier, preview, timeline) {
        VideoFormDone(
            state,
            l.videoText("Text style", "نمط النص", "文字样式"),
            HearthMediaKind.Text,
            onAction,
        )
        HearthChoiceRow {
            HearthChip(l.videoText("Style", "النمط", "样式"), true, {}, enabled = false)
            HearthChip(l.videoText("Animation", "الحركة", "动画"), false, {}, enabled = false)
            HearthChip(l.videoText("Timing", "التوقيت", "时间"), false, {}, enabled = false)
        }
        HearthFormSection(
            l.videoText("Content", "المحتوى", "内容"),
            icon = HearthIconName.Text,
            accent = HearthColors.text,
        ) {
            HearthTextField(
                draft.text,
                { change(draft.copy(text = it)) },
                l.videoText("Text", "النص", "文字"),
                Modifier.fillMaxWidth(),
                singleLine = false,
                enabled = !state.busy,
            )
            TextDraftSample(l, draft)
        }
        HearthFormSection(
            l.videoText("Typography", "الخط", "字体排版"),
            icon = HearthIconName.Adjust,
            accent = HearthColors.text,
        ) {
            TextFontChoices(draft, !state.busy, ::change)
            VideoDraftNumberField(
                draft.sizePt,
                { change(draft.copy(sizePt = it)) },
                l.videoText("Size (pt)", "الحجم (نقطة)", "字号（pt）"),
                8f..300f,
                l.videoText("Use 8–300 pt", "استخدم 8–300 نقطة", "请输入 8–300 pt"),
                Modifier.fillMaxWidth(),
                enabled = !state.busy,
            )
            HearthFieldPair(
                first = {
                    VideoDraftNumberField(
                        draft.lineHeight,
                        { change(draft.copy(lineHeight = it)) },
                        l.videoText("Line height", "ارتفاع السطر", "行高"),
                        .5f..3f,
                        l.videoText("Use 0.5–3", "استخدم 0.5–3", "请输入 0.5–3"),
                        Modifier.fillMaxWidth(),
                        enabled = !state.busy,
                    )
                },
                second = {
                    VideoDraftNumberField(
                        draft.trackingPercent,
                        { change(draft.copy(trackingPercent = it)) },
                        l.videoText("Tracking (%)", "تباعد الحروف (%)", "字距（%）"),
                        -100f..100f,
                        l.videoText(
                            "Use −100% to +100%",
                            "استخدم −100% إلى +100%",
                            "请输入 −100% 到 +100%",
                        ),
                        Modifier.fillMaxWidth(),
                        enabled = !state.busy,
                    )
                },
            )
        }
        HearthFormSection(
            l.videoText("Color and treatment", "اللون والمظهر", "颜色与样式"),
            icon = HearthIconName.Contrast,
            accent = HearthColors.text,
        ) {
            TextColorChoices(l, draft, !state.busy, ::change)
            HearthChoiceRow {
                VideoTextPreset.entries.forEach { preset ->
                    HearthChip(
                        when (preset) {
                            VideoTextPreset.PLAIN -> l.videoText("Plain", "بسيط", "纯文字")
                            VideoTextPreset.BOX -> l.videoText("Box", "خلفية", "背景框")
                            VideoTextPreset.OUTLINE -> l.videoText("Outline", "حدود", "描边")
                            VideoTextPreset.SHADOW -> l.videoText("Shadow", "ظل", "阴影")
                        },
                        preset == draft.preset,
                        { change(draft.copy(preset = preset)) },
                        enabled = !state.busy,
                        revealSelected = true,
                    )
                }
            }
        }
        VideoDraftNotice(
            l,
            l.videoText(
                "Text is a draft. Adding it to the timeline is not available yet.",
                "النص مسودة. إضافته إلى الخط الزمني غير متاحة بعد.",
                "文字为草稿。暂时无法添加到时间线。",
            ),
        )
        HearthButton(
            l.videoText("Apply text", "تطبيق النص", "应用文字"),
            {},
            Modifier.fillMaxWidth(),
            icon = HearthIconName.Check,
            enabled = false,
            compact = true,
        )
    }
}

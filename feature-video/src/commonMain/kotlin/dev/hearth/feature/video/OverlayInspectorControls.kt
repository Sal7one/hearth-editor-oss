package dev.hearth.feature.video

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*

@Composable
internal fun OverlayPositionControls(
    language: AppLanguage,
    draft: OverlayDraft,
    enabled: Boolean,
    onChange: (OverlayDraft) -> Unit,
) {
    val positionError = language.videoText("Use 0–100%", "استخدم 0–100%", "请输入 0–100%")
    HearthFormSection(
        language.videoText("Transform", "التحويل", "变换"),
        subtitle = language.videoText("Canvas coordinates", "إحداثيات اللوحة", "画布坐标"),
        icon = HearthIconName.Move,
        accent = HearthColors.photo,
    ) {
        HearthFieldPair(
            first = {
                VideoDraftNumberField(
                    draft.xPercent,
                    { onChange(draft.copy(xPercent = it)) },
                    "X (%)",
                    0f..100f,
                    positionError,
                    Modifier.fillMaxWidth(),
                    enabled = enabled,
                )
            },
            second = {
                VideoDraftNumberField(
                    draft.yPercent,
                    { onChange(draft.copy(yPercent = it)) },
                    "Y (%)",
                    0f..100f,
                    positionError,
                    Modifier.fillMaxWidth(),
                    enabled = enabled,
                )
            },
        )
        HearthFieldPair(
            first = {
                VideoDraftNumberField(
                    draft.scalePercent,
                    { onChange(draft.copy(scalePercent = it)) },
                    language.videoText("Scale (%)", "الحجم (%)", "缩放（%）"),
                    1f..500f,
                    language.videoText("Use 1–500%", "استخدم 1–500%", "请输入 1–500%"),
                    Modifier.fillMaxWidth(),
                    enabled = enabled,
                )
            },
            second = {
                VideoDraftNumberField(
                    draft.rotation,
                    { onChange(draft.copy(rotation = it)) },
                    language.videoText("Rotation (°)", "الدوران (°)", "旋转（°）"),
                    -360f..360f,
                    language.videoText(
                        "Use −360° to +360°",
                        "استخدم −360° إلى +360°",
                        "请输入 −360° 到 +360°",
                    ),
                    Modifier.fillMaxWidth(),
                    enabled = enabled,
                )
            },
        )
        HearthAdaptiveButtonGroup(
            listOf(
                HearthButtonAction(
                    "center",
                    language.videoText("Center", "توسيط", "居中"),
                    { onChange(draft.copy(xPercent = "50", yPercent = "50")) },
                    icon = HearthIconName.Reframe,
                    enabled = enabled,
                ),
                HearthButtonAction(
                    "reset",
                    language.videoText("Reset transform", "إعادة ضبط التحويل", "重置变换"),
                    {
                        onChange(
                            draft.copy(
                                xPercent = "50",
                                yPercent = "50",
                                scalePercent = "100",
                                rotation = "0",
                            )
                        )
                    },
                    icon = HearthIconName.Refresh,
                    enabled = enabled,
                ),
            )
        )
    }
}

@Composable
internal fun OverlayOpacityControls(
    language: AppLanguage,
    draft: OverlayDraft,
    enabled: Boolean,
    onChange: (OverlayDraft) -> Unit,
) {
    val validOpacity = draftNumberInRange(draft.opacityPercent, 0f..100f)
    HearthFormSection(
        language.videoText("Opacity", "العتامة", "不透明度"),
        icon = HearthIconName.Contrast,
        accent = HearthColors.photo,
    ) {
        HearthRulerSlider(
            draft.opacityPercent.toFloatOrNull()?.coerceIn(0f, 100f) ?: 100f,
            { onChange(draft.copy(opacityPercent = it.toInt().toString())) },
            language.videoText("Opacity", "العتامة", "不透明度"),
            if (validOpacity) "${draft.opacityPercent}%" else "—%",
            range = 0f..100f,
            step = 1f,
            enabled = enabled && validOpacity,
        )
        VideoDraftNumberField(
            draft.opacityPercent,
            { onChange(draft.copy(opacityPercent = it)) },
            language.videoText("Opacity (%)", "العتامة (%)", "不透明度（%）"),
            0f..100f,
            language.videoText("Use 0–100%", "استخدم 0–100%", "请输入 0–100%"),
            Modifier.fillMaxWidth(),
            enabled = enabled,
        )
    }
}

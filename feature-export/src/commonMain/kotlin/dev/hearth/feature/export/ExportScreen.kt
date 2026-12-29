package dev.hearth.feature.export

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.ExportFormat
import dev.hearth.core.ui.*

@Composable
fun ExportScreen(
    state: ExportState,
    onAction: (ExportAction) -> Unit,
    modifier: Modifier = Modifier,
    preview: (@Composable () -> Unit)? = null,
) {
    val l = state.language
    val largeText = LocalDensity.current.fontScale >= 1.5f
    ExportFrame(
        l.copy("Export", "تصدير", "导出"),
        l.copy("Back", "رجوع", "返回"),
        { onAction(ExportAction.Back) },
        modifier,
        footer = {
            HearthButton(
                l.copy("Export", "تصدير", "导出"),
                { onAction(ExportAction.Export) },
                Modifier.fillMaxWidth(),
                HearthIconName.Export,
                enabled = state.canSubmit,
                loading = state.exporting,
            )
        },
    ) {
        Box(
            Modifier.fillMaxWidth()
                .aspectRatio(16f / 8f)
                .clip(HearthShapes.card)
                .background(HearthColors.surface2),
            contentAlignment = Alignment.Center,
        ) {
            if (preview != null) preview()
            else
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    HearthIcon(
                        if (
                            state.configuration.format in
                                setOf(ExportFormat.PNG, ExportFormat.JPEG, ExportFormat.WEBP)
                        )
                            HearthIconName.Photo
                        else HearthIconName.Video,
                        null,
                        Modifier.size(40.dp),
                        HearthColors.video,
                    )
                    Text(
                        state.projectTitle,
                        style = HearthType.title,
                        color = HearthColors.textPrimary,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(state.projectTitle, style = HearthType.title, color = HearthColors.textPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                state.durationLabel?.let {
                    Text(it, style = HearthType.numeric, color = HearthColors.textTertiary)
                }
                state.trackCount?.let {
                    Text(
                        l.copy(
                            if (it == 1) "1 track" else "$it tracks",
                            if (it == 1) "مسار واحد" else "$it مسارات",
                            "$it 条轨道",
                        ),
                        style = HearthType.caption,
                        color = HearthColors.textTertiary,
                    )
                }
            }
        }
        Text(
            l.copy("Shape", "الشكل", "画面比例"),
            style = HearthType.headline,
            color = HearthColors.textPrimary,
        )
        ExportShapeChoices(state, largeText, onAction)
        Text(
            l.copy("Quality", "الجودة", "质量"),
            style = HearthType.headline,
            color = HearthColors.textPrimary,
        )
        ExportQualityChoices(state, largeText, onAction)
        ExportCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        l.copy("Details", "التفاصيل", "详细设置"),
                        style = HearthType.caption,
                        color = HearthColors.textTertiary,
                    )
                    Text(state.details, style = HearthType.body, color = HearthColors.textPrimary)
                    state.estimatedSize?.let {
                        Text(it, style = HearthType.numeric, color = HearthColors.textSecondary)
                    }
                }
                val chevronRot by animateFloatAsState(
                    targetValue = if (state.showDetails) 180f else 0f,
                    animationSpec = hearthSnappySpring(visibilityThreshold = 0.5f),
                    label = "export details chevron",
                )
                HearthIconButton(
                    HearthIconName.ChevronDown,
                    l.copy("Show export details", "عرض تفاصيل التصدير", "显示导出设置"),
                    { onAction(ExportAction.ToggleDetails) },
                    modifier = Modifier.graphicsLayer { rotationZ = chevronRot },
                    selected = state.showDetails,
                )
            }
            androidx.compose.animation.AnimatedVisibility(
                visible = state.showDetails,
                enter = fadeIn(hearthMotionSpec(HearthMotion.standardMillis)) + expandVertically(hearthMotionSpec(HearthMotion.standardMillis)),
                exit = fadeOut(hearthMotionSpec(HearthMotion.quickMillis)) + shrinkVertically(hearthMotionSpec(HearthMotion.quickMillis)),
            ) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    l.copy("Format", "الصيغة", "格式"),
                    style = HearthType.label,
                    color = HearthColors.textSecondary,
                )
                HearthChoiceRow {
                    state.availableFormats.forEach { format ->
                        HearthChip(
                            format.name,
                            format == state.configuration.format,
                            {
                                val old = state.configuration
                                onAction(
                                    ExportAction.ChangeConfiguration(
                                        old.copy(
                                            format = format,
                                            dimensions =
                                                if (format == ExportFormat.WAV) null
                                                else old.dimensions,
                                            frameRate =
                                                if (format == ExportFormat.MP4) old.frameRate
                                                else null,
                                            videoBitrateBps =
                                                if (format == ExportFormat.MP4) old.videoBitrateBps
                                                else null,
                                        )
                                    )
                                )
                            },
                            enabled = !state.exporting,
                            revealSelected = true,
                        )
                    }
                }
                if (state.configuration.format == ExportFormat.MP4)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            l.copy("Include audio", "تضمين الصوت", "包含音频"),
                            style = HearthType.body,
                            color = HearthColors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            state.configuration.includeAudio,
                            {
                                onAction(
                                    ExportAction.ChangeConfiguration(
                                        state.configuration.copy(includeAudio = it)
                                    )
                                )
                            },
                            enabled = state.canConfigureAudio && !state.exporting,
                        )
                    }
                }
            }
        }
        ExportCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HearthIcon(HearthIconName.Folder, null, tint = HearthColors.textSecondary)
                Text(
                    state.destination,
                    style = HearthType.body,
                    color = HearthColors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (state.canChooseDestination)
                    HearthIconButton(
                        HearthIconName.Forward,
                        l.copy("Choose destination", "اختيار الوجهة", "选择保存位置"),
                        { onAction(ExportAction.ChooseDestination) },
                        enabled = !state.exporting,
                    )
            }
        }
        state.unavailableReason?.let { ExportNotice(it) }
        if (
            !state.canExport &&
                !state.exporting &&
                state.unavailableReason == null &&
                state.error == null
        ) {
            ExportNotice(
                l.copy(
                    "Export isn’t available for this project yet.",
                    "التصدير غير متاح لهذا المشروع بعد.",
                    "此项目暂时无法导出。",
                )
            )
        }
        state.error?.let { ExportNotice(it, HearthIconName.Error, HearthColors.danger) }
        if (state.runsInBackground)
            Text(
                l.copy(
                    "You can keep editing. This export uses the project as it is now.",
                    "يمكنك متابعة التحرير. يستخدم هذا التصدير حالة المشروع الحالية.",
                    "您可以继续编辑。此导出使用项目当前的状态。",
                ),
                style = HearthType.caption,
                color = HearthColors.textTertiary,
            )
    }
}

@Composable
private fun ExportShapeChoices(
    state: ExportState,
    largeText: Boolean,
    onAction: (ExportAction) -> Unit,
) {
    if (largeText)
        Column(
            Modifier.fillMaxWidth().selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ExportShape.entries.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { shape ->
                        ShapeOption(shape, state, Modifier.weight(1f)) {
                            onAction(ExportAction.SelectShape(shape))
                        }
                    }
                }
            }
        }
    else
        Row(
            Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ExportShape.entries.forEach { shape ->
                ShapeOption(shape, state, Modifier.weight(1f)) {
                    onAction(ExportAction.SelectShape(shape))
                }
            }
        }
}

@Composable
private fun ExportQualityChoices(
    state: ExportState,
    largeText: Boolean,
    onAction: (ExportAction) -> Unit,
) {
    val l = state.language
    @Composable
    fun Choice(quality: ExportQuality, modifier: Modifier) {
        HearthChip(
            when (quality) {
                ExportQuality.SMALLER -> l.copy("Smaller", "أصغر", "较小")
                ExportQuality.BALANCED -> l.copy("Balanced", "متوازنة", "均衡")
                ExportQuality.HIGH -> l.copy("High", "عالية", "高")
            },
            quality == state.quality,
            { onAction(ExportAction.SelectQuality(quality)) },
            modifier,
            enabled = quality in state.availableQualities && !state.exporting,
        )
    }
    if (largeText)
        Column(
            Modifier.fillMaxWidth().selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ExportQuality.entries.forEach { Choice(it, Modifier.fillMaxWidth()) }
        }
    else
        Row(
            Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ExportQuality.entries.forEach { Choice(it, Modifier.weight(1f)) }
        }
}

@Composable
private fun ShapeOption(
    shape: ExportShape,
    state: ExportState,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val l = state.language
    val haptic = LocalHapticFeedback.current
    val selected = shape == state.shape
    val enabled = shape in state.availableShapes && !state.exporting
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by hearthPressScale(pressed && enabled, pressedScale = 0.96f)
    val bgColor by animateColorAsState(
        if (selected) HearthColors.ember.copy(alpha = .10f) else HearthColors.surface1,
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "shape option bg",
    )
    val borderColor by animateColorAsState(
        if (selected) HearthColors.ember else HearthColors.line,
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "shape option border",
    )
    val tint = if (enabled) HearthColors.textPrimary else HearthColors.textTertiary
    Column(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .heightIn(min = 112.dp)
            .clip(HearthShapes.card)
            .background(bgColor)
            .border(
                if (selected) 1.5.dp else 1.dp,
                borderColor,
                HearthShapes.card,
            )
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                interactionSource = interaction,
                indication = null,
            ) {
                haptic.hearthTick()
                onClick()
            }
            .padding(horizontal = 4.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (shape == ExportShape.AUDIO)
            HearthIcon(
                HearthIconName.Audio,
                null,
                Modifier.size(32.dp),
                if (enabled) HearthColors.audio else HearthColors.textTertiary,
            )
        else
            Canvas(Modifier.size(36.dp)) {
                val w = if (shape == ExportShape.VERTICAL) size.width * .48f else size.width * .95f
                val h = if (shape == ExportShape.ORIGINAL) size.height * .6f else size.height * .9f
                drawRoundRect(
                    tint,
                    Offset((size.width - w) / 2, (size.height - h) / 2),
                    Size(w, h),
                    CornerRadius(4.dp.toPx()),
                    style = Stroke(2.dp.toPx()),
                )
            }
        Text(
            when (shape) {
                ExportShape.ORIGINAL -> l.copy("Original", "الأصلي", "原始")
                ExportShape.VERTICAL -> l.copy("Vertical", "عمودي", "竖屏")
                ExportShape.SQUARE -> l.copy("Square", "مربع", "方形")
                ExportShape.AUDIO -> l.copy("Audio", "صوت", "音频")
            },
            style = HearthType.label,
            color = tint,
        )
        Text(
            when (shape) {
                ExportShape.ORIGINAL -> l.copy("Source", "المصدر", "源比例")
                ExportShape.VERTICAL -> "9:16"
                ExportShape.SQUARE -> "1:1"
                ExportShape.AUDIO -> l.copy("Sound", "الصوت", "声音")
            },
            style = HearthType.caption,
            color = HearthColors.textTertiary,
        )
    }
}

package dev.hearth.feature.craft

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthIconName
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthShapes
import dev.hearth.core.ui.HearthType
import dev.hearth.core.ui.hearthTag
import kotlin.math.round

/*
 * Photo lane A: the Crop panel. Aspect, quarter turns, flips and straightening are one geometry
 * draft that the view model sends to PhotoCraft as image.imageRotation.* and image.crop drafts;
 * the frame itself is dragged on the picture (PhotoCropStage). Resize keeps its existing presets.
 */

private fun AppLanguage.photoAspectName(aspect: PhotoCropAspect): String =
    when (aspect) {
        PhotoCropAspect.FREE -> photoControlText("Free", "حر", "自由")
        PhotoCropAspect.ORIGINAL -> photoControlText("Original", "الأصلية", "原始")
        PhotoCropAspect.SQUARE -> "1:1"
        PhotoCropAspect.PORTRAIT -> "4:5"
        PhotoCropAspect.STORY -> "9:16"
        PhotoCropAspect.WIDE -> "16:9"
        PhotoCropAspect.CLASSIC_3_2 -> "3:2"
        PhotoCropAspect.FOUR_THREE -> "4:3"
        PhotoCropAspect.HEADER_3_1 -> "3:1"
    }

@Composable
internal fun PhotoCropAspectChoices(
    language: AppLanguage,
    selected: PhotoCropAspect?,
    enabled: Boolean,
    onAspect: (PhotoCropAspect) -> Unit,
    options: List<PhotoCropAspect> = PhotoCropAspect.entries,
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { aspect ->
            HearthChoiceChip(
                language.photoAspectName(aspect),
                selected == aspect,
                { onAspect(aspect) },
                Modifier.hearthTag("craft.crop.aspect.${aspect.name.lowercase()}"),
                enabled = enabled,
            )
        }
    }
}

internal fun photoDegreesText(degrees: Double): String {
    val rounded = round(degrees * 10.0) / 10.0 + 0.0
    return (if (rounded > 0.0) "+" else "") + rounded.toString() + "°"
}

@Composable
internal fun PhotoCropPanel(
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
    onOpenResize: (() -> Unit)? = null,
    onOpenCanvasSize: (() -> Unit)? = null,
    onOpenPerspective: (() -> Unit)? = null,
    onOpenWarp: (() -> Unit)? = null,
) {
    // Keep PhotoCraft's crop view current while this panel is open, including after Apply or Cancel.
    val geometry = state.photoLiveGeometry()
    LaunchedEffect(state.projectId, state.revision, state.parameters, state.stagedTools, geometry.view, state.busy) {
        if (!state.busy) onAction(PhotoLaneAAction.CropView)
    }
    val blocked = photoLaneABlockedReason(state, geometry = true)
    val cropTool = state.tools.firstOrNull { it.id == PHOTO_CROP_COMMAND }
    val enabled = !state.busy && blocked == null && state.width > 0 && state.height > 0 &&
        cropTool != null && cropTool.enabled && cropTool.previewable
    fun available(command: String) = enabled && state.tools.any { it.id == command && it.enabled && it.previewable }
    val canUnlockBg = state.tools.any { it.id == "layer.new.layerFromBackground" && it.enabled }
    val hasLockedBg = canUnlockBg || state.layers.any { it.isBackground }
    val canTrim = !state.busy && state.draftCount == 0 && state.tools.any { it.id == "image.trim" && it.enabled }
    var showStraighten by rememberSaveable { mutableStateOf(false) }
    val output = photoGeometryOutputSize(geometry, state.width, state.height)
    val changed = photoGeometryCommands(geometry, state.width, state.height).isNotEmpty()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        blocked?.let { Text(it, style = HearthType.caption, color = HearthColors.ember) }
        if (cropTool != null && !cropTool.enabled)
            cropTool.reason?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = HearthType.caption, color = HearthColors.ember)
            }
        if (hasLockedBg && (showStraighten || geometry.straighten != 0.0)) {
            Row(
                Modifier.fillMaxWidth()
                    .clip(HearthShapes.field)
                    .background(HearthColors.ember.copy(alpha = 0.12f))
                    .border(1.dp, HearthColors.ember.copy(alpha = 0.45f), HearthShapes.field)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    state.text(
                        "Locked Background fills uncovered edges with solid white. Unlock BG for transparent edges.",
                        "تعبّئ الخلفية المقفلة الحواف المكشوفة بالأبيض. فكّ قفل الخلفية للحصول على حواف شفافة.",
                        "锁定的背景会用纯白填充露出的边缘。解锁背景可保留透明边缘。",
                    ),
                    style = HearthType.caption,
                    color = HearthColors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (canUnlockBg && state.draftCount == 0) {
                    HearthButton(
                        state.text("Unlock BG", "فك الخلفية", "解锁背景"),
                        { onAction(CraftAction.LayerCommand("layer.new.layerFromBackground", "{}")) },
                        variant = HearthButtonVariant.Secondary,
                        compact = true,
                        enabled = !state.busy,
                    )
                }
            }
        }
        if (showStraighten) {
            val straightenEnabled = available(PHOTO_ROTATE_CANVAS)
            var steppingStraighten by remember { mutableStateOf(false) }
            var pendingStraighten by remember { mutableStateOf(geometry.straighten) }
            LaunchedEffect(geometry.straighten, steppingStraighten) {
                if (!steppingStraighten) pendingStraighten = geometry.straighten
            }
            fun stepStraighten(delta: Double) {
                val target = photoStraightenValue(pendingStraighten + delta)
                if (target != pendingStraighten) {
                    pendingStraighten = target
                    onAction(PhotoLaneAAction.Straighten(target))
                }
            }
            val displayStraighten = if (steppingStraighten) pendingStraighten else geometry.straighten
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                HearthRulerSlider(
                    displayStraighten.toFloat(),
                    {
                        val next = photoStraightenValue(it.toDouble())
                        pendingStraighten = next
                        onAction(PhotoLaneAAction.Straighten(next))
                    },
                    state.text("Straighten", "تقويم", "拉直"),
                    photoDegreesText(displayStraighten),
                    Modifier.hearthTag("craft.crop.straighten"),
                    range = -PHOTO_STRAIGHTEN_LIMIT.toFloat()..PHOTO_STRAIGHTEN_LIMIT.toFloat(),
                    step = .1f,
                    enabled = straightenEnabled,
                    onEditValue = if (displayStraighten != 0.0 && straightenEnabled) ({
                        pendingStraighten = 0.0
                        onAction(PhotoLaneAAction.Straighten(0.0))
                    }) else null,
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PhotoHoldRepeatButton(
                        label = "−0.5°",
                        contentDesc = state.text(
                            "Straighten −0.5°",
                            "تقويم −0.5°",
                            "拉直 −0.5°",
                        ),
                        enabled = straightenEnabled && displayStraighten > -PHOTO_STRAIGHTEN_LIMIT,
                        onStep = { stepStraighten(-0.5) },
                        modifier = Modifier.weight(1f).hearthTag("craft.crop.straighten.minus"),
                        onPressingChange = { steppingStraighten = it },
                    )
                    HearthButton(
                        state.text("0° Reset", "إعادة 0°", "0° 重置"),
                        {
                            pendingStraighten = 0.0
                            onAction(PhotoLaneAAction.Straighten(0.0))
                        },
                        Modifier.hearthTag("craft.crop.straighten.reset"),
                        variant = HearthButtonVariant.Secondary,
                        compact = true,
                        enabled = straightenEnabled && displayStraighten != 0.0,
                    )
                    PhotoHoldRepeatButton(
                        label = "+0.5°",
                        contentDesc = state.text(
                            "Straighten +0.5°",
                            "تقويم +0.5°",
                            "拉直 +0.5°",
                        ),
                        enabled = straightenEnabled && displayStraighten < PHOTO_STRAIGHTEN_LIMIT,
                        onStep = { stepStraighten(0.5) },
                        modifier = Modifier.weight(1f).hearthTag("craft.crop.straighten.plus"),
                        onPressingChange = { steppingStraighten = it },
                    )
                }
            }
        }
        PhotoCropAspectChoices(
            state.language, geometry.aspect, enabled,
            { onAction(PhotoLaneAAction.Aspect(it)) },
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            dev.hearth.core.ui.HearthIconButton(
                HearthIconName.Rotate,
                state.text("Rotate left", "تدوير لليسار", "向左旋转"),
                { onAction(PhotoLaneAAction.Rotate(clockwise = false)) },
                Modifier.hearthTag("craft.crop.rotate_left"),
                enabled = available(PHOTO_TURN_CCW_COMMAND),
            )
            dev.hearth.core.ui.HearthIconButton(
                HearthIconName.Rotate,
                state.text("Rotate right", "تدوير لليمين", "向右旋转"),
                { onAction(PhotoLaneAAction.Rotate(clockwise = true)) },
                Modifier.graphicsLayer { scaleX = -1f }.hearthTag("craft.crop.rotate_right"),
                enabled = available(PHOTO_TURN_CW_COMMAND),
            )
            dev.hearth.core.ui.HearthIconButton(
                HearthIconName.Flip,
                state.text("Flip horizontal", "قلب أفقي", "水平翻转"),
                { onAction(PhotoLaneAAction.Flip(horizontal = true)) },
                Modifier.hearthTag("craft.crop.flip_horizontal"),
                enabled = available(PHOTO_FLIP_HORIZONTAL_COMMAND),
            )
            dev.hearth.core.ui.HearthIconButton(
                HearthIconName.FlipVertical,
                state.text("Flip vertical", "قلب رأسي", "垂直翻转"),
                { onAction(PhotoLaneAAction.Flip(horizontal = false)) },
                Modifier.hearthTag("craft.crop.flip_vertical"),
                enabled = available(PHOTO_FLIP_VERTICAL_COMMAND),
            )
            HearthChoiceChip(
                if (geometry.straighten != 0.0) photoDegreesText(geometry.straighten)
                else state.text("Straighten", "تقويم", "拉直"),
                showStraighten || geometry.straighten != 0.0,
                { showStraighten = !showStraighten },
                enabled = available(PHOTO_ROTATE_CANVAS),
            )
            if (onOpenCanvasSize != null) {
                HearthChoiceChip(
                    state.text("Canvas W×H", "حجم اللوحة", "画布尺寸"),
                    selected = false,
                    onClick = onOpenCanvasSize,
                    enabled = !state.busy,
                )
            }
            if (onOpenResize != null) {
                HearthChoiceChip(
                    state.text("Resize", "تغيير الحجم", "调整大小"),
                    selected = false,
                    onClick = onOpenResize,
                    enabled = !state.busy,
                )
            }
            if (onOpenPerspective != null) {
                HearthChoiceChip(
                    state.text("Perspective", "منظور", "透视裁剪"),
                    selected = false,
                    onClick = onOpenPerspective,
                    enabled = !state.busy,
                )
            }
            if (onOpenWarp != null) {
                HearthChoiceChip(
                    state.text("Warp", "تشويه حر", "自由变形"),
                    selected = false,
                    onClick = onOpenWarp,
                    enabled = !state.busy,
                )
            }
            if (canTrim) {
                HearthChoiceChip(
                    if (hasLockedBg) state.text("Trim Border", "قص الحواف", "修剪边缘")
                    else state.text("Trim Alpha", "قص الشفافية", "修剪透明区"),
                    selected = false,
                    onClick = {
                        val mode = if (hasLockedBg) "topLeft" else "transparent"
                        onAction(CraftAction.LayerCommand("image.trim", """{"basedOn":"$mode","top":true,"bottom":true,"left":true,"right":true}"""))
                    },
                    enabled = canTrim,
                )
            }
            if (changed || geometry.aspect != PhotoCropAspect.FREE) {
                dev.hearth.core.ui.HearthIconButton(
                    HearthIconName.Refresh,
                    state.text("Reset", "إعادة الضبط", "重置"),
                    { onAction(PhotoLaneAAction.ResetGeometry) },
                    Modifier.hearthTag("craft.crop.reset"),
                    enabled = enabled,
                )
            }
        }
        if (changed && output != null) {
            Text(
                state.text(
                    "Output: ${output.first} × ${output.second} px",
                    "الناتج: ${output.first} × ${output.second} بكسل",
                    "输出：${output.first} × ${output.second} 像素",
                ),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
        }
    }
}

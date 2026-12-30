package dev.hearth.feature.craft

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * Unified everyday Photo Adjust tray. Every adjustment maps 1-to-1 to a native PhotoCraft command
 * with zero Kotlin pixel processing. Compact dials and the side inspector share the same edits.
 */

private fun photoAdjustEmpty(): JsonObject = JsonObject(emptyMap())

private val photoWarmPresets = setOf("warming85", "warmingLBA", "warming81")
private val photoCoolPresets = setOf("cooling80", "coolingLBB", "cooling82")

/** Warmth is PhotoCraft's Photo Filter: warming 85 above zero, cooling 80 below, density as amount. */
internal fun photoWarmthValue(params: JsonObject): Float? {
    val values = photoFilterValues(params) ?: return null
    if (values.customColor) return null
    return when (values.preset) {
        in photoWarmPresets -> values.density
        in photoCoolPresets -> -values.density
        else -> null
    }
}

internal fun photoWarmthUpdate(params: JsonObject, value: Float): JsonObject? {
    if (!value.isFinite() || photoWarmthValue(params) == null) return null
    val previous = photoFilterValues(params)?.preset ?: return null
    val amount = value.roundToInt().coerceIn(-100, 100)
    val preset = when {
        amount == 0 -> previous
        amount < 0 -> previous.takeIf { it in photoCoolPresets } ?: "cooling80"
        else -> previous.takeIf { it in photoWarmPresets } ?: "warming85"
    }
    val withPreset = photoFilterUpdate(params, "filter", JsonPrimitive(preset), choosePreset = true)
    return photoFilterUpdate(withPreset, "density", JsonPrimitive(abs(amount)))
}

/** Tint is Color Balance's midtone magenta–green axis: positive is magenta, negative green. */
internal fun photoTintValue(params: JsonObject): Float? =
    photoColorBalanceValues(params)?.tones?.getOrNull(1)?.getOrNull(1)?.let { -it }

internal fun photoTintUpdate(params: JsonObject, value: Float): JsonObject? =
    photoColorBalanceUpdate(params, "midtones", 1, -(value.roundToInt()))

/** Typed edits use the same signed limits as the dial. Exposure accepts hundredths of a stop. */
internal fun photoAdjustNumber(raw: String, range: ClosedFloatingPointRange<Float>, integral: Boolean): Float? {
    val normalized = normalizeDigitsAndUnits(raw).replace(',', '.')
    if (!Regex("""[+-]?(?:[0-9]+(?:\.[0-9]{0,2})?|\.[0-9]{1,2})""").matches(normalized)) return null
    val value = normalized.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
    if (integral && value % 1.0 != 0.0) return null
    return value.toFloat().takeIf { it in range }
}

internal fun photoDialParameters(
    command: String,
    raw: String?,
    staged: Boolean,
    neutral: () -> JsonObject,
): JsonObject? {
    if (raw == null) return neutral()
    val params = parseCraftParameters(raw) ?: return null
    if (staged) return params
    // Undo retains the last form parameters for Redo. Reopening a dial must not resurrect a
    // removed adjustment, including its sibling contrast, vibrance or highlights.
    return when (command) {
        PHOTO_FILTER_ADJUSTMENT -> params.takeIf(::photoFilterIsNeutral)
        PHOTO_ADJUST_COLOR_BALANCE -> params.takeIf(::photoColorBalanceIsNeutral)
        PHOTO_ADJUST_SHADOWS_HIGHLIGHTS -> params.takeIf(::photoShadowsHighlightsIsNeutral)
        PHOTO_ADJUST_EXPOSURE -> params.takeIf(::photoExposureIsNeutral)
        PHOTO_ADJUST_VIBRANCE -> params.takeIf(::photoVibranceIsNeutral)
        PHOTO_ADJUST_BRIGHTNESS_CONTRAST -> params.takeIf(::photoBrightnessContrastIsNeutral)
        else -> null
    } ?: neutral()
}

internal class PhotoEverydaySlider(
    val key: String,
    val command: String,
    val icon: HearthIconName,
    val en: String,
    val ar: String,
    val zh: String,
    val range: ClosedFloatingPointRange<Float>,
    val step: Float,
    val neutral: () -> JsonObject,
    val read: (JsonObject) -> Float?,
    val write: (JsonObject, Float) -> JsonObject?,
)

private val photoAllSliders =
    listOf(
        PhotoEverydaySlider(
            "exposure", PHOTO_ADJUST_EXPOSURE, HearthIconName.Exposure, "Exposure", "التعريض", "曝光", -5f..5f, .05f, ::photoAdjustEmpty,
            { photoExposureValues(it)?.exposure },
            { params, value -> photoExposureUpdate(params, exposure = round(value * 100.0) / 100.0) },
        ),
        PhotoEverydaySlider(
            "brightness", PHOTO_ADJUST_BRIGHTNESS_CONTRAST, HearthIconName.Exposure, "Bright", "السطوع", "亮度", -150f..150f, 1f, ::photoAdjustEmpty,
            { photoBrightnessContrastValues(it)?.brightness },
            { params, value -> photoBrightnessContrastUpdate(params, brightness = value.roundToInt()) },
        ),
        PhotoEverydaySlider(
            "contrast", PHOTO_ADJUST_BRIGHTNESS_CONTRAST, HearthIconName.Contrast, "Contrast", "التباين", "对比度", -50f..100f, 1f, ::photoAdjustEmpty,
            { photoBrightnessContrastValues(it)?.contrast },
            { params, value -> photoBrightnessContrastUpdate(params, contrast = value.roundToInt()) },
        ),
        PhotoEverydaySlider(
            "highlights", PHOTO_ADJUST_SHADOWS_HIGHLIGHTS, HearthIconName.Exposure, "Highlights", "الإضاءات", "高光", -100f..0f, 1f,
            ::photoShadowsHighlightsNeutralDefaults,
            { photoShadowsHighlightsValues(it)?.get("highlightAmount")?.let { amount -> -amount } },
            { params, value -> photoShadowsHighlightsUpdate(params, "highlightAmount", (-value).roundToInt().toDouble()) },
        ),
        PhotoEverydaySlider(
            "shadows", PHOTO_ADJUST_SHADOWS_HIGHLIGHTS, HearthIconName.Contrast, "Shadows", "الظلال", "阴影", 0f..100f, 1f,
            ::photoShadowsHighlightsNeutralDefaults,
            { photoShadowsHighlightsValues(it)?.get("shadowAmount") },
            { params, value -> photoShadowsHighlightsUpdate(params, "shadowAmount", value.roundToInt().toDouble()) },
        ),
        PhotoEverydaySlider(
            "saturation", PHOTO_ADJUST_VIBRANCE, HearthIconName.Adjust, "Saturation", "التشبّع", "饱和度", -100f..100f, 1f, ::photoAdjustEmpty,
            { photoVibranceValues(it)?.saturation },
            { params, value -> photoVibranceUpdate(params, saturation = value.roundToInt()) },
        ),
        PhotoEverydaySlider(
            "vibrance", PHOTO_ADJUST_VIBRANCE, HearthIconName.Filter, "Vibrance", "الحيوية", "自然饱和度", -100f..100f, 1f, ::photoAdjustEmpty,
            { photoVibranceValues(it)?.vibrance },
            { params, value -> photoVibranceUpdate(params, vibrance = value.roundToInt()) },
        ),
        PhotoEverydaySlider(
            "warmth", PHOTO_FILTER_ADJUSTMENT, HearthIconName.Exposure, "Warmth", "الدفء", "色温", -100f..100f, 1f, ::photoFilterNeutralDefaults,
            { photoWarmthValue(it) },
            { params, value -> photoWarmthUpdate(params, value) },
        ),
        PhotoEverydaySlider(
            "tint", PHOTO_ADJUST_COLOR_BALANCE, HearthIconName.Adjust, "Tint", "الصبغة", "色调", -100f..100f, 1f, ::photoAdjustEmpty,
            { photoTintValue(it) },
            { params, value -> photoTintUpdate(params, value) },
        ),
    )

@Composable
internal fun PhotoAdjustPanel(
    state: CraftWorkspaceState,
    colorControls: Boolean = false,
    onAction: (CraftAction) -> Unit,
    modifier: Modifier = Modifier,
    layout: PhotoAdjustLayout = PhotoAdjustLayout.DIALS,
) {
    val blocked = photoLaneABlockedReason(state, geometry = false)
    val choices = remember(state.tools) {
        val available = state.tools.map { it.id }.toSet()
        photoAllSliders.filter { it.command in available }
    }
    var selectedKey by rememberSaveable(state.projectId, colorControls) {
        mutableStateOf(if (colorControls) "saturation" else "exposure")
    }
    val selected = choices.firstOrNull { it.key == selectedKey } ?: choices.firstOrNull()
    val desaturate = state.tools.firstOrNull { it.id == "image.adjustments.desaturate" }
    val bwActive = desaturate != null && desaturate.id in state.stagedTools
    val autoOn = photoAutoCommands.all { it in state.stagedTools }
    val canAuto = photoAutoCommands.all { id -> state.tools.any { it.id == id && it.enabled && it.previewable } }

    val proTools = remember(state.tools, state.language) {
        val ids = state.tools.filter { it.enabled && it.previewable }.map { it.id }.toSet()
        listOf(
            "image.adjustments.hueSaturation" to state.text("HSL", "الألوان HSL", "HSL"),
            "image.adjustments.curves" to state.text("Curves", "المنحنيات", "曲线"),
            "image.adjustments.levels" to state.text("Levels", "المستويات", "色阶"),
            "image.adjustments.selectiveColor" to state.text("Selective", "انتقائي", "可选颜色"),
            PHOTO_CAMERA_RAW to state.text("Camera Raw", "كاميرا راو", "Camera Raw"),
            PHOTO_FILTER_ADJUSTMENT to state.text("Photo filter", "مرشح الصور", "照片滤镜"),
            "image.adjustments.colorLookup" to state.text("LUTs", "فلاتر LUT", "LUT"),
        ).filter { it.first in ids }
    }
    val proToolIds = remember(proTools) { proTools.map { it.first }.toSet() }
    val activeProTool = state.selectedTool?.takeIf { it in proToolIds }

    val hasSelection = "select.deselect" !in state.stagedTools &&
        (state.photoSelectionBounds != null ||
            state.photoSelectionContext?.hasSelection == true ||
            state.stagedTools.any { it.startsWith("select.") && it != "select.deselect" })

    val hasAdjustments = state.stagedTools.any(::isPhotoAdjustment)
    var reset by remember(state.projectId, state.revision, state.stagedTools) { mutableStateOf(false) }
    if (reset && hasAdjustments) {
        HearthSheet(
            state.text("Reset adjustments?", "إعادة ضبط التعديلات؟", "重置调整？"),
            { reset = false },
            state.text("Close", "إغلاق", "关闭"),
        ) {
            Text(
                state.text(
                    "Remove pending adjustments, including Camera Raw. Keep the crop and other edits.",
                    "إزالة التعديلات المعلّقة بما فيها كاميرا راو، والاحتفاظ بالقص وبقية التعديلات.",
                    "移除包括 Camera Raw 在内的待应用调整，保留裁剪和其他编辑。",
                ),
                color = HearthColors.textSecondary,
                style = HearthType.body,
            )
            HearthButton(
                state.text("Reset adjustments", "إعادة ضبط التعديلات", "重置调整"),
                { reset = false; onAction(PhotoLaneAAction.ResetAdjust) },
                Modifier.fillMaxWidth().hearthTag("craft.adjust.reset.confirm"),
                enabled = !state.busy && blocked == null,
            )
        }
    }
    fun toggleMonochrome() {
        if (desaturate == null) return
        if (!bwActive || state.parameters["${desaturate.id}:intensity"] != "100") {
            onAction(CraftAction.Intensity(desaturate.id, 100))
        } else {
            onAction(CraftAction.RemoveDraft(desaturate.id))
        }
    }
    @Composable
    fun SelectionInfo() {
        blocked?.let { Text(it, style = HearthType.caption, color = HearthColors.ember) }
        if (hasSelection) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    state.text(
                        "Adjustments apply inside the active selection only.",
                        "التعديلات تطبق داخل التحديد النشط فقط.",
                        "调整仅作用于当前选区内部。",
                    ),
                    style = HearthType.caption,
                    color = HearthColors.ember,
                    modifier = Modifier.weight(1f),
                )
                HearthButton(
                    state.text("Clear ✕", "إلغاء ✕", "清除 ✕"),
                    { onAction(CraftAction.ClearSelection) },
                    variant = HearthButtonVariant.Secondary,
                    enabled = !state.busy,
                    compact = true,
                )
            }
        }
    }
    if (layout != PhotoAdjustLayout.DIALS) {
        PhotoAdjustInspector(
            state = state,
            modifier = modifier,
            layout = layout,
            choices = choices,
            proTools = proTools,
            activeProTool = activeProTool,
            showColorFirst = colorControls,
            blocked = blocked != null,
            hasAdjustments = hasAdjustments,
            onReset = { reset = true },
            autoOn = autoOn,
            canAuto = canAuto,
            monochrome = desaturate,
            monochromeOn = bwActive,
            onMonochrome = ::toggleMonochrome,
            selectionInfo = { SelectionInfo() },
            onAction = onAction,
        )
        return
    }
    SelectionInfo()

    // Mode strip: Sliders (circular dials) + Pro Color Grading (HSL, Curves, Levels, Selective, Camera Raw, LUTs)
    if (proTools.isNotEmpty() || hasAdjustments) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (hasAdjustments) HearthIconButton(
                HearthIconName.Refresh,
                state.text("Reset adjustments", "إعادة ضبط التعديلات", "重置调整"),
                { reset = true },
                Modifier.hearthTag("craft.adjust.reset.all"),
                enabled = !state.busy && blocked == null,
            )
            HearthChoiceChip(
                state.text("Sliders", "المؤشرات", "滑块"),
                activeProTool == null,
                { onAction(CraftAction.SelectTool("")) },
                Modifier.hearthTag("craft.adjust.pro.sliders"),
                enabled = !state.busy,
            )
            proTools.forEach { (cmdId, label) ->
                val isOpen = activeProTool == cmdId
                val isStaged = cmdId in state.stagedTools
                HearthChoiceChip(
                    if (isStaged && !isOpen) "$label ·" else label,
                    isOpen,
                    { onAction(CraftAction.SelectTool(if (isOpen) "" else cmdId)) },
                    Modifier.hearthTag(hearthSafeTag("craft.adjust.pro", cmdId)),
                    enabled = !state.busy && blocked == null,
                )
            }
        }
    }

    val adjustFadeIn = hearthMotionSpec<Float>(HearthMotion.standardMillis)
    val adjustFadeOut = hearthMotionSpec<Float>(HearthMotion.quickMillis)
    AnimatedContent(
        targetState = activeProTool,
        transitionSpec = {
            fadeIn(adjustFadeIn) togetherWith fadeOut(adjustFadeOut)
        },
        label = "adjust mode content",
    ) { proTool ->
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (proTool != null) {
                CraftCommandForm(state, onAction, showTitle = false)
            } else {
                if (selected != null) {
                    PhotoEverydaySliderRow(state, selected, blocked != null, onAction)
                }

                // Visual circular dial strip (Apple Photos / Lightroom pattern): zero modal dropdowns, 1-tap switch.
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    if (canAuto) {
                        AdjustDialItem(
                            label = state.text("Auto", "تلقائي", "自动"),
                            icon = HearthIconName.Refresh,
                            selected = autoOn,
                            modified = autoOn,
                            badge = null,
                            enabled = !state.busy && blocked == null,
                            modifier = Modifier.hearthTag("craft.adjust.auto"),
                            onClick = { onAction(PhotoLaneAAction.Auto(!autoOn)) },
                        )
                    }
                    choices.forEach { item ->
                        val currentVal =
                            remember(state.parameters[item.command], item.key, item.command in state.stagedTools) {
                                val params = photoDialParameters(item.command, state.parameters[item.command],
                                    item.command in state.stagedTools, item.neutral)
                                params?.let(item.read)?.takeIf { it.isFinite() } ?: 0f
                            }
                        val changed = abs(currentVal) >= item.step * 0.5f
                        val badge =
                            if (changed) {
                                val formatted =
                                    if (item.step < 1f) (round(currentVal * 100.0) / 100.0 + 0.0).toString()
                                    else currentVal.roundToInt().toString()
                                if (currentVal > 0f) "+$formatted" else formatted
                            } else null
                        AdjustDialItem(
                            label = state.text(item.en, item.ar, item.zh),
                            icon = item.icon,
                            selected = selected?.key == item.key,
                            modified = changed,
                            badge = badge,
                            enabled = !state.busy,
                            modifier = Modifier.hearthTag("craft.adjust.tab.${item.key}"),
                            onClick = { selectedKey = item.key },
                        )
                    }
                    if (desaturate != null) {
                        val bwEnabled = desaturate.enabled && desaturate.previewable && !state.busy && blocked == null
                        AdjustDialItem(
                            label = state.text("B&W", "رمادي", "黑白"),
                            icon = HearthIconName.Contrast,
                            selected = bwActive,
                            modified = bwActive,
                            badge = if (bwActive) "ON" else null,
                            enabled = bwEnabled,
                            modifier = Modifier.hearthTag("craft.adjust.bw"),
                            onClick = {
                                toggleMonochrome()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AdjustDialItem(
    label: String,
    icon: HearthIconName,
    selected: Boolean,
    modified: Boolean,
    badge: String?,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val dialScale by animateFloatAsState(
        targetValue = when {
            pressed && enabled -> 0.90f
            selected -> 1.07f
            else -> 1f
        },
        animationSpec = hearthSnappySpring(visibilityThreshold = 0.005f),
        label = "adjust dial scale",
    )
    val ringColor by animateColorAsState(
        when {
            selected -> HearthColors.ember
            modified -> HearthColors.ember.copy(alpha = .55f)
            else -> HearthColors.line.copy(alpha = .75f)
        },
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "adjust dial ring",
    )
    val fill by animateColorAsState(
        when {
            selected -> HearthColors.ember.copy(alpha = .18f)
            modified -> HearthColors.surface3
            else -> HearthColors.surface2
        },
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "adjust dial fill",
    )
    Column(
        modifier
            .widthIn(min = 64.dp)
            .semantics { this.selected = selected }
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = interaction,
                indication = null,
            ) {
                haptic.hearthTick()
                onClick()
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            Modifier.defaultMinSize(minWidth = 46.dp, minHeight = 46.dp)
                .graphicsLayer {
                    scaleX = dialScale
                    scaleY = dialScale
                }
                .clip(CircleShape)
                .background(fill)
                .border(if (selected) 2.dp else 1.dp, ringColor, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (badge != null) {
                Text(
                    badge,
                    Modifier.padding(horizontal = 7.dp),
                    style = HearthType.numeric,
                    color = if (selected) HearthColors.ember else HearthColors.textPrimary,
                    maxLines = 1,
                )
            } else {
                HearthIcon(
                    icon,
                    null,
                    Modifier.size(19.dp),
                    tint =
                        when {
                            !enabled -> HearthColors.textTertiary
                            selected -> HearthColors.ember
                            else -> HearthColors.textPrimary
                        },
                )
            }
        }
        Text(
            label,
            style = HearthType.clipLabel,
            color = if (selected) HearthColors.textPrimary else HearthColors.textSecondary,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun PhotoEverydaySliderRow(
    state: CraftWorkspaceState,
    slider: PhotoEverydaySlider,
    blocked: Boolean,
    onAction: (CraftAction) -> Unit,
    inspector: Boolean = false,
) {
    val label = if (inspector && slider.key == "brightness") state.text("Brightness", slider.ar, slider.zh)
        else state.text(slider.en, slider.ar, slider.zh)
    val tool = state.tools.firstOrNull { it.id == slider.command }
    val rawParams = state.parameters[slider.command]
    val params = remember(rawParams, slider.key, slider.command in state.stagedTools) {
        photoDialParameters(slider.command, rawParams, slider.command in state.stagedTools, slider.neutral)
    }
    val value = params?.let(slider.read)?.takeIf { it.isFinite() }
    if (params == null || value == null) {
        Text(
            if (slider.key == "warmth" && params?.let(::photoFilterValues) != null)
                state.text("Open Photo filter to adjust the current color.", "افتح مرشح الصور لتعديل اللون الحالي.", "请打开照片滤镜调整当前颜色。")
            else state.text("Check the exact parameters for this adjustment.", "تحقق من المعاملات الدقيقة لهذا التعديل.", "请检查此调整的精确参数。"),
            style = HearthType.caption, color = HearthColors.ember,
        )
        if (slider.key == "warmth") HearthButton(
            state.text("Photo filter", "مرشح الصور", "照片滤镜"),
            { onAction(CraftAction.SelectTool(PHOTO_FILTER_ADJUSTMENT)) },
            enabled = !state.busy && !blocked && tool?.enabled == true && tool.previewable,
            compact = true,
        )
        return
    }
    val enabled = tool?.enabled == true && tool.previewable && !state.busy && !blocked
    val number = value.let {
        if (slider.step < 1f) (round(it * 100.0) / 100.0 + 0.0).toString() else it.roundToInt().toString()
    }
    val nonZero = value != 0f
    val formatted = if (value > 0f) "+$number" else number
    var entry by remember(state.projectId, state.revision, slider.key, params) { mutableStateOf<String?>(null) }
    fun update(next: Float) {
        slider.write(params, next)?.let { onAction(CraftAction.Parameters(slider.command, it.toString())) }
    }
    entry?.let { raw ->
        val exact = photoAdjustNumber(raw, slider.range, integral = slider.step >= 1f)
        val limits = "${slider.range.start.toInt()} … ${slider.range.endInclusive.toInt()}"
        fun submit() {
            if (exact == null || !enabled) return
            entry = null
            update(exact)
        }
        HearthSheet(
            label,
            { entry = null },
            state.text("Close", "إغلاق", "关闭"),
        ) {
            HearthTextField(
                raw, { entry = it.take(12) }, limits,
                Modifier.fillMaxWidth().hearthTag("craft.adjust.value.entry"),
                enabled = enabled, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = if (slider.step < 1f) KeyboardType.Decimal else KeyboardType.Number,
                    imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                supportingText = limits,
                error = if (raw.isNotBlank() && exact == null) state.text("Enter a valid value", "أدخل قيمة صالحة", "请输入有效值") else null,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (slider.range.start < 0f) HearthButton("±", {
                    val text = normalizeDigitsAndUnits(raw)
                    entry = if (text.startsWith("-")) text.drop(1) else "-" + text.removePrefix("+")
                }, variant = HearthButtonVariant.Secondary, enabled = enabled)
                HearthButton(state.text("Preview", "معاينة", "预览"), { submit() },
                    Modifier.weight(1f).hearthTag("craft.adjust.value.preview"), enabled = enabled && exact != null)
            }
        }
    }

    if (inspector) {
        PhotoInspectorSlider(
            state, slider, label, value, formatted, enabled,
            onChange = ::update, onEntry = { entry = number },
        )
        return
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                label,
                style = HearthType.label,
                color = HearthColors.textPrimary,
            )
            Box(
                Modifier.clip(HearthShapes.pill)
                    .hearthTag("craft.adjust.value")
                    .clickable(enabled = enabled, role = Role.Button,
                        onClickLabel = state.text("Enter value", "إدخال قيمة", "输入数值")) { entry = number }
                    .background(if (nonZero) HearthColors.ember.copy(alpha = .16f) else HearthColors.surface2)
                    .border(
                        1.dp,
                        if (nonZero) HearthColors.ember.copy(alpha = .5f) else HearthColors.line.copy(alpha = .6f),
                        HearthShapes.pill,
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    formatted,
                    style = HearthType.numeric,
                    color = if (nonZero) HearthColors.ember else HearthColors.textSecondary,
                )
            }
            Spacer(Modifier.weight(1f))
            if (nonZero && enabled) {
                HearthIconButton(
                    HearthIconName.Refresh,
                    state.text("Reset ${slider.en}", "إعادة ضبط ${slider.ar}", "重置${slider.zh}"),
                    { update(0f) },
                    Modifier.size(34.dp).hearthTag("craft.adjust.reset"),
                )
            }
        }
        HearthRulerSlider(
            value,
            ::update,
            label,
            formatted,
            Modifier.hearthTag("craft.adjust.${slider.key}"),
            range = slider.range,
            step = slider.step,
            enabled = enabled,
            showHeader = false,
        )
        if (tool?.enabled == false) {
            tool.reason?.takeIf { it.isNotBlank() }?.let { Text(it, style = HearthType.caption, color = HearthColors.ember) }
        }
    }
}

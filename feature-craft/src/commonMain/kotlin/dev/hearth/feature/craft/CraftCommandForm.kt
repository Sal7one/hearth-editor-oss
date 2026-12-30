package dev.hearth.feature.craft

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlinx.serialization.json.*

private val photoControlsWithAutomaticPreview = setOf(
    "image.imageSize", "image.canvasSize", "select.rect", "type.create", "edit.fill", "layer.renameLayer", "layer.duplicate", "layer.delete", "layer.translate", "image.adjustments.brightnessContrast",
    "image.adjustments.exposure", "image.adjustments.vibrance", "image.adjustments.hueSaturation",
    "image.adjustments.colorBalance", "image.adjustments.shadowsHighlights", "image.adjustments.levels",
    PHOTO_COLOR_DECONTAMINATE, "image.adjustments.selectiveColor", "image.adjustments.curves", PHOTO_FILTER_ADJUSTMENT, PHOTO_CHANNEL_MIXER,
    PHOTO_REPLACE_COLOR, PHOTO_ROTATE_CANVAS, PHOTO_FREE_TRANSFORM, PHOTO_TRANSFORM_WARP, PHOTO_PERSPECTIVE_CROP,
)

private val hiddenFormParamKeys = setOf("layer", "layers", "coalesce", "seed", "historyName")

@Composable
internal fun CraftCommandForm(
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
    showTitle: Boolean = true,
    onClose: (() -> Unit)? = null,
) {
    val tool = state.tools.firstOrNull { it.id == state.selectedTool } ?: return
    val liveLayer = state.photo && photoLiveLayerCommand(tool.id)
    val activeLayer = if (liveLayer) state.layers.activePhotoLayer() else null
    val liveSpec = remember(tool, state.tools, activeLayer, liveLayer) {
        if (liveLayer) photoLiveLayerSpec(tool, state.tools, activeLayer) else null
    }
    // Never seed another layer's controls with the previous layer's settings.
    val saved = state.parameters[tool.id]?.takeIf {
        !liveLayer || tool.id !in photoEditLayerCommands || tool.id in state.stagedTools
    }
    val raw = saved ?: liveSpec?.initialPayload()?.toString() ?: when (tool.id) {
        PHOTO_COLOR_DECONTAMINATE -> photoColorDecontaminateNeutralDefaults().toString()
        PHOTO_GAUSSIAN_BLUR -> PHOTO_GAUSSIAN_DRAFT_DEFAULT
        else -> craftDefaultParameters(tool.parameters)
    }
    val objectValue = parseCraftParameters(raw)
    var advanced by rememberSaveable(tool.id) { mutableStateOf(false) }
    val hints = remember(tool.parameters) { craftParameters(tool.parameters) }
    val layerTargetPending = (liveLayer && state.stagedTools.any { it != tool.id }) ||
        (PHOTO_COLOR_DECONTAMINATE in state.stagedTools && tool.id != PHOTO_COLOR_DECONTAMINATE) ||
        "hearth.place" in state.stagedTools ||
        ("type.create" in state.stagedTools && tool.id != "type.create") ||
        ("layer.setProps" in state.stagedTools && tool.id != "layer.setProps") ||
        ("paint.gradient" in state.stagedTools && tool.id != "paint.gradient") ||
        ("edit.fill" in state.stagedTools && tool.id != "edit.fill") ||
        ("layer.renameLayer" in state.stagedTools && tool.id != "layer.renameLayer") ||
        ("layer.duplicate" in state.stagedTools && tool.id != "layer.duplicate") ||
        ("layer.delete" in state.stagedTools && tool.id != "layer.delete") ||
        ("layer.translate" in state.stagedTools && tool.id != "layer.translate") ||
        state.stagedTools.any { (it in photoMaskCommands || it == PHOTO_MASK_EDIT) && it != tool.id }
    val typedVideoPending = !state.photo && (
        tool.id in craftVideoEffectStackCommands || tool.id == CRAFT_VIDEO_CLEAR_COMMAND || tool.id == CRAFT_CLIP_ENABLED_COMMAND || tool.id == CRAFT_CLIP_SPEED_COMMAND || tool.id == CRAFT_REMOVE_VIDEO_TRANSITION || tool.id == CRAFT_EDIT_VIDEO_TRANSITION ||
        (tool.id == CRAFT_CLIP_GAIN_COMMAND && !state.gainAuditionExperimentalAvailable) ||
        (tool.id == "effects.setParam" && state.videoParameterDrafts.isNotEmpty()) ||
            (tool.id in setOf("effects.apply", "effects.setParam") && (state.videoCropDraft != null || state.videoGradeDraft != null)) ||
            (tool.id == CRAFT_VIDEO_TRANSITION_COMMAND && tool.id in state.stagedTools) ||
            (tool.id == CRAFT_VIDEO_TRIM_COMMAND && tool.id in state.stagedTools) ||
            (tool.id == CRAFT_VIDEO_SLIP_COMMAND && tool.id in state.stagedTools) ||
            (tool.id == CRAFT_VIDEO_MOVE_COMMAND && tool.id in state.stagedTools) ||
            (tool.id == CRAFT_VIDEO_FLIP_COMMAND && tool.id in state.stagedTools) ||
            (tool.id == CRAFT_VIDEO_TITLE_COMMAND && state.videoTitleDraft != null)
        )
    val controlsEnabled =
        if (state.photo) photoCraftParametersEnabled(tool.enabled && (!liveLayer || liveSpec != null), state.busy, layerTargetPending)
        else !state.busy && !layerTargetPending && !typedVideoPending
    val automaticPhotoPreview = state.photo && (craftUsesIntensity(tool.id) ||
        tool.id.startsWith("image.imageRotation.") || photoPaintGesture(tool.id) ||
            tool.id == PHOTO_SELECTION_BRUSH || tool.id in photoControlsWithAutomaticPreview)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showTitle || onClose != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                if (showTitle)
                    Text(
                        tool.title,
                        style = HearthType.title,
                        color = HearthColors.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                if (onClose != null)
                    HearthIconButton(
                        HearthIconName.Close,
                        state.text("Close controls", "إغلاق التحكم", "关闭控件"),
                        onClose,
                    )
            }
        }
        if (!tool.enabled)
            Text(
                tool.reason?.takeIf { it.isNotBlank() }
                    ?: state.text(
                        "Not available for the current selection",
                        "غير متاح للتحديد الحالي",
                        "不适用于当前选择",
                    ),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
        if (layerTargetPending)
            Text(state.text("Apply or remove the staged change before using other tools.", "طبّق التغيير المجهز أو أزله قبل استخدام الأدوات الأخرى.", "使用其他工具前，请应用或移除暂存更改。"), style = HearthType.caption, color = HearthColors.textSecondary)
        if (typedVideoPending)
            Text(
                if (tool.id == CRAFT_CLIP_GAIN_COMMAND && !state.gainAuditionExperimentalAvailable) state.text(
                    "Experimental audio gain is unavailable on this build.",
                    "كسب الصوت التجريبي غير متاح في هذا الإصدار.",
                    "此版本暂不支持实验性音频增益。",
                ) else state.text(
                    "Apply or cancel the clip changes before using advanced effect parameters.",
                    "طبّق تغييرات المقطع أو ألغها قبل استخدام إعدادات التأثير المتقدمة.",
                    "使用高级效果参数前，请先应用或取消剪辑更改。",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
        if (state.photo && craftUsesIntensity(tool.id)) {
            val intensity =
                state.parameters["${tool.id}:intensity"]?.toFloatOrNull()
                    ?: craftDefaultIntensity(tool.id).toFloat()
            HearthRulerSlider(
                intensity,
                { onAction(CraftAction.Intensity(tool.id, it.toInt())) },
                state.text("Intensity", "الشدة", "强度"),
                "${intensity.toInt()}%",
                range = 0f..100f,
                step = 1f,
                enabled = tool.enabled && controlsEnabled,
            )
        }
        if (state.photo && tool.id == "image.crop" && !layerTargetPending)
            PhotoCraftCropPresets(state, tool, onAction)
        if (!advanced && objectValue != null) {
            if (liveSpec != null)
                PhotoLiveLayerControls(state, liveSpec, objectValue, controlsEnabled, onAction)
            else if (liveLayer)
                Text(state.text("Select a supported filter or adjustment layer first.",
                    "اختر طبقة مرشح أو ضبط مدعومة أولاً.", "请先选择支持的滤镜或调整图层。"),
                    style = HearthType.caption, color = HearthColors.textSecondary)
            else if (state.photo && tool.id == "layer.setPosition")
                PhotoLayerPositionControls(state, objectValue, hints, controlsEnabled, onAction)
            else if (state.photo && tool.id in photoPaintPathCommands)
                PhotoPaintPathControls(state, tool.id, objectValue, hints, controlsEnabled && state.canvasGeometryStable, onAction)
            else if (state.photo && tool.id == PHOTO_SELECTION_BRUSH)
                PhotoSelectionBrushControls(state, controlsEnabled && state.canvasGeometryStable, onAction)
            else if (state.photo && tool.id == "image.imageSize")
                { if (!layerTargetPending) PhotoCraftResizePresets(state, tool, onAction) }
            else if (state.photo && tool.id == "image.canvasSize")
                { if (!layerTargetPending) PhotoCraftCanvasSize(state, tool, onAction) }
            else if (state.photo && tool.id == "select.rect")
                PhotoCraftSelectionControls(state, objectValue, controlsEnabled && state.canvasGeometryStable, onAction)
            else if (state.photo && tool.id == "type.create")
                PhotoCraftTextCreate(state, tool, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == "paint.stroke")
                { if (!layerTargetPending) PhotoCraftBrush(state, tool, onAction) }
            else if (state.photo && tool.id == "paint.gradient")
                PhotoCraftGradient(state, tool, onAction)
            else if (state.photo && tool.id == "edit.fill")
                PhotoCraftFill(state, tool, onAction)
            else if (state.photo && tool.id == "image.adjustments.brightnessContrast")
                PhotoCraftBrightnessContrast(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == "image.adjustments.exposure")
                PhotoCraftExposure(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == "image.adjustments.vibrance")
                PhotoCraftVibrance(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == "image.adjustments.hueSaturation")
                PhotoCraftHueSaturation(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == "image.adjustments.colorBalance")
                PhotoCraftColorBalance(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == "image.adjustments.shadowsHighlights")
                PhotoCraftShadowsHighlights(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == "image.adjustments.levels")
                PhotoCraftLevels(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == "image.adjustments.colorLookup")
                PhotoCraftColorLookup(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == "image.adjustments.selectiveColor")
                PhotoCraftSelectiveColor(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == "image.adjustments.curves")
                PhotoCraftCurves(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id in setOf("image.adjustments.posterize", "image.adjustments.threshold"))
                PhotoCraftTonalEffects(state, tool.id, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == "image.adjustments.blackWhite")
                PhotoCraftBlackWhite(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_FILTER_ADJUSTMENT)
                PhotoCraftPhotoFilter(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_CHANNEL_MIXER)
                PhotoCraftChannelMixer(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id in setOf(PHOTO_UNSHARP, PHOTO_SMART_SHARPEN))
                PhotoCraftSharpen(state, tool.id, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_REDUCE_NOISE)
                PhotoCraftReduceNoise(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id in photoMedianNoiseTools)
                PhotoCraftMedianNoise(state, tool.id, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_ADD_NOISE)
                PhotoCraftAddNoise(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id in photoBlurControls)
                PhotoCraftBlur(state, tool.id, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_RADIAL_BLUR)
                PhotoCraftRadialBlur(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_LENS_BLUR)
                PhotoCraftLensBlur(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_SHAPE_BLUR)
                PhotoCraftShapeBlur(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_TILT_SHIFT)
                PhotoCraftTiltShift(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_IRIS_BLUR)
                PhotoCraftIrisBlur(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_FIELD_BLUR)
                PhotoCraftFieldBlur(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_SPIN_BLUR)
                PhotoCraftSpinBlur(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_PATH_BLUR)
                PhotoCraftPathBlur(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_SMART_BLUR)
                PhotoCraftSmartBlur(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_CAMERA_RAW)
                PhotoCraftCameraRaw(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_MOSAIC)
                PhotoCraftMosaic(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_EMBOSS)
                PhotoCraftEmboss(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_RELIGHT)
                PhotoCraftRelight(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_OIL_PAINT)
                PhotoCraftOilPaint(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_ZIGZAG)
                PhotoCraftZigZag(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_HALFTONE)
                PhotoCraftHalftone(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_LENS_FLARE)
                PhotoCraftLensFlare(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id in photoCellPixelateTools)
                PhotoCraftCellPixelate(state, tool.id, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_OFFSET)
                PhotoCraftOffset(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_LIGHTING)
                PhotoCraftLighting(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_WAVE)
                PhotoCraftWave(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_RIPPLE)
                PhotoCraftRipple(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_MEZZOTINT)
                PhotoCraftMezzotint(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id in photoStylizeModes)
                PhotoCraftStylizeModes(state, tool.id, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_CONVOLUTION)
                PhotoCraftConvolution(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_TRACE_CONTOUR)
                PhotoCraftTraceContour(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_FILTER_GALLERY)
                PhotoCraftFilterGallery(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_COLOR_DECONTAMINATE)
                PhotoCraftColorDecontaminate(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_REPLACE_COLOR)
                PhotoCraftReplaceColor(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_LENS_CORRECTION)
                PhotoCraftLensCorrection(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_SHEAR)
                PhotoCraftShear(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_ROTATE_CANVAS)
                PhotoCraftRotateCanvas(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id in photoRenderedTextureTools)
                PhotoCraftRenderedTexture(state, tool.id, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_COLOR_TO_ALPHA)
                PhotoCraftColorToAlpha(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_EXTRUDE)
                PhotoCraftExtrude(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id in photoEdgeFilters)
                PhotoCraftEdgeFilters(state, tool.id, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_GRADIENT_MAP)
                PhotoCraftGradientMap(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id in photoDistortControls)
                PhotoCraftDistort(state, tool.id, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_FREE_TRANSFORM)
                PhotoCraftFreeTransformControl(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_TRANSFORM_WARP)
                PhotoCraftWarpControl(state, objectValue, controlsEnabled, onAction)
            else if (state.photo && tool.id == PHOTO_PERSPECTIVE_CROP)
                PhotoCraftPerspectiveCropControl(state, controlsEnabled, onAction)
            else
                hints.filterNot { it.key in hiddenFormParamKeys }.forEach { p ->
                    val current = objectValue[p.key]
                        ?: p.default
                        ?: if (state.photo) photoCraftParameterDefault(tool.id, p.key) else null
                    CraftParameterField(p, current, controlsEnabled) { value ->
                        onAction(
                            CraftAction.Parameters(tool.id, updateCraftParameter(raw, p.key, value))
                        )
                    }
                }
        }
        val validationIssues = remember(objectValue, hints, liveSpec, tool.id, advanced) {
            when {
                objectValue == null -> emptyList()
                liveSpec != null -> liveSpec.issues(objectValue)
                state.photo && tool.id in photoPaintPathCommands && !advanced -> emptyList()
                state.photo -> photoCommandIssues(tool.id, objectValue, hints)
                else -> validateCraftParameters(objectValue, hints)
            }
        }
        val autoFixed = remember(raw, hints) { autoCorrectCraftParameters(raw, hints) }
        if (validationIssues.isNotEmpty()) {
            validationIssues.take(3).forEach { msg ->
                Text(msg, style = HearthType.caption, color = HearthColors.warning)
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HearthButton(
                if (advanced) state.text("Simple controls", "عناصر التحكم البسيطة", "简单控件")
                else state.text("Exact parameters", "المعاملات الدقيقة", "精确参数"),
                { advanced = !advanced },
                variant = HearthButtonVariant.Quiet,
                compact = true,
            )
            if (autoFixed != null) {
                HearthButton(
                    state.text("Auto-fix format", "تصحيح تلقائي", "自动修正格式"),
                    { onAction(CraftAction.Parameters(tool.id, autoFixed)) },
                    variant = HearthButtonVariant.Secondary,
                    compact = true,
                    enabled = controlsEnabled,
                )
            }
        }
        if (advanced || objectValue == null) {
            Text(tool.parameters, style = HearthType.caption, color = HearthColors.textSecondary)
            HearthTextField(
                raw,
                { onAction(CraftAction.Parameters(tool.id, it)) },
                state.text("Parameters · JSON", "المعاملات · JSON", "参数 · JSON"),
                Modifier.fillMaxWidth(),
                singleLine = false,
                enabled = controlsEnabled,
                error =
                    if (objectValue == null)
                        state.text("Invalid JSON — tap Auto-fix or enter {...}", "صيغة JSON غير صحيحة — اضغط تصحيح تلقائي", "无效的 JSON — 点击自动修正")
                    else validationIssues.firstOrNull(),
            )
        }
        if (tool.previewable && (!automaticPhotoPreview || (advanced && tool.id in photoPaintPathCommands)))
            HearthButton(
                state.text("Include in preview", "تضمين في المعاينة", "加入预览"),
                {
                    if (liveSpec != null && state.parameters[tool.id] != raw)
                        onAction(CraftAction.Parameters(tool.id, raw))
                    else onAction(CraftAction.Stage(tool.id))
                },
                enabled = tool.enabled && controlsEnabled && objectValue != null && validationIssues.isEmpty(),
                variant = HearthButtonVariant.Secondary,
            )
        else if (!tool.previewable)
            HearthButton(
                state.text("Run ${tool.title}", "تنفيذ ${tool.title}", "运行 ${tool.title}"),
                { onAction(CraftAction.Run(tool.id)) },
                enabled =
                    tool.enabled && controlsEnabled && objectValue != null && validationIssues.isEmpty() && state.draftCount == 0,
                variant = HearthButtonVariant.Secondary,
            )
        if (tool.id in state.stagedTools)
            HearthButton(
                state.text("Remove this change", "إزالة هذا التغيير", "移除此更改"),
                { onAction(CraftAction.RemoveDraft(tool.id)) },
                enabled = !state.busy && !typedVideoPending,
                variant = HearthButtonVariant.Quiet,
                compact = true,
            )
        state.result?.let {
            Text(it, style = HearthType.caption, color = HearthColors.textSecondary)
        }
    }
}

fun craftUsesIntensity(id: String): Boolean =
    id.startsWith("filter.") ||
        id == "image.adjustments.invert" ||
        id == "image.adjustments.blackWhite" ||
        id == "image.adjustments.colorLookup" ||
        id == "image.adjustments.posterize" ||
        id == "image.adjustments.threshold" ||
        id == PHOTO_GRADIENT_MAP ||
        id == "image.adjustments.desaturate"

fun craftDefaultIntensity(id: String): Int = if (id.startsWith("filter.blur.") || id == PHOTO_TILT_SHIFT || id == PHOTO_IRIS_BLUR || id == PHOTO_FIELD_BLUR || id == PHOTO_SPIN_BLUR || id == PHOTO_PATH_BLUR || id == PHOTO_FILTER_GALLERY || id == PHOTO_CAMERA_RAW || id == PHOTO_LENS_CORRECTION || id == PHOTO_SHEAR) 100 else 0

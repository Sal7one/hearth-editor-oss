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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthShapes
import dev.hearth.core.ui.HearthType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

data class PhotoCraftLayerTranslateContext(val target: PhotoCraftLayerBlendTarget)
data class PhotoCraftLayerTranslation(val dx: Int, val dy: Int)

/** `layer.translate` follows link groups even for an explicit ID; reject linked/group targets. */
fun photoCraftLayerTranslateContext(snapshot: JsonObject): PhotoCraftLayerTranslateContext? {
    val target = photoCraftLayerBlendTarget(snapshot) ?: return null
    if (target.kind !in setOf("Pixel", "Type", "Shape", "Smart Object") || target.isGroup) return null
    fun find(layers: JsonArray): List<JsonObject> = layers.flatMap { entry ->
        val item = entry as? JsonObject ?: return@flatMap emptyList()
        val id = item["id"] as? JsonPrimitive
        val match = if (id != null && !id.isString && id.content == target.layer.id) listOf(item) else emptyList()
        match + ((item["children"] as? JsonArray)?.let(::find) ?: emptyList())
    }
    val item = (snapshot["layers"] as? JsonArray)?.let(::find)?.singleOrNull() ?: return null
    if (item["linkGroup"] !is JsonNull ||
        (item["hearthPositionLocked"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull != false) return null
    return PhotoCraftLayerTranslateContext(target)
}

/** Exact integer pixels, explicit target, no selection movement and no unrepresented fields. */
fun photoLayerTranslation(context: PhotoCraftLayerTranslateContext, params: JsonObject): PhotoCraftLayerTranslation? {
    if (params.keys != setOf("layer", "dx", "dy", "units", "target", "selection")) return null
    val id = context.target.layer.id
    if (id.isEmpty() || id.any { it !in '0'..'9' } || (id.length > 1 && id[0] == '0') || id.toULongOrNull() == null) return null
    val layer = params["layer"] as? JsonPrimitive ?: return null
    if (layer.isString || layer.content != id) return null
    fun str(key: String) = (params[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    if (str("units") != "px" || str("target") != "pixels" ||
        (params["selection"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull != false) return null
    fun offset(key: String) = (params[key] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.takeIf { it in -10_000..10_000 }
    return PhotoCraftLayerTranslation(offset("dx") ?: return null, offset("dy") ?: return null)
}

fun photoLayerTranslateIsNeutral(context: PhotoCraftLayerTranslateContext, params: JsonObject): Boolean =
    photoLayerTranslation(context, params) == PhotoCraftLayerTranslation(0, 0)

internal fun photoLayerTranslateParameters(context: PhotoCraftLayerTranslateContext, value: PhotoCraftLayerTranslation): JsonObject? {
    val layer = runCatching { Json.parseToJsonElement(context.target.layer.id) }.getOrNull() ?: return null
    val result = buildJsonObject {
        put("layer", layer); put("dx", value.dx); put("dy", value.dy)
        put("units", "px"); put("target", "pixels"); put("selection", false)
    }
    return result.takeIf { photoLayerTranslation(context, it) != null }
}

internal fun photoLayerTranslateCanStage(state: CraftWorkspaceState, context: PhotoCraftLayerTranslateContext?): Boolean =
    state.photo && !state.busy && state.canvasGeometryStable && context != null &&
        state.photoLayerBlendTarget == context.target &&
        (state.draftCount == 0 && state.stagedTools.isEmpty() ||
            state.draftCount == 1 && state.stagedTools == setOf("layer.translate"))

/** Keep the active inspector and its on-canvas gestures bound to the same native layer. */
internal fun photoLayerTransformCanStage(state: CraftWorkspaceState): Boolean {
    val context = state.photoLayerTranslateContext ?: return false
    val layer = state.layers.singleOrNull { it.selected } ?: return false
    if (!state.photo || state.busy || layer.isBackground || layer.positionLocked ||
        layer.id != context.target.layer.id || state.photoLayerBlendTarget != context.target ||
        state.tools.none { it.id == PHOTO_FREE_TRANSFORM && it.enabled && it.previewable }
    ) return false
    if (state.draftCount == 0) return state.stagedTools.isEmpty() && state.canvasGeometryStable
    if (state.draftCount != 1 || state.stagedTools != setOf(PHOTO_FREE_TRANSFORM)) return false
    val params = state.parameters[PHOTO_FREE_TRANSFORM]?.let(::parseCraftParameters) ?: return false
    if ("matrix" in params || "quad" in params) return false
    // A generic edit.transform can refer to the active layer implicitly.
    val target = params["layer"] ?: return true
    return target is JsonPrimitive && !target.isString && target.content == layer.id
}

/**
 * Manual layer positioning, Canvas W×H setup warning, direct finger drag, hold-to-repeat
 * precision steppers & D-pad, auto-select numeric fields, Align to Canvas, and Free Transform
 * backed natively by PhotoCraft commands.
 */
@Composable
internal fun PhotoCraftLayerTranslate(
    state: CraftWorkspaceState,
    context: PhotoCraftLayerTranslateContext?,
    onAction: (CraftAction) -> Unit,
    draggingLayer: Boolean = false,
    onDraggingLayerChange: (Boolean) -> Unit = {},
    onOpenCanvasSize: (() -> Unit)? = null,
    onTransformBoxActiveChange: (Boolean) -> Unit = {},
) {
    if (!state.photo) return
    val id = "layer.translate"
    val tool = state.tools.firstOrNull { it.id == id }
    val enabledCmds = remember(state.tools) { state.tools.filter { it.enabled }.map { it.id }.toSet() }
    val activeLayer = remember(state.layers) { state.layers.firstOrNull { it.selected } }
    val canUnlockBg = "layer.new.layerFromBackground" in enabledCmds
    val isLockedBg = activeLayer?.isBackground == true || (context == null && canUnlockBg)
    val noDrafts = !state.busy && state.draftCount == 0
    val raw = state.parameters[id]
    val params = if (raw == null && context != null) photoLayerTranslateParameters(context, PhotoCraftLayerTranslation(0, 0)) else raw?.let(::parseCraftParameters)
    val current = if (context != null && params != null) photoLayerTranslation(context, params) else null
    val enabled = photoLayerTranslateCanStage(state, context) && tool?.enabled == true && tool.previewable && current != null
    val canTransform = photoLayerTransformCanStage(state)
    var preferTransform by rememberSaveable(state.projectId, activeLayer?.id) { mutableStateOf(false) }
    val showTransform = PHOTO_FREE_TRANSFORM in state.stagedTools ||
        (preferTransform && id !in state.stagedTools && PHOTO_FREE_TRANSFORM in enabledCmds)
    var stepSize by rememberSaveable(state.projectId) { mutableIntStateOf(1) }

    LaunchedEffect(showTransform, canTransform, isLockedBg, current != null, draggingLayer) {
        onTransformBoxActiveChange(showTransform && canTransform && !isLockedBg && current != null)
        if (showTransform && draggingLayer) onDraggingLayerChange(false)
    }
    DisposableEffect(Unit) {
        onDispose { onTransformBoxActiveChange(false) }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Photoshop-style Canvas Size & Locked Background warning banner
        if (isLockedBg) {
            Column(
                Modifier.fillMaxWidth()
                    .clip(HearthShapes.field)
                    .background(HearthColors.ember.copy(alpha = 0.12f))
                    .border(1.dp, HearthColors.ember.copy(alpha = 0.48f), HearthShapes.field)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    state.text(
                        "Canvas locked to image (${state.width} × ${state.height} px)",
                        "اللوحة مقفلة على حجم الصورة (${state.width} × ${state.height} بكسل)",
                        "画布已锁定为图像尺寸（${state.width} × ${state.height} 像素）",
                    ),
                    style = HearthType.label,
                    color = HearthColors.ember,
                )
                Text(
                    state.text(
                        "Photos open as a locked opaque Background (like Photoshop). Set your Canvas Width × Height first — or unlock Background — to move, scale, rotate, and keep transparent edges.",
                        "تُفتح الصور كطبقة خلفية مقفلة ومصمتة (مثل Photoshop). حدّد عرض وارتفاع اللوحة أولاً — أو فكّ قفل الخلفية — لتحريك الطبقة وتكبيرها بحرية مع حواف شفافة.",
                        "照片默认作为锁定的不透明背景打开（类似 Photoshop）。请先设定画布宽高或解锁背景，即可自由移动、缩放、旋转并保留透明边缘。",
                    ),
                    style = HearthType.caption,
                    color = HearthColors.textPrimary,
                )
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (onOpenCanvasSize != null && "image.canvasSize" in enabledCmds) {
                        HearthButton(
                            state.text("Set Canvas W×H…", "تحديد حجم اللوحة…", "设置画布尺寸…"),
                            onOpenCanvasSize,
                            variant = HearthButtonVariant.Primary,
                            compact = true,
                            enabled = !state.busy,
                        )
                    }
                    if (canUnlockBg) {
                        HearthButton(
                            state.text("Unlock BG (${state.width}×${state.height})", "فك قفل الخلفية", "解锁背景"),
                            { onAction(CraftAction.LayerCommand("layer.new.layerFromBackground", "{}")) },
                            variant = HearthButtonVariant.Secondary,
                            compact = true,
                            enabled = noDrafts,
                        )
                    }
                }
            }
            return@Column
        }

        // Always-visible Canvas Dimensions bar + quick Canvas W×H
        Row(
            Modifier.fillMaxWidth()
                .clip(HearthShapes.field)
                .background(HearthColors.surface2)
                .border(1.dp, HearthColors.line.copy(alpha = 0.6f), HearthShapes.field)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    state.text(
                        "Canvas: ${state.width} × ${state.height} px",
                        "اللوحة: ${state.width} × ${state.height} بكسل",
                        "画布：${state.width} × ${state.height} 像素",
                    ),
                    style = HearthType.label,
                    color = HearthColors.textPrimary,
                )
                Text(
                    state.text(
                        "Export matches this canvas unless Trim is enabled.",
                        "يطابق التصدير هذه اللوحة ما لم تفعّل القص التلقائي.",
                        "除非启用修剪，否则导出将匹配此画布尺寸。",
                    ),
                    style = HearthType.clipLabel,
                    color = HearthColors.textSecondary,
                )
            }
            if (onOpenCanvasSize != null && "image.canvasSize" in enabledCmds) {
                HearthButton(
                    state.text("Canvas W×H", "حجم اللوحة", "画布尺寸"),
                    onOpenCanvasSize,
                    variant = HearthButtonVariant.Secondary,
                    compact = true,
                    enabled = !state.busy,
                )
            }
        }

        if (context == null || current == null) {
            Text(
                state.text(
                    "Select one unlinked movable layer to adjust its position.",
                    "اختر طبقة واحدة غير مرتبطة لضبط موضعها.",
                    "选择一个未链接的可移动图层以调整位置。",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            if (context != null && raw != null && state.draftCount == 0 && state.stagedTools.isEmpty()) {
                HearthButton(
                    state.text("Reset move controls", "إعادة إعدادات التحريك", "重置移动控件"),
                    { onAction(CraftAction.RemoveDraft(id)) },
                    enabled = !state.busy,
                    variant = HearthButtonVariant.Quiet,
                    compact = true,
                )
            }
            return@Column
        }

        // Mode switch: Move & Align (lossless integer offset) vs Scale & Rotate (Free Transform)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HearthChoiceChip(
                state.text("Move & Align", "تحريك ومحاذاة", "移动与对齐"),
                !showTransform,
                {
                    preferTransform = false
                    onDraggingLayerChange(true)
                },
                enabled = enabled,
            )
            if (PHOTO_FREE_TRANSFORM in enabledCmds || showTransform) {
                HearthChoiceChip(
                    state.text("Scale & Rotate", "حجم وتدوير", "缩放与旋转"),
                    showTransform,
                    {
                        if (draggingLayer) onDraggingLayerChange(false)
                        preferTransform = true
                    },
                    enabled = canTransform,
                )
            }
            if ("image.revealAll" in enabledCmds) {
                HearthChoiceChip(
                    state.text("Reveal All", "إظهار الكل", "显示全部"),
                    false,
                    { onAction(CraftAction.LayerCommand("image.revealAll", "{}")) },
                    enabled = noDrafts,
                )
            }
            if ("image.trim" in enabledCmds) {
                HearthChoiceChip(
                    state.text("Trim Canvas", "قص الفراغ", "修剪透明区"),
                    false,
                    { onAction(CraftAction.LayerCommand("image.trim", """{"basedOn":"transparent","top":true,"bottom":true,"left":true,"right":true}""")) },
                    enabled = noDrafts,
                )
            }
        }

        if (state.stagedTools == setOf(id) || state.stagedTools == setOf(PHOTO_FREE_TRANSFORM)) {
            Text(
                state.text(
                    "Apply or cancel this preview to switch between Move and Scale.",
                    "طبّق المعاينة أو ألغِها للتبديل بين التحريك وتغيير الحجم.",
                    "应用或取消预览后即可切换移动和缩放。",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
        }
        if (showTransform) {
            val ftParams = state.parameters[PHOTO_FREE_TRANSFORM]?.let(::parseCraftParameters)
            PhotoCraftFreeTransformControl(
                state = state,
                params = ftParams,
                enabled = canTransform,
                onAction = onAction,
                layerId = context.target.layer.id,
            )
            return@Column
        }

        // --- Move & Align mode ---
        // Local authoritative mirror guarantees rapid stepper taps / hold-to-repeat never skip or revert.
        var padStepping by remember { mutableStateOf(false) }
        var liveDx by remember(state.projectId, state.revision, context.target.layer.id) { mutableIntStateOf(current.dx) }
        var liveDy by remember(state.projectId, state.revision, context.target.layer.id) { mutableIntStateOf(current.dy) }
        LaunchedEffect(current.dx, current.dy, padStepping) {
            if (!padStepping) {
                liveDx = current.dx
                liveDy = current.dy
            }
        }

        fun set(nx: Int, ny: Int) {
            val cx = nx.coerceIn(-10_000, 10_000)
            val cy = ny.coerceIn(-10_000, 10_000)
            liveDx = cx
            liveDy = cy
            photoLayerTranslateParameters(context, PhotoCraftLayerTranslation(cx, cy))?.let {
                onAction(CraftAction.Parameters(id, it.toString()))
            }
        }

        // Finger drag status + Step size selector
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HearthChoiceChip(
                if (draggingLayer) state.text("Finger drag: ON", "السحب باللمس: مفعل", "手指拖动：开")
                else state.text("Finger drag: OFF", "السحب باللمس: متوقف", "手指拖动：关"),
                draggingLayer,
                { onDraggingLayerChange(!draggingLayer) },
                enabled = enabled,
            )
            listOf(1, 5, 10, 50).forEach { inc ->
                HearthChoiceChip(
                    "±$inc px",
                    stepSize == inc,
                    { stepSize = inc },
                    enabled = enabled,
                )
            }
            if (liveDx != 0 || liveDy != 0) {
                HearthChoiceChip(
                    state.text("Reset", "إعادة", "重置"),
                    false,
                    { set(0, 0) },
                    enabled = enabled,
                )
            }
        }

        // Exact auto-select numeric fields + hold-to-repeat steppers for X and Y
        PhotoNumericStepperRow(
            label = state.text("X (Horiz)", "أفقي X", "水平 X"),
            value = liveDx,
            minValue = -10_000,
            maxValue = 10_000,
            step = stepSize,
            unit = "px",
            enabled = enabled,
            onValueCommit = { nextX -> set(nextX, liveDy) },
            allowNegative = true,
            resetValue = 0,
        )
        PhotoNumericStepperRow(
            label = state.text("Y (Vert)", "رأسي Y", "垂直 Y"),
            value = liveDy,
            minValue = -10_000,
            maxValue = 10_000,
            step = stepSize,
            unit = "px",
            enabled = enabled,
            onValueCommit = { nextY -> set(liveDx, nextY) },
            allowNegative = true,
            resetValue = 0,
        )

        // Tactile Hold-to-Repeat 4-Way Nudge Bar (uses selected ±stepSize px)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PhotoHoldRepeatButton(
                label = "← $stepSize",
                contentDesc = state.text("Move left $stepSize px", "حرّك لليسار $stepSize بكسل", "向左移动 $stepSize 像素"),
                enabled = enabled && liveDx > -10_000,
                onStep = { set(liveDx - stepSize, liveDy) },
                modifier = Modifier.weight(1f),
                onPressingChange = { padStepping = it },
            )
            PhotoHoldRepeatButton(
                label = "↑ $stepSize",
                contentDesc = state.text("Move up $stepSize px", "حرّك للأعلى $stepSize بكسل", "向上移动 $stepSize 像素"),
                enabled = enabled && liveDy > -10_000,
                onStep = { set(liveDx, liveDy - stepSize) },
                modifier = Modifier.weight(1f),
                onPressingChange = { padStepping = it },
            )
            PhotoHoldRepeatButton(
                label = "↓ $stepSize",
                contentDesc = state.text("Move down $stepSize px", "حرّك للأسفل $stepSize بكسل", "向下移动 $stepSize 像素"),
                enabled = enabled && liveDy < 10_000,
                onStep = { set(liveDx, liveDy + stepSize) },
                modifier = Modifier.weight(1f),
                onPressingChange = { padStepping = it },
            )
            PhotoHoldRepeatButton(
                label = "→ $stepSize",
                contentDesc = state.text("Move right $stepSize px", "حرّك لليمين $stepSize بكسل", "向右移动 $stepSize 像素"),
                enabled = enabled && liveDx < 10_000,
                onStep = { set(liveDx + stepSize, liveDy) },
                modifier = Modifier.weight(1f),
                onPressingChange = { padStepping = it },
            )
        }

        // 1-Tap Align to Canvas (native PhotoCraft layer.align.* with {"to":"canvas"})
        val alignOps = listOf(
            "layer.align.leftEdges" to state.text("⇤ Left", "⇤ يسار", "⇤ 左"),
            "layer.align.horizontalCenters" to state.text("↔ Center H", "↔ توسيط أفقي", "↔ 水平居中"),
            "layer.align.rightEdges" to state.text("⇥ Right", "⇥ يمين", "⇥ 右"),
            "layer.align.topEdges" to state.text("⤒ Top", "⤒ أعلى", "⤒ 顶"),
            "layer.align.verticalCenters" to state.text("↕ Center V", "↕ توسيط رأسي", "↕ 垂直居中"),
            "layer.align.bottomEdges" to state.text("⤓ Bottom", "⤓ أسفل", "⤓ 底"),
        ).filter { (cmd, _) -> cmd in enabledCmds }
        if (alignOps.isNotEmpty()) {
            Text(
                state.text("Align to Canvas", "محاذاة مع اللوحة", "对齐到画布"),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                alignOps.forEach { (cmd, label) ->
                    HearthChoiceChip(
                        label,
                        false,
                        { onAction(CraftAction.LayerCommand(cmd, """{"to":"canvas"}""")) },
                        enabled = noDrafts,
                    )
                }
            }
        }

        Text(
            state.text(
                "Drag directly on the photo (tap 1× / ¼× Fine on top-left for micro-nudges), hold arrows, or tap X/Y to type exact pixels.",
                "اسحب مباشرة على الصورة (اختر 1× أو ¼× للدقة الفائقة)، أو اضغط مطولاً على الأسهم، أو اكتب قيم X/Y بدقة.",
                "直接在照片上拖动（左上角可切换 1× / ¼× 微调）、长按方向键，或点按 X/Y 输入精确像素。",
            ),
            style = HearthType.caption,
            color = HearthColors.textSecondary,
        )
    }
}

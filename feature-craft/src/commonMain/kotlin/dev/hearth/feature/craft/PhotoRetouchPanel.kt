package dev.hearth.feature.craft

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlin.math.round
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

/*
 * Desktop-grade PhotoCraft Retouch & Heal studio for mobile:
 * Object Remove (loop-close content-aware removal), Spot Healing, Clone Stamp (with tap-to-pick
 * source crosshair), Healing Brush, Color Replacement (recolor while keeping original lighting),
 * Dodge, Burn, Sponge, Smudge, Blur/Sharpen brushes, Smart Background Eraser, Magic Eraser, Red Eye.
 * Every parameter matches the exact Rust command schema in retouch_cmds.rs / eraser_cmds.rs / brush_cmds.rs.
 */

private data class RetouchToolSpec(
    val command: String,
    val en: String,
    val ar: String,
    val zh: String,
    val needsSource: Boolean = false,
    val isTap: Boolean = false,
    val defaultSize: Double = 44.0,
)

internal val photoRetouchToolIds: Set<String> = setOf(
    "paint.remove",
    "paint.spotHealing",
    "paint.cloneStamp",
    "paint.healingBrush",
    "paint.colorReplacement",
    "paint.dodge",
    "paint.burn",
    "paint.sponge",
    "paint.smudge",
    "paint.blur",
    "paint.sharpen",
    "paint.backgroundEraser",
    "paint.magicEraser",
    "paint.redEye",
)

private val retouchToolSpecs: List<RetouchToolSpec> = listOf(
    RetouchToolSpec("paint.remove", "Remove", "إزالة كائن", "智能移除", defaultSize = 54.0),
    RetouchToolSpec("paint.spotHealing", "Spot Heal", "معالجة بقع", "污点修复", defaultSize = 36.0),
    RetouchToolSpec("paint.cloneStamp", "Clone", "استنساخ", "仿制图章", needsSource = true, defaultSize = 48.0),
    RetouchToolSpec("paint.healingBrush", "Heal Brush", "فرشاة معالجة", "修复画笔", needsSource = true, defaultSize = 44.0),
    RetouchToolSpec("paint.colorReplacement", "Recolor", "تبديل لون", "颜色替换", defaultSize = 52.0),
    RetouchToolSpec("paint.dodge", "Dodge", "تفتيح", "减淡", defaultSize = 60.0),
    RetouchToolSpec("paint.burn", "Burn", "تغميق", "加深", defaultSize = 60.0),
    RetouchToolSpec("paint.sponge", "Sponge", "إسفنجة", "海绵", defaultSize = 60.0),
    RetouchToolSpec("paint.smudge", "Smudge", "تلطيخ", "涂抹", defaultSize = 48.0),
    RetouchToolSpec("paint.blur", "Blur Brush", "تمويه محلي", "局部模糊", defaultSize = 56.0),
    RetouchToolSpec("paint.sharpen", "Sharpen", "حدة محلية", "局部锐化", defaultSize = 48.0),
    RetouchToolSpec("paint.backgroundEraser", "BG Eraser", "ممحاة خلفية", "背景橡皮擦", defaultSize = 52.0),
    RetouchToolSpec("paint.magicEraser", "Magic Erase", "مسح سحري", "魔术橡皮擦", isTap = true),
    RetouchToolSpec("paint.redEye", "Red Eye", "العين الحمراء", "红眼修复", isTap = true),
)

private fun defaultRetouchParams(spec: RetouchToolSpec): JsonObject = when (spec.command) {
    "paint.remove" -> buildJsonObject { put("size", spec.defaultSize); put("hardness", 50); put("closeLoops", true) }
    "paint.spotHealing" -> buildJsonObject { put("size", spec.defaultSize); put("hardness", 35); put("type", "contentAware") }
    "paint.cloneStamp", "paint.healingBrush" -> buildJsonObject {
        put("size", spec.defaultSize); put("hardness", 40); put("opacity", 100); put("aligned", true)
    }
    "paint.colorReplacement" -> buildJsonObject {
        put("size", spec.defaultSize); put("color", "#4e8cff"); put("mode", "color"); put("tolerance", 35); put("limits", "contiguous")
    }
    "paint.dodge", "paint.burn" -> buildJsonObject {
        put("size", spec.defaultSize); put("hardness", 20); put("range", "midtones"); put("exposure", 45)
    }
    "paint.sponge" -> buildJsonObject {
        put("size", spec.defaultSize); put("hardness", 20); put("mode", "saturate"); put("flow", 50)
    }
    "paint.smudge", "paint.blur", "paint.sharpen" -> buildJsonObject {
        put("size", spec.defaultSize); put("hardness", 30); put("strength", 50)
    }
    "paint.backgroundEraser" -> buildJsonObject {
        put("size", spec.defaultSize); put("hardness", 0.7); put("tolerance", 40); put("limits", "contiguous")
    }
    "paint.magicEraser" -> buildJsonObject {
        put("tolerance", 32); put("contiguous", true); put("opacity", 100)
    }
    else -> buildJsonObject {}
}

@Composable
private fun RetouchNibPreview(
    command: String,
    sizePx: Float,
    hardnessPct: Float,
    colorHex: String?,
) {
    val normR = ((sizePx - 4f) / 296f).coerceIn(0.14f, 1f)
    val hard = (hardnessPct / 100f).coerceIn(0f, 1f)
    val isCrosshair = command in setOf("paint.cloneStamp", "paint.healingBrush")
    val isEraser = command == "paint.backgroundEraser"
    val col = when (command) {
        "paint.colorReplacement" -> parseHexColorOrNull(colorHex) ?: Color(0xFF4E8CFF)
        "paint.dodge" -> Color(0xFFF7F7FA)
        "paint.burn" -> Color(0xFF1A1A20)
        "paint.sponge", "paint.smudge", "paint.blur", "paint.sharpen" -> Color(0xFF38BDF8)
        "paint.backgroundEraser" -> HearthColors.textPrimary
        else -> HearthColors.ember
    }
    Box(
        Modifier.size(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(HearthColors.surface2)
            .border(1.dp, HearthColors.line.copy(alpha = 0.7f), RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val maxR = size.minDimension * 0.40f
            val r = (maxR * normR).coerceAtLeast(3.dp.toPx())
            val c = Offset(size.width / 2f, size.height / 2f)
            if (isEraser) {
                drawCircle(col.copy(alpha = 0.16f), r, c)
                drawCircle(
                    col.copy(alpha = 0.85f),
                    r,
                    c,
                    style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))),
                )
            } else {
                val hardStop = (0.14f + hard * 0.84f).coerceIn(0.14f, 0.98f)
                val brush = Brush.radialGradient(
                    0f to col.copy(alpha = 0.92f),
                    hardStop to col.copy(alpha = 0.85f),
                    1f to col.copy(alpha = 0f),
                    center = c,
                    radius = r,
                )
                drawCircle(brush, r, c)
                if (command == "paint.burn") {
                    drawCircle(HearthColors.ember.copy(alpha = 0.75f), r, c, style = Stroke(1.2.dp.toPx()))
                }
            }
            if (isCrosshair) {
                val arm = (r * 0.75f).coerceAtLeast(5.dp.toPx())
                drawLine(HearthColors.textPrimary.copy(alpha = 0.9f), Offset(c.x - arm, c.y), Offset(c.x + arm, c.y), 1.2.dp.toPx())
                drawLine(HearthColors.textPrimary.copy(alpha = 0.9f), Offset(c.x, c.y - arm), Offset(c.x, c.y + arm), 1.2.dp.toPx())
            }
        }
    }
}

@Composable
internal fun PhotoRetouchPanel(
    state: CraftWorkspaceState,
    pickingSource: Boolean,
    onPickingSourceChange: (Boolean) -> Unit,
    onAction: (CraftAction) -> Unit,
    pickingColor: Boolean = false,
    onPickColor: (String, String) -> Unit = { _, _ -> },
) {
    val available = remember(state.tools) {
        state.tools.filter { it.enabled && it.previewable }.map { it.id }.toSet()
    }
    val specs = remember(available) { retouchToolSpecs.filter { it.command in available } }
    val selected = specs.firstOrNull { it.command == state.selectedTool } ?: specs.firstOrNull()

    LaunchedEffect(state.projectId, selected?.command, state.selectedTool, state.width, state.height) {
        val spec = selected ?: return@LaunchedEffect
        if (state.selectedTool != spec.command) {
            onAction(CraftAction.SelectTool(spec.command))
        }
        val existing = state.parameters[spec.command]?.let(::parseCraftParameters)
        if (existing == null || (spec.command != "paint.redEye" && existing.isEmpty())) {
            val init = defaultRetouchParams(spec)
            if (init.isNotEmpty()) onAction(CraftAction.Parameters(spec.command, init.toString()))
        }
        if (spec.needsSource && photoRetouchSource(existing, state.width, state.height) == null) {
            onPickingSourceChange(true)
        } else if (!spec.needsSource && pickingSource) {
            onPickingSourceChange(false)
        }
    }

    if (selected == null) {
        val canRasterize = state.tools.any { it.id == "layer.rasterize.layer" && it.enabled } && state.draftCount == 0
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                state.text(
                    "Retouching needs a pixel layer. Rasterize this layer or select a pixel layer.",
                    "المعالجة تتطلب طبقة بكسل. حوّل هذه الطبقة لبكسل أو اختر طبقة بكسل.",
                    "修饰需要像素图层。请栅格化此图层或选择像素图层。",
                ),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
            if (canRasterize) {
                HearthButton(
                    state.text("Rasterize active layer", "تحويل الطبقة إلى بكسل", "栅格化当前图层"),
                    { onAction(CraftAction.Run("layer.rasterize.layer")) },
                    variant = HearthButtonVariant.Secondary,
                    enabled = !state.busy,
                    compact = true,
                )
            }
        }
        return
    }

    val enabled = !state.busy && state.canvasGeometryStable &&
        "type.create" !in state.stagedTools && "layer.setProps" !in state.stagedTools

    val hasSelection = "select.deselect" !in state.stagedTools &&
        (state.photoSelectionBounds != null ||
            state.photoSelectionContext?.hasSelection == true ||
            state.stagedTools.any { it.startsWith("select.") && it != "select.deselect" })

    if (hasSelection) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                state.text(
                    "Strokes only work inside the active selection.",
                    "الضربات تعمل داخل التحديد النشط فقط.",
                    "笔触仅在当前选区内生效。",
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

    // 1. Retouch tool strip
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        specs.forEach { spec ->
            HearthChoiceChip(
                state.text(spec.en, spec.ar, spec.zh),
                spec.command == selected.command,
                {
                    onAction(CraftAction.SelectTool(spec.command))
                    val existing = state.parameters[spec.command]?.let(::parseCraftParameters)
                    if (existing == null || (spec.command != "paint.redEye" && existing.isEmpty())) {
                        val init = defaultRetouchParams(spec)
                        if (init.isNotEmpty()) onAction(CraftAction.Parameters(spec.command, init.toString()))
                    }
                    onPickingSourceChange(spec.needsSource && photoRetouchSource(existing, state.width, state.height) == null)
                },
                Modifier.hearthTag(hearthSafeTag("craft.heal.tool", spec.command)),
                enabled = !state.busy,
            )
        }
    }

    val retouchFadeIn = hearthMotionSpec<Float>(HearthMotion.standardMillis)
    val retouchFadeOut = hearthMotionSpec<Float>(HearthMotion.quickMillis)
    AnimatedContent(
        targetState = selected.command,
        transitionSpec = { fadeIn(retouchFadeIn) togetherWith fadeOut(retouchFadeOut) },
        label = "retouch tool controls",
    ) { activeCmd ->
        val activeSpec = specs.firstOrNull { it.command == activeCmd } ?: selected
        val activeRaw = state.parameters[activeSpec.command]
        val activeParams = remember(activeRaw, activeSpec.command) {
            activeRaw?.let(::parseCraftParameters) ?: defaultRetouchParams(activeSpec)
        }
        fun updateActive(transform: MutableMap<String, JsonElement>.() -> Unit) {
            if (activeCmd != selected.command || !enabled) return
            val map = activeParams.toMutableMap()
            map.transform()
            onAction(CraftAction.Parameters(activeSpec.command, JsonObject(map).toString()))
        }

        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // 2. Source-picker bar for Clone Stamp & Healing Brush (+ Sample All Layers toggle)
            if (activeSpec.needsSource) {
                val hasSource = photoRetouchSource(activeParams, state.width, state.height) != null
                val needsPick = pickingSource || !hasSource
                val sampleLayer = (activeParams["sampleLayer"] as? JsonPrimitive)?.content ?: "current"
                val aligned = (activeParams["aligned"] as? JsonPrimitive)?.booleanOrNull ?: true
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HearthChoiceChip(
                        if (needsPick) state.text("Tap photo to set source", "اضغط لتحديد المصدر", "点按照片设置源点")
                        else state.text("Pick source", "تحديد المصدر", "选择源点"),
                        needsPick,
                        { onPickingSourceChange(!pickingSource) },
                        enabled = enabled && hasSource,
                    )
                    HearthChoiceChip(
                        state.text("Aligned", "محاذاة", "对齐"),
                        aligned,
                        { updateActive { put("aligned", JsonPrimitive(!aligned)) } },
                        enabled = enabled,
                    )
                }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        "current" to state.text("This layer", "الطبقة الحالية", "当前图层"),
                        "currentAndBelow" to state.text("This and below", "الحالية وما تحتها", "当前及下方图层"),
                        "all" to state.text("All layers", "كل الطبقات", "所有图层"),
                    ).forEach { (key, label) ->
                        HearthChoiceChip(label, sampleLayer == key,
                            { updateActive { put("sampleLayer", JsonPrimitive(key)) } },
                            Modifier.hearthTag(hearthSafeTag("craft.heal.sample", key)),
                            enabled = enabled,
                        )
                    }
                }
            }

            // 3. Color swatches + Eyedropper for Color Replacement
            if (activeSpec.command == "paint.colorReplacement") {
                val curColor = (activeParams["color"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "#4e8cff"
                PhotoColorSwatchRow(
                    selectedHex = curColor,
                    enabled = enabled,
                    pickingColor = pickingColor,
                    onPickFromCanvas = { onPickColor("paint.colorReplacement", "color") },
                ) { hex ->
                    updateActive { put("color", JsonPrimitive(hex)) }
                }
            }

            // 4. Mode / Range chips where applicable
            when (activeSpec.command) {
                "paint.remove" -> {
                    val closeLoops = (activeParams["closeLoops"] as? JsonPrimitive)?.booleanOrNull ?: true
                    val newLayer = (activeParams["newLayer"] as? JsonPrimitive)?.booleanOrNull ?: false
                    val sampleAll = (activeParams["sampleAllLayers"] as? JsonPrimitive)?.booleanOrNull ?: false
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HearthChoiceChip(
                            state.text("Circle to remove", "دائرة للإزالة", "圈选移除"),
                            closeLoops,
                            { updateActive { put("closeLoops", JsonPrimitive(!closeLoops)) } },
                            enabled = enabled,
                        )
                        HearthChoiceChip(
                            state.text("New layer", "طبقة جديدة", "新建图层"),
                            newLayer,
                            {
                                updateActive {
                                    val next = !newLayer
                                    put("newLayer", JsonPrimitive(next))
                                    if (next) put("sampleAllLayers", JsonPrimitive(true))
                                }
                            },
                            enabled = enabled,
                        )
                        HearthChoiceChip(
                            state.text("All layers", "كل الطبقات", "所有图层"),
                            sampleAll || newLayer,
                            { if (!newLayer) updateActive { put("sampleAllLayers", JsonPrimitive(!sampleAll)) } },
                            enabled = enabled && !newLayer,
                        )
                    }
                }
                "paint.spotHealing" -> {
                    val cur = (activeParams["type"] as? JsonPrimitive)?.content ?: "contentAware"
                    val sampleAll = (activeParams["sampleAllLayers"] as? JsonPrimitive)?.booleanOrNull ?: false
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "contentAware" to state.text("Content-Aware", "ذكي للمحتوى", "内容识别"),
                            "proximityMatch" to state.text("Proximity", "مطابقة قريبة", "近似匹配"),
                            "createTexture" to state.text("Texture", "نسيج", "创建纹理"),
                        ).forEach { (id, label) ->
                            HearthChoiceChip(label, cur == id, { updateActive { put("type", JsonPrimitive(id)) } }, enabled = enabled)
                        }
                        HearthChoiceChip(
                            state.text("All layers", "كل الطبقات", "所有图层"),
                            sampleAll,
                            { updateActive { put("sampleAllLayers", JsonPrimitive(!sampleAll)) } },
                            enabled = enabled,
                        )
                    }
                }
                "paint.colorReplacement" -> {
                    val cur = (activeParams["mode"] as? JsonPrimitive)?.content ?: "color"
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("color" to "Color", "hue" to "Hue", "saturation" to "Saturation", "luminosity" to "Luminosity").forEach { (id, label) ->
                            HearthChoiceChip(label, cur == id, { updateActive { put("mode", JsonPrimitive(id)) } }, enabled = enabled)
                        }
                    }
                }
                "paint.dodge", "paint.burn" -> {
                    val cur = (activeParams["range"] as? JsonPrimitive)?.content ?: "midtones"
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "shadows" to state.text("Shadows", "الظلال", "阴影"),
                            "midtones" to state.text("Midtones", "الدرجات الوسطى", "中间调"),
                            "highlights" to state.text("Highlights", "الإضاءات", "高光"),
                        ).forEach { (id, label) ->
                            HearthChoiceChip(label, cur == id, { updateActive { put("range", JsonPrimitive(id)) } }, enabled = enabled)
                        }
                    }
                }
                "paint.sponge" -> {
                    val cur = (activeParams["mode"] as? JsonPrimitive)?.content ?: "saturate"
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        HearthChoiceChip(state.text("Saturate", "زيادة التشبّع", "加色"), cur == "saturate", { updateActive { put("mode", JsonPrimitive("saturate")) } }, enabled = enabled)
                        HearthChoiceChip(state.text("Desaturate", "تقليل التشبّع", "去色"), cur == "desaturate", { updateActive { put("mode", JsonPrimitive("desaturate")) } }, enabled = enabled)
                    }
                }
                "paint.backgroundEraser" -> {
                    val cur = (activeParams["limits"] as? JsonPrimitive)?.content ?: "contiguous"
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "contiguous" to state.text("Contiguous", "متصل", "连续"),
                            "findEdges" to state.text("Find Edges", "اكتشاف الحواف", "查找边缘"),
                            "discontiguous" to state.text("All Matching", "كل المتشابه", "不连续"),
                        ).forEach { (id, label) ->
                            HearthChoiceChip(label, cur == id, { updateActive { put("limits", JsonPrimitive(id)) } }, enabled = enabled)
                        }
                    }
                }
                "paint.redEye" -> {
                    Text(
                        state.text("Tap each red pupil on the photo to neutralize flash reflection.", "اضغط على كل بؤبؤ أحمر لإزالته.", "点按照片中的红眼区域即可修复。"),
                        style = HearthType.caption,
                        color = HearthColors.textSecondary,
                    )
                }
            }

            // 5. Primary Size + live nib preview + secondary Strength / Exposure / Tolerance slider
            if (!activeSpec.isTap) {
                val size = ((activeParams["size"] as? JsonPrimitive)?.doubleOrNull ?: activeSpec.defaultSize).toFloat().coerceIn(4f, 300f)
                val hardRaw = ((activeParams["hardness"] as? JsonPrimitive)?.doubleOrNull ?: 40.0).toFloat()
                val hardPct = if (hardRaw <= 1.01f && activeSpec.command == "paint.backgroundEraser") hardRaw * 100f else hardRaw
                val colHex = (activeParams["color"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    RetouchNibPreview(activeSpec.command, size, hardPct, colHex)
                    Box(Modifier.weight(1f)) {
                        HearthRulerSlider(
                            size,
                            { v -> updateActive { put("size", JsonPrimitive(v.roundToInt().toDouble())) } },
                            state.text("Brush size", "حجم الفرشاة", "画笔大小"),
                            "${size.roundToInt()} px",
                            range = 4f..300f,
                            step = 1f,
                            enabled = enabled,
                        )
                    }
                }
            }

            when (activeSpec.command) {
                "paint.dodge", "paint.burn" -> {
                    val exp = ((activeParams["exposure"] as? JsonPrimitive)?.doubleOrNull ?: 45.0).toFloat().coerceIn(1f, 100f)
                    HearthRulerSlider(
                        exp,
                        { v -> updateActive { put("exposure", JsonPrimitive(v.roundToInt())) } },
                        state.text("Exposure", "التعريض", "曝光度"), "${exp.roundToInt()}%",
                        range = 1f..100f, step = 1f, enabled = enabled,
                    )
                }
                "paint.sponge" -> {
                    val flow = ((activeParams["flow"] as? JsonPrimitive)?.doubleOrNull ?: 50.0).toFloat().coerceIn(1f, 100f)
                    HearthRulerSlider(
                        flow,
                        { v -> updateActive { put("flow", JsonPrimitive(v.roundToInt())) } },
                        state.text("Strength", "القوة", "强度"), "${flow.roundToInt()}%",
                        range = 1f..100f, step = 1f, enabled = enabled,
                    )
                }
                "paint.smudge", "paint.blur", "paint.sharpen" -> {
                    val str = ((activeParams["strength"] as? JsonPrimitive)?.doubleOrNull ?: 50.0).toFloat().coerceIn(1f, 100f)
                    HearthRulerSlider(
                        str,
                        { v -> updateActive { put("strength", JsonPrimitive(v.roundToInt())) } },
                        state.text("Strength", "القوة", "强度"), "${str.roundToInt()}%",
                        range = 1f..100f, step = 1f, enabled = enabled,
                    )
                }
                "paint.colorReplacement", "paint.backgroundEraser" -> {
                    val tol = ((activeParams["tolerance"] as? JsonPrimitive)?.doubleOrNull ?: 35.0).toFloat().coerceIn(0f, 100f)
                    HearthRulerSlider(
                        tol,
                        { v -> updateActive { put("tolerance", JsonPrimitive(v.roundToInt())) } },
                        state.text("Tolerance", "التسامح", "容差"), "${tol.roundToInt()}%",
                        range = 0f..100f, step = 1f, enabled = enabled,
                    )
                }
                "paint.magicEraser" -> {
                    val tol = ((activeParams["tolerance"] as? JsonPrimitive)?.doubleOrNull ?: 32.0).toFloat().coerceIn(0f, 255f)
                    HearthRulerSlider(
                        tol,
                        { v -> updateActive { put("tolerance", JsonPrimitive(v.roundToInt())) } },
                        state.text("Tolerance", "التسامح", "容差"), "${tol.roundToInt()}",
                        range = 0f..255f, step = 1f, enabled = enabled,
                    )
                }
                "paint.cloneStamp", "paint.healingBrush" -> {
                    val opacity = ((activeParams["opacity"] as? JsonPrimitive)?.doubleOrNull ?: 100.0).toFloat().coerceIn(1f, 100f)
                    HearthRulerSlider(
                        opacity,
                        { v -> updateActive { put("opacity", JsonPrimitive(v.roundToInt())) } },
                        state.text("Opacity", "العتامة", "不透明度"), "${opacity.roundToInt()}%",
                        range = 1f..100f, step = 1f, enabled = enabled,
                    )
                }
                "paint.spotHealing", "paint.remove" -> {
                    val hard = ((activeParams["hardness"] as? JsonPrimitive)?.doubleOrNull ?: 40.0).toFloat().coerceIn(0f, 100f)
                    HearthRulerSlider(
                        hard,
                        { v -> updateActive { put("hardness", JsonPrimitive(round(v.toDouble()).toInt())) } },
                        state.text("Softness / Hardness", "الصلابة", "硬度"), "${hard.roundToInt()}%",
                        range = 0f..100f, step = 1f, enabled = enabled,
                    )
                }
            }
        }
    }
}

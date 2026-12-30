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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.serialization.json.*

/*
 * Vector Shapes & Paths studio backed natively by PhotoCraft's `shape.create`, `shape.edit`, and `path.set`.
 * Drag directly on the canvas to place Rectangles, Rounded Rects, Ellipses, Triangles, Polygons,
 * Stars, Lines, Arrows, and Freehand Vector Paths with live Fill + Stroke styling.
 */

internal data class VectorShapeKind(val id: String, val en: String, val ar: String, val zh: String)

internal val vectorShapeKinds: List<VectorShapeKind> = listOf(
    VectorShapeKind("rect", "Rectangle", "مستطيل", "矩形"),
    VectorShapeKind("roundedRect", "Rounded", "مستدير", "圆角矩形"),
    VectorShapeKind("ellipse", "Circle", "دائرة", "椭圆"),
    VectorShapeKind("triangle", "Triangle", "مثلث", "三角形"),
    VectorShapeKind("polygon", "Polygon", "مضلّع", "多边形"),
    VectorShapeKind("star", "Star", "نجمة", "星形"),
    VectorShapeKind("line", "Line", "خط", "直线"),
    VectorShapeKind("arrow", "Arrow", "سهم", "箭头"),
    VectorShapeKind("freePath", "Free Path", "مسار حر", "自由路径"),
)

private val validCreateShapeKinds = setOf("rect", "roundedRect", "ellipse", "triangle", "polygon", "star", "line", "arrow")

internal fun defaultShapeConfigJson(
    kind: String = "roundedRect",
    fill: String? = "#ff6b35",
    strokeColor: String = "#ffffff",
    strokeWidth: Int = 0,
    radii: Int = 28,
    sides: Int = 5,
    starRatio: Double = 0.48,
    weight: Int = 8,
): String = buildJsonObject {
    put("kind", kind.takeIf { it in validCreateShapeKinds } ?: "roundedRect")
    if (fill != null) put("fill", fill)
    put("strokeColor", strokeColor)
    put("strokeWidth", strokeWidth)
    put("radii", radii)
    put("sides", sides.coerceIn(3, 24))
    put("starRatio", starRatio)
    put("weight", weight.coerceAtLeast(2))
}.toString()

@Composable
private fun VectorShapePreviewBadge(
    kind: String,
    fillHex: String?,
    strokeHex: String,
    strokeWidth: Float,
    radii: Float,
    sides: Float,
) {
    val fillCol = fillHex?.let(::parseHexColorOrNull)
    val strokeCol = parseHexColorOrNull(strokeHex) ?: HearthColors.textPrimary
    val showStroke = strokeWidth >= 1f || fillCol == null
    Box(
        Modifier.size(46.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(HearthColors.surface2)
            .border(1.dp, HearthColors.line.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
            .padding(7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val sw = ((strokeWidth / 40f) * 4.dp.toPx()).coerceIn(1.5.dp.toPx(), 4.5.dp.toPx())
            val strokeStyle = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
            when (kind) {
                "line", "arrow" -> {
                    val lineCol = fillCol ?: strokeCol
                    val p0 = Offset(w * 0.14f, h * 0.82f)
                    val p1 = Offset(w * 0.86f, h * 0.18f)
                    drawLine(lineCol, p0, p1, sw.coerceAtLeast(2.2.dp.toPx()), cap = StrokeCap.Round)
                    if (kind == "arrow") {
                        val head = Path().apply {
                            moveTo(p1.x, p1.y)
                            lineTo(p1.x - w * 0.30f, p1.y + h * 0.04f)
                            lineTo(p1.x - w * 0.04f, p1.y + h * 0.30f)
                            close()
                        }
                        drawPath(head, lineCol)
                    }
                }
                "ellipse" -> {
                    if (fillCol != null) drawOval(fillCol, Offset.Zero, Size(w, h))
                    if (showStroke) drawOval(strokeCol, Offset.Zero, Size(w, h), style = strokeStyle)
                }
                "triangle" -> {
                    val path = Path().apply {
                        moveTo(w * 0.5f, h * 0.06f)
                        lineTo(w * 0.94f, h * 0.92f)
                        lineTo(w * 0.06f, h * 0.92f)
                        close()
                    }
                    if (fillCol != null) drawPath(path, fillCol)
                    if (showStroke) drawPath(path, strokeCol, style = strokeStyle)
                }
                "polygon", "star" -> {
                    val n = sides.roundToInt().coerceIn(3, 12)
                    val isStar = kind == "star"
                    val count = if (isStar) n * 2 else n
                    val cx = w * 0.5f
                    val cy = h * 0.5f
                    val rx = w * 0.46f
                    val ry = h * 0.46f
                    val path = Path().apply {
                        for (i in 0 until count) {
                            val theta = -PI / 2.0 + (2.0 * PI * i) / count
                            val rScale = if (isStar && i % 2 == 1) 0.46f else 1f
                            val px = cx + (rx * rScale * cos(theta)).toFloat()
                            val py = cy + (ry * rScale * sin(theta)).toFloat()
                            if (i == 0) moveTo(px, py) else lineTo(px, py)
                        }
                        close()
                    }
                    if (fillCol != null) drawPath(path, fillCol)
                    if (showStroke) drawPath(path, strokeCol, style = strokeStyle)
                }
                "roundedRect" -> {
                    val cr = ((radii / 180f) * (size.minDimension * 0.45f)).coerceIn(2.dp.toPx(), size.minDimension * 0.45f)
                    if (fillCol != null) drawRoundRect(fillCol, Offset.Zero, Size(w, h), CornerRadius(cr, cr))
                    if (showStroke) drawRoundRect(strokeCol, Offset.Zero, Size(w, h), CornerRadius(cr, cr), style = strokeStyle)
                }
                else -> {
                    if (fillCol != null) drawRect(fillCol, Offset.Zero, Size(w, h))
                    if (showStroke) drawRect(strokeCol, Offset.Zero, Size(w, h), style = strokeStyle)
                }
            }
        }
    }
}

@Composable
internal fun PhotoShapesPanel(
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
    pickingColor: Boolean = false,
    onPickColor: (String, String) -> Unit = { _, _ -> },
) {
    val shapeTool = state.tools.firstOrNull { it.id == "shape.create" }
    val pathTool = state.tools.firstOrNull { it.id == "path.set" }
    if (shapeTool == null && pathTool == null) {
        Text(
            state.text("Vector shapes are unavailable here.", "الأشكال المتجهة غير متاحة هنا.", "此处无法使用矢量形状。"),
            style = HearthType.caption,
            color = HearthColors.ember,
        )
        return
    }

    val selectedLayer = state.layers.firstOrNull { it.selected }
    val activeShape = state.activeShapeInfo?.takeIf { selectedLayer?.id == it.layerId }

    // Default to Draw New so applying a shape NEVER traps the user in shape.edit mode.
    var editActiveMode by rememberSaveable(state.projectId) { mutableStateOf(state.selectedTool == "shape.edit") }
    var freePathMode by rememberSaveable(state.projectId) { mutableStateOf(state.selectedTool == "path.set") }
    var savedKind by rememberSaveable(state.projectId) { mutableStateOf("roundedRect") }
    var savedFill by rememberSaveable(state.projectId) { mutableStateOf<String?>("#ff6b35") }
    var savedStroke by rememberSaveable(state.projectId) { mutableStateOf("#ffffff") }
    var savedStrokeW by rememberSaveable(state.projectId) { mutableIntStateOf(0) }
    var savedRadii by rememberSaveable(state.projectId) { mutableIntStateOf(28) }
    var savedSides by rememberSaveable(state.projectId) { mutableIntStateOf(5) }
    var colorTarget by rememberSaveable(state.projectId) { mutableStateOf("fill") }

    // Auto-leave edit mode if the user switches away from a shape layer.
    LaunchedEffect(activeShape?.layerId) {
        if (activeShape == null && editActiveMode) editActiveMode = false
    }

    val editingExisting = activeShape != null && editActiveMode
    val existingEdit = state.secondaryDrafts["fx:shape_edit"]?.let(::parseCraftParameters)

    val desiredTool = when {
        editingExisting -> "shape.edit"
        freePathMode -> "path.set"
        else -> "shape.create"
    }

    LaunchedEffect(state.projectId, desiredTool, state.selectedTool, state.parameters["shape.create"]) {
        if (state.selectedTool != desiredTool) {
            onAction(CraftAction.SelectTool(desiredTool))
        }
        if (!editingExisting && !freePathMode && state.parameters["shape.create"] == null) {
            onAction(
                CraftAction.Parameters(
                    "shape.create",
                    defaultShapeConfigJson(
                        kind = savedKind,
                        fill = savedFill,
                        strokeColor = savedStroke,
                        strokeWidth = savedStrokeW,
                        radii = savedRadii,
                        sides = savedSides,
                    ),
                ),
            )
        }
    }

    val raw = state.parameters["shape.create"]
    val params = remember(raw, savedKind, savedFill, savedStroke, savedStrokeW, savedRadii, savedSides) {
        val fallback = parseCraftParameters(
            defaultShapeConfigJson(savedKind, savedFill, savedStroke, savedStrokeW, savedRadii, savedSides),
        )!!
        raw?.let(::parseCraftParameters) ?: fallback
    }

    // Keep saved preferences synced with external updates (such as native canvas Eyedropper).
    LaunchedEffect(raw) {
        val parsed = raw?.let(::parseCraftParameters) ?: return@LaunchedEffect
        val k = (parsed["kind"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (k != null && k in validCreateShapeKinds) savedKind = k
        savedFill = (parsed["fill"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        (parsed["strokeColor"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { savedStroke = it }
        (parsed["strokeWidth"] as? JsonPrimitive)?.doubleOrNull?.roundToInt()?.let { savedStrokeW = it }
        (parsed["radii"] as? JsonPrimitive)?.doubleOrNull?.roundToInt()?.let { savedRadii = it }
        (parsed["sides"] as? JsonPrimitive)?.doubleOrNull?.roundToInt()?.coerceIn(3, 24)?.let { savedSides = it }
    }

    val createKind = ((params["kind"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: savedKind)
        .takeIf { it in validCreateShapeKinds } ?: "roundedRect"
    val selectedChipKind = if (freePathMode) "freePath" else createKind
    val kind = if (editingExisting) activeShape!!.kind else createKind

    val fillHex = if (editingExisting) {
        if (existingEdit != null && "fill" in existingEdit) {
            (existingEdit["fill"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        } else activeShape!!.fillHex
    } else {
        (params["fill"] as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
    val existingStrokeObj = existingEdit?.get("stroke") as? JsonObject
    val strokeHex = if (editingExisting) {
        (existingStrokeObj?.get("color") as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: (existingStrokeObj?.get("fill") as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: activeShape!!.strokeHex ?: "#ffffff"
    } else {
        (params["strokeColor"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "#ffffff"
    }
    val strokeW = if (editingExisting) {
        if (existingEdit != null && "stroke" in existingEdit) {
            if (existingEdit["stroke"] is JsonNull) 0f
            else ((existingStrokeObj?.get("width") as? JsonPrimitive)?.doubleOrNull ?: activeShape!!.strokeWidth.toDouble()).toFloat()
        } else activeShape!!.strokeWidth
    } else {
        ((params["strokeWidth"] as? JsonPrimitive)?.doubleOrNull ?: 0.0).toFloat()
    }
    val radii = if (editingExisting) {
        ((existingEdit?.get("radii") as? JsonPrimitive)?.doubleOrNull
            ?: (existingEdit?.get("cornerRadius") as? JsonPrimitive)?.doubleOrNull
            ?: activeShape!!.cornerRadius.toDouble()).toFloat()
    } else {
        ((params["radii"] as? JsonPrimitive)?.doubleOrNull ?: 28.0).toFloat()
    }
    val sides = if (editingExisting) {
        ((existingEdit?.get("sides") as? JsonPrimitive)?.doubleOrNull ?: activeShape!!.sides.toDouble()).toFloat()
    } else {
        ((params["sides"] as? JsonPrimitive)?.doubleOrNull ?: 5.0).toFloat()
    }
    val enabled = !state.busy && state.canvasGeometryStable

    fun update(mutate: MutableMap<String, JsonElement>.() -> Unit) {
        if (editingExisting) {
            val map = (existingEdit ?: JsonObject(emptyMap())).toMutableMap()
            val scratch = mutableMapOf<String, JsonElement>()
            scratch.mutate()
            if ("fill" in scratch) map["fill"] = scratch["fill"]!!
            if ("_clearFill" in scratch) map["fill"] = JsonNull
            if ("strokeColor" in scratch || "strokeWidth" in scratch) {
                val nextW = (scratch["strokeWidth"] as? JsonPrimitive)?.intOrNull ?: strokeW.roundToInt()
                val nextC = (scratch["strokeColor"] as? JsonPrimitive)?.content ?: strokeHex
                map["stroke"] = if (nextW <= 0) JsonNull else buildJsonObject {
                    put("width", nextW)
                    put("color", nextC)
                }
            }
            if ("radii" in scratch) {
                if (kind in setOf("rect", "roundedRect")) map["radii"] = scratch["radii"]!!
                else map["cornerRadius"] = scratch["radii"]!!
            }
            if ("sides" in scratch) {
                map["sides"] = scratch["sides"]!!
                if (kind == "star") map["starRatio"] = JsonPrimitive(activeShape!!.starRatio.toDouble())
            }
            if (map.isNotEmpty()) {
                onAction(CraftAction.StageSecondary("fx:shape_edit", "shape.edit", JsonObject(map).toString()))
            }
        } else {
            val map = params.toMutableMap()
            map.mutate()
            if (map.remove("_clearFill") != null) map.remove("fill")
            val validKind = (map["kind"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?.takeIf { it in validCreateShapeKinds } ?: savedKind
            map["kind"] = JsonPrimitive(validKind)
            savedKind = validKind
            savedFill = (map["fill"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            (map["strokeColor"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { savedStroke = it }
            (map["strokeWidth"] as? JsonPrimitive)?.doubleOrNull?.roundToInt()?.let { savedStrokeW = it }
            (map["radii"] as? JsonPrimitive)?.doubleOrNull?.roundToInt()?.let { savedRadii = it }
            (map["sides"] as? JsonPrimitive)?.doubleOrNull?.roundToInt()?.coerceIn(3, 24)?.let { savedSides = it }
            onAction(CraftAction.Parameters("shape.create", JsonObject(map).toString()))
        }
    }

    // Optional mode switcher when a committed Shape layer is selected (Draw New stays the default).
    if (activeShape != null) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            HearthChoiceChip(
                state.text("+ Draw new", "+ رسم جديد", "+ 绘制新形状"),
                !editingExisting,
                {
                    editActiveMode = false
                    onAction(CraftAction.RemoveSecondary("fx:shape_edit"))
                    onAction(CraftAction.SelectTool(if (freePathMode) "path.set" else "shape.create"))
                },
                enabled = enabled,
            )
            HearthChoiceChip(
                state.text("Edit selected", "تعديل الشكل المحدد", "编辑当前形状"),
                editingExisting,
                {
                    editActiveMode = true
                    freePathMode = false
                    onAction(CraftAction.SelectTool("shape.edit"))
                },
                enabled = enabled,
            )
        }
    }

    // 1. Shape picker strip (always accessible in Draw mode; tapping any shape exits Edit mode cleanly)
    if (!editingExisting) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            vectorShapeKinds.forEach { item ->
                HearthChoiceChip(
                    state.text(item.en, item.ar, item.zh),
                    selectedChipKind == item.id,
                    {
                        if (item.id == "freePath") {
                            freePathMode = true
                            editActiveMode = false
                            onAction(CraftAction.SelectTool("path.set"))
                        } else {
                            freePathMode = false
                            editActiveMode = false
                            if (state.selectedTool != "shape.create") onAction(CraftAction.SelectTool("shape.create"))
                            update { put("kind", JsonPrimitive(item.id)) }
                        }
                    },
                    Modifier.hearthTag(hearthSafeTag("craft.shape.kind", item.id)),
                    enabled = enabled,
                )
            }
        }
    }

    val shapeFadeIn = hearthMotionSpec<Float>(HearthMotion.standardMillis)
    val shapeFadeOut = hearthMotionSpec<Float>(HearthMotion.quickMillis)
    AnimatedContent(
        targetState = !editingExisting && freePathMode,
        transitionSpec = { fadeIn(shapeFadeIn) togetherWith fadeOut(shapeFadeOut) },
        label = "shape studio body",
    ) { isFreePath ->
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (isFreePath) {
                Text(
                    state.text(
                        "Draw freely on the photo to create a vector work path (then use Text → Curve & Path to wrap text along it).",
                        "ارسم بحرية على الصورة لإنشاء مسار متجه (ثم استخدم النص ← تقوّس ومسار لكتابة النص عليه).",
                        "在照片上自由绘制矢量路径（可在文字→曲线与路径中沿路径排布文字）。",
                    ),
                    style = HearthType.caption,
                    color = HearthColors.textSecondary,
                )
            } else {
                // 2. Live Vector Style Preview + Fill / Stroke toggle
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    VectorShapePreviewBadge(kind, fillHex, strokeHex, strokeW, radii, sides)
                    Row(
                        Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        HearthChoiceChip(
                            state.text("Fill", "تعبئة", "填充") + if (fillHex == null) " · Off" else "",
                            colorTarget == "fill", { colorTarget = "fill" }, enabled = enabled,
                        )
                        HearthChoiceChip(
                            state.text("Stroke ${strokeW.roundToInt()}px", "حدود ${strokeW.roundToInt()}px", "描边 ${strokeW.roundToInt()}px"),
                            colorTarget == "stroke", { colorTarget = "stroke" }, enabled = enabled,
                        )
                        if (colorTarget == "fill") {
                            HearthChoiceChip(
                                state.text("No fill", "بدون تعبئة", "无填充"),
                                fillHex == null,
                                { update { put("_clearFill", JsonPrimitive(true)) } },
                                enabled = enabled,
                            )
                        }
                    }
                }

                PhotoColorSwatchRow(
                    selectedHex = if (colorTarget == "fill") fillHex else strokeHex,
                    enabled = enabled,
                    pickingColor = pickingColor,
                    onPickFromCanvas = {
                        onPickColor(
                            if (editingExisting) "fx:shape_edit" else "shape.create",
                            if (colorTarget == "fill") "fill" else "strokeColor",
                        )
                    },
                    onSelect = { hex ->
                        if (colorTarget == "fill") update { put("fill", JsonPrimitive(hex)) }
                        else update {
                            put("strokeColor", JsonPrimitive(hex))
                            if (strokeW < 1f) put("strokeWidth", JsonPrimitive(6))
                        }
                    },
                )

                // 3. Context-specific geometry sliders
                if (colorTarget == "stroke" || kind in setOf("line", "arrow")) {
                    HearthRulerSlider(
                        strokeW.coerceIn(0f, 40f),
                        { v ->
                            update {
                                put("strokeWidth", JsonPrimitive(v.roundToInt()))
                                put("weight", JsonPrimitive(v.roundToInt().coerceAtLeast(2)))
                            }
                        },
                        state.text("Stroke width", "سماكة الخط", "描边宽度"),
                        "${strokeW.roundToInt()} px",
                        range = 0f..40f,
                        step = 1f,
                        enabled = enabled,
                    )
                }
                if (kind == "roundedRect") {
                    HearthRulerSlider(
                        radii.coerceIn(0f, 180f),
                        { v -> update { put("radii", JsonPrimitive(v.roundToInt())) } },
                        state.text("Corner radius", "استدارة الزوايا", "圆角半径"),
                        "${radii.roundToInt()} px",
                        range = 0f..180f,
                        step = 1f,
                        enabled = enabled,
                    )
                } else if (kind in setOf("polygon", "star")) {
                    HearthRulerSlider(
                        sides.coerceIn(3f, 12f),
                        { v -> update { put("sides", JsonPrimitive(v.roundToInt())) } },
                        if (kind == "star") state.text("Star points", "رؤوس النجمة", "星形角数") else state.text("Sides", "الأضلاع", "边数"),
                        "${sides.roundToInt()}",
                        range = 3f..12f,
                        step = 1f,
                        enabled = enabled,
                    )
                }
            }
        }
    }
}

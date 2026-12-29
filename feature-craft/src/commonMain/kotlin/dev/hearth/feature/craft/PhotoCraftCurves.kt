package dev.hearth.feature.craft

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

private val curveChannels =
    setOf(
        "red",
        "green",
        "blue",
        "gray",
        "cyan",
        "magenta",
        "yellow",
        "black",
        "lightness",
        "a",
        "b",
        "eyedropper",
    )
private val curveNonRgbComplexKeys =
    setOf("gray", "cyan", "magenta", "yellow", "black", "lightness", "a", "b", "eyedropper")
private val curveKnownKeys = setOf("points", "pencil", "smooth")
private val curveAnchorX = listOf(0, 64, 128, 192, 255)
private val curveEditableKeys = listOf("points", "red", "green", "blue")
internal const val PHOTO_CURVE_MIN_POINTS = 2
internal const val PHOTO_CURVE_MAX_POINTS = 19

internal data class PhotoCurvePoint(val x: Int, val y: Int)

internal data class PhotoCurvePreset(
    val id: String,
    val en: String,
    val ar: String,
    val zh: String,
    val points: List<PhotoCurvePoint>,
)

private val identityCurvePoints = listOf(PhotoCurvePoint(0, 0), PhotoCurvePoint(255, 255))

internal val photoCurvePresets: List<PhotoCurvePreset> =
    listOf(
        PhotoCurvePreset(
            id = "linear",
            en = "Linear",
            ar = "خطي",
            zh = "线性",
            points = listOf(PhotoCurvePoint(0, 0), PhotoCurvePoint(255, 255)),
        ),
        PhotoCurvePreset(
            id = "soft_s_curve",
            en = "Soft S-Curve",
            ar = "منحنى S ناعم",
            zh = "柔和 S 曲线",
            points =
                listOf(
                    PhotoCurvePoint(0, 0),
                    PhotoCurvePoint(64, 54),
                    PhotoCurvePoint(192, 204),
                    PhotoCurvePoint(255, 255),
                ),
        ),
        PhotoCurvePreset(
            id = "strong_s_curve",
            en = "Strong S-Curve",
            ar = "منحنى S قوي",
            zh = "强力 S 曲线",
            points =
                listOf(
                    PhotoCurvePoint(0, 0),
                    PhotoCurvePoint(56, 38),
                    PhotoCurvePoint(198, 218),
                    PhotoCurvePoint(255, 255),
                ),
        ),
        PhotoCurvePreset(
            id = "matte_film",
            en = "Matte Film",
            ar = "فيلم مطفأ",
            zh = "胶片哑光",
            points =
                listOf(
                    PhotoCurvePoint(0, 24),
                    PhotoCurvePoint(64, 68),
                    PhotoCurvePoint(192, 196),
                    PhotoCurvePoint(255, 238),
                ),
        ),
        PhotoCurvePreset(
            id = "high_key",
            en = "High Key",
            ar = "إضاءة عالية",
            zh = "高调提亮",
            points =
                listOf(
                    PhotoCurvePoint(0, 0),
                    PhotoCurvePoint(105, 136),
                    PhotoCurvePoint(255, 255),
                ),
        ),
        PhotoCurvePreset(
            id = "moody_shadows",
            en = "Moody Shadows",
            ar = "ظلال درامية",
            zh = "深邃阴影",
            points =
                listOf(
                    PhotoCurvePoint(0, 0),
                    PhotoCurvePoint(80, 52),
                    PhotoCurvePoint(176, 162),
                    PhotoCurvePoint(255, 255),
                ),
        ),
        PhotoCurvePreset(
            id = "fade_blacks",
            en = "Fade Blacks",
            ar = "تبهيت الأسود",
            zh = "褪色暗部",
            points =
                listOf(
                    PhotoCurvePoint(0, 18),
                    PhotoCurvePoint(72, 72),
                    PhotoCurvePoint(255, 255),
                ),
        ),
    )

internal fun photoCurvesHasComplexParameters(params: JsonObject): Boolean = curveChannels.any {
    params[it] != null && params[it] !is JsonNull
}

/** Only the identity and the exact single-midpoint curve produced by this panel are editable. */
internal fun photoCurvesMidpoint(params: JsonObject): Float? {
    if (photoCurvesHasComplexParameters(params)) return null
    val rawPencil = params["pencil"]
    if (rawPencil != null && rawPencil !is JsonNull) {
        val pencil = rawPencil as? JsonPrimitive ?: return null
        if (pencil.isString || pencil.booleanOrNull != false) return null
    }
    val rawSmooth = params["smooth"]
    if (rawSmooth != null && rawSmooth !is JsonNull) {
        val smooth = rawSmooth as? JsonPrimitive ?: return null
        if (smooth.isString || smooth.doubleOrNull?.takeIf { it.isFinite() } != 0.0) return null
    }
    val rawPoints = params["points"] ?: return 128f
    if (rawPoints is JsonNull) return 128f
    val points = rawPoints as? JsonArray ?: return null
    if (points.size !in 2..3) return null
    fun coordinate(value: JsonElement): Double? {
        val primitive = value as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        return primitive.doubleOrNull?.takeIf { it.isFinite() && it in 0.0..255.0 }
    }
    fun point(value: JsonElement): Pair<Double, Double>? {
        val pair = value as? JsonArray ?: return null
        if (pair.size != 2) return null
        return (coordinate(pair[0]) ?: return null) to (coordinate(pair[1]) ?: return null)
    }
    val first = point(points.first()) ?: return null
    val last = point(points.last()) ?: return null
    if (first != (0.0 to 0.0) || last != (255.0 to 255.0)) return null
    if (points.size == 2) return 128f
    val mid = point(points[1]) ?: return null
    if (mid.first != 128.0) return null
    return mid.second.toFloat()
}

/** Reject unknown, unrepresented or malformed state when deciding whether to drop a draft. */
fun photoCurvesIsNeutral(params: JsonObject): Boolean {
    if (params.keys.any { it !in curveKnownKeys }) return false
    return photoCurvesMidpoint(params) == 128f
}

internal fun photoCurvesUpdate(params: JsonObject, midpoint: Int): JsonObject? {
    if (photoCurvesMidpoint(params) == null) return null
    val value = midpoint.coerceIn(0, 255)
    return buildJsonObject {
        params.forEach { (key, item) -> put(key, item) }
        put(
            "points",
            buildJsonArray {
                add(
                    buildJsonArray {
                        add(JsonPrimitive(0))
                        add(JsonPrimitive(0))
                    }
                )
                if (value != 128)
                    add(
                        buildJsonArray {
                            add(JsonPrimitive(128))
                            add(JsonPrimitive(value))
                        }
                    )
                add(
                    buildJsonArray {
                        add(JsonPrimitive(255))
                        add(JsonPrimitive(255))
                    }
                )
            },
        )
    }
}

internal fun photoCurvesParseChannelPoints(raw: JsonElement?): List<PhotoCurvePoint>? {
    if (raw == null || raw is JsonNull) return identityCurvePoints
    val arr = raw as? JsonArray ?: return null
    if (arr.size !in PHOTO_CURVE_MIN_POINTS..PHOTO_CURVE_MAX_POINTS) return null
    fun num(e: JsonElement): Double? =
        (e as? JsonPrimitive)
            ?.takeUnless { it.isString }
            ?.doubleOrNull
            ?.takeIf { it.isFinite() && it in 0.0..255.0 }
    var prevX = Double.NEGATIVE_INFINITY
    var prevRoundedX = -1
    val out = ArrayList<PhotoCurvePoint>(arr.size)
    for (elem in arr) {
        val pair = elem as? JsonArray ?: return null
        if (pair.size != 2) return null
        val x = num(pair[0]) ?: return null
        val y = num(pair[1]) ?: return null
        if (out.isNotEmpty() && x - prevX < 0.5) return null
        val rx = x.roundToInt().coerceIn(0, 255)
        val ry = y.roundToInt().coerceIn(0, 255)
        if (out.isNotEmpty() && rx <= prevRoundedX) return null
        prevX = x
        prevRoundedX = rx
        out.add(PhotoCurvePoint(rx, ry))
    }
    return out
}

internal fun photoCurvesParseStudioChannels(params: JsonObject): Map<String, List<PhotoCurvePoint>>? {
    if (curveNonRgbComplexKeys.any { params[it] != null && params[it] !is JsonNull }) return null
    val rawPencil = params["pencil"]
    if (rawPencil != null && rawPencil !is JsonNull) {
        val p = rawPencil as? JsonPrimitive ?: return null
        if (p.isString || p.booleanOrNull != false) return null
    }
    val rawSmooth = params["smooth"]
    if (rawSmooth != null && rawSmooth !is JsonNull) {
        val s = rawSmooth as? JsonPrimitive ?: return null
        if (s.isString || s.doubleOrNull?.takeIf { it.isFinite() } != 0.0) return null
    }
    val out = linkedMapOf<String, List<PhotoCurvePoint>>()
    for (key in curveEditableKeys) {
        out[key] = photoCurvesParseChannelPoints(params[key]) ?: return null
    }
    return out
}

private fun isValidCurvePoints(points: List<PhotoCurvePoint>): Boolean {
    if (points.size !in PHOTO_CURVE_MIN_POINTS..PHOTO_CURVE_MAX_POINTS) return false
    var prevX = -1
    for (pt in points) {
        if (pt.x !in 0..255 || pt.y !in 0..255) return false
        if (pt.x <= prevX) return false
        prevX = pt.x
    }
    return true
}

private fun isIdentityCurve(points: List<PhotoCurvePoint>): Boolean =
    points.size >= PHOTO_CURVE_MIN_POINTS &&
        points.first().x == 0 &&
        points.last().x == 255 &&
        points.all { it.x == it.y }

internal fun photoCurvesMatchesPreset(
    points: List<PhotoCurvePoint>,
    preset: PhotoCurvePreset,
): Boolean = points == preset.points || (isIdentityCurve(points) && isIdentityCurve(preset.points))

private fun buildStudioCurveJson(
    params: JsonObject,
    channels: Map<String, List<PhotoCurvePoint>>,
): JsonObject {
    val allIdentity = curveEditableKeys.all { isIdentityCurve(channels[it] ?: identityCurvePoints) }
    return buildJsonObject {
        params.forEach { (k, v) -> if (k !in curveEditableKeys) put(k, v) }
        if (allIdentity) {
            put(
                "points",
                buildJsonArray {
                    add(buildJsonArray { add(JsonPrimitive(0)); add(JsonPrimitive(0)) })
                    add(buildJsonArray { add(JsonPrimitive(255)); add(JsonPrimitive(255)) })
                },
            )
        } else {
            for (key in curveEditableKeys) {
                val pts = channels[key] ?: identityCurvePoints
                if (key != "points" && isIdentityCurve(pts)) continue
                put(
                    key,
                    buildJsonArray {
                        val emit = if (isIdentityCurve(pts)) identityCurvePoints else pts
                        emit.forEach { pt ->
                            add(
                                buildJsonArray {
                                    add(JsonPrimitive(pt.x.coerceIn(0, 255)))
                                    add(JsonPrimitive(pt.y.coerceIn(0, 255)))
                                },
                            )
                        }
                    },
                )
            }
        }
    }
}

internal fun photoCurvesApplyPoints(
    params: JsonObject,
    channel: String,
    points: List<PhotoCurvePoint>,
): JsonObject? {
    if (channel !in curveEditableKeys || !isValidCurvePoints(points)) return null
    val studio = photoCurvesParseStudioChannels(params) ?: return null
    val nextMap = studio.toMutableMap()
    nextMap[channel] = points
    return buildStudioCurveJson(params, nextMap)
}

internal fun photoCurvesApplyPreset(
    params: JsonObject,
    preset: PhotoCurvePreset,
    channel: String = "points",
): JsonObject? = photoCurvesApplyPoints(params, channel, preset.points)

private fun naturalSplineM2(points: List<PhotoCurvePoint>): DoubleArray {
    val n = points.size
    val m2 = DoubleArray(n)
    if (n <= 2) return m2
    val c = DoubleArray(n)
    val d = DoubleArray(n)
    for (i in 1 until n - 1) {
        val h0 = (points[i].x - points[i - 1].x).toDouble()
        val h1 = (points[i + 1].x - points[i].x).toDouble()
        if (h0 <= 0.0 || h1 <= 0.0) return DoubleArray(n)
        val a = h0 / 6.0
        val b = (h0 + h1) / 3.0
        val cc = h1 / 6.0
        val r = (points[i + 1].y - points[i].y) / h1 - (points[i].y - points[i - 1].y) / h0
        val denom = b - a * c[i - 1]
        if (abs(denom) < 1e-12) return DoubleArray(n)
        c[i] = cc / denom
        d[i] = (r - a * d[i - 1]) / denom
    }
    for (i in n - 2 downTo 1) {
        m2[i] = d[i] - c[i] * m2[i + 1]
    }
    return m2
}

private fun evalNaturalSpline(points: List<PhotoCurvePoint>, m2: DoubleArray, x: Float): Float {
    if (points.isEmpty()) return x.coerceIn(0f, 255f)
    if (points.size == 1) return points[0].y.toFloat().coerceIn(0f, 255f)
    if (x <= points.first().x) return points.first().y.toFloat().coerceIn(0f, 255f)
    if (x >= points.last().x) return points.last().y.toFloat().coerceIn(0f, 255f)
    var seg = points.size - 2
    for (i in 0 until points.size - 1) {
        if (x <= points[i + 1].x) {
            seg = i
            break
        }
    }
    val x0 = points[seg].x.toDouble()
    val y0 = points[seg].y.toDouble()
    val x1 = points[seg + 1].x.toDouble()
    val y1 = points[seg + 1].y.toDouble()
    val h = x1 - x0
    if (h <= 0.0) return y0.toFloat().coerceIn(0f, 255f)
    val t = x.toDouble()
    val a = (x1 - t) / h
    val b = (t - x0) / h
    val y =
        a * y0 +
            b * y1 +
            ((a * a * a - a) * m2[seg] + (b * b * b - b) * m2[seg + 1]) * h * h / 6.0
    return y.toFloat().coerceIn(0f, 255f)
}

private fun sampleAnchorPoints(points: List<PhotoCurvePoint>): List<PhotoCurvePoint> {
    if (points.size == curveAnchorX.size && points.indices.all { points[it].x == curveAnchorX[it] }) {
        return points
    }
    val m2 = naturalSplineM2(points)
    return curveAnchorX.map { ax ->
        PhotoCurvePoint(ax, evalNaturalSpline(points, m2, ax.toFloat()).roundToInt().coerceIn(0, 255))
    }
}

/** Interactive RGB Tone Curve editor backed directly by PhotoCraft's native spline engine. */
@Composable
internal fun PhotoCraftCurves(
    state: CraftWorkspaceState,
    params: JsonObject,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val id = "image.adjustments.curves"
    val studio = remember(params) { photoCurvesParseStudioChannels(params) }
    var channel by rememberSaveable(state.projectId) { mutableStateOf("points") }
    var selectedAnchor by rememberSaveable(state.projectId) { mutableIntStateOf(2) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (studio == null) {
            Text(
                state.text(
                    "This custom, channel or pencil curve is preserved. Review it in Exact parameters.",
                    "المنحنى المخصص أو منحنى القناة محفوظ. راجعه في المعاملات الدقيقة.",
                    "已保留自定义、通道或画笔曲线，请在精确参数中查看。",
                ),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
            return@Column
        }

        val activePoints = studio[channel] ?: identityCurvePoints
        val activeAnchors = remember(activePoints) { sampleAnchorPoints(activePoints) }
        val channelColor = when (channel) {
            "red" -> Color(0xFFFF5A5F)
            "green" -> Color(0xFF4CD964)
            "blue" -> Color(0xFF4E8CFF)
            else -> HearthColors.ember
        }
        val anchorNames = listOf(
            state.text("Blacks", "الأسود", "黑色"),
            state.text("Shadows", "الظلال", "阴影"),
            state.text("Midtones", "الوسطى", "中间调"),
            state.text("Highlights", "الإضاءات", "高光"),
            state.text("Whites", "الأبيض", "白色"),
        )

        // 1. Channel selector (RGB, Red, Green, Blue) + live point readout
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(
                "points" to state.text("RGB", "RGB", "RGB"),
                "red" to state.text("Red", "أحمر", "红"),
                "green" to state.text("Green", "أخضر", "绿"),
                "blue" to state.text("Blue", "أزرق", "蓝"),
            ).forEach { (key, label) ->
                val modified = !isIdentityCurve(studio[key] ?: identityCurvePoints)
                HearthChoiceChip(
                    if (modified && channel != key) "$label ·" else label,
                    channel == key,
                    { channel = key },
                    enabled = enabled,
                )
            }
            Spacer(Modifier.width(4.dp))
            Text(
                "${anchorNames[selectedAnchor]} ${activeAnchors[selectedAnchor].y}",
                style = HearthType.numeric,
                color = channelColor,
            )
        }

        // 2. Interactive draggable spline graph
        var graphSize by remember { mutableStateOf(IntSize.Zero) }
        var liveDragPoints by remember(channel, params) { mutableStateOf<List<PhotoCurvePoint>?>(null) }
        val displayPoints = liveDragPoints ?: activePoints
        val displayAnchors = remember(displayPoints) { sampleAnchorPoints(displayPoints) }
        val latestStudio by rememberUpdatedState(studio)
        val latestChannel by rememberUpdatedState(channel)
        val latestParams by rememberUpdatedState(params)
        val latestEnabled by rememberUpdatedState(enabled)
        val latestOnAction by rememberUpdatedState(onAction)

        val graphShape = RoundedCornerShape(10.dp)
        Box(
            Modifier
                .fillMaxWidth()
                .height(148.dp)
                .clip(graphShape)
                .background(HearthColors.surface2)
                .border(1.dp, HearthColors.line.copy(alpha = 0.7f), graphShape)
                .hearthExcludeSystemBackGesture()
                .onSizeChanged { graphSize = it }
                .pointerInput(id) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (!latestEnabled || graphSize.width <= 0 || graphSize.height <= 0) return@awaitEachGesture
                        val pad = 14.dp.toPx()
                        val gw = (graphSize.width - pad * 2f).coerceAtLeast(1f)
                        val gh = (graphSize.height - pad * 2f).coerceAtLeast(1f)
                        val relX = ((down.position.x - pad) / gw).coerceIn(0f, 1f)
                        val idx = (relX * 4f).roundToInt().coerceIn(0, 4)
                        selectedAnchor = idx

                        fun applyY(py: Float): List<PhotoCurvePoint> {
                            val yVal = ((1f - (py - pad) / gh) * 255f).roundToInt().coerceIn(0, 255)
                            val base =
                                (liveDragPoints
                                    ?: sampleAnchorPoints(latestStudio[latestChannel] ?: identityCurvePoints))
                                    .toMutableList()
                            base[idx] = PhotoCurvePoint(curveAnchorX[idx], yVal)
                            liveDragPoints = base
                            return base
                        }

                        var current = applyY(down.position.y)
                        down.consume()
                        var lastSentY = current[idx].y
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            current = applyY(change.position.y)
                            if (abs(current[idx].y - lastSentY) >= 2) {
                                lastSentY = current[idx].y
                                photoCurvesApplyPoints(latestParams, latestChannel, current)?.let { next ->
                                    latestOnAction(CraftAction.Parameters(id, next.toString()))
                                }
                            }
                            change.consume()
                        }
                        photoCurvesApplyPoints(latestParams, latestChannel, current)?.let { next ->
                            latestOnAction(CraftAction.Parameters(id, next.toString()))
                        }
                        liveDragPoints = null
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val pad = 14.dp.toPx()
                val gw = (size.width - pad * 2f).coerceAtLeast(1f)
                val gh = (size.height - pad * 2f).coerceAtLeast(1f)
                fun gx(x: Float) = pad + (x / 255f) * gw
                fun gy(y: Float) = pad + (1f - y / 255f) * gh

                // 4x4 grid + baseline diagonal
                val gridColor = HearthColors.line.copy(alpha = 0.45f)
                for (g in 1..3) {
                    val f = g / 4f
                    drawLine(gridColor, Offset(pad + gw * f, pad), Offset(pad + gw * f, pad + gh), 1.dp.toPx())
                    drawLine(gridColor, Offset(pad, pad + gh * f), Offset(pad + gw, pad + gh * f), 1.dp.toPx())
                }
                drawLine(
                    HearthColors.textTertiary.copy(alpha = 0.35f),
                    Offset(gx(0f), gy(0f)),
                    Offset(gx(255f), gy(255f)),
                    1.dp.toPx(),
                )

                fun drawSpline(pts: List<PhotoCurvePoint>, color: Color, strokeWidth: Float) {
                    val m2 = naturalSplineM2(pts)
                    val path = Path()
                    val steps = 48
                    for (s in 0..steps) {
                        val x = (s / steps.toFloat()) * 255f
                        val px = gx(x)
                        val py = gy(evalNaturalSpline(pts, m2, x))
                        if (s == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    drawPath(path, color, style = Stroke(strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }

                // Ghost lines for other edited channels
                listOf(
                    "points" to HearthColors.textSecondary.copy(alpha = 0.35f),
                    "red" to Color(0xFFFF5A5F).copy(alpha = 0.35f),
                    "green" to Color(0xFF4CD964).copy(alpha = 0.35f),
                    "blue" to Color(0xFF4E8CFF).copy(alpha = 0.35f),
                ).forEach { (key, col) ->
                    if (key != channel) {
                        val pts = studio[key] ?: identityCurvePoints
                        if (!isIdentityCurve(pts)) drawSpline(pts, col, 1.5.dp.toPx())
                    }
                }

                // Active channel curve
                drawSpline(displayPoints, channelColor, 2.5.dp.toPx())

                // 5 draggable anchor handles along the active spline
                displayAnchors.forEachIndexed { i, anchor ->
                    val pt = Offset(gx(anchor.x.toFloat()), gy(anchor.y.toFloat()))
                    val active = i == selectedAnchor
                    val r = if (active) 7.5.dp.toPx() else 5.dp.toPx()
                    if (active) {
                        drawCircle(channelColor.copy(alpha = 0.25f), r + 4.dp.toPx(), pt)
                    }
                    drawCircle(HearthColors.background, r + 1.2.dp.toPx(), pt)
                    drawCircle(channelColor, r, pt)
                    if (active) {
                        drawCircle(HearthColors.textPrimary, 2.5.dp.toPx(), pt)
                    }
                }
            }
        }

        // 3. One-tap curve presets + Reset All
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            photoCurvePresets.forEach { preset ->
                val active = photoCurvesMatchesPreset(activePoints, preset)
                HearthChoiceChip(
                    state.text(preset.en, preset.ar, preset.zh),
                    active,
                    {
                        photoCurvesApplyPreset(params, preset, channel)?.let { next ->
                            onAction(CraftAction.Parameters(id, next.toString()))
                        }
                    },
                    modifier = Modifier.hearthTag("photo_curves_preset_${preset.id}"),
                    enabled = enabled,
                )
            }
            val anyEdited = curveEditableKeys.any { !isIdentityCurve(studio[it] ?: identityCurvePoints) }
            if (anyEdited) {
                HearthChoiceChip(
                    state.text("Reset All", "إعادة الكل", "全部重置"),
                    false,
                    {
                        val resetAll = curveEditableKeys.associateWith { identityCurvePoints }
                        onAction(CraftAction.Parameters(id, buildStudioCurveJson(params, resetAll).toString()))
                    },
                    modifier = Modifier.hearthTag("photo_curves_reset_all"),
                    enabled = enabled,
                )
            }
        }
    }
}

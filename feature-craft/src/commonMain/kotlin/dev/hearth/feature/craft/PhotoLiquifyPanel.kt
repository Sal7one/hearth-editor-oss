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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.serialization.json.*

/*
 * Interactive Finger-Push Liquify Studio powered natively by PhotoCraft's bicubic `filter.liquify`
 * displacement field (`forwardWarp`, `bloat`, `pucker`, `twirlCw`, `twirlCcw`, `smooth`,
 * `reconstruct`, `freeze`, `thaw`).
 */

private val liquifyModes: List<Triple<String, String, String>> = listOf(
    Triple("forwardWarp", "Push", "دفع"),
    Triple("bloat", "Bloat", "نفخ"),
    Triple("pucker", "Pucker", "تضييق"),
    Triple("twirlCw", "Twirl R", "دوامة يمين"),
    Triple("twirlCcw", "Twirl L", "دوامة يسار"),
    Triple("smooth", "Smooth", "تنعيم"),
    Triple("reconstruct", "Restore", "استعادة"),
    Triple("freeze", "Freeze", "تجميد"),
    Triple("thaw", "Thaw", "فك التجميد"),
)

internal fun defaultLiquifyConfigJson(): String = buildJsonObject {
    put("tool", "forwardWarp")
    put("size", 140)
    put("pressure", 75)
    put("density", 55)
    put("rate", 65)
}.toString()

@Composable
private fun LiquifyWarpPreview(
    mode: String,
    sizePx: Float,
    pressure: Float,
    density: Float,
) {
    val normRadius = ((sizePx - 20f) / 380f).coerceIn(0.28f, 0.96f)
    val strength = (pressure / 100f).coerceIn(0.1f, 1f)
    val falloff = 0.25f + (density / 100f) * 0.65f
    Box(
        Modifier.size(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(HearthColors.surface2)
            .border(1.dp, HearthColors.line.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
            .padding(5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cx = w * 0.5f
            val cy = h * 0.5f
            val radius = (size.minDimension * 0.48f) * normRadius

            fun warpPoint(nx: Float, ny: Float): Offset {
                val dx = nx - 0.5f
                val dy = ny - 0.5f
                val dist = hypot(dx, dy)
                val sigma = (normRadius * 0.42f * falloff).coerceAtLeast(0.08f)
                val weight = exp(-((dist * dist) / (2f * sigma * sigma)).toDouble()).toFloat()
                var wx = nx
                var wy = ny
                when (mode) {
                    "forwardWarp" -> {
                        wx += 0.26f * strength * weight
                        wy -= 0.08f * strength * weight
                    }
                    "bloat" -> {
                        val push = 0.42f * strength * weight
                        wx += dx * push
                        wy += dy * push
                    }
                    "pucker" -> {
                        val pull = 0.48f * strength * weight
                        wx -= dx * pull
                        wy -= dy * pull
                    }
                    "twirlCw", "twirlCcw" -> {
                        val dir = if (mode == "twirlCw") 1f else -1f
                        val ang = dir * 1.45f * strength * weight
                        val ca = cos(ang)
                        val sa = sin(ang)
                        wx = 0.5f + dx * ca - dy * sa
                        wy = 0.5f + dx * sa + dy * ca
                    }
                }
                return Offset(wx.coerceIn(0f, 1f) * w, wy.coerceIn(0f, 1f) * h)
            }

            val gridStroke = Stroke(1.dp.toPx(), cap = StrokeCap.Round)
            val lineColor = HearthColors.textSecondary.copy(alpha = 0.7f)
            val lines = 5
            val samples = 14
            for (i in 0..lines) {
                val fixed = i.toFloat() / lines
                val hPath = Path()
                val vPath = Path()
                for (s in 0..samples) {
                    val t = s.toFloat() / samples
                    val hp = warpPoint(t, fixed)
                    val vp = warpPoint(fixed, t)
                    if (s == 0) {
                        hPath.moveTo(hp.x, hp.y)
                        vPath.moveTo(vp.x, vp.y)
                    } else {
                        hPath.lineTo(hp.x, hp.y)
                        vPath.lineTo(vp.x, vp.y)
                    }
                }
                drawPath(hPath, lineColor, style = gridStroke)
                drawPath(vPath, lineColor, style = gridStroke)
            }

            val accent = when (mode) {
                "freeze" -> Color(0xFFEF4444)
                "thaw" -> Color(0xFF38BDF8)
                "smooth", "reconstruct" -> Color(0xFF34D399)
                else -> HearthColors.ember
            }
            if (mode == "freeze") {
                drawCircle(accent.copy(alpha = 0.28f), radius, Offset(cx, cy))
            }
            drawCircle(accent.copy(alpha = 0.85f), radius, Offset(cx, cy), style = Stroke(1.4.dp.toPx()))
        }
    }
}

@Composable
internal fun PhotoLiquifyPanel(
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
) {
    val tool = state.tools.firstOrNull { it.id == "filter.liquify" }
    if (tool == null || !tool.enabled || !tool.previewable) {
        val canRasterize = state.tools.any { it.id == "layer.rasterize.layer" && it.enabled } && state.draftCount == 0
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                tool?.reason?.takeIf { it.isNotBlank() }
                    ?: state.text(
                        "Liquify needs a pixel layer. Rasterize this layer or select a pixel layer.",
                        "التسييل يتطلب طبقة بكسل. حوّل هذه الطبقة لبكسل أو اختر طبقة بكسل.",
                        "液化需要像素图层。请栅格化此图层或选择像素图层。",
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
    LaunchedEffect(state.projectId, state.selectedTool) {
        if (state.selectedTool != "filter.liquify") {
            onAction(CraftAction.SelectTool("filter.liquify"))
        }
        if (state.parameters["filter.liquify"] == null) {
            onAction(CraftAction.Parameters("filter.liquify", defaultLiquifyConfigJson()))
        }
    }

    val raw = state.parameters["filter.liquify"] ?: defaultLiquifyConfigJson()
    val params = remember(raw) { parseCraftParameters(raw) ?: parseCraftParameters(defaultLiquifyConfigJson())!! }
    val mode = (params["tool"] as? JsonPrimitive)?.content ?: "forwardWarp"
    val size = ((params["size"] as? JsonPrimitive)?.doubleOrNull ?: 140.0).toFloat().coerceIn(20f, 400f)
    val pressure = ((params["pressure"] as? JsonPrimitive)?.doubleOrNull ?: 75.0).toFloat().coerceIn(10f, 100f)
    val density = ((params["density"] as? JsonPrimitive)?.doubleOrNull ?: 55.0).toFloat().coerceIn(0f, 100f)
    val rate = ((params["rate"] as? JsonPrimitive)?.doubleOrNull ?: 65.0).toFloat().coerceIn(5f, 100f)
    val enabled = !state.busy && state.canvasGeometryStable
    var requestedCtrl by androidx.compose.runtime.saveable.rememberSaveable(state.projectId) { mutableStateOf("size") }
    val activeCtrl = photoLiquifyControl(mode, requestedCtrl)

    fun update(mutate: MutableMap<String, JsonElement>.() -> Unit) {
        val map = params.toMutableMap()
        map.mutate()
        onAction(CraftAction.Parameters("filter.liquify", JsonObject(map).toString()))
    }

    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        liquifyModes.forEach { (id, en, ar) ->
            HearthChoiceChip(
                state.text(en, ar, en),
                mode == id,
                {
                    requestedCtrl = photoLiquifyControl(id, activeCtrl)
                    update { put("tool", JsonPrimitive(id)) }
                },
                Modifier.hearthTag(hearthSafeTag("craft.liquify.tool", id)),
                enabled = enabled,
            )
        }
    }

    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        HearthChoiceChip(state.text("Size ${size.roundToInt()}px", "الحجم ${size.roundToInt()}", "大小 ${size.roundToInt()}"), activeCtrl == "size", { requestedCtrl = "size" }, enabled = enabled)
        HearthChoiceChip(state.text("Strength ${pressure.roundToInt()}%", "القوة ${pressure.roundToInt()}%", "强度 ${pressure.roundToInt()}%"), activeCtrl == "strength", { requestedCtrl = "strength" }, enabled = enabled)
        HearthChoiceChip(state.text("Feather ${density.roundToInt()}%", "التدرج ${density.roundToInt()}%", "羽化 ${density.roundToInt()}%"), activeCtrl == "density", { requestedCtrl = "density" }, enabled = enabled)
        if (photoLiquifyControl(mode, "rate") == "rate") {
            HearthChoiceChip(state.text("Rate ${rate.roundToInt()}%", "المعدل ${rate.roundToInt()}%", "速率 ${rate.roundToInt()}%"), activeCtrl == "rate", { requestedCtrl = "rate" }, enabled = enabled)
        }
    }

    val liqFadeIn = hearthMotionSpec<Float>(HearthMotion.standardMillis)
    val liqFadeOut = hearthMotionSpec<Float>(HearthMotion.quickMillis)
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        LiquifyWarpPreview(mode, size, pressure, density)
        Box(Modifier.weight(1f)) {
            AnimatedContent(
                targetState = activeCtrl,
                transitionSpec = { fadeIn(liqFadeIn) togetherWith fadeOut(liqFadeOut) },
                label = "liquify slider",
            ) { ctrl ->
                when (ctrl) {
                    "strength" -> HearthRulerSlider(
                        pressure,
                        { v -> update { put("pressure", JsonPrimitive(v.roundToInt())) } },
                        state.text("Strength", "القوة", "强度"),
                        "${pressure.roundToInt()}%",
                        range = 10f..100f,
                        step = 1f,
                        enabled = enabled,
                        showHeader = false,
                    )
                    "density" -> HearthRulerSlider(
                        density,
                        { v -> update { put("density", JsonPrimitive(v.roundToInt())) } },
                        state.text("Feather", "التدرج", "羽化"),
                        "${density.roundToInt()}%",
                        range = 0f..100f,
                        step = 1f,
                        enabled = enabled,
                        showHeader = false,
                    )
                    "rate" -> HearthRulerSlider(
                        rate,
                        { v -> update { put("rate", JsonPrimitive(v.roundToInt())) } },
                        state.text("Rate", "المعدل", "速率"),
                        "${rate.roundToInt()}%",
                        range = 5f..100f,
                        step = 1f,
                        enabled = enabled,
                        showHeader = false,
                    )
                    else -> HearthRulerSlider(
                        size,
                        { v -> update { put("size", JsonPrimitive(v.roundToInt())) } },
                        state.text("Brush size", "حجم الفرشاة", "画笔大小"),
                        "${size.roundToInt()} px",
                        range = 20f..400f,
                        step = 2f,
                        enabled = enabled,
                        showHeader = false,
                    )
                }
            }
        }
    }
}

package dev.hearth.feature.craft

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType
import dev.hearth.core.ui.hearthSafeTag
import dev.hearth.core.ui.hearthTag
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

private val gradientStyles = listOf(
    Triple("linear", "Linear", "خطي"),
    Triple("radial", "Radial", "شعاعي"),
    Triple("angle", "Angle", "زاوي"),
    Triple("reflected", "Reflected", "معكوس"),
    Triple("diamond", "Diamond", "معيني"),
)
private val gradientStyleIds = gradientStyles.map { it.first }.toSet()

private data class GradientPreset(
    val id: String,
    val en: String,
    val ar: String,
    val from: String,
    val to: String,
)

private val gradientPresets = listOf(
    GradientPreset("noir", "Noir", "أبيض وأسود", "#000000", "#ffffff"),
    GradientPreset("sunset", "Sunset", "غروب", "#ff7845", "#e3379f"),
    GradientPreset("ocean", "Ocean", "محيط", "#3769e8", "#77e6d8"),
    GradientPreset("gold", "Gold", "ذهبي", "#ffd166", "#b87333"),
    GradientPreset("neon", "Neon", "نيون", "#2ec4b6", "#7c5cff"),
    GradientPreset("forest", "Forest", "غابة", "#072a21", "#a4e967"),
    GradientPreset("ember", "Ember", "جمر", "#ffbc42", "#e63946"),
    GradientPreset("midnight", "Midnight", "منتصف الليل", "#0f172a", "#4e8cff"),
)
private val gradientKeys = setOf("from", "to", "colors", "style", "reverse", "dither", "opacity", "mode", "target")

/** Only the explicit two-color pixel-layer subset; preserve unrepresented native options in Exact. */
fun photoGradientIsSimple(params: JsonObject, width: Int, height: Int): Boolean {
    if (width <= 1 || height <= 1 || params.keys.any { it !in gradientKeys }) return false
    fun coordinate(key: String): Pair<Double, Double>? {
        val point = params[key] as? JsonArray ?: return null
        if (point.size != 2) return null
        fun value(index: Int) = (point[index] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.takeIf(Double::isFinite)
        val x = value(0) ?: return null
        val y = value(1) ?: return null
        if (x !in 0.0..width.toDouble() || y !in 0.0..height.toDouble()) return null
        return x to y
    }
    val from = coordinate("from") ?: return false
    val to = coordinate("to") ?: return false
    if (from == to) return false
    val colors = params["colors"] as? JsonArray ?: return false
    if (colors.size != 2 || colors.any { (it as? JsonPrimitive)?.takeIf { v -> v.isString }?.content?.matches(Regex("#[0-9a-fA-F]{6}")) != true }) return false
    fun string(key: String, fallback: String) = params[key]?.let { (it as? JsonPrimitive)?.takeIf { v -> v.isString }?.content } ?: if (key !in params) fallback else null
    if (string("style", "linear") !in gradientStyleIds || string("mode", "normal") != "normal" || string("target", "pixels") != "pixels") return false
    for (key in listOf("reverse", "dither")) {
        if (key in params && (params[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == null) return false
    }
    if ("opacity" in params) {
        val n = (params["opacity"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: return false
        if (!n.isFinite() || n !in 1.0..100.0) return false
    }
    return true
}

internal fun photoGradientDefaults(width: Int, height: Int): JsonObject? {
    if (width <= 1 || height <= 1) return null
    fun point(x: Int, y: Int) = JsonArray(listOf(JsonPrimitive(x), JsonPrimitive(y)))
    val first = gradientPresets.first()
    return buildJsonObject {
        put("from", point(0, height / 2))
        put("to", point(width - 1, height / 2))
        put("colors", JsonArray(listOf(JsonPrimitive(first.from), JsonPrimitive(first.to))))
        put("style", "linear")
        put("target", "pixels")
    }
}

internal fun photoGradientUpdate(params: JsonObject, width: Int, height: Int, key: String, value: kotlinx.serialization.json.JsonElement): JsonObject? {
    if (!photoGradientIsSimple(params, width, height) || key !in setOf("style", "colors", "from", "to", "reverse", "opacity")) return null
    val next = buildJsonObject { params.forEach { (k, v) -> if (k != key) put(k, v) }; put(key, value) }
    return next.takeIf { photoGradientIsSimple(it, width, height) }
}

/** Preserve all represented options while replacing both drag points atomically. */
internal fun photoGradientDragParameters(
    raw: String?, width: Int, height: Int,
    fromX: Double, fromY: Double, toX: Double, toY: Double,
): JsonObject? {
    val params = if (raw == null) photoGradientDefaults(width, height) else parseCraftParameters(raw)
    if (params == null || !photoGradientIsSimple(params, width, height) ||
        listOf(fromX, fromY, toX, toY).any { !it.isFinite() }) return null
    fun point(x: Double, y: Double) = JsonArray(listOf(JsonPrimitive(x), JsonPrimitive(y)))
    val next = buildJsonObject {
        params.forEach { (key, value) -> if (key != "from" && key != "to") put(key, value) }
        put("from", point(fromX, fromY))
        put("to", point(toX, toY))
    }
    return next.takeIf { photoGradientIsSimple(it, width, height) }
}

internal fun photoGradientCanStage(state: CraftWorkspaceState): Boolean =
    state.photo && !state.busy && state.canvasGeometryStable && state.photoLayerBlendTarget?.kind == "Pixel" &&
        (state.draftCount == 0 && state.stagedTools.isEmpty() || state.draftCount == 1 && state.stagedTools == setOf("paint.gradient"))

/** Visual gradient preset & style studio; drag directly on the photo to set direction. */
@Composable
internal fun PhotoCraftGradient(state: CraftWorkspaceState, tool: CraftTool, onAction: (CraftAction) -> Unit) {
    if (!state.photo || tool.id != "paint.gradient") return
    val raw = state.parameters[tool.id]
    val params = if (raw == null) photoGradientDefaults(state.width, state.height) else parseCraftParameters(raw)
    val simple = params != null && photoGradientIsSimple(params, state.width, state.height)
    val enabled = photoGradientCanStage(state) && tool.enabled && tool.previewable && simple
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (params == null || !simple) {
            Text(state.text("Review custom gradient parameters in Exact parameters.", "راجع إعدادات التدرج المخصصة في المعاملات الدقيقة.", "请在精确参数中检查自定义渐变。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        if (!photoGradientCanStage(state)) Text(state.text("Select one pixel layer and apply or cancel other changes first.", "اختر طبقة بكسلات واحدة وطبّق التغييرات الأخرى أو ألغِها أولاً.", "请选择一个像素图层，并先应用或取消其他更改。"), style = HearthType.caption, color = HearthColors.ember)
        fun update(key: String, value: kotlinx.serialization.json.JsonElement) {
            photoGradientUpdate(params, state.width, state.height, key, value)?.let {
                onAction(CraftAction.Parameters(tool.id, it.toString()))
                onAction(CraftAction.Stage(tool.id))
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            gradientPresets.forEach { preset ->
                val colors = JsonArray(listOf(JsonPrimitive(preset.from), JsonPrimitive(preset.to)))
                val isSelected = params["colors"] == colors
                val c1 = parseHexColorOrNull(preset.from) ?: Color.Black
                val c2 = parseHexColorOrNull(preset.to) ?: Color.White
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier
                        .semantics {
                            this.selected = isSelected
                            this.contentDescription = preset.en
                        }
                        .clickable(enabled = enabled, role = Role.Button) { update("colors", colors) }
                        .hearthTag(hearthSafeTag("craft.gradient.preset", preset.id)),
                ) {
                    Box(
                        Modifier.size(32.dp)
                            .clip(CircleShape)
                            .border(
                                if (isSelected) 2.dp else 1.dp,
                                if (isSelected) HearthColors.ember else HearthColors.line.copy(alpha = .85f),
                                CircleShape,
                            )
                            .padding(if (isSelected) 3.dp else 2.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(c1, c2))),
                    )
                    Text(
                        state.text(preset.en, preset.ar, preset.en),
                        style = HearthType.clipLabel,
                        color = if (isSelected) HearthColors.ember else HearthColors.textSecondary,
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val reversed = (params["reverse"] as? JsonPrimitive)?.booleanOrNull == true
            gradientStyles.forEach { (id, en, ar) ->
                HearthChoiceChip(
                    state.text(en, ar, en),
                    (params["style"] as? JsonPrimitive)?.content == id,
                    { update("style", JsonPrimitive(id)) },
                    enabled = enabled,
                )
            }
            HearthChoiceChip(
                state.text("Reverse", "عكس", "反转"),
                reversed,
                { update("reverse", JsonPrimitive(!reversed)) },
                enabled = enabled,
            )
        }
        val opacity = ((params["opacity"] as? JsonPrimitive)?.doubleOrNull ?: 100.0).toFloat().coerceIn(1f, 100f)
        HearthRulerSlider(
            opacity,
            { v -> update("opacity", JsonPrimitive(v.roundToInt().coerceIn(1, 100))) },
            state.text("Opacity", "العتامة", "不透明度"),
            "${opacity.roundToInt()}%",
            range = 1f..100f,
            step = 1f,
            enabled = enabled,
        )
    }
}

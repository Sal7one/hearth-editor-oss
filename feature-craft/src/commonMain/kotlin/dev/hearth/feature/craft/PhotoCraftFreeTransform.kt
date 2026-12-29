package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

const val PHOTO_FREE_TRANSFORM = "edit.transform"

data class PhotoFreeTransformValues(
    val scaleX: Double = 100.0,
    val scaleY: Double = 100.0,
    val rotate: Double = 0.0,
    val dx: Int = 0,
    val dy: Int = 0,
)

private fun roundTenth(value: Double): Double = round(value * 10.0) / 10.0 + 0.0

fun photoFreeTransformValues(params: JsonObject?): PhotoFreeTransformValues {
    if (params == null) return PhotoFreeTransformValues()
    val sx = (params["scaleX"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
        ?.takeIf { it.isFinite() }?.coerceIn(5.0, 500.0) ?: 100.0
    val sy = (params["scaleY"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
        ?.takeIf { it.isFinite() }?.coerceIn(5.0, 500.0) ?: 100.0
    val rot = (params["rotate"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
        ?.takeIf { it.isFinite() }?.coerceIn(-180.0, 180.0) ?: 0.0
    val dx = (params["dx"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
        ?.coerceIn(-10_000, 10_000)
        ?: (params["dx"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() }?.roundToInt()?.coerceIn(-10_000, 10_000)
        ?: 0
    val dy = (params["dy"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
        ?.coerceIn(-10_000, 10_000)
        ?: (params["dy"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() }?.roundToInt()?.coerceIn(-10_000, 10_000)
        ?: 0
    return PhotoFreeTransformValues(roundTenth(sx), roundTenth(sy), roundTenth(rot), dx, dy)
}

fun photoFreeTransformIsNeutral(params: JsonObject): Boolean {
    if (params.containsKey("quad") || params.containsKey("matrix")) return false
    val v = photoFreeTransformValues(params)
    return abs(v.scaleX - 100.0) < 0.05 &&
        abs(v.scaleY - 100.0) < 0.05 &&
        abs(v.rotate) < 0.05 &&
        v.dx == 0 &&
        v.dy == 0
}

fun photoFreeTransformParameters(values: PhotoFreeTransformValues, layerId: String? = null): JsonObject =
    buildJsonObject {
        val numericId = layerId?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) && it.toULongOrNull() != null }
        if (numericId != null) {
            runCatching { Json.parseToJsonElement(numericId) }.getOrNull()?.let { put("layer", it) }
        }
        put("scaleX", roundTenth(values.scaleX.coerceIn(5.0, 500.0)))
        put("scaleY", roundTenth(values.scaleY.coerceIn(5.0, 500.0)))
        put("rotate", roundTenth(values.rotate.coerceIn(-180.0, 180.0)))
        put("dx", values.dx.coerceIn(-10_000, 10_000))
        put("dy", values.dy.coerceIn(-10_000, 10_000))
        put("reference", "center")
        put("interpolation", "bicubic")
    }

@Composable
internal fun PhotoCraftFreeTransformControl(
    state: CraftWorkspaceState,
    params: JsonObject?,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
    layerId: String? = null,
) {
    val values = photoFreeTransformValues(params)
    var live by remember(state.projectId, state.revision, layerId) { mutableStateOf(values) }
    LaunchedEffect(values) { live = values }
    var linkAspect by rememberSaveable(state.projectId, layerId) { mutableStateOf(abs(values.scaleX - values.scaleY) < 0.1) }
    val enabledCmds = state.tools.filter { it.enabled }.map { it.id }.toSet()
    val noDrafts = enabled && !state.busy && state.draftCount == 0 && state.stagedTools.isEmpty()
    val canTransform = enabled &&
        state.tools.any { it.id == PHOTO_FREE_TRANSFORM && it.enabled && it.previewable } &&
        (state.draftCount == 0 || state.stagedTools == setOf(PHOTO_FREE_TRANSFORM))

    fun emit(next: PhotoFreeTransformValues) {
        if (!canTransform) return
        live = next
        onAction(CraftAction.Parameters(PHOTO_FREE_TRANSFORM, photoFreeTransformParameters(next, layerId).toString()))
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Instant 1-tap layer flip & 90° turns (applied to active layer only)
        val quickOps = listOf(
            "edit.transform.flipHorizontal" to state.text("Flip H", "قلب أفقي", "水平翻转"),
            "edit.transform.flipVertical" to state.text("Flip V", "قلب رأسي", "垂直翻转"),
            "edit.transform.rotate90Ccw" to state.text("90° CCW", "90° يسار", "逆时针90°"),
            "edit.transform.rotate90Cw" to state.text("90° CW", "90° يمين", "顺时针90°"),
        ).filter { (cmd, _) -> cmd in enabledCmds }
        if (quickOps.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                quickOps.forEach { (cmd, label) ->
                    HearthChoiceChip(
                        label,
                        false,
                        { onAction(CraftAction.LayerCommand(cmd, "{}")) },
                        enabled = noDrafts,
                    )
                }
            }
        }

        if (!canTransform && state.draftCount > 0 && PHOTO_FREE_TRANSFORM !in state.stagedTools) {
            Text(
                state.text(
                    "Apply or cancel your staged edit before scaling or rotating this layer.",
                    "طبّق التعديل المعلّق أو ألغِه قبل تغيير حجم هذه الطبقة أو تدويرها.",
                    "请先应用或取消暂存更改，再缩放或旋转图层。",
                ),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
            return@Column
        }

        // Quick scale presets + aspect lock toggle
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HearthChoiceChip(
                if (linkAspect) state.text("Linked W/H", "تناسب مرتبط", "锁定比例")
                else state.text("Free W/H", "تناسب حر", "自由比例"),
                linkAspect,
                {
                    linkAspect = !linkAspect
                    if (linkAspect && abs(live.scaleX - live.scaleY) >= 0.1) {
                        emit(live.copy(scaleY = live.scaleX))
                    }
                },
                enabled = canTransform,
            )
            listOf(50, 75, 100, 150, 200).forEach { pct ->
                HearthChoiceChip(
                    "$pct%",
                    abs(live.scaleX - pct) < 0.5 && abs(live.scaleY - pct) < 0.5,
                    { emit(live.copy(scaleX = pct.toDouble(), scaleY = pct.toDouble())) },
                    enabled = canTransform,
                )
            }
            if (PHOTO_FREE_TRANSFORM in state.stagedTools) {
                HearthChoiceChip(
                    state.text("Reset", "إعادة", "重置"),
                    false,
                    { emit(PhotoFreeTransformValues()) },
                    enabled = canTransform,
                )
            }
        }

        if (linkAspect) {
            PhotoNumericStepperRow(
                label = state.text("Scale", "الحجم", "缩放"),
                value = live.scaleX.roundToInt(),
                minValue = 5,
                maxValue = 500,
                step = 1,
                unit = "%",
                enabled = canTransform,
                onValueCommit = { pct -> emit(live.copy(scaleX = pct.toDouble(), scaleY = pct.toDouble())) },
                allowNegative = false,
                resetValue = 100,
            )
            HearthRulerSlider(
                live.scaleX.toFloat().coerceIn(5f, 500f),
                { v -> emit(live.copy(scaleX = v.toDouble(), scaleY = v.toDouble())) },
                state.text("Scale", "الحجم", "缩放"),
                "${live.scaleX.roundToInt()}%",
                range = 5f..500f,
                step = 1f,
                enabled = canTransform,
                showHeader = false,
            )
        } else {
            PhotoNumericStepperRow(
                label = state.text("Scale W", "عرض %", "水平缩放"),
                value = live.scaleX.roundToInt(),
                minValue = 5,
                maxValue = 500,
                step = 1,
                unit = "%",
                enabled = canTransform,
                onValueCommit = { pct -> emit(live.copy(scaleX = pct.toDouble())) },
                allowNegative = false,
                resetValue = 100,
            )
            PhotoNumericStepperRow(
                label = state.text("Scale H", "طول %", "垂直缩放"),
                value = live.scaleY.roundToInt(),
                minValue = 5,
                maxValue = 500,
                step = 1,
                unit = "%",
                enabled = canTransform,
                onValueCommit = { pct -> emit(live.copy(scaleY = pct.toDouble())) },
                allowNegative = false,
                resetValue = 100,
            )
        }

        PhotoNumericStepperRow(
            label = state.text("Rotate", "تدوير", "旋转"),
            value = live.rotate.roundToInt(),
            minValue = -180,
            maxValue = 180,
            step = 1,
            unit = "°",
            enabled = canTransform,
            onValueCommit = { deg -> emit(live.copy(rotate = deg.toDouble())) },
            allowNegative = true,
            resetValue = 0,
        )
        HearthRulerSlider(
            live.rotate.toFloat().coerceIn(-180f, 180f),
            { v -> emit(live.copy(rotate = v.toDouble())) },
            state.text("Rotate", "تدوير", "旋转"),
            "${roundTenth(live.rotate)}°",
            range = -180f..180f,
            step = 1f,
            enabled = canTransform,
            showHeader = false,
        )

        PhotoNumericStepperRow(
            label = state.text("X (Horiz)", "أفقي X", "水平 X"),
            value = live.dx,
            minValue = -10_000,
            maxValue = 10_000,
            step = 1,
            unit = "px",
            enabled = canTransform,
            onValueCommit = { nx -> emit(live.copy(dx = nx)) },
            allowNegative = true,
            resetValue = 0,
        )
        PhotoNumericStepperRow(
            label = state.text("Y (Vert)", "رأسي Y", "垂直 Y"),
            value = live.dy,
            minValue = -10_000,
            maxValue = 10_000,
            step = 1,
            unit = "px",
            enabled = canTransform,
            onValueCommit = { ny -> emit(live.copy(dy = ny)) },
            allowNegative = true,
            resetValue = 0,
        )

        Text(
            state.text(
                "Tap or hold −/+ for exact 1-unit steps, or tap any number to type directly. Tap Apply to commit.",
                "اضغط أو ثبّت على −/+ لخطوات دقيقة، أو اضغط أي رقم للكتابة مباشرة. اضغط تطبيق للحفظ.",
                "点按或长按 −/+ 进行精确步进，或点按数字直接输入。点击应用提交。",
            ),
            style = HearthType.caption,
            color = HearthColors.textSecondary,
        )
    }
}

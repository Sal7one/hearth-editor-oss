package dev.hearth.feature.craft

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** Graph and controls stay local. Review hands off one explicit request to the native edit flow. */
@Composable
internal fun CraftClipSpeedCurveSheet(
    state: CraftWorkspaceState,
    impact: CraftVideoSpeedImpactSnapshot,
    enabled: Boolean,
    close: () -> Unit,
    review: (String, Int) -> Unit,
) {
    var curve by rememberSaveable { mutableStateOf(CraftSpeedCurve.RISE) }
    var strength by rememberSaveable { mutableIntStateOf(75) }
    val speeds = curve.speeds(strength)
    val duration = speedImpactTime(impact.duration)
    HearthSheet(
        state.text("Continuous speed", "سرعة متدرّجة", "连续变速"),
        close, state.text("Close", "إغلاق", "关闭"),
        footer = {
            HearthButton(
                state.text("Review curve", "مراجعة المنحنى", "检查曲线"),
                { if (enabled) review(curve.id, strength) },
                Modifier.fillMaxWidth().hearthTag("craft.speed.curve.review"),
                enabled = enabled,
            )
        },
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (option in CraftSpeedCurve.entries) {
                    HearthChoiceChip(
                        option.label(state), curve == option, { curve = option },
                        Modifier.hearthTag("craft.speed.curve.${option.id}"), enabled = enabled,
                    )
                }
            }
            // Follow timeline direction in every locale. Labels also describe the graph to screen readers.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Column(
                    Modifier.fillMaxWidth().background(HearthColors.surface1, HearthShapes.image).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SpeedCurveGraph(speeds)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        for (rate in speeds) {
                            Text("${speedEntryLabel(rate / 100f)}×", style = HearthType.label, color = HearthColors.textPrimary)
                        }
                    }
                }
            }
            HearthRulerSlider(
                strength.toFloat(), { strength = it.toInt() },
                state.text("Strength", "الشدة", "强度"), "$strength%",
                Modifier.fillMaxWidth().hearthTag("craft.speed.curve.strength"),
                range = 1f..95f, step = 1f, enabled = enabled,
            )
            Text(
                if (impact.pair == null) state.text(
                    "Duration stays at $duration.", "تظل المدة $duration.", "时长保持 $duration。"
                ) else state.text(
                    "Linked audio follows the curve. Duration stays at $duration.",
                    "يتبع الصوت المرتبط المنحنى وتظل المدة $duration.",
                    "关联音频跟随曲线变速，时长保持 $duration。",
                ),
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
        }
    }
}

@Composable
private fun SpeedCurveGraph(speeds: List<Int>) {
    Canvas(Modifier.fillMaxWidth().height(72.dp).padding(4.dp)) {
        val middle = size.height / 2f
        val width = size.width / speeds.lastIndex
        drawLine(HearthColors.line, Offset(0f, middle), Offset(size.width, middle), 1.dp.toPx())
        drawLine(HearthColors.line, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), 1.dp.toPx())
        val vertices = speeds.mapIndexed { index, percent -> Offset(width * index, middle * (200 - percent) / 100f) }
        val path = Path().apply {
            moveTo(vertices.first().x, vertices.first().y)
            // Horizontal tangents and evenly spaced controls draw the native smoothstep shape.
            for (i in 1..vertices.lastIndex) {
                val a = vertices[i - 1]
                val b = vertices[i]
                cubicTo(a.x + width / 3, a.y, b.x - width / 3, b.y, b.x, b.y)
            }
        }
        drawPath(path, HearthColors.ember, style = Stroke(2.dp.toPx()))
        for (point in vertices) drawCircle(HearthColors.ember, 3.5.dp.toPx(), point)
    }
}

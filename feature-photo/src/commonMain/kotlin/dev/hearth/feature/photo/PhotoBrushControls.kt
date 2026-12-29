package dev.hearth.feature.photo

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.hearth.core.ui.*
import dev.hearth.editor.core.PhotoLayer
import dev.hearth.editor.core.PhotoStrokeTarget
import kotlin.math.roundToInt

/** Brush and Erase settings for the selected layer, shown whatever section is open. */
@Composable
internal fun PhotoBrushControls(state: PhotoState, layer: PhotoLayer, session: LayerSession) {
    val target = strokeTarget(layer, session.maskEditing)
    val brush = session.brush
    Text(
        when (target) {
            PhotoStrokeTarget.MASK ->
                if (session.tool == LayerTool.ERASE)
                    state.text(
                        "Erase hides this layer through its mask.",
                        "الممحاة تخفي هذه الطبقة عبر قناعها.",
                        "擦除通过蒙版隐藏此图层。",
                    )
                else
                    state.text(
                        "Brush reveals this layer through its mask.",
                        "الفرشاة تُظهر هذه الطبقة عبر قناعها.",
                        "画笔通过蒙版显示此图层。",
                    )
            PhotoStrokeTarget.PAINT ->
                if (session.tool == LayerTool.ERASE)
                    state.text(
                        "Erase removes paint from this layer.",
                        "الممحاة تزيل الرسم من هذه الطبقة.",
                        "擦除会移除此图层上的颜料。",
                    )
                else
                    state.text(
                        "Brush paints on this layer.",
                        "الفرشاة ترسم على هذه الطبقة.",
                        "画笔在此图层上绘制。",
                    )
            null ->
                state.text(
                    "Brush and Erase work on a paint layer or a layer with a mask. Add a paint layer or a mask.",
                    "تعمل الفرشاة والممحاة على طبقة رسم أو طبقة ذات قناع. أضف طبقة رسم أو قناعًا.",
                    "画笔和擦除适用于绘制图层或带蒙版的图层。请添加绘制图层或蒙版。",
                )
        },
        style = HearthType.caption,
        color = if (target == null) HearthColors.warning else HearthColors.textSecondary,
    )
    if (target == null) return
    HearthRulerSlider(
        brush.radiusPx.toFloat(),
        { session.setBrush(brush.copy(radiusPx = it.roundToInt().coerceIn(1, 512))) },
        state.text("Brush size", "حجم الفرشاة", "画笔大小"),
        "${brush.radiusPx * 2} px",
        Modifier.fillMaxWidth().hearthTag("photo.brush.size"),
        range = 1f..minOf(512f, maxOf(8f, maxOf(state.width, state.height) / 4f)),
        step = 1f,
        enabled = !state.busy,
    )
    HearthRulerSlider(
        brush.hardnessPercent.toFloat(),
        { session.setBrush(brush.copy(hardnessPercent = it.roundToInt().coerceIn(0, 100))) },
        state.text("Hardness", "الصلابة", "硬度"),
        "${brush.hardnessPercent}%",
        Modifier.fillMaxWidth(),
        range = 0f..100f,
        step = 1f,
        enabled = !state.busy,
    )
    HearthRulerSlider(
        brush.opacityPercent.toFloat(),
        { session.setBrush(brush.copy(opacityPercent = it.roundToInt().coerceIn(1, 100))) },
        state.text("Strength", "القوة", "强度"),
        "${brush.opacityPercent}%",
        Modifier.fillMaxWidth(),
        range = 1f..100f,
        step = 1f,
        enabled = !state.busy,
    )
    if (target == PhotoStrokeTarget.PAINT && session.tool == LayerTool.BRUSH)
        PhotoSwatchRow(state, brush.argb) { session.setBrush(brush.copy(argb = it)) }
}

package dev.hearth.feature.photo

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import dev.hearth.editor.core.*
import kotlin.math.roundToInt

/** Text, size, colour and weight are one live style candidate, saved only by the common Apply. */
@Composable
internal fun PhotoLayerTextControls(
    state: PhotoState,
    layer: PhotoLayer,
    session: LayerSession,
    onAction: (PhotoAction) -> Unit,
) {
    val initial = layer.text ?: return
    var text by rememberSaveable(layer.id, session.generation) { mutableStateOf(initial.text) }
    var size by rememberSaveable(layer.id, session.generation) { mutableIntStateOf(initial.sizePx) }
    var argb by rememberSaveable(layer.id, session.generation) { mutableIntStateOf(initial.argb) }
    var bold by rememberSaveable(layer.id, session.generation) { mutableStateOf(initial.bold) }
    fun preview() {
        val style = runCatching { PhotoTextStyle(text.trimEnd(), size, argb, bold) }.getOrNull()
        session.reportInvalid(style == null)
        if (style != null && style != layer.text)
            onAction(
                PhotoAction.ChangeLayer(
                    SetPhotoLayerText(layer.id, requireNotNull(layer.text), style)
                )
            )
    }
    val error =
        when {
            text.isBlank() -> state.text("Enter text or cancel", "أدخل نصًا أو ألغِ", "请输入文字或取消")
            text.length > PhotoLayers.MAX_TEXT_LENGTH ->
                state.text(
                    "Use at most ${PhotoLayers.MAX_TEXT_LENGTH} characters",
                    "استخدم ${PhotoLayers.MAX_TEXT_LENGTH} حرفًا كحد أقصى",
                    "最多 ${PhotoLayers.MAX_TEXT_LENGTH} 个字符",
                )
            runCatching { PhotoTextStyle(text.trimEnd(), size, argb, bold) }.isFailure ->
                state.text("Remove control characters", "أزل أحرف التحكم", "请移除控制字符")
            else -> null
        }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HearthTextField(
            text,
            {
                text = it
                preview()
            },
            state.text("Text", "النص", "文字"),
            Modifier.fillMaxWidth().hearthTag("photo.layer.text.field"),
            enabled = !state.busy,
            error = error,
            singleLine = false,
        )
        HearthRulerSlider(
            size.toFloat(),
            {
                size = it.roundToInt().coerceIn(8, 2048)
                preview()
            },
            state.text("Size", "الحجم", "大小"),
            "$size px",
            Modifier.fillMaxWidth(),
            range = 8f..minOf(2048, maxOf(64, maxOf(state.width, state.height))).toFloat(),
            step = 1f,
            enabled = !state.busy,
        )
        PhotoSwatchRow(state, argb) {
            argb = it
            preview()
        }
        HearthToggle(
            state.text("Bold", "عريض", "粗体"),
            bold,
            {
                bold = it
                preview()
            },
            enabled = !state.busy,
        )
    }
}

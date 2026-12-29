package dev.hearth.feature.photo

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import dev.hearth.editor.core.PhotoLayers
import dev.hearth.editor.core.PhotoTextStyle
import kotlin.math.roundToInt

/** Swatches offered for text and brush colour, with names for accessibility. */
internal val PHOTO_SWATCHES: List<Pair<Int, Triple<String, String, String>>> =
    listOf(
        0xFFFFFFFF.toInt() to Triple("White", "أبيض", "白色"),
        0xFF111111.toInt() to Triple("Black", "أسود", "黑色"),
        0xFFFF8A3D.toInt() to Triple("Ember", "جمري", "余烬橙"),
        0xFFE53935.toInt() to Triple("Red", "أحمر", "红色"),
        0xFFFDD835.toInt() to Triple("Yellow", "أصفر", "黄色"),
        0xFF43A047.toInt() to Triple("Green", "أخضر", "绿色"),
        0xFF1E88E5.toInt() to Triple("Blue", "أزرق", "蓝色"),
    )

@Composable
internal fun PhotoSwatchRow(state: PhotoState, selected: Int, onSelect: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PHOTO_SWATCHES.forEach { (argb, names) ->
            val chosen = argb == selected
            Box(
                Modifier.size(40.dp)
                    .border(
                        BorderStroke(
                            if (chosen) 3.dp else 1.dp,
                            if (chosen) HearthColors.ember else HearthColors.line,
                        ),
                        CircleShape,
                    )
                    .padding(4.dp)
                    .background(Color(argb), CircleShape)
                    .semantics {
                        role = Role.RadioButton
                        this.selected = chosen
                        contentDescription = state.text(names.first, names.second, names.third)
                    }
                    .clickable(enabled = !state.busy) { onSelect(argb) }
            )
        }
    }
}

/**
 * A draft text form. Nothing is saved until [onApply] runs with a valid style; the host then
 * commits one journal command (add or edit).
 */
@Composable
internal fun PhotoTextEditor(
    state: PhotoState,
    initial: PhotoTextStyle?,
    applyLabel: String,
    onApply: (PhotoTextStyle) -> Unit,
) {
    var text by rememberSaveable(initial) { mutableStateOf(initial?.text ?: "") }
    var size by
        rememberSaveable(initial) {
            mutableIntStateOf(
                initial?.sizePx ?: (minOf(state.width, state.height) / 8).coerceIn(16, 400)
            )
        }
    var argb by rememberSaveable(initial) { mutableIntStateOf(initial?.argb ?: 0xFFFFFFFF.toInt()) }
    var bold by rememberSaveable(initial) { mutableStateOf(initial?.bold ?: true) }
    val style = runCatching { PhotoTextStyle(text.trimEnd(), size, argb, bold) }.getOrNull()
    val error =
        when {
            text.isBlank() -> null
            text.length > PhotoLayers.MAX_TEXT_LENGTH ->
                state.text(
                    "Use at most ${PhotoLayers.MAX_TEXT_LENGTH} characters",
                    "استخدم ${PhotoLayers.MAX_TEXT_LENGTH} حرفًا كحد أقصى",
                    "最多 ${PhotoLayers.MAX_TEXT_LENGTH} 个字符",
                )
            style == null -> state.text("Remove control characters", "أزل أحرف التحكم", "请移除控制字符")
            else -> null
        }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HearthTextField(
            text,
            { text = it },
            state.text("Text", "النص", "文字"),
            Modifier.fillMaxWidth().hearthTag("photo.layer.text.field"),
            enabled = !state.busy,
            error = error,
            singleLine = false,
        )
        HearthRulerSlider(
            size.toFloat(),
            { size = it.roundToInt().coerceIn(4, 2048) },
            state.text("Size", "الحجم", "大小"),
            "$size px",
            Modifier.fillMaxWidth(),
            range = 8f..minOf(2048, maxOf(64, maxOf(state.width, state.height))).toFloat(),
            step = 1f,
            enabled = !state.busy,
        )
        PhotoSwatchRow(state, argb) { argb = it }
        HearthToggle(
            state.text("Bold", "عريض", "粗体"),
            bold,
            { bold = it },
            enabled = !state.busy,
        )
        HearthButton(
            applyLabel,
            { style?.let(onApply) },
            Modifier.fillMaxWidth().hearthTag("photo.layer.text.apply"),
            variant = HearthButtonVariant.Secondary,
            enabled = style != null && style != initial && !state.busy,
            compact = true,
        )
    }
}

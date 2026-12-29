package dev.hearth.feature.photo

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** Numeric alternative to dragging; supports keyboard, switch access and screen readers. */
@Composable
internal fun CropPositionControls(
    state: PhotoState,
    selection: CropSelection,
    onChange: (CropSelection) -> Unit,
    onValidityChange: (Boolean) -> Unit,
) {
    var expanded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val invalidFields = remember { mutableStateMapOf<Int, Boolean>() }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        val columns = cropFieldColumns(maxWidth.value, LocalDensity.current.fontScale)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthButton(
                state.text("Exact crop", "قص دقيق", "精确裁剪"),
                {
                    expanded = !expanded
                    if (!expanded) {
                        invalidFields.clear()
                        onValidityChange(true)
                    }
                },
                compact = true,
                variant = HearthButtonVariant.Quiet,
                icon = HearthIconName.Range,
                enabled = !state.busy,
            )
            if (expanded) {
                val pixel = selection.toEdit(state.width, state.height)
                val values =
                    listOf(
                        Triple("X", pixel.x, 0..(state.width - pixel.width)),
                        Triple("Y", pixel.y, 0..(state.height - pixel.height)),
                        Triple("W", pixel.width, 1..(state.width - pixel.x)),
                        Triple("H", pixel.height, 1..(state.height - pixel.y)),
                    )
                values.withIndex().chunked(columns).forEach { row ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        row.forEach { (index, pair) ->
                            val (name, value, range) = pair
                            HearthIntegerField(
                                value = value,
                                range = range,
                                label = name,
                                onValidValue = { number ->
                                    onChange(
                                        CropSelection.fromPixels(
                                            state.width,
                                            state.height,
                                            if (index == 0) number else pixel.x,
                                            if (index == 1) number else pixel.y,
                                            if (index == 2) number else pixel.width,
                                            if (index == 3) number else pixel.height,
                                        )
                                    )
                                },
                                modifier = Modifier.weight(1f),
                                unit = "px",
                                invalidMessage =
                                    state.text(
                                        "Enter a whole number",
                                        "أدخل عددًا صحيحًا",
                                        "请输入整数",
                                    ),
                                rangeMessage =
                                    state.text(
                                        "Use ${range.first}–${range.last} px",
                                        "استخدم ${range.first}–${range.last} بكسل",
                                        "范围：${range.first}–${range.last} 像素",
                                    ),
                                onInputValidityChange = { valid ->
                                    invalidFields[index] = !valid
                                    onValidityChange(invalidFields.values.none { it })
                                },
                                enabled = !state.busy,
                            )
                        }
                    }
                }
            }
        }
    }
}

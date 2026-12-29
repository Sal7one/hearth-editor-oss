package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthType
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private val textStyleBooleans = setOf("fauxBold", "fauxItalic", "underline", "strikethrough")
private val textExtraOptionalKeys = setOf("font", "direction", "tracking", "leading", "caps", "fontStyle", "weight", "italic")
private val textStyleKeys = textStyleBooleans + "color" + textExtraOptionalKeys
private val textStyleColors = listOf("#000000", "#ffffff", "#ff3333", "#ffbc42", "#52c97f", "#4e8cff", "#d55fbc")

/** Strip only validated style keys before the existing point-text geometry parser runs. */
internal fun photoTextStyleBase(params: JsonObject, width: Int, height: Int): JsonObject? {
    for (key in textStyleBooleans) {
        if (key in params && (params[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == null) return null
    }
    params["color"]?.let {
        val value = (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null
        if (!value.matches(Regex("#[0-9a-fA-F]{6}"))) return null
    }
    val base = JsonObject(params.filterKeys { it !in textStyleKeys })
    if (photoTextCreateValues(base, width, height) == null) return null
    return base
}

/** A valid styled empty text remains an unsaved no-op, including unmodified peer settings. */
fun photoStyledTextIsEmpty(params: JsonObject, width: Int, height: Int): Boolean =
    photoTextStyleBase(params, width, height)?.let { photoTypeCreateIsEmpty(it, width, height) } == true

internal fun photoStyledTextValues(params: JsonObject, width: Int, height: Int): PhotoTextCreate? =
    photoTextStyleBase(params, width, height)?.let { photoTextCreateValues(it, width, height) }

/** Geometry/text edits must retain style on the same pending creation command. */
internal fun photoStyledTextUpdate(
    params: JsonObject, width: Int, height: Int, text: String? = null, x: Int? = null,
    y: Int? = null, size: Double? = null, align: String? = null,
): JsonObject? {
    val base = photoTextStyleBase(params, width, height) ?: return null
    val updated = photoTextCreateUpdate(base, width, height, text, x, y, size, align) ?: return null
    return buildJsonObject {
        updated.forEach { (name, value) -> put(name, value) }
        params.filterKeys { it in textStyleKeys }.forEach { (name, value) -> put(name, value) }
    }
}

/** Materialize displayed point-text defaults and retain every supported style override. */
internal fun photoTextStyleUpdate(params: JsonObject, width: Int, height: Int, key: String, value: JsonElement?): JsonObject? {
    val base = photoTextStyleBase(params, width, height) ?: return null
    if (key !in textStyleKeys) return null
    val materialized = photoTextCreateUpdate(base, width, height) ?: return null
    val next = buildJsonObject {
        materialized.forEach { (name, old) -> put(name, old) }
        params.filterKeys { it in textStyleKeys && it != key }.forEach { (name, old) -> put(name, old) }
        if (value != null) put(key, value)
    }
    return next.takeIf { photoTextStyleBase(it, width, height) != null }
}

/** Style is attached to the same replaceable type.create draft, never a second layer. */
@Composable
internal fun PhotoCraftTextStyle(
    state: CraftWorkspaceState,
    params: JsonObject,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
    currentAlign: String? = null,
    onAlign: ((String) -> Unit)? = null,
    onCenter: (() -> Unit)? = null,
) {
    val simple = photoTextStyleBase(params, state.width, state.height) != null
    val editable = enabled && photoTextCreateCanStage(state) && simple
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!simple) {
            Text(state.text("Review advanced type settings in Exact parameters.", "راجع إعدادات النص المتقدمة في المعاملات الدقيقة.", "请在精确参数中检查高级文字设置。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun set(key: String, value: JsonElement?) {
            photoTextStyleUpdate(params, state.width, state.height, key, value)?.let { onAction(CraftAction.Parameters("type.create", it.toString())) }
        }
        val currentColor = (params["color"] as? JsonPrimitive)?.content
        PhotoColorSwatchRow(currentColor, editable) { color -> set("color", JsonPrimitive(color)) }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(
                "fauxBold" to "B",
                "fauxItalic" to "I",
                "underline" to "U",
                "strikethrough" to "S",
            ).forEach { (key, shortLabel) ->
                val active = (params[key] as? JsonPrimitive)?.booleanOrNull == true
                HearthChoiceChip(
                    shortLabel,
                    active,
                    { set(key, JsonPrimitive(!active)) },
                    enabled = editable,
                )
            }
            if (currentAlign != null && onAlign != null) {
                listOf(
                    "left" to state.text("Left", "يسار", "左"),
                    "center" to state.text("Center", "وسط", "居中"),
                    "right" to state.text("Right", "يمين", "右"),
                ).forEach { (value, label) ->
                    HearthChoiceChip(label, currentAlign == value, { onAlign(value) }, enabled = editable)
                }
            }
            if (onCenter != null) {
                HearthChoiceChip(
                    state.text("Recenter", "توسيط", "居中位置"),
                    false,
                    onCenter,
                    enabled = editable,
                )
            }
        }
    }
}

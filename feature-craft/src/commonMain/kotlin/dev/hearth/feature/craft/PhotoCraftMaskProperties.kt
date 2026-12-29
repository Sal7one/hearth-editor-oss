package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

const val PHOTO_MASK_EDIT = "layer.layerMask.edit"
data class PhotoCraftMaskPropertiesContext(val target: PhotoCraftLayerBlendTarget, val density: Float, val feather: Float)
data class PhotoCraftMaskPropertiesValues(val density: Float, val feather: Float)

/** Inspect the active enabled pixel mask; missing properties fail closed. */
fun photoCraftMaskPropertiesContext(snapshot: JsonObject): PhotoCraftMaskPropertiesContext? {
    if (photoCraftSelectionContext(snapshot) == null) return null
    val target = photoCraftLayerBlendTarget(snapshot)?.takeIf { it.kind == "Pixel" && !it.isGroup } ?: return null
    fun find(layers: JsonArray): List<JsonObject> = layers.flatMap { entry ->
        val layer = entry as? JsonObject ?: return@flatMap emptyList()
        val id = layer["id"] as? JsonPrimitive
        val same = if (id != null && !id.isString && id.content == target.layer.id) listOf(layer) else emptyList()
        same + ((layer["children"] as? JsonArray)?.let(::find) ?: emptyList())
    }
    val layer = (snapshot["layers"] as? JsonArray)?.let(::find)?.singleOrNull() ?: return null
    fun bool(obj: JsonObject, key: String) = (obj[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
    fun number(obj: JsonObject, key: String, max: Double) = (obj[key] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
        ?.takeIf { it.isFinite() && it in 0.0..max }?.toFloat()
    if (bool(layer, "hasMask") != true || bool(layer, "hearthAllLocked") != false) return null
    val mask = layer["hearthMaskProperties"] as? JsonObject ?: return null
    if (bool(mask, "enabled") != true) return null
    return PhotoCraftMaskPropertiesContext(target, number(mask, "density", 1.0) ?: return null, number(mask, "feather", 1000.0) ?: return null)
}

/** Values must be exactly targeted; density uses PhotoCraft's percent input. */
fun photoMaskPropertiesValues(context: PhotoCraftMaskPropertiesContext, params: JsonObject): PhotoCraftMaskPropertiesValues? {
    if (params.keys.any { it !in setOf("layer", "density", "feather") }) return null
    val id = context.target.layer.id
    val layer = params["layer"] as? JsonPrimitive ?: return null
    if (id.isEmpty() || id.any { it !in '0'..'9' } || (id.length > 1 && id.first() == '0') ||
        id.toULongOrNull() == null || layer.isString || layer.content != id) return null
    fun number(key: String, fallback: Float, max: Double): Float? {
        val value = params[key] ?: return fallback
        return (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in 0.0..max }?.toFloat()
    }
    return PhotoCraftMaskPropertiesValues(number("density", context.density * 100f, 100.0) ?: return null, number("feather", context.feather, 1000.0) ?: return null)
}

fun photoMaskPropertiesAreUnchanged(context: PhotoCraftMaskPropertiesContext, params: JsonObject): Boolean =
    photoMaskPropertiesValues(context, params)?.let { it.density == context.density * 100f && it.feather == context.feather } == true

internal fun photoMaskPropertiesParameters(context: PhotoCraftMaskPropertiesContext, values: PhotoCraftMaskPropertiesValues): JsonObject? {
    val layer = runCatching { Json.parseToJsonElement(context.target.layer.id) }.getOrNull() ?: return null
    return buildJsonObject {
        put("layer", layer)
        if (values.density != context.density * 100f) put("density", values.density)
        if (values.feather != context.feather) put("feather", values.feather)
    }
        .takeIf { photoMaskPropertiesValues(context, it) != null }
}

@Composable
internal fun PhotoCraftMaskProperties(state: CraftWorkspaceState, onAction: (CraftAction) -> Unit) {
    if (!state.photo) return
    val context = state.photoMaskPropertiesContext ?: return
    val tool = state.tools.firstOrNull { it.id == PHOTO_MASK_EDIT }
    val initial = PhotoCraftMaskPropertiesValues(context.density * 100f, context.feather)
    val raw = state.parameters[PHOTO_MASK_EDIT]
    val params = if (raw == null) photoMaskPropertiesParameters(context, initial) else parseCraftParameters(raw)
    val values = params?.let { photoMaskPropertiesValues(context, it) }
    val exclusive = state.draftCount == 0 && state.stagedTools.isEmpty() ||
        state.draftCount == 1 && state.stagedTools == setOf(PHOTO_MASK_EDIT)
    val enabled = !state.busy && exclusive && tool?.enabled == true && tool.previewable && values != null
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(state.text("Mask properties", "خصائص القناع", "蒙版属性"), style = HearthType.label, color = HearthColors.textPrimary)
        if (values == null) {
            Text(state.text("Mask settings are invalid; remove the draft and review again.", "إعدادات القناع غير صالحة؛ أزل المسودة وراجع مجدداً.", "蒙版设置无效，请移除草稿并重新检查。"), style = HearthType.caption, color = HearthColors.ember)
            HearthButton(state.text("Reset mask settings", "إعادة إعدادات القناع", "重置蒙版设置"), { onAction(CraftAction.RemoveDraft(PHOTO_MASK_EDIT)) }, enabled = !state.busy, variant = HearthButtonVariant.Quiet, compact = true)
            return@Column
        }
        fun update(next: PhotoCraftMaskPropertiesValues) = photoMaskPropertiesParameters(context, next)?.let { onAction(CraftAction.Parameters(PHOTO_MASK_EDIT, it.toString())) }
        HearthRulerSlider(values.density, { update(values.copy(density = it.roundToInt().toFloat())) }, state.text("Density", "الكثافة", "浓度"), "${values.density}%", range = 0f..100f, step = 1f, enabled = enabled)
        var full by remember(context.target.layer.id) { mutableStateOf(false) }
        val wide = full || values.feather > 30f
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthChoiceChip(state.text("Fine feather", "تمويه دقيق", "精细羽化"), !wide, { full = false }, enabled = enabled && values.feather <= 30f)
            HearthChoiceChip(state.text("Full range", "النطاق الكامل", "完整范围"), wide, { full = true }, enabled = enabled)
        }
        HearthRulerSlider(values.feather, { update(values.copy(feather = (it * 10f).roundToInt() / 10f)) }, state.text("Feather", "التمويه", "羽化"), "${values.feather} px", range = 0f..(if (wide) 1000f else 30f), step = 0.1f, enabled = enabled)
        HearthButton(state.text("Restore saved mask settings", "استعادة إعدادات القناع المحفوظة", "恢复已保存的蒙版设置"), { update(initial) }, enabled = enabled && params?.let { !photoMaskPropertiesAreUnchanged(context, it) } == true, variant = HearthButtonVariant.Quiet, compact = true)
        Text(state.text("Mask pixels remain intact. Preview updates as you adjust; Apply saves and Cancel restores.", "تبقى بكسلات القناع كما هي. تتحدث المعاينة أثناء الضبط، ويحفظ التطبيق وتستعيد الإلغاء.", "蒙版像素保持不变。调整时更新预览；应用保存，取消恢复。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}

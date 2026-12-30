package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlinx.serialization.json.*

private const val NEW_FILTER = "layer.newFilterLayer."
private const val NEW_ADJUSTMENT = "layer.newAdjustmentLayer."
private const val SET_FILTER = "layer.setFilterLayer"
private const val SET_ADJUSTMENT = "layer.setAdjustment"
private const val REPLACE_ADJUSTMENT = "layer.replaceAdjustment"

internal val photoEditLayerCommands = setOf(SET_FILTER, SET_ADJUSTMENT, REPLACE_ADJUSTMENT)

internal fun photoLiveLayerCommand(id: String) =
    id.startsWith(NEW_FILTER) || id.startsWith(NEW_ADJUSTMENT) || id in photoEditLayerCommands

internal fun List<CraftLayer>.activePhotoLayer(): CraftLayer? =
    firstOrNull { it.active } ?: singleOrNull { it.selected }

// PhotoCraft accepts a full nested replacement for a filter, but top-level fields for an
// adjustment. Keep the layer ID explicit and preserve fields outside the current controls.
internal data class PhotoLiveLayerSpec(
    val command: String,
    val source: CraftTool,
    val layerId: Long?,
    val initial: JsonObject,
    val fields: List<CraftParameter>,
) {
    fun values(payload: JsonObject): JsonObject? =
        if (command == SET_FILTER) payload["params"] as? JsonObject else payload

    fun encode(values: JsonObject): JsonObject = buildJsonObject {
        if (command == SET_FILTER) put("params", values) else values.forEach { (key, value) -> put(key, value) }
        if (layerId != null) put("layer", layerId)
    }

    fun initialPayload() = encode(initial)

    fun issues(payload: JsonObject): List<String> {
        if (layerId != null && payload["layer"] != JsonPrimitive(layerId))
            return listOf("Choose the active layer again")
        val values = values(payload) ?: return listOf("Filter settings must be a JSON object")
        if (command == REPLACE_ADJUSTMENT && "kind" !in values) return listOf("Choose an adjustment")
        return validateCraftParameters(values, fields)
    }
}

// RAW Develop retains these controls in its model, but 0.25 does not render them.
// Keep them intact when editing existing layers. Curves and other arrays remain in Exact parameters.
private val rawDevelopScalarKeys = setOf(
    "temperature", "tint", "exposure", "contrast", "vibrance", "saturation",
    "gradeBlending", "gradeBalance", "shadowTint", "grainAmount", "grainSize", "grainRoughness",
    "vignetteAmount", "vignetteMidpoint", "vignetteRoundness", "vignetteFeather", "vignetteHighlights", "vignetteStyle",
)

internal fun photoLiveLayerSpec(tool: CraftTool, tools: List<CraftTool>, layer: CraftLayer?): PhotoLiveLayerSpec? {
    val command = tool.id
    if (!photoLiveLayerCommand(command)) return null
    val target = if (command in photoEditLayerCommands) layer?.id?.toLongOrNull()?.takeIf { it >= 0 } ?: return null else null
    val source = when (command) {
        SET_FILTER -> {
            val filter = layer?.filterId?.removePrefix("filter.") ?: return null
            tools.firstOrNull { it.id == NEW_FILTER + filter } ?: return null
        }
        SET_ADJUSTMENT -> tools.firstOrNull { it.id == NEW_ADJUSTMENT + layer?.adjustmentId } ?: return null
        else -> tool
    }
    val initial = when (command) {
        SET_FILTER -> layer?.filterParams?.let(::parseCraftParameters) ?: return null
        SET_ADJUSTMENT -> layer?.adjustmentParams?.let(::parseCraftParameters) ?: return null
        REPLACE_ADJUSTMENT -> {
            if (layer?.adjustmentId == null) return null
            JsonObject(emptyMap())
        }
        else -> parseCraftParameters(craftDefaultParameters(source.parameters)) ?: return null
    }
    val fields = if (command == REPLACE_ADJUSTMENT) {
        val kinds = tools.filter { it.enabled && it.id.startsWith(NEW_ADJUSTMENT) }
            .map { it.id.removePrefix(NEW_ADJUSTMENT) }.filter { it != layer?.adjustmentId }.distinct()
        if (kinds.isEmpty()) return null
        listOf(CraftParameter("kind", "", kinds, null, CraftParameterKind.ENUM))
    } else craftParameters(source.parameters).filter { field ->
        field.key !in setOf("layer", "historyName", "eyedropper") &&
            (source.id != NEW_ADJUSTMENT + "rawDevelop" || field.key in rawDevelopScalarKeys)
    }.map { field ->
        if (field.key == "exposure") field.copy(integral = false) else field
    }
    return PhotoLiveLayerSpec(command, source, target, initial, fields)
}

@Composable
internal fun PhotoLiveLayerControls(
    state: CraftWorkspaceState,
    spec: PhotoLiveLayerSpec,
    payload: JsonObject,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val values = spec.values(payload) ?: return
    val editing = spec.layerId != null
    val layer = state.layers.activePhotoLayer()
    Text(
        when {
            spec.command == REPLACE_ADJUSTMENT ->
                state.text("Replace the adjustment and keep this layer’s mask and blend settings.",
                    "استبدل الضبط مع الحفاظ على القناع وإعدادات المزج.", "替换调整并保留图层蒙版和混合设置。")
            editing -> "${layer?.name.orEmpty()} · ${spec.source.title}"
            else -> state.text("Adds an editable layer above the current layer.",
                "تُضاف طبقة قابلة للتعديل فوق الطبقة الحالية.", "在当前图层上方添加可编辑图层。")
        },
        style = HearthType.caption, color = HearthColors.textSecondary,
    )
    if (!editing && spec.source.id.startsWith(NEW_ADJUSTMENT)) {
        CraftParameterField(
            CraftParameter("clipToPrevious", "", emptyList(), JsonPrimitive(false), CraftParameterKind.BOOL),
            values["clipToPrevious"], enabled,
        ) { value -> onAction(CraftAction.Parameters(spec.command, updateCraftParameter(payload.toString(), "clipToPrevious", value))) }
    }
    if (spec.fields.isEmpty()) {
        Text(state.text("This effect has no settings. Use layer opacity to blend it.",
            "ليس لهذا التأثير إعدادات. استخدم عتامة الطبقة للمزج.", "此效果没有参数，可调整图层不透明度进行混合。"),
            style = HearthType.caption, color = HearthColors.textSecondary)
    }
    spec.fields.forEach { field ->
        CraftParameterField(field, values[field.key] ?: field.default, enabled) { value ->
            val next = values.toMutableMap()
            if (value == null) next.remove(field.key) else next[field.key] = value
            onAction(CraftAction.Parameters(spec.command, spec.encode(JsonObject(next)).toString()))
        }
    }
}

@Composable
internal fun PhotoLiveLayerActions(state: CraftWorkspaceState, tools: List<CraftTool>, onAction: (CraftAction) -> Unit) {
    val active = state.layers.activePhotoLayer()
    val editable = remember(active, tools) {
        tools.filter {
            it.enabled && it.id in photoEditLayerCommands &&
                photoLiveLayerSpec(it, tools, active)?.fields?.isNotEmpty() == true
        }
    }
    val filters = remember(tools) { tools.filter { it.id.startsWith(NEW_FILTER) } }
    val adjustments = remember(tools) { tools.filter { it.id.startsWith(NEW_ADJUSTMENT) } }
    if (filters.isEmpty() && adjustments.isEmpty() && editable.isEmpty()) return
    var show by rememberSaveable(state.projectId) { mutableStateOf<String?>(null) }
    val enabled = !state.busy && state.draftCount == 0
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        editable.forEach { tool ->
            val label = when (tool.id) {
                SET_FILTER -> state.text("Edit filter", "تعديل المرشح", "编辑滤镜")
                SET_ADJUSTMENT -> state.text("Edit adjustment", "تعديل الضبط", "编辑调整")
                else -> state.text("Replace adjustment", "استبدال الضبط", "替换调整")
            }
            HearthChoiceChip(label, false, { onAction(CraftAction.SelectTool(tool.id)) }, enabled = enabled)
        }
        if (filters.isNotEmpty()) {
            HearthChoiceChip(
                state.text("+ Filter layer", "+ طبقة مرشح", "+ 滤镜图层"), false, { show = NEW_FILTER },
                Modifier.hearthTag("craft.layers.new_filter"), enabled = enabled && filters.any { it.enabled },
            )
        }
        if (adjustments.isNotEmpty()) {
            HearthChoiceChip(
                state.text("+ Adjustment layer", "+ طبقة ضبط", "+ 调整图层"), false, { show = NEW_ADJUSTMENT },
                Modifier.hearthTag("craft.layers.new_adjustment"), enabled = enabled && adjustments.any { it.enabled },
            )
        }
    }
    if (show != null) {
        CraftToolPicker(state, if (show == NEW_FILTER) filters else adjustments, { show = null }) { id ->
            show = null
            onAction(CraftAction.SelectTool(id))
        }
    }
}

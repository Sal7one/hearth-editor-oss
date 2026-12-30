package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlinx.serialization.json.*

internal fun photoCommandIssues(id: String, params: JsonObject, hints: List<CraftParameter>): List<String> {
    val issues = validateCraftParameters(params, hints)
    if (issues.isNotEmpty()) return issues
    fun number(key: String) = (params[key] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
    return when (id) {
        "layer.setPosition" -> if (listOf("x", "y").any {
            (params[it] as? JsonPrimitive)?.takeUnless { v -> v.isString }?.intOrNull == null
        }) listOf("Enter both X and Y in whole pixels") else emptyList()
        "shape.roundCorners" -> if (number("radius") == null) listOf("Choose a corner radius") else emptyList()
        "type.dynamicText.set" -> if (number("wordSpacing") == null && number("lineSpacing") == null)
            listOf("Set word or line spacing") else emptyList()
        "paint.adjustmentBrush.addLayer" -> if ((params["kind"] as? JsonPrimitive)?.contentOrNull.isNullOrBlank())
            listOf("Choose an adjustment") else emptyList()
        "paint.outlineFill" -> if (params["path"] !is JsonObject && ((params["points"] as? JsonArray)?.size ?: 0) < 3)
            listOf("Add at least three points or a path") else emptyList()
        else -> emptyList()
    }
}

internal fun photoLayerPosition(anchor: String, width: Int, height: Int) = buildJsonObject {
    put("anchor", anchor)
    put("x", when {
        anchor.endsWith("Left", true) -> 0
        anchor.endsWith("Right", true) -> width
        else -> width / 2
    })
    put("y", when {
        anchor.startsWith("top") -> 0
        anchor.startsWith("bottom") -> height
        else -> height / 2
    })
}

@Composable
internal fun PhotoLayerPositionControls(
    state: CraftWorkspaceState,
    params: JsonObject,
    hints: List<CraftParameter>,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    fun update(raw: String) = onAction(CraftAction.Parameters("layer.setPosition", raw))
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(
            "center" to state.text("Center on canvas", "توسيط على اللوحة", "画布居中"),
            "topLeft" to state.text("Top left", "أعلى اليسار", "左上"),
            "topRight" to state.text("Top right", "أعلى اليمين", "右上"),
            "bottomLeft" to state.text("Bottom left", "أسفل اليسار", "左下"),
            "bottomRight" to state.text("Bottom right", "أسفل اليمين", "右下"),
        ).forEach { (anchor, label) ->
            val placement = photoLayerPosition(anchor, state.width, state.height)
            HearthChoiceChip(label, params == placement, { update(placement.toString()) }, enabled = enabled)
        }
    }
    hints.filter { it.key in setOf("anchor", "x", "y") }.forEach { field ->
        CraftParameterField(field, params[field.key] ?: field.default, enabled) { value ->
            // Always submit a complete pair, including when X or Y is changed first.
            val base = JsonObject(photoLayerPosition("center", state.width, state.height) + params)
            if (value != null) update(updateCraftParameter(base.toString(), field.key, value))
        }
    }
}

@Composable
internal fun PhotoDynamicTypeActions(state: CraftWorkspaceState, onAction: (CraftAction) -> Unit) {
    val tools = remember(state.tools) { state.tools.filter { it.enabled && it.previewable && it.id.startsWith("type.") } }
    val commands = listOf(
        "type.dynamicText.block" to state.text("Dynamic block", "نص ديناميكي", "动态文本块"),
        "type.dynamicText.off" to state.text("Turn off dynamic text", "إيقاف النص الديناميكي", "关闭动态文本"),
        "type.togglePointParagraph" to state.text("Point ↔ paragraph", "تبديل النص والفقرة", "点文本与段落转换"),
        "type.resetCharacter" to state.text("Reset character", "إعادة ضبط الحروف", "重置字符"),
        "type.resetParagraph" to state.text("Reset paragraph", "إعادة ضبط الفقرة", "重置段落"),
    ).filter { (id, _) -> tools.any { it.id == id } }
    val spacing = tools.firstOrNull { it.id == "type.dynamicText.set" }
    val openType = tools.filter { it.id.startsWith("type.openType.") }
    if (commands.isEmpty() && spacing == null && openType.isEmpty()) return
    var options by rememberSaveable(state.activeTypeInfo?.layerId) { mutableStateOf(false) }
    val canStage = !state.busy && state.draftCount == 0
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        commands.forEach { (id, title) ->
            val staged = id in state.stagedTools
            HearthChoiceChip(title, staged, {
                if (staged) onAction(CraftAction.RemoveDraft(id))
                else onAction(CraftAction.Parameters(id, "{}"))
            }, enabled = canStage || (staged && !state.busy))
        }
        if (openType.isNotEmpty()) HearthChoiceChip("OpenType", options, { options = !options })
    }
    if (spacing != null) {
        val staged = spacing.id in state.stagedTools
        val values = if (staged) state.parameters[spacing.id]?.let(::parseCraftParameters) else null
        val fields = remember(spacing) { craftParameters(spacing.parameters).filter { it.key in setOf("wordSpacing", "lineSpacing") } }
        fields.forEach { field ->
            val initial = if (field.key == "wordSpacing") 100 else 25
            CraftParameterField(field.copy(unit = "%"), values?.get(field.key) ?: JsonPrimitive(initial),
                canStage || (staged && !state.busy)) { value ->
                if (value != null) onAction(CraftAction.Parameters(spacing.id, updateCraftParameter(values?.toString() ?: "{}", field.key, value)))
            }
        }
    }
    if (options) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            openType.forEach { tool ->
                val staged = tool.id in state.stagedTools
                HearthChoiceChip(tool.title, staged, {
                    if (staged) onAction(CraftAction.RemoveDraft(tool.id))
                    else onAction(CraftAction.Parameters(tool.id, "{}"))
                }, enabled = canStage || (staged && !state.busy))
            }
        }
    }
}

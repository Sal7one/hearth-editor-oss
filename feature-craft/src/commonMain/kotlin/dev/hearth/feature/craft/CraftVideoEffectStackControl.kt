package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlin.math.round
import kotlinx.serialization.json.*

@Composable
internal fun CraftVideoEffectStackControl(
    state: CraftWorkspaceState,
    context: CraftVideoEffectStackContext?,
    onAction: (CraftAction) -> Unit,
) {
    if (context == null) {
        Text(state.text("Select one enabled, unlocked video clip.", "اختر مقطع فيديو مفعلاً وغير مقفل.", "请选择一个已启用且未锁定的视频剪辑。"),
            style = HearthType.caption, color = HearthColors.textSecondary)
        return
    }
    // Keep native indices even when the same effect appears more than once or follows an intrinsic.
    val rows = remember(context) {
        context.effects.mapIndexedNotNull { index, item ->
            val row = item as? JsonObject ?: return@mapIndexedNotNull null
            val id = (row["effect"] as? JsonPrimitive)?.content ?: return@mapIndexedNotNull null
            val enabled = (row["enabled"] as? JsonPrimitive)?.booleanOrNull ?: return@mapIndexedNotNull null
            if (id in craftRemovableVideoEffects) StackRow(index, id, enabled) else null
        }
    }
    if (rows.isEmpty()) {
        Text(state.text("No editable effects on this clip. Add a look from Effects.",
            "لا توجد مؤثرات قابلة للتعديل. أضف مؤثرًا من تبويب المؤثرات.", "此剪辑没有可编辑的效果，请先在效果页添加。"),
            style = HearthType.caption, color = HearthColors.textSecondary)
        return
    }
    LaunchedEffect(state.projectId) { if (state.videoEffects.isEmpty()) onAction(CraftAction.LoadVideoEffects) }
    val command = state.stagedTools.singleOrNull()?.takeIf {
        it in craftVideoEffectStackCommands || (it == CRAFT_VIDEO_STACK_PARAMETER &&
            state.videoParameterDrafts.isEmpty() && state.videoGradeDraft == null && state.videoCropDraft == null)
    }
    val params = command?.let { state.parameters[it] }?.let(::parseCraftParameters)
    val staged = if (command != null && params != null)
        craftVideoStackCommandIndex(command, context, params, state.videoEffects) else null
    val idle = state.draftCount == 0 && state.stagedTools.isEmpty()
    val ownDraft = state.draftCount == 1 && staged != null
    var picked by remember(state.projectId, state.activeVideoSequenceId, context.clipId) { mutableIntStateOf(-1) }
    val row = rows.firstOrNull { it.index == (staged ?: picked) } ?: rows.first()
    val ready = !state.busy && !state.playing && state.timelineSeekReady &&
        craftVideoEffectRemoveValid(context, state.revision, state.clips, state.time, row.index)
    val orderReady = idle && ready && !state.previewBusy && !state.exportActive && !state.gainAuditionActive
    // Up/down only move the chips until Review. A long move still makes just one editable copy.
    var destination by remember(state.projectId, state.activeVideoSequenceId, context, state.time, row.index, orderReady) {
        mutableIntStateOf(row.index)
    }
    val proposal = if (destination != row.index && context == state.videoEffectStackContext)
        craftVideoEffectReorder(state, row.index, destination) else null
    val display = remember(rows, proposal) {
        if (proposal == null) rows else rows.sortedBy { proposal.displayIndex(it.index) }
    }
    val strip = rememberLazyListState()
    LaunchedEffect(proposal, row.index) {
        val position = display.indexOfFirst { it.index == row.index }
        val layout = strip.layoutInfo
        val item = layout.visibleItemsInfo.firstOrNull { it.index == position }
        if (item == null || item.offset < layout.viewportStartOffset || item.offset + item.size > layout.viewportEndOffset)
            strip.animateScrollToItem(position)
    }
    fun available(id: String) = ready && state.tools.singleOrNull { it.id == id }?.let { it.enabled && it.previewable } == true
    fun stage(id: String) {
        craftVideoEffectRemoveParameters(context.clipId, row.index)?.let { onAction(CraftAction.Parameters(id, it)) }
    }
    val axes = remember(context, row.index, state.videoEffects) {
        craftVideoEffectAxes(context, row.index, state.videoEffects)
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(state.text("Effect stack", "قائمة المؤثرات", "效果堆栈") + " · " + context.track,
            style = HearthType.title, color = HearthColors.textPrimary)
        LazyRow(Modifier.fillMaxWidth(), state = strip, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(display, key = { _, item -> item.index }) { position, item ->
                val name = state.videoEffects.firstOrNull { it.id == item.id }?.name ?: item.id.replace('_', ' ')
                val off = if (item.enabled) "" else state.text(" · Off", " · معطل", " · 已停用")
                HearthChoiceChip("${position + 1}. $name$off", row.index == item.index, { picked = item.index },
                    Modifier.hearthTag("craft.stack.item.${item.index}"), enabled = idle && proposal == null)
            }
        }
        if (idle && context == state.videoEffectStackContext) {
            when {
                rows.size == 1 -> Text(state.text("Add another effect to change the order.",
                    "أضف مؤثرًا آخر لتغيير الترتيب.", "再添加一个效果即可调整顺序。"),
                    style = HearthType.caption, color = HearthColors.textSecondary)
                rows.none { it.index == row.index - 1 || it.index == row.index + 1 } ->
                    Text(state.text("Fixed effects block this move.",
                        "لا يمكن تجاوز المؤثرات الثابتة.", "无法跨过固定效果。"),
                        style = HearthType.caption, color = HearthColors.textSecondary)
                else -> EffectOrderControl(state, rows, row.index, proposal, { destination = it }, onAction)
            }
            if (proposal != null) return@Column
        }
        if (axes.isNotEmpty() && (idle || (ownDraft && command == CRAFT_VIDEO_STACK_PARAMETER))) {
            key(context.clipId, row.index, row.id) {
                EffectRuler(axes, if (ownDraft) params else null, available(CRAFT_VIDEO_STACK_PARAMETER)) { axis, value ->
                    if (value == axis.saved) {
                        if (ownDraft) onAction(CraftAction.RemoveDraft(CRAFT_VIDEO_STACK_PARAMETER))
                    } else {
                        val edit = craftVideoEffectAdjustment(context.clipId.toLong(), row.index, axis.range.id, value)
                        onAction(CraftAction.Parameters(CRAFT_VIDEO_STACK_PARAMETER, edit.toString()))
                    }
                }
            }
        }
        if (ownDraft && command != null) {
            val text = when (command) {
                CRAFT_VIDEO_REMOVE_EFFECT -> state.text("Previewing removal", "معاينة الإزالة", "预览移除")
                CRAFT_VIDEO_RESET_EFFECT -> state.text("Previewing defaults", "معاينة الإعدادات الأصلية", "预览默认设置")
                CRAFT_VIDEO_TOGGLE_EFFECT -> if (row.enabled) state.text("Previewing off", "معاينة التعطيل", "预览停用")
                    else state.text("Previewing on", "معاينة التفعيل", "预览启用")
                else -> state.text("Previewing adjustment", "معاينة التعديل", "预览调整")
            }
            Text(text, style = HearthType.caption, color = HearthColors.ember)
            HearthButton(state.text("Keep saved effect", "الإبقاء على المؤثر المحفوظ", "保留已保存效果"),
                { onAction(CraftAction.RemoveDraft(command)) }, Modifier.hearthTag("craft.stack.discard"),
                enabled = !state.busy, variant = HearthButtonVariant.Quiet, compact = true)
        } else if (idle) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HearthButton(if (row.enabled) state.text("Disable", "تعطيل", "停用") else state.text("Enable", "تفعيل", "启用"),
                    { stage(CRAFT_VIDEO_TOGGLE_EFFECT) }, Modifier.hearthTag("craft.stack.toggle"),
                    enabled = available(CRAFT_VIDEO_TOGGLE_EFFECT), variant = HearthButtonVariant.Secondary, compact = true)
                if (craftVideoEffectResetValid(context, state.revision, state.clips, state.time, row.index)) {
                    HearthButton(state.text("Reset", "إعادة الضبط", "重置"),
                        { stage(CRAFT_VIDEO_RESET_EFFECT) }, Modifier.hearthTag("craft.stack.reset"),
                        enabled = available(CRAFT_VIDEO_RESET_EFFECT), variant = HearthButtonVariant.Quiet, compact = true)
                }
                HearthButton(state.text("Remove", "إزالة", "移除"),
                    { stage(CRAFT_VIDEO_REMOVE_EFFECT) }, Modifier.hearthTag("craft.stack.remove"),
                    enabled = available(CRAFT_VIDEO_REMOVE_EFFECT), variant = HearthButtonVariant.Quiet, compact = true)
            }
        } else {
            Text(state.text("Apply or cancel the current preview first.",
                "طبّق المعاينة الحالية أو ألغها أولًا.", "请先应用或取消当前预览。"),
                style = HearthType.caption, color = HearthColors.textSecondary)
        }
    }
}

private data class StackRow(val index: Int, val id: String, val enabled: Boolean)

@Composable
private fun EffectOrderControl(
    state: CraftWorkspaceState,
    rows: List<StackRow>,
    source: Int,
    proposal: CraftVideoEffectReorder?,
    move: (Int) -> Unit,
    onAction: (CraftAction) -> Unit,
) {
    val position = proposal?.to ?: source
    fun allowed(to: Int) = to == source || craftVideoEffectReorder(state, source, to) != null
    val up = allowed(position - 1)
    val down = allowed(position + 1)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        HearthButton(state.text("Move up", "نقل لأعلى", "上移"), { move(position - 1) },
            Modifier.weight(1f).hearthTag("craft.stack.up"), icon = HearthIconName.NudgeUp,
            enabled = up, variant = HearthButtonVariant.Secondary, compact = true)
        HearthButton(state.text("Move down", "نقل لأسفل", "下移"), { move(position + 1) },
            Modifier.weight(1f).hearthTag("craft.stack.down"), icon = HearthIconName.NudgeDown,
            enabled = down, variant = HearthButtonVariant.Secondary, compact = true)
    }
    if (proposal != null) {
        // Number only visible effects, just as inspect_project does for chat.
        val from = rows.indexOfFirst { it.index == source } + 1
        val to = rows.indexOfFirst { it.index == position } + 1
        Text(state.text(
            "Position $from to $to. Review before saving an editable copy.",
            "من الموضع $from إلى $to. راجع الترتيب قبل حفظ نسخة قابلة للتعديل.",
            "从第 $from 位移至第 $to 位。请先检查顺序，再保存可编辑副本。",
        ), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = HearthType.caption, color = HearthColors.ember)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            HearthButton(state.text("Cancel", "إلغاء", "取消"), { move(source) },
                Modifier.hearthTag("craft.stack.cancel_order"), variant = HearthButtonVariant.Quiet, compact = true)
            HearthButton(state.text("Review order", "مراجعة الترتيب", "检查顺序"), { onAction(proposal) },
                Modifier.weight(1f).hearthTag("craft.stack.review_order"), compact = true)
        }
    }
}

@Composable
private fun EffectRuler(
    axes: List<CraftVideoEffectAxis>, draft: JsonObject?, enabled: Boolean,
    change: (CraftVideoEffectAxis, Double) -> Unit,
) {
    var selected by remember { mutableStateOf(axes.first().range.id) }
    val active = (draft?.get("param") as? JsonPrimitive)?.content ?: selected
    val axis = axes.firstOrNull { it.range.id == active } ?: axes.first()
    val spec = axis.range
    if (axes.size > 1) {
        LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(axes, key = { it.range.id }) { option ->
                val entry = option.range
                HearthChoiceChip(entry.label, entry.id == spec.id, { selected = entry.id },
                    Modifier.hearthTag(hearthSafeTag("craft.stack.parameter", entry.id)), enabled = draft == null)
            }
        }
    }
    val value = (draft?.get("value") as? JsonPrimitive)?.doubleOrNull ?: axis.saved
    val divisor = when {
        spec.max - spec.min <= 2 -> 100.0
        spec.max - spec.min <= 20 -> 10.0
        else -> 1.0
    }
    key(spec.id) {
        HearthRulerSlider(value.toFloat(), { raw ->
            if (raw.isFinite()) change(axis, (round(raw * divisor) / divisor).coerceIn(spec.min, spec.max))
        }, spec.label, value.toString().removeSuffix(".0") + spec.unit, Modifier.hearthTag("craft.stack.value"),
            range = spec.min.toFloat()..spec.max.toFloat(), step = (1.0 / divisor).toFloat(), enabled = enabled)
    }
}

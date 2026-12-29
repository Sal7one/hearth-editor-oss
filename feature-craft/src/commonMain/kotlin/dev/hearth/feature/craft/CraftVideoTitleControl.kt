package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlin.math.roundToInt

private enum class TitleTab(val en: String, val ar: String, val zh: String) {
    LAYOUT("Presets", "قوالب", "预设"),
    STYLE("Style", "النمط", "样式"),
    TIMING("Timing", "التوقيت", "时长"),
    POSITION("Position", "الموضع", "位置"),
}

private val titleSaver = listSaver<CraftVideoTitleDraft, Any>(
    save = { listOf(it.text, it.frames, it.x, it.y, it.size, it.boxWidth ?: 0, it.boxHeight ?: 0,
        it.vertical, it.style.name, it.color.name, it.background) },
    restore = {
        CraftVideoTitleDraft(it[0] as String, it[1] as Int, it[2] as Int, it[3] as Int, it[4] as Int,
            (it[5] as Int).takeIf { value -> value > 0 }, (it[6] as Int).takeIf { value -> value > 0 },
            it[7] as Boolean, CraftVideoTitleStyle.valueOf(it[8] as String), CraftVideoTitleColor.valueOf(it[9] as String),
            it[10] as Boolean)
    },
)

@Composable
private fun TitleRow(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(5.dp), content = content)
}

/** Stage a single native graphics draft. Dragging on the monitor updates the same draft. */
@Composable
internal fun CraftVideoTitleControl(
    state: CraftWorkspaceState,
    context: CraftVideoTitleContext?,
    draft: CraftVideoTitleDraft?,
    compatible: Boolean,
    onDraft: (CraftVideoTitleDraft?) -> Unit,
) {
    val tool = state.tools.firstOrNull { it.id == CRAFT_VIDEO_TITLE_COMMAND }
    if (context == null || context.revision != state.revision || context.time != state.time ||
        tool?.enabled != true || !tool.previewable || !compatible) {
        Text(if (!compatible) state.text("Apply or cancel the current edit first.", "طبّق التعديل الحالي أو ألغِه أولًا.", "请先应用或取消当前编辑。")
            else state.text("Pause on a frame to add a title.", "توقّف عند إطار لإضافة عنوان.", "暂停在要添加标题的帧。"),
            style = HearthType.body, color = HearthColors.textSecondary)
        return
    }
    val enabled = !state.photo && !state.busy && !state.playing && state.timelineSeekReady
    val seq = context.sequenceId
    var tab by rememberSaveable(state.projectId, seq) { mutableStateOf(TitleTab.LAYOUT) }
    var edit by rememberSaveable(state.projectId, seq, stateSaver = titleSaver) {
        mutableStateOf(draft ?: context.initialTitle())
    }
    var hadDraft by rememberSaveable(state.projectId, seq) { mutableStateOf(draft != null) }
    LaunchedEffect(draft) {
        if (draft != null) edit = draft
        else if (hadDraft) edit = context.initialTitle()
        hadDraft = draft != null
    }
    val plan = craftVideoTitlePlan(context, state.revision, edit)
    fun change(next: CraftVideoTitleDraft) {
        if (!enabled || next.text.length > 2048) return
        edit = next
        val valid = craftVideoTitlePlan(context, state.revision, next) != null
        // Keep invalid input editable, but never leave an older title available for Apply.
        if (!valid) hadDraft = false
        if (valid || draft != null) onDraft(next.takeIf { valid })
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HearthTextField(
            edit.text, { change(edit.copy(text = it)) },
            state.text("Title text", "نص العنوان", "标题文字"),
            Modifier.fillMaxWidth().hearthTag("craft.title.text"), enabled = enabled, singleLine = false,
            error = if (edit.text.isNotBlank() && plan == null)
                state.text("Shorten the text or duration, or choose a free top track.",
                    "اختصر النص أو المدة أو اختر مساراً علوياً فارغاً.", "请缩短文字或时长，或选择空闲的顶部轨道。")
            else null,
        )
        TitleRow {
            TitleTab.entries.forEach { page ->
                HearthChoiceChip(state.text(page.en, page.ar, page.zh), tab == page, { tab = page },
                    Modifier.hearthTag("craft.title.${page.name.lowercase()}"))
            }
        }
        when (tab) {
            TitleTab.LAYOUT -> TitleRow {
                TitleLayout.entries.forEach { template ->
                    val preset = context.titleLayout(template, edit.text, edit.frames)
                    HearthChoiceChip(state.text(template.en, template.ar, template.zh), edit == preset, { change(preset) },
                        Modifier.hearthTag("craft.title.preset.${template.name.lowercase()}"), enabled = enabled)
                }
            }
            TitleTab.STYLE -> {
                HearthRulerSlider(edit.size.toFloat(), { raw ->
                    if (raw.isFinite()) change(edit.copy(size = raw.roundToInt().coerceIn(8, 256)))
                }, state.text("Size", "الحجم", "大小"), "${edit.size} px", range = 8f..256f, step = 1f, enabled = enabled)
                TitleRow {
                    CraftVideoTitleStyle.entries.forEach { style ->
                        val label = when (style) {
                            CraftVideoTitleStyle.REGULAR -> state.text("Regular", "عادي", "常规")
                            CraftVideoTitleStyle.MEDIUM -> state.text("Medium", "متوسط", "中等")
                            CraftVideoTitleStyle.SEMIBOLD -> state.text("SemiBold", "شبه عريض", "半粗")
                            CraftVideoTitleStyle.BOLD -> state.text("Bold", "عريض", "粗体")
                            CraftVideoTitleStyle.ITALIC -> state.text("Italic", "مائل", "斜体")
                        }
                        HearthChoiceChip(label, style == edit.style, { change(edit.copy(style = style)) }, enabled = enabled)
                    }
                }
                TitleRow {
                    HearthChoiceChip(state.text("Dark backing", "خلفية داكنة", "深色背景"), edit.background,
                        { change(edit.copy(background = !edit.background)) }, enabled = enabled)
                    CraftVideoTitleColor.entries.forEach { color ->
                        val label = when (color) {
                            CraftVideoTitleColor.WHITE -> state.text("White", "أبيض", "白色")
                            CraftVideoTitleColor.BLACK -> state.text("Black", "أسود", "黑色")
                            CraftVideoTitleColor.RED -> state.text("Red", "أحمر", "红色")
                            CraftVideoTitleColor.AMBER -> state.text("Amber", "كهرماني", "琥珀色")
                            CraftVideoTitleColor.BLUE -> state.text("Blue", "أزرق", "蓝色")
                        }
                        HearthChoiceChip(label, color == edit.color, { change(edit.copy(color = color)) }, enabled = enabled)
                    }
                }
            }
            TitleTab.TIMING -> {
                TitleRow {
                    context.remainingTitleFrames()?.let { frames ->
                        HearthChoiceChip(state.text("To V1 cut", "حتى نهاية V1", "至 V1 剪辑结束"), edit.frames == frames,
                            { change(edit.copy(frames = frames)) }, enabled = enabled)
                    }
                    for (seconds in listOf(1, 2, 3, 5, 10)) {
                        val count = context.titleFrames(seconds) ?: continue
                        HearthChoiceChip(state.text("${seconds}s", "$seconds ث", "$seconds 秒"), edit.frames == count,
                            { change(edit.copy(frames = count)) }, enabled = enabled)
                    }
                }
                HearthRulerSlider(edit.frames.toFloat(), { raw ->
                    if (raw.isFinite()) change(edit.copy(frames = raw.roundToInt().coerceIn(1, 300)))
                }, state.text("Frames", "الإطارات", "帧数"), edit.frames.toString(), range = 1f..300f, step = 1f, enabled = enabled)
            }
            TitleTab.POSITION -> TitlePosition(state, context, edit, enabled, ::change)
        }
        val span = plan?.let { "V${it.trackIndex + 1}  ·  ${timelineTime(it.start)} – ${timelineTime(it.end)}" }
        Text(span ?: state.text("Type to preview at the playhead.", "اكتب للمعاينة عند رأس التشغيل.", "输入文字以在播放头处预览。"),
            style = HearthType.caption, color = HearthColors.textSecondary)
        if (draft != null) HearthButton(state.text("Remove preview", "إزالة المعاينة", "移除预览"),
            { onDraft(null) }, variant = HearthButtonVariant.Quiet, enabled = enabled, compact = true)
    }
}

@Composable
private fun TitlePosition(
    state: CraftWorkspaceState, context: CraftVideoTitleContext, draft: CraftVideoTitleDraft,
    enabled: Boolean, change: (CraftVideoTitleDraft) -> Unit,
) {
    val w = context.width
    val h = context.height
    val bw = draft.boxWidth
    val bh = draft.boxHeight
    val maxX = w - (bw ?: 0)
    val maxY = h - (bh ?: 0)
    Text(state.text("Drag on the preview or adjust the position here.",
        "اسحب على المعاينة أو اضبط الموضع هنا.", "拖动预览中的标题，或在此调整位置。"),
        style = HearthType.caption, color = HearthColors.textSecondary)
    TitleRow {
        HearthChoiceChip(state.text("Center", "توسيط", "居中"), draft.x == maxX / 2 && draft.y == maxY / 2,
            { change(draft.copy(x = maxX / 2, y = maxY / 2)) }, enabled = enabled)
        HearthChoiceChip(state.text("Box", "مربع", "文本框"), bw != null, {
            val newW = (w * 7 / 8).coerceAtLeast(1)
            val newH = (h / 3).coerceAtLeast(1)
            change(draft.copy(x = minOf(draft.x, w - newW), y = minOf(draft.y, h - newH),
                boxWidth = newW, boxHeight = newH, vertical = false))
        }, enabled = enabled)
        HearthChoiceChip(state.text("Point", "نقطة", "点文本"), bw == null && !draft.vertical,
            { change(draft.copy(boxWidth = null, boxHeight = null, vertical = false)) }, enabled = enabled)
        HearthChoiceChip(state.text("Vertical", "عمودي", "竖排"), draft.vertical,
            { change(draft.copy(boxWidth = null, boxHeight = null, vertical = true)) }, enabled = enabled)
    }
    @Composable fun ruler(label: String, value: Int, min: Int, max: Int, set: (Int) -> Unit) {
        if (max <= min) return
        HearthRulerSlider(value.toFloat(), { raw ->
            if (raw.isFinite()) set(raw.roundToInt().coerceIn(min, max))
        }, label, "$value px", range = min.toFloat()..max.toFloat(), step = 1f, enabled = enabled)
    }
    ruler("X", draft.x, 0, maxX) { change(draft.copy(x = it)) }
    ruler("Y", draft.y, 0, maxY) { change(draft.copy(y = it)) }
    if (bw != null && bh != null) {
        ruler(state.text("Box width", "عرض المربع", "文本框宽度"), bw, 1, w) {
            change(draft.copy(boxWidth = it, x = minOf(draft.x, w - it)))
        }
        ruler(state.text("Box height", "ارتفاع المربع", "文本框高度"), bh, 1, h) {
            change(draft.copy(boxHeight = it, y = minOf(draft.y, h - it)))
        }
    }
}

package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlin.math.roundToInt

/** Keep useful groups one tap from the timeline, while the full searchable list stays authoritative. */
@Composable
internal fun CraftVideoCommandShortcuts(state: CraftWorkspaceState, pane: CraftDockItem, onTool: (String) -> Unit) {
    val tools = remember(state.tools, pane) {
        val ids = when (pane) {
            CraftDockItem.CLIP -> listOf("clip.setTimeInterpolation", "clip.sceneEditDetection", "clip.fieldOptions", "edit.label",
                "markers.add", "markers.addRange", "sequence.addTracks", "trim.applyDefaultTransition")
            CraftDockItem.EFFECTS -> listOf("masks.add", "masks.set", "masks.translate", "masks.track", "masks.remove",
                "lumetri.applyMatch", "lumetri.setSection", "sequence.colorSettings", "colors.addCustom")
            CraftDockItem.AUDIO -> listOf("effects.apply", "essentialSound.setType", "essentialSound.applyPreset", "essentialSound.autoMatch", "essentialSound.set",
                "essentialSound.generateDucking", "clipMixer.set", "clip.remix", "clip.remix.revert", "sequence.normalizeMixTrack")
            CraftDockItem.TEXT -> listOf("graphics.setText", "graphics.setCharStyle", "graphics.setRoll", "graphics.setResponsiveTime",
                "graphics.moveLayers", "graphics.newShape", "graphics.set", "graphics.newVerticalText")
            else -> emptyList()
        }
        ids.mapNotNull { id -> state.tools.firstOrNull { it.id == id && it.previewable && it.enabled } }
    }
    if (tools.isEmpty()) return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        tools.forEach { tool ->
            val label = if (tool.id == "effects.apply") state.text("Audio effects", "المؤثرات الصوتية", "音频效果")
                else tool.title.trimEnd('…')
            if (tool.id != "effects.apply" || audioEffectCommand.clip(state) != null)
                HearthChoiceChip(label, false, { onTool(tool.id) }, enabled = !state.busy && !state.exportActive)
        }
    }
}

@Composable
internal fun CraftVideoCommandControls(
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
    onClose: (() -> Unit)? = null,
) {
    val tool = state.tools.firstOrNull { it.id == state.selectedTool } ?: return
    val clip = state.clips.singleOrNull { it.selected }
    if (onClose != null) {
        Row(Modifier.fillMaxWidth()) {
            Text(tool.title, style = HearthType.title, color = HearthColors.textPrimary, modifier = Modifier.weight(1f))
            HearthIconButton(HearthIconName.Close, state.text("Close controls", "إغلاق التحكم", "关闭控件"), onClose)
        }
    }
    // These actions have their own snapshot and review paths. The generic form cannot safely stage them.
    when (tool.id) {
        CRAFT_VIDEO_TITLE_COMMAND -> CraftVideoTitleControl(state, state.videoTitleContext, state.videoTitleDraft,
            compatible = state.draftCount == 0 || (state.draftCount == 1 && state.videoTitleDraft != null),
            onDraft = { onAction(CraftAction.SetVideoTitle(it)) })
        CRAFT_VIDEO_FLIP_COMMAND -> if (clip?.track?.startsWith("A") == true) CraftVideoAudioEffects(state, onAction)
            else CraftVideoLookGallery(state, onAction)
        in craftVideoEffectStackCommands -> {
            LaunchedEffect(state.projectId) { onAction(CraftAction.LoadVideoEffects) }
            CraftVideoEffectStackControl(state, state.videoEffectStackContext, onAction)
        }
        CRAFT_CLIP_GAIN_COMMAND, CRAFT_AUDIO_FADE_COMMAND -> {
            if (clip == null || !clip.track.startsWith("A")) {
                Text(state.text("Select an audio clip.", "اختر مقطع صوت.", "请选择音频剪辑。"),
                    style = HearthType.caption, color = HearthColors.textSecondary)
            } else if (tool.id == CRAFT_AUDIO_FADE_COMMAND) {
                CraftAudioFadeInspector(state, clip, state.audioFadeContext, onAction)
            } else CraftVideoGainControls(state, clip, onAction)
        }
        CRAFT_VIDEO_CLEAR_COMMAND -> CraftVideoClearControl(state, state.videoMoveContext, onAction)
        CRAFT_REMOVE_VIDEO_TRANSITION, CRAFT_EDIT_VIDEO_TRANSITION -> CraftVideoTransitionRemovalControl(state, state.transitionRemovalContext, onAction)
        CRAFT_CLIP_SPEED_COMMAND, CRAFT_CLIP_ENABLED_COMMAND, CRAFT_VIDEO_TRIM_COMMAND, CRAFT_VIDEO_SLIP_COMMAND,
        CRAFT_VIDEO_MOVE_COMMAND, CRAFT_VIDEO_ROLL_COMMAND, CRAFT_VIDEO_TRANSITION_COMMAND -> {
            if (clip == null || !clip.track.startsWith("V")) {
                Text(state.text("Select a video clip.", "حدد مقطع فيديو.", "请选择视频剪辑。"),
                    style = HearthType.caption, color = HearthColors.textSecondary)
                return
            }
            when (tool.id) {
                CRAFT_CLIP_SPEED_COMMAND -> CraftClipSpeedInspector(state, clip, clip.speed, clip.reverse, onAction)
                CRAFT_CLIP_ENABLED_COMMAND -> CraftClipEnabledInspector(state, clip, clip.enabled, onAction)
                CRAFT_VIDEO_TRIM_COMMAND -> CraftVideoTrimControl(state, clip, state.videoTrimContext, onAction)
                CRAFT_VIDEO_SLIP_COMMAND -> CraftVideoSlipControl(state, clip, state.videoSlipContext, onAction)
                CRAFT_VIDEO_MOVE_COMMAND -> CraftVideoMoveControl(state, clip, state.videoMoveContext, onAction)
                CRAFT_VIDEO_ROLL_COMMAND -> CraftVideoRollControl(state, clip, state.videoRollContext, onAction)
                CRAFT_VIDEO_TRANSITION_COMMAND -> CraftVideoTransitionControl(state, clip, state.videoTransitionContext, onAction)
            }
        }
        else -> {
            val editor = videoCommands[tool.id]
            if (editor == null || !tool.enabled || !tool.previewable) CraftCommandForm(state, onAction, showTitle = false)
            else key(state.projectId, state.activeVideoSequenceId, state.revision, tool.id, clip?.id, state.time) {
                VideoCommandEditor(state, editor, onAction)
            }
        }
    }
}

@Composable
private fun VideoCommandEditor(state: CraftWorkspaceState, editor: VideoCommand, onAction: (CraftAction) -> Unit) {
    var advanced by remember { mutableStateOf(false) }
    var changes by remember { mutableStateOf(emptyMap<String, String>()) }
    val target = editor.clip(state)
    val staged = editor.id in state.stagedTools
    val ready = !state.busy && !state.playing && !state.previewBusy && !state.exportActive &&
        state.timelineSeekReady && !state.gainAuditionActive
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (staged) {
            Text(state.text("Review this change before applying it.", "راجع التغيير قبل تطبيقه.", "请先检查更改，再应用。"),
                style = HearthType.caption, color = HearthColors.textSecondary)
            HearthButton(state.text("Remove preview", "إزالة المعاينة", "移除预览"), { onAction(CraftAction.RemoveDraft(editor.id)) },
                variant = HearthButtonVariant.Secondary, enabled = ready, compact = true)
            return@Column
        }
        if (state.draftCount > 0) {
            Text(state.text("Apply or cancel the previous edit first.", "طبّق أو ألغِ التعديل السابق أولاً.", "请先应用或取消上次编辑。"),
                style = HearthType.caption, color = HearthColors.textSecondary)
            return@Column
        }
        val targetLabel = when {
            target != null -> target.track + " · " + state.videoClipLabel(target)
            editor.target == VideoTarget.AUDIO -> state.text("Select one unlocked audio clip.", "اختر مقطع صوت غير مقفل.", "请选择一个未锁定的音频剪辑。")
            editor.target == VideoTarget.GRAPHIC -> state.text("Select a title or graphic.", "اختر عنوانًا أو رسمًا.", "请选择标题或图形。")
            editor.target == VideoTarget.VIDEO -> state.text("Select one unlocked video clip.", "اختر مقطع فيديو غير مقفل.", "请选择一个未锁定的视频剪辑。")
            editor.target == VideoTarget.CLIP -> state.text("Select one unlocked clip.", "اختر مقطعًا غير مقفل.", "请选择一个未锁定的剪辑。")
            else -> state.text("Active sequence", "التسلسل الحالي", "当前序列")
        }
        Text(targetLabel + " · " + timelineTime(state.time), style = HearthType.caption, color = HearthColors.textSecondary)
        if (!advanced && (target != null || editor.target == VideoTarget.SEQUENCE)) {
            when (editor.id) {
                "essentialSound.set", "essentialSound.autoMatch", "essentialSound.generateDucking" ->
                    Text(state.text("Assign a sound type first. Repair settings apply to dialogue.",
                        "حدد نوع الصوت أولاً. إصلاح الصوت مخصص للحوار.", "请先设置声音类型。修复设置适用于对白。"),
                        style = HearthType.caption, color = HearthColors.textSecondary)
                "lumetri.applyMatch" -> Text(state.text("Move the playhead to the reference frame.",
                    "حرّك رأس التشغيل إلى الإطار المرجعي.", "请将播放头移到参考帧。"), style = HearthType.caption, color = HearthColors.textSecondary)
                "clip.sceneEditDetection", "masks.track" -> Text(state.text("Analyzing frames may take a while on long clips.",
                    "قد يستغرق تحليل الإطارات بعض الوقت في المقاطع الطويلة.", "分析长片段可能需要一些时间。"), style = HearthType.caption, color = HearthColors.textSecondary)
            }
            editor.fields.forEach { field ->
                if (field.key == "cornerRadius" && changes["shape"] != "rectangle") return@forEach
                if (field.key == "audioType" && (changes["audio"] ?: "0") == "0") return@forEach
                if (field.key == "submixType" && (changes["submix"] ?: "0") == "0") return@forEach
                key(field.key) {
                    VideoCommandField(state, field, changes[field.key] ?: field.initial, ready) { changes += field.key to it }
                }
            }
            val parameters = editor.parameters(state, changes)
            if (ready && parameters == null) Text(
                when (editor.id) {
                    "sequence.addTracks" -> state.text("Add at least one track.", "أضف مسارًا واحدًا على الأقل.", "请至少添加一条轨道。")
                    "clip.sceneEditDetection" -> state.text("Choose at least one result.", "حدد نتيجة واحدة على الأقل.", "请至少选择一种结果。")
                    else -> state.text("Check the required values.", "تحقق من القيم المطلوبة.", "请检查必填项。")
                }, style = HearthType.caption, color = HearthColors.ember)
            HearthButton(state.text("Preview", "معاينة", "预览"),
                { parameters?.let { onAction(CraftAction.Parameters(editor.id, it.toString())) } },
                enabled = parameters != null, compact = true)
        }
        HearthButton(
            if (advanced) state.text("Guided controls", "عناصر التحكم", "引导式控件")
            else state.text("Advanced parameters", "الإعدادات المتقدمة", "高级参数"),
            { advanced = !advanced }, variant = HearthButtonVariant.Quiet, compact = true, enabled = ready)
        if (advanced) CraftCommandForm(state, onAction, showTitle = false)
    }
}

@Composable
private fun VideoCommandField(state: CraftWorkspaceState, field: VideoField, value: String, enabled: Boolean, onChange: (String) -> Unit) {
    when (field.kind) {
        VideoInput.BOOLEAN -> HearthChoiceChip(field.label, value == "true", { onChange((value != "true").toString()) }, enabled = enabled)
        VideoInput.OPTION -> {
            Text(field.label, style = HearthType.caption, color = HearthColors.textSecondary)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                field.choices.forEach { option ->
                    val label = option.replace(Regex("([a-z])([A-Z])"), "$1 $2").replaceFirstChar { it.uppercase() }
                    HearthChoiceChip(label, value == option, { onChange(option) }, enabled = enabled)
                }
            }
        }
        VideoInput.INTEGER -> {
            val range = requireNotNull(field.range)
            HearthRulerSlider(value.toFloat(), { onChange(it.roundToInt().coerceIn(range).toString()) },
                field.label, value, range = range.first.toFloat()..range.last.toFloat(), step = 1f, enabled = enabled)
        }
        else -> HearthTextField(value, { onChange(it.take(512)) }, field.label, Modifier.fillMaxWidth(),
            enabled = enabled, numeric = field.kind == VideoInput.ID,
            error = if (value.isNotBlank() && field.parse(value) == null) state.text("Invalid value", "قيمة غير صالحة", "无效值") else null)
    }
}

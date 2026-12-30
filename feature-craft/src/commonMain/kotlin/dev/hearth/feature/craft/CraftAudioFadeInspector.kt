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

/** Clamp local choices only. Never silently change an existing preview. */
internal class AudioFadeChoices(context: CraftAudioFadeContext?) {
    private val limits = CraftAudioFadeEdge.entries.associateWith { context?.maxDragFrames(it) ?: 0 }

    fun choice(preferred: CraftAudioFadeDraft, fallback: Boolean = false): CraftAudioFadeDraft? {
        val edge = when {
            limits.getValue(preferred.edge) > 0 -> preferred.edge
            fallback -> limits.keys.firstOrNull { limits.getValue(it) > 0 } ?: return null
            else -> return null
        }
        return preferred.copy(edge = edge, frames = preferred.frames.coerceIn(1, limits.getValue(edge)))
    }

    fun presets(edge: CraftAudioFadeEdge, frames: Int): List<Int> {
        val limit = limits.getValue(edge)
        return listOf(1, 4, 8, 12, 24, 48, 120, limit, frames).filter { it in 1..limit }.distinct().sorted()
    }
}

@Composable
internal fun CraftAudioFadeInspector(
    state: CraftWorkspaceState,
    clip: CraftClip,
    context: CraftAudioFadeContext?,
    onAction: (CraftAction) -> Unit,
    onAssistant: (() -> Unit)? = null,
) {
    val tool = state.tools.firstOrNull { it.id == CRAFT_AUDIO_FADE_COMMAND }
    val draft = craftAudioFadeDraft(state.parameters[CRAFT_AUDIO_FADE_COMMAND], clip.id)
    val staged = state.draftCount == 1 && state.stagedTools == setOf(CRAFT_AUDIO_FADE_COMMAND) && draft != null
    val compatible = (state.draftCount == 0 && state.stagedTools.isEmpty()) || staged
    var chosenEdge by rememberSaveable(state.projectId, clip.id) { mutableStateOf(CraftAudioFadeEdge.IN.name) }
    var chosenFrames by rememberSaveable(state.projectId, clip.id) { mutableIntStateOf(12) }
    var chosenCurve by rememberSaveable(state.projectId, clip.id) { mutableStateOf(CraftAudioFadeCurve.POWER) }
    val choices = remember(context) { AudioFadeChoices(context) }
    val preference = CraftAudioFadeDraft(clip.id, CraftAudioFadeEdge.valueOf(chosenEdge), chosenFrames, chosenCurve)
    val candidate = if (staged) draft!! else choices.choice(preference, fallback = true) ?: preference
    val edge = candidate.edge
    val frames = candidate.frames
    val raw = craftAudioFadeParams(candidate)
    val ready = context != null && raw != null && craftAudioFadeValid(context, state.revision, state.clips, state.time, raw)
    val available = !state.photo && !state.busy && !state.playing && !state.previewBusy &&
        !state.gainAuditionActive && state.timelineSeekReady && compatible &&
        state.gainAuditionExperimentalAvailable && tool?.enabled == true && tool.previewable
    fun update(next: CraftAudioFadeDraft) {
        val nextRaw = craftAudioFadeParams(next) ?: return
        if (available) {
            if (staged) {
                if (craftAudioFadeValid(context, state.revision, state.clips, state.time, nextRaw))
                    onAction(CraftAction.Parameters(CRAFT_AUDIO_FADE_COMMAND, nextRaw))
            } else {
                chosenEdge = next.edge.name
                chosenFrames = next.frames
                chosenCurve = next.curve
            }
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!staged && onAssistant != null && state.canSwitchMixerTarget() && tool?.enabled == true &&
            tool.previewable && state.mixerNeighbors()?.sharedCut == true) {
            Text(state.text(
                "For a crossfade, open Edit tools → Audio in chat. At least one clip needs unused sound beyond the cut.",
                "للتلاشي المتداخل، افتح أدوات التحرير ← الصوت في المحادثة. يلزم وجود صوت غير مستخدم بعد القص في أحد المقطعين على الأقل.",
                "要交叉淡化，请在对话中打开编辑工具 → 音频。至少一个剪辑需在剪辑点之外保留额外音频。",
            ), style = HearthType.caption, color = HearthColors.textSecondary)
            HearthButton(state.text("Open timeline chat", "فتح محادثة الخط الزمني", "打开时间轴对话"),
                onAssistant, Modifier.hearthTag("craft.mixer.chat"),
                variant = HearthButtonVariant.Secondary, compact = true)
        }
        Text(state.text("Audio fade · experimental", "تلاشي الصوت · تجريبي", "音频淡化 · 实验功能"),
            style = HearthType.title, color = HearthColors.textPrimary)
        Text(state.text("Fade one clip edge to or from silence. Listen plays the full mix; other tracks can mask the change.",
            "تلاشي طرف مقطع واحد من الصمت أو إليه. يشغّل الاستماع المزيج كاملاً وقد تخفي المسارات الأخرى التغيير.",
            "将一个剪辑边缘淡入或淡出至静音。试听播放完整混音；其他轨道可能掩盖变化。"),
            style = HearthType.caption, color = HearthColors.textSecondary)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CraftAudioFadeEdge.entries.forEach { option ->
                val proposed = choices.choice(candidate.copy(edge = option))
                HearthChoiceChip(if (option == CraftAudioFadeEdge.IN) state.text("Fade in", "تلاشي للداخل", "淡入")
                    else state.text("Fade out", "تلاشي للخارج", "淡出"), edge == option,
                    { proposed?.let(::update) }, enabled = available && ready && proposed != null)
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CraftAudioFadeCurve.entries.forEach { curve ->
                val label = when (curve) {
                    CraftAudioFadeCurve.POWER -> state.text("Constant power", "قدرة ثابتة", "恒定功率")
                    CraftAudioFadeCurve.GAIN -> state.text("Constant gain", "كسب ثابت", "恒定增益")
                    CraftAudioFadeCurve.EXPONENTIAL -> state.text("Exponential", "تلاشٍ أُسّي", "指数淡化")
                }
                HearthChoiceChip(label, curve == candidate.curve, { update(candidate.copy(curve = curve)) },
                    enabled = available && ready)
            }
        }
        val presets = choices.presets(edge, frames)
        if (presets.isNotEmpty()) Text(state.text("Duration · $frames frames", "المدة · $frames إطار", "时长 · $frames 帧"), style = HearthType.caption, color = HearthColors.textSecondary)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            presets.forEach { count ->
                val proposed = candidate.copy(frames = count)
                HearthChoiceChip(count.toString(), frames == count, { update(proposed) },
                    enabled = available && ready)
            }
        }
        if (!ready || !compatible || tool?.enabled != true || tool.previewable != true || !state.gainAuditionExperimentalAvailable) {
            Text(state.text("Select one enabled audio clip without linked audio partners on an unlocked, unmuted track and move the playhead onto it. The chosen edge must be frame-aligned, separated from neighboring clips and free of transitions.",
                "اختر مقطعاً صوتياً مفعّلاً على مسار غير مقفل وغير مكتوم وضع رأس التشغيل عليه. يجب محاذاة الطرف للإطارات وألا يلامس مقطعاً آخر أو انتقالاً.",
                "选择未锁定且未静音轨道上的一个启用音频剪辑，并将播放头移到剪辑上。所选边缘须与帧对齐，且不与其他剪辑或转场相邻。"),
                style = HearthType.caption, color = HearthColors.textSecondary)
        }
        HearthButton(if (staged) state.text("Remove fade preview", "إزالة معاينة التلاشي", "移除淡化预览")
            else state.text("Preview fade", "معاينة التلاشي", "预览淡化"),
            { if (staged) onAction(CraftAction.RemoveDraft(CRAFT_AUDIO_FADE_COMMAND))
              else if (raw != null) onAction(CraftAction.Parameters(CRAFT_AUDIO_FADE_COMMAND, raw)) },
            enabled = available && (staged || ready), variant = HearthButtonVariant.Secondary, compact = true)
        if (staged) {
            HearthButton(if (state.gainAuditionActive) state.text("Stop audition", "إيقاف الاستماع", "停止试听")
                else state.text("Listen to fade", "استمع للتلاشي", "试听淡化"),
                { onAction(if (state.gainAuditionActive) CraftAction.StopGainAudition else CraftAction.StartGainAudition) },
                enabled = state.gainAuditionActive || (available && ready && state.previewReady),
                variant = HearthButtonVariant.Secondary, compact = true)
            Text(state.text("Finish listening before Apply. Cancel discards the fade.",
                "أكمل الاستماع قبل التطبيق. الإلغاء يتجاهل التلاشي.", "应用前请听完。取消会放弃淡化。"),
                style = HearthType.caption, color = HearthColors.textSecondary)
        }
    }
}

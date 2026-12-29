package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** Reuses the reviewed, focus-aware draft-audio controls; it never saves the track itself. */
@Composable
internal fun CraftAudioTrackMuteInspector(
    state: CraftWorkspaceState,
    clip: CraftClip,
    context: CraftAudioTrackMuteContext?,
    onAction: (CraftAction) -> Unit,
) {
    val command = state.tools.firstOrNull { it.id == CRAFT_AUDIO_TRACK_MUTE_COMMAND }
    val staged = state.draftCount == 1 && state.stagedTools == setOf(CRAFT_AUDIO_TRACK_MUTE_COMMAND)
    val compatible = (state.draftCount == 0 && state.stagedTools.isEmpty()) || staged
    val raw = context?.let(::craftAudioTrackMuteParameters)
    val clipEnd = context?.takeIf {
        it.clipStart >= 0 && it.clipDuration > 0 && it.clipStart <= Long.MAX_VALUE - it.clipDuration
    }?.let { it.clipStart + it.clipDuration }
    val firstSample = craftGainSampleAtTick(state.time, state.sampleRate)
    val lastSample = clipEnd?.let { craftGainSampleAtTick(it, state.sampleRate) }
    val canAudition = clipEnd != null && clipEnd <= state.duration && firstSample != null &&
        lastSample != null && lastSample > firstSample
    val ready = context != null && raw != null && clip.id == context.clipId &&
        craftAudioTrackMuteValid(context, state.revision, state.clips, state.time, raw) && canAudition
    val available = !state.photo && !state.busy && !state.playing && !state.previewBusy &&
        state.timelineSeekReady && compatible && ready && state.gainAuditionExperimentalAvailable &&
        command?.enabled == true && command.previewable
    val draftMatches = staged && state.parameters[CRAFT_AUDIO_TRACK_MUTE_COMMAND]?.let {
        craftAudioTrackMuteValid(context, state.revision, state.clips, state.time, it)
    } == true

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(state.text("Track mute · experimental", "كتم المسار · تجريبي", "轨道静音 · 实验功能"),
            style = HearthType.title, color = HearthColors.textPrimary)
        if (!compatible || !ready || !state.gainAuditionExperimentalAvailable ||
            command?.enabled != true || command.previewable != true) {
            Text(state.text(
                "Select one enabled audio clip on an unlocked track, move the playhead onto it, and apply or cancel other changes first.",
                "اختر مقطعاً صوتياً مفعّلاً على مسار غير مقفل، وضع رأس التشغيل عليه، ثم طبّق التغييرات الأخرى أو ألغها.",
                "请选择未锁定轨道上的启用音频剪辑，将播放头移至剪辑，并先应用或取消其他更改。",
            ), style = HearthType.caption, color = HearthColors.textSecondary)
        } else {
            val label = context!!.trackName.ifBlank { context.trackLabel }
            Text(state.text("Track: ${context.trackLabel} · $label", "المسار: ${context.trackLabel} · $label", "轨道：${context.trackLabel} · $label"),
                style = HearthType.label, color = HearthColors.textPrimary)
            Text(state.text("This changes every clip on this track. Listen plays the whole mix; other tracks or silence may hide the change.",
                "يؤثر هذا في كل مقاطع المسار. يشغّل الاستماع المزيج كاملاً وقد تخفي المسارات الأخرى أو فترات الصمت التغيير.",
                "此操作影响该轨道上的所有剪辑。试听播放完整混音；其他轨道或静音可能掩盖变化。"),
                style = HearthType.caption, color = HearthColors.textSecondary)
            Text(if (staged) state.text("Track change staged · listen, then Apply", "تغيير المسار جاهز · استمع ثم طبّق", "已暂存轨道更改 · 试听后应用")
                else if (context.muted) state.text("Currently muted", "مكتوم حالياً", "当前已静音")
                else state.text("Currently unmuted", "غير مكتوم حالياً", "当前未静音"),
                style = HearthType.caption, color = HearthColors.textSecondary)
            HearthButton(
                when {
                    staged -> state.text("Remove staged change", "إزالة التغيير المجهّز", "移除暂存的更改")
                    context.muted -> state.text("Preview unmute track", "معاينة إلغاء كتم المسار", "预览取消轨道静音")
                    else -> state.text("Preview mute track", "معاينة كتم المسار", "预览轨道静音")
                },
                { if (staged) onAction(CraftAction.RemoveDraft(CRAFT_AUDIO_TRACK_MUTE_COMMAND))
                  else onAction(CraftAction.Parameters(CRAFT_AUDIO_TRACK_MUTE_COMMAND, requireNotNull(raw))) },
                enabled = available && !state.gainAuditionActive,
                variant = HearthButtonVariant.Secondary, compact = true,
            )
            if (staged) {
                HearthButton(
                    if (state.gainAuditionActive) state.text("Stop audition", "إيقاف الاستماع", "停止试听")
                    else state.text("Listen to draft", "استمع للمعاينة", "试听草稿"),
                    { onAction(if (state.gainAuditionActive) CraftAction.StopGainAudition else CraftAction.StartGainAudition) },
                    enabled = state.gainAuditionActive || (available && draftMatches && state.previewReady),
                    variant = HearthButtonVariant.Secondary, compact = true,
                )
                Text(state.text("Listen plays up to 10 seconds from the playhead. Finish listening before Apply; Cancel discards the change.",
                    "يشغّل الاستماع حتى 10 ثوانٍ من رأس التشغيل. أكمل الاستماع قبل التطبيق؛ الإلغاء يتجاهل التغيير.",
                    "试听从播放头开始，最多播放 10 秒。应用前请听完；取消会放弃更改。"),
                    style = HearthType.caption, color = HearthColors.textSecondary)
            }
        }
    }
}

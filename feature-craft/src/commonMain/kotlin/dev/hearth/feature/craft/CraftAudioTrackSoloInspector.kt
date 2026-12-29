package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** The track draft shares the native command and full-mix audition gate with mute. */
@Composable
internal fun CraftAudioTrackSoloInspector(
    state: CraftWorkspaceState,
    clip: CraftClip,
    context: CraftAudioTrackSoloContext?,
    onAction: (CraftAction) -> Unit,
) {
    val tool = state.tools.firstOrNull { it.id == CRAFT_AUDIO_TRACK_SOLO_COMMAND }
    val raw = context?.let(::craftAudioTrackSoloParameters)
    val staged = state.draftCount == 1 && state.stagedTools == setOf(CRAFT_AUDIO_TRACK_SOLO_COMMAND) &&
        state.parameters[CRAFT_AUDIO_TRACK_SOLO_COMMAND]?.let {
            craftAudioTrackSoloValid(context, state.revision, state.clips, state.time, it)
        } == true
    val compatible = (state.draftCount == 0 && state.stagedTools.isEmpty()) || staged
    val clipEnd = context?.track?.let { track ->
        if (track.clipStart >= 0 && track.clipDuration > 0 && track.clipStart <= Long.MAX_VALUE - track.clipDuration)
            track.clipStart + track.clipDuration else null
    }
    val first = craftGainSampleAtTick(state.time, state.sampleRate)
    val last = clipEnd?.let { craftGainSampleAtTick(it, state.sampleRate) }
    val ready = context != null && raw != null && clip.id == context.track.clipId &&
        craftAudioTrackSoloValid(context, state.revision, state.clips, state.time, raw) &&
        clipEnd != null && clipEnd <= state.duration && first != null && last != null && last > first
    val available = !state.photo && !state.busy && !state.playing && !state.previewBusy &&
        state.timelineSeekReady && compatible && ready && state.gainAuditionExperimentalAvailable &&
        tool?.enabled == true && tool.previewable
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(state.text("Track solo · experimental", "عزل المسار · تجريبي", "轨道独奏 · 实验功能"),
            style = HearthType.title, color = HearthColors.textPrimary)
        if (!available && !staged) {
            Text(state.text("Select an enabled audio clip on an unlocked, unmuted track, put the playhead on it, and apply or cancel other changes first.",
                "اختر مقطعاً صوتياً مفعّلاً على مسار غير مقفل وغير مكتوم، وضع رأس التشغيل عليه، ثم طبّق التغييرات الأخرى أو ألغها.",
                "请选择未锁定且未静音轨道上的启用音频剪辑，将播放头移至剪辑，并先应用或取消其他更改。"),
                style = HearthType.caption, color = HearthColors.textSecondary)
        } else {
            val selected = requireNotNull(context)
            val label = selected.track.trackLabel
            val name = selected.track.trackName
            Text(if (name.isBlank() || name == label) label else "$label · $name",
                style = HearthType.label, color = HearthColors.textPrimary)
            Text(state.text("Solo changes the full mix. Other soloed or solo-safe tracks and bus routing can remain audible.",
                "يغيّر العزل المزيج كاملاً. قد تبقى مسارات معزولة أو آمنة ومسارات التوجيه مسموعة.",
                "独奏会改变完整混音；其他独奏或安全轨道和总线路由仍可能可听。"),
                style = HearthType.caption, color = HearthColors.textSecondary)
            HearthButton(when {
                staged -> state.text("Remove solo preview", "إزالة معاينة العزل", "移除独奏预览")
                selected.solo -> state.text("Preview disable solo", "معاينة إلغاء العزل", "预览关闭独奏")
                else -> state.text("Preview solo track", "معاينة عزل المسار", "预览轨道独奏")
            }, {
                if (staged) onAction(CraftAction.RemoveDraft(CRAFT_AUDIO_TRACK_SOLO_COMMAND))
                else onAction(CraftAction.Parameters(CRAFT_AUDIO_TRACK_SOLO_COMMAND, requireNotNull(raw)))
            }, enabled = available && !state.gainAuditionActive, variant = HearthButtonVariant.Secondary, compact = true)
            if (staged) {
                HearthButton(if (state.gainAuditionActive) state.text("Stop audition", "إيقاف الاستماع", "停止试听")
                    else state.text("Listen to draft", "استمع للمعاينة", "试听草稿"),
                    { onAction(if (state.gainAuditionActive) CraftAction.StopGainAudition else CraftAction.StartGainAudition) },
                    enabled = state.gainAuditionActive || (available && state.previewReady),
                    variant = HearthButtonVariant.Secondary, compact = true)
                Text(state.text("Listen for up to 10 seconds from the playhead, then Apply. Cancel discards the change.",
                    "استمع لمدة تصل إلى 10 ثوانٍ من رأس التشغيل ثم طبّق التغيير. الإلغاء يتجاهل التغيير.", "从播放头开始试听最多 10 秒后再应用。取消会放弃更改。"),
                    style = HearthType.caption, color = HearthColors.textSecondary)
            }
        }
    }
}

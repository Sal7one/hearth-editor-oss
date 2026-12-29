package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlin.math.abs
import kotlin.math.round

/** Experimental gain audition uses a revision-bound FilmCraft draft and requires review. */
@Composable
internal fun CraftClipGainControl(
    state: CraftWorkspaceState,
    clip: CraftClip,
    snapshot: CraftClipGainSnapshot?,
    draftAudioAuditionAvailable: Boolean,
    auditionReady: Boolean,
    auditioning: Boolean,
    onAudition: () -> Unit,
    onAction: (CraftAction) -> Unit,
) {
    val command = state.tools.firstOrNull { it.id == CRAFT_CLIP_GAIN_COMMAND }
    val raw = state.parameters[CRAFT_CLIP_GAIN_COMMAND]
    val draft = craftClipGainDraft(snapshot, state.draftCount, state.stagedTools, raw)
    val oneSelected = state.clips.count { it.selected } == 1 && clip.selected && snapshot?.clipId == clip.id
    val clipEnd = if (clip.start >= 0 && clip.duration > 0 && clip.start <= Long.MAX_VALUE - clip.duration)
        clip.start + clip.duration else null
    val playheadOnClip = clipEnd != null && state.time >= clip.start && state.time < clipEnd
    val trackReady = clip.track.startsWith("A") && clip.enabled == true &&
        clip.trackLocked == false && clip.trackEnabled == true && snapshot?.trackMuted == false
    val available = !auditioning && !state.gainAuditionActive && !state.photo && !state.busy && !state.playing && oneSelected &&
        command?.enabled == true && command?.previewable == true && draft != null &&
        draftAudioAuditionAvailable && state.timelineSeekReady && playheadOnClip && trackReady
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(state.text("Clip gain · experimental", "كسب المقطع · تجريبي", "剪辑增益 · 实验功能"), style = HearthType.title, color = HearthColors.textPrimary)
        if (auditioning)
            HearthButton(
                state.text("Stop audition", "إيقاف الاستماع", "停止试听"),
                onAudition,
                variant = HearthButtonVariant.Secondary,
                compact = true,
            )
        when {
            !draftAudioAuditionAvailable -> Text(
                state.text("Draft audio audition is not available yet.", "الاستماع إلى معاينة الصوت غير متاح بعد.", "暂不可试听音频草稿。"),
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
            !oneSelected || draft == null || command?.enabled != true || command?.previewable != true -> Text(
                command?.reason?.takeIf { it.isNotBlank() } ?: state.text(
                    "Select one unlocked audio clip and apply or cancel other timeline changes.",
                    "اختر مقطعاً صوتياً غير مقفل وطبّق تغييرات الخط الزمني الأخرى أو ألغِها.",
                    "请选择一个未锁定的音频剪辑，并先应用或取消其他时间线更改。",
                ),
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
            !state.timelineSeekReady -> Text(
                state.text("Wait for the video preview or retry it before editing gain.",
                    "انتظر معاينة الفيديو أو أعد المحاولة قبل تعديل الكسب.", "请等待视频预览或重试，然后编辑增益。"),
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
            !trackReady -> Text(
                state.text("Use an enabled audio clip on an unlocked, unmuted track.",
                    "استخدم مقطعاً صوتياً مفعّلاً على مسار غير مقفل وغير مكتوم.", "请使用未锁定、未静音轨道上的启用音频剪辑。"),
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
            !playheadOnClip -> Text(
                state.text("Move the playhead onto this audio clip to edit its gain.",
                    "حرّك رأس التشغيل إلى هذا المقطع الصوتي لتعديل كسبه.", "请将播放头移到此音频剪辑上以编辑增益。"),
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
            else -> {
                val value = draft.stagedDb ?: draft.committedDb
                fun changeGain(gain: Float) {
                    if (!available) return
                    if (abs(gain - draft.committedDb) < .001f) {
                        if (draft.stagedDb != null) onAction(CraftAction.RemoveDraft(CRAFT_CLIP_GAIN_COMMAND))
                    } else onAction(CraftAction.Parameters(CRAFT_CLIP_GAIN_COMMAND, draft.parameters(gain)))
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val presets = listOf(
                        state.text("Voice", "صوت بشري", "人声") to 3,
                        state.text("Music", "موسيقى", "音乐") to -5,
                        state.text("Background", "خلفية", "背景") to -14,
                        state.text("Ambience", "محيط", "环境音") to -24,
                    )
                    for ((name, db) in presets) {
                        val signed = if (db > 0) "+$db" else db.toString()
                        HearthChoiceChip("$name · $signed dB", value == db.toFloat(),
                            { changeGain(db.toFloat()) }, enabled = available && value != db.toFloat())
                    }
                }
                HearthRulerSlider(
                    value,
                    ::changeGain,
                    state.text("Gain", "الكسب", "增益"),
                    "${round(value * 10f) / 10f} dB",
                    range = -96f..96f,
                    step = .1f,
                    enabled = available,
                )
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    HearthChoiceChip("−1 dB", false, { changeGain((value - 1f).coerceAtLeast(-96f)) },
                        enabled = available && value > -96f)
                    HearthChoiceChip("0 dB", value == 0f, { changeGain(0f) }, enabled = available && value != 0f)
                    HearthChoiceChip("+1 dB", false, { changeGain((value + 1f).coerceAtMost(96f)) },
                        enabled = available && value < 96f)
                    if (draft.stagedDb != null) HearthChoiceChip(
                        state.text("Revert gain", "استعادة الكسب", "还原增益"), false,
                        { changeGain(draft.committedDb) }, enabled = available)
                }
                if (!auditioning)
                    HearthButton(
                        state.text("Listen to draft", "استمع للمعاينة", "试听草稿"),
                        onAudition,
                        variant = HearthButtonVariant.Secondary,
                        compact = true,
                        enabled = available && draft.stagedDb != null && auditionReady,
                    )
                Text(state.text("Listen to up to 10 seconds of the mix before Apply. Higher gain can cause clipping.",
                    "استمع إلى المزيج لمدة تصل إلى 10 ثوانٍ قبل التطبيق. قد تؤدي زيادة الكسب إلى تشويه الصوت.",
                    "应用前可试听最长 10 秒的混音。增益过高可能导致削波。"),
                    style = HearthType.caption, color = HearthColors.textSecondary)
            }
        }
    }
}

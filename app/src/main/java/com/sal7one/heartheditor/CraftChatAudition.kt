package com.sal7one.heartheditor

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import dev.hearth.core.automation.CraftProposedEdit
import dev.hearth.core.ui.*
import dev.hearth.feature.craft.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Use the inspector's validated draft on a copy. Never stage it in the open workspace. */
internal data class CraftChatAudition(
    val json: String, val revision: ULong, val start: Long, val end: Long, val rate: Int,
    val session: String, val generation: Long,
)

internal fun chatAudition(
    state: CraftWorkspaceState,
    commands: List<CraftProposedEdit>,
    session: String,
    generation: Long,
): CraftChatAudition? {
    val edit = commands.singleOrNull() ?: return null
    if (state.draftCount != 0 || state.stagedTools.isNotEmpty() || state.gainAuditionActive) return null
    val clip = state.clips.singleOrNull { it.selected } ?: return null
    if (!clip.track.startsWith("A")) return null
    // The current Timeline receipt certifies this render. The independent inspector has no draft.
    val copy = state.copy(
        draftCount = 1, stagedTools = setOf(edit.commandId), previewReady = true,
        parameters = state.parameters + (edit.commandId to edit.parameters.toString()),
    )
    return when (edit.commandId) {
        CRAFT_CLIP_GAIN_COMMAND -> craftGainAuditionPlan(true, copy, clip, clip.gainSnapshot, session, generation)?.let {
            CraftChatAudition(it.draftJson, it.revision.toULong(), it.startTick, it.endTick, it.sampleRate, session, generation)
        }
        CRAFT_AUDIO_FADE_COMMAND -> craftAudioFadeAuditionPlan(true, copy, copy.audioFadeContext, session, generation)?.let {
            CraftChatAudition(it.draftJson, it.revision.toULong(), it.startTick, it.endTick, it.sampleRate, session, generation)
        }
        else -> null
    }
}

@Composable
internal fun ChatAudioReview(craft: CraftViewModel, state: CraftWorkspaceState) {
    val receipt = craft.chatSoundReceipt() ?: return
    val request = chatAudition(state, receipt.commands, receipt.plan.sessionId, craft.chatSoundGeneration())
    fun t(en: String, ar: String, zh: String) = aiText(state.language, en, ar, zh)
    if (request == null && receipt.commands.singleOrNull()?.let {
            it.commandId == CRAFT_AUDIO_FADE_COMMAND && "align" in it.parameters
        } == true) {
        Text(t("Crossfades play after Apply. Play across the cut to hear both clips, then Undo to revert.",
            "استمع إلى المقطعين عند نقطة القطع بعد التطبيق. يمكنك التراجع لإلغاء التلاشي المتداخل.",
            "交叉淡化在应用后生效。播放剪辑点两侧以试听，必要时可撤销。"),
            style = HearthType.caption, color = HearthColors.textSecondary)
        return
    }
    if (request == null) {
        Text(t("For audio preview, select one sound clip at the playhead and review one gain preset or fade edge.",
            "لمعاينة الصوت، اختر مقطعًا صوتيًا عند مؤشر التشغيل وراجع مستوى صوت واحدًا أو حافة تلاشي واحدة.",
            "试听时，请在播放头处选择一个音频片段，仅预览一个增益预设或一侧淡入淡出。"),
            style = HearthType.caption, color = HearthColors.textSecondary)
        return
    }
    key(receipt, request) {
        val scope = rememberCoroutineScope()
        var job by remember { mutableStateOf<Job?>(null) }
        var failed by remember { mutableStateOf(false) }
        HearthButton(
            if (job == null) t("Listen to mix", "استمع إلى المزيج", "试听混音") else t("Stop listening", "إيقاف الاستماع", "停止试听"),
            {
                val active = job
                if (active != null) active.cancel()
                else {
                    failed = false
                    job = scope.launch {
                        try {
                            craft.listenToChatMix(receipt, request)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            failed = true
                        } finally {
                            job = null
                        }
                    }
                }
            },
            Modifier.fillMaxWidth().hearthTag("workshop.audio.listen"),
            variant = HearthButtonVariant.Secondary, compact = true,
        )
        if (failed) Text(t("Audio preview unavailable. Check the clip and try again.",
            "معاينة الصوت غير متاحة. تحقق من المقطع وحاول مجددًا.", "无法试听。请检查片段后重试。"),
            style = HearthType.caption, color = HearthColors.warning)
    }
}

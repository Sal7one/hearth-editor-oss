package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

internal data class MixerTarget(val clip: CraftClip, val linked: Boolean, val atPlayhead: Boolean)

/** Select an actual clip on each populated lane. A link is explicit, never guessed from matching spans. */
internal fun mixerTargets(state: CraftWorkspaceState): List<MixerTarget> {
    if (state.photo || state.time < 0) return emptyList()
    val selected = state.clips.singleOrNull { it.selected }
    val link = state.clipUnlinkContext?.takeIf {
        it.revision == state.revision && it.selectedId == selected?.id &&
            it.members.any { member -> member.track.startsWith("V") }
    }
    val linked = link?.members?.associate { it.clipId to it.track }.orEmpty()
    val usable = state.clips.filter {
        it.track.startsWith("A") && (it.track.drop(1).toIntOrNull() ?: 0) > 0 &&
            (it.id.toLongOrNull() ?: 0L) > 0 && it.start >= 0 && it.duration in 1..Long.MAX_VALUE - it.start
    }
    fun distance(clip: CraftClip) = when {
        state.time < clip.start -> clip.start - state.time
        state.time >= clip.start + clip.duration -> state.time - (clip.start + clip.duration) + 1
        else -> 0L
    }
    return usable.groupBy { it.track }.values.map { clips ->
        val target = clips.minWith(compareBy<CraftClip>(
            { !it.selected }, { linked[it.id] != it.track }, { distance(it) }, { it.start }
        ))
        MixerTarget(target, linked[target.id] == target.track, distance(target) == 0L)
    }.sortedBy { it.clip.track.drop(1).toInt() }
}

internal data class MixerNeighbors(val previous: CraftClip?, val next: CraftClip?, val sharedCut: Boolean)

/** Keep navigation on this audio lane. Selection seeks to the chosen clip in the host. */
internal fun CraftWorkspaceState.mixerNeighbors(): MixerNeighbors? {
    val current = clips.singleOrNull { it.selected } ?: return null
    if (photo || !current.track.startsWith("A") || (current.track.drop(1).toIntOrNull() ?: 0) < 1 ||
        current.trackLocked != false || current.trackEnabled != true || current.enabled != true) return null
    val lane = clips.filter { it.track == current.track }.sortedBy { it.start }
    if (lane.size < 2 || lane.any {
            (it.id.toLongOrNull() ?: 0L) <= 0 || it.start < 0 || it.duration !in 1..Long.MAX_VALUE - it.start
        } || lane.distinctBy { it.id }.size != lane.size ||
        lane.zipWithNext().any { (a, b) -> a.start + a.duration > b.start }) return null
    fun CraftClip.editable() = trackLocked == false && trackEnabled == true && enabled == true
    val index = lane.indexOf(current)
    val previous = lane.getOrNull(index - 1)?.takeIf { it.editable() }
    val next = lane.getOrNull(index + 1)?.takeIf { it.editable() }
    if (previous == null && next == null) return null
    val shared = (previous != null && previous.start + previous.duration == current.start) ||
        (next != null && current.start + current.duration == next.start)
    return MixerNeighbors(previous, next, shared)
}

internal fun CraftWorkspaceState.canSwitchMixerTarget() =
    !photo && timelineSeekReady && !playing && !busy && !previewBusy && !gainAuditionActive &&
        !exportActive && draftCount == 0 && stagedTools.isEmpty()

@Composable
internal fun CraftVideoMixer(state: CraftWorkspaceState, onAction: (CraftAction) -> Unit) {
    if (state.photo) return
    val staged = stagedSoundTool(state)
    val targets = remember(state.clips, state.revision, state.clipUnlinkContext, state.time) { mixerTargets(state) }
    val ready = state.canSwitchMixerTarget()
    val neighbors = remember(state.clips) { state.mixerNeighbors() }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Keep audition reachable without scrolling past the inspector on small screens.
        if (staged != null) {
            val active = state.gainAuditionActive
            HearthButton(
                when {
                    active -> state.text("Stop listening", "إيقاف الاستماع", "停止试听")
                    state.gainAuditionReviewed -> state.text("Listen again", "استمع مجددًا", "重新试听")
                    else -> state.text("Listen to mix", "استمع للمزيج", "试听混音")
                },
                { onAction(if (active) CraftAction.StopGainAudition else CraftAction.StartGainAudition) },
                Modifier.hearthTag("craft.mixer.listen"),
                enabled = active || (state.gainAuditionExperimentalAvailable && !state.busy && !state.playing &&
                    !state.previewBusy && state.previewReady && state.timelineSeekReady && state.draftCount == 1),
                compact = true,
            )
        }
        for ((clip, linked, atPlayhead) in targets) {
            val locked = clip.trackLocked != false || clip.enabled != true || clip.trackEnabled != true
            val detail = when {
                locked -> state.text("Unavailable", "غير متاح", "不可用")
                clip.selected && state.audioTrackMuteContext?.muted == true -> state.text("Muted", "مكتوم", "已静音")
                clip.selected && state.audioTrackSoloContext?.solo == true -> state.text("Solo", "معزول", "独奏")
                !atPlayhead -> timelineTime(clip.start)
                linked -> state.text("Linked", "مرتبط", "已链接")
                else -> null
            }
            HearthChoiceChip(
                listOfNotNull(clip.track, detail).joinToString(" · "), clip.selected,
                {
                    if (clip.selected) onAction(CraftAction.Seek(clip.start))
                    else onAction(CraftAction.SelectClip(clip.id))
                },
                Modifier.hearthTag("craft.mixer.${clip.track.lowercase()}"),
                enabled = ready && !locked && (!clip.selected || !atPlayhead),
            )
        }
        if (staged == null && neighbors != null) {
            for (previous in listOf(true, false)) {
                val adjacent = (if (previous) neighbors.previous else neighbors.next) ?: continue
                val label = if (previous) state.text("Previous", "السابق", "上一个")
                    else state.text("Next", "التالي", "下一个")
                HearthButton(
                    "$label · ${timelineTime(adjacent.start)}",
                    { onAction(CraftAction.SelectClip(adjacent.id)) },
                    Modifier.hearthTag(if (previous) "craft.mixer.previous" else "craft.mixer.next"),
                    enabled = ready, compact = true, variant = HearthButtonVariant.Secondary,
                )
            }
        }
        if (staged == null) HearthButton(
            state.text("Add audio", "إضافة صوت", "添加音频"), { onAction(CraftAction.AddSoundtrack) },
            Modifier.hearthTag("craft.mixer.add"), icon = HearthIconName.Add,
            enabled = ready && state.activeVideoSequenceId != null,
            compact = true, variant = HearthButtonVariant.Secondary,
        )
    }
}

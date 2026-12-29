package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** Opens the same native Speed options and review used by the assistant. */
val LocalFilmSpeedTools = staticCompositionLocalOf<(() -> Unit)?> { null }

/** Request a reviewed edit for the selected video. Strength is 1–95 percent. */
val LocalFilmSpeedCurve = staticCompositionLocalOf<((clipId: Long, curve: String, strengthPercent: Int) -> Unit)?> { null }

/** Stages FilmCraft speed changes; opening or selecting this inspector does not edit the clip. */
@Composable
internal fun CraftClipSpeedInspector(
    state: CraftWorkspaceState,
    clip: CraftClip,
    committedSpeed: Double?,
    committedReverse: Boolean?,
    onAction: (CraftAction) -> Unit,
) {
    val command = state.tools.firstOrNull { it.id == CRAFT_CLIP_SPEED_COMMAND }
    val rawDraft = state.parameters[CRAFT_CLIP_SPEED_COMMAND]?.takeIf { CRAFT_CLIP_SPEED_COMMAND in state.stagedTools }
    val impact = state.videoSpeedImpact
    val draft = craftClipSpeedDraft(
        clip.id,
        committedSpeed,
        committedReverse,
        rawDraft,
        impact?.audioPartnerId,
    )
    val draftSafe = craftClipSpeedCanEditDrafts(state.draftCount, state.stagedTools, rawDraft, state.previewBusy)
    val oneSelected = state.clips.count { it.selected } == 1 && clip.selected
    val known = impact != null && impact.clipId == clip.id && impact.revision == state.revision &&
        impact.start == clip.start && impact.duration == clip.duration &&
        impact.minDuration > 0L && state.time % impact.minDuration == 0L &&
        clip.track.startsWith("V") && clip.trackLocked == false && clip.trackEnabled == true && clip.enabled == true &&
        craftVideoClipContains(clip.start, clip.duration, state.time)
    val enabled = !state.busy && !state.playing && state.timelineSeekReady && oneSelected && known &&
        command?.enabled == true && command?.previewable == true && draft != null && draftSafe
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val reviewCurve = LocalFilmSpeedCurve.current
        val browse = LocalFilmSpeedTools.current
        if (reviewCurve != null || browse != null) {
            val canReview = state.acceptsVideoEdit()
            val eligible = clip.selected && state.curveEligible()
            var showCurve by remember(state.projectId, state.activeVideoSequenceId, impact) { mutableStateOf(false) }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (reviewCurve != null) HearthButton(
                    state.text("Speed curve", "منحنى السرعة", "变速曲线"), { showCurve = true },
                    Modifier.hearthTag("craft.speed.curve"), icon = HearthIconName.Keyframe,
                    enabled = eligible && canReview, compact = true,
                )
                if (browse != null) HearthButton(
                    state.text("Stepped ramps", "تدرّج على مراحل", "分段变速"), browse,
                    Modifier.hearthTag("craft.speed.ramps"), icon = HearthIconName.Sparkles,
                    enabled = enabled && canReview, compact = true, variant = HearthButtonVariant.Secondary,
                )
            }
            if (reviewCurve != null && enabled && !eligible && canReview) {
                Text(
                    state.text(
                        "Curves need a forward 1× video between 3 and 3,600 frames.",
                        "تتطلب المنحنيات فيديو أماميًا بسرعة 1× بطول 3 إلى 3600 إطار.",
                        "曲线需要 3 至 3600 帧的 1× 正向视频。",
                    ),
                    style = HearthType.caption, color = HearthColors.textSecondary,
                )
            }
            if (showCurve && eligible && impact != null && reviewCurve != null) {
                CraftClipSpeedCurveSheet(state, impact, canReview, { showCurve = false }) { curve, strength ->
                    showCurve = false
                    reviewCurve(impact.clipId.toLong(), curve, strength)
                }
            }
        }
        if (impact?.pair != null) {
            Text(state.text("Speed · ${clip.track} + ${impact.pair.audioTrack}", "السرعة · ${clip.track} + ${impact.pair.audioTrack}",
                "速度 · ${clip.track} + ${impact.pair.audioTrack}"), style = HearthType.label, color = HearthColors.textPrimary)
        }
        if (!draftSafe && (state.draftCount != 0 || state.stagedTools.isNotEmpty())) {
            Text(
                state.text(
                    "Apply or cancel other timeline changes before editing speed.",
                    "طبّق تغييرات الخط الزمني الأخرى أو ألغِها قبل تعديل السرعة.",
                    "调整速度前，请先应用或取消其他时间线更改。",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
        } else if (!oneSelected || !known || impact == null || command?.enabled != true || command?.previewable != true || draft == null) {
            Text(
                command?.reason?.takeIf { it.isNotBlank() } ?: state.text(
                    "Choose a video without a freeze frame or transitions. Linked audio must match its timing. Unlock both tracks and move the playhead onto the video.",
                    "اختر فيديو بلا تجميد أو انتقالات مع صوت متزامن. افتح قفل المسارين وضع المؤشر على الفيديو.",
                    "选择没有定格或转场的视频，关联音频须同步。解锁两个轨道，将播放头移到视频上。",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
        } else {
            var entry by remember(state.projectId, impact, state.time, rawDraft) { mutableStateOf<SpeedEntry?>(null) }
            fun supported(percent: Float) = craftVideoSpeedImpact(impact, state.revision, percent, false) != null
            fun stage(percent: Float, reverse: Boolean = draft.reverse) {
                if (enabled && supported(percent) && (percent != draft.speedPercent || reverse != draft.reverse)) {
                    onAction(CraftAction.Parameters(CRAFT_CLIP_SPEED_COMMAND, draft.parameters(percent, reverse)))
                }
            }
            entry?.let { mode ->
                CraftSpeedEntrySheet(state, impact, draft, mode, enabled, { entry = null }) { percent ->
                    entry = null
                    stage(percent)
                }
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (percent in listOf(50f, 100f, 150f, 200f, 300f, 400f, 25f, 75f)) {
                    HearthChoiceChip(
                        "${(percent / 100f).toString().removeSuffix(".0")}×",
                        draft.speedPercent == percent,
                        { stage(percent) },
                        enabled = enabled && supported(percent),
                    )
                }
            }
            HearthRulerSlider(
                draft.speedPercent, { stage(it) }, state.text("Speed", "السرعة", "速度"),
                "${speedEntryLabel(draft.speedPercent)}%",
                onEditValue = if (enabled) ({ entry = SpeedEntry.PERCENT }) else null,
                range = CRAFT_MIN_QUICK_SPEED..CRAFT_MAX_QUICK_SPEED,
                step = .1f,
                enabled = enabled,
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HearthButton(
                    state.text("Set duration", "حدّد المدة", "设置时长"), { entry = SpeedEntry.FRAMES },
                    Modifier.hearthTag("craft.speed.duration"), compact = true,
                    enabled = enabled, variant = HearthButtonVariant.Secondary,
                )
                HearthChoiceChip(
                    state.text("Reverse", "عكس", "反向"), draft.reverse,
                    { stage(draft.speedPercent, !draft.reverse) }, enabled = enabled,
                )
                HearthButton(
                    state.text("Reset", "إعادة ضبط", "重置"), { stage(100f, false) },
                    enabled = enabled && supported(100f) && (draft.reverse || draft.speedPercent != 100f),
                    variant = HearthButtonVariant.Quiet, compact = true,
                )
            }
            if (impact.pair != null && !supported(25f)) Text(
                state.text(
                    "Some slower speeds would put video and audio out of sync. Make space on both tracks first.",
                    "بعض السرعات البطيئة تفقد التزامن بين الصوت والفيديو. وفّر مساحة على المسارين أولاً.",
                    "部分低速设置会导致音画不同步。请先在两个轨道上留出空间。",
                ),
                style = HearthType.caption, color = HearthColors.ember,
            )
            CraftVideoSpeedImpactPanel(state, clip, state.videoSpeedImpact, draft.speedPercent, draft.ripple)
        }
    }
}

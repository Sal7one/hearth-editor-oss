package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** Only static uniform Motion scale is edited; independent dimensions and keyframes stay intact. */
@Composable
internal fun CraftVideoScaleControl(
    state: CraftWorkspaceState,
    clip: CraftClip,
    snapshot: CraftVideoScaleSnapshot?,
    onAction: (CraftAction) -> Unit,
) {
    val tool = state.tools.firstOrNull { it.id == CRAFT_VIDEO_SCALE_COMMAND }
    val key = CraftVideoParameterKey(clip.id, CraftVideoProperty.SCALE)
    val draft = state.videoParameterDrafts[key] as? CraftVideoParameterValue.Scale
    val otherDrafts = !craftVideoParameterDraftsCompatible(clip.id, state.draftCount, state.videoParameterDrafts)
    val committed = snapshot?.percent?.takeIf { it.isFinite() && it in 0f..CRAFT_VIDEO_SCALE_MAX }
    val value = draft?.percent ?: committed
    val inClip = craftVideoClipContains(clip.start, clip.duration, state.time)
    val singleSelection = craftVideoParameterSingleSelection(state.clips, clip.id)
    val enabled = !state.photo && singleSelection && clip.selected && clip.track.startsWith("V") && clip.enabled == true &&
        clip.trackLocked == false && clip.trackEnabled == true &&
        !state.busy && !state.playing && state.timelineSeekReady && inClip &&
        tool?.enabled == true && tool.previewable && committed != null && snapshot != null &&
        !snapshot.animated && snapshot.uniform && !otherDrafts && value != null
    var fullRange by rememberSaveable(state.projectId, clip.id) { mutableStateOf(false) }
    // Keep an existing value above 300% visible; merely switching range never changes the edit.
    val useFullRange = fullRange || (value ?: 0f) > 300f
    fun stage(percent: Float) {
        onAction(CraftAction.SetVideoParameter(key, CraftVideoParameterValue.Scale(percent)))
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HearthRulerSlider(
            value ?: 100f,
            ::stage,
            state.text("Clip scale", "حجم المقطع", "剪辑缩放"),
            value?.let { "$it%" } ?: "—",
            range = 0f..(if (useFullRange) CRAFT_VIDEO_SCALE_MAX else 300f),
            step = .1f,
            enabled = enabled,
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(25, 50, 75, 100, 150, 200).forEach { percent ->
                HearthChoiceChip("$percent%", value == percent.toFloat(), { stage(percent.toFloat()) }, enabled = enabled)
            }
        }
        if (draft != null)
            HearthButton(
                state.text("Remove scale change", "إزالة تغيير الحجم", "移除缩放更改"),
                { onAction(CraftAction.RemoveVideoParameter(key)) },
                variant = HearthButtonVariant.Quiet,
                enabled = !state.busy,
                compact = true,
            )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            HearthChoiceChip(
                state.text("0–300%", "٠–٣٠٠٪", "0–300%"),
                !useFullRange,
                { fullRange = false },
                enabled = (value ?: 0f) <= 300f,
            )
            HearthChoiceChip(
                state.text("0–10000%", "٠–١٠٠٠٠٪", "0–10000%"),
                useFullRange,
                { fullRange = true },
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            HearthIconButton(
                HearthIconName.Remove,
                state.text("Decrease scale by 1%", "تقليل الحجم ١٪", "缩小 1%"),
                { value?.let { stage((it - 1f).coerceAtLeast(0f)) } },
                enabled = enabled && value != null && value > 0f,
            )
            HearthIconButton(
                HearthIconName.Add,
                state.text("Increase scale by 1%", "زيادة الحجم ١٪", "放大 1%"),
                { value?.let { stage((it + 1f).coerceAtMost(CRAFT_VIDEO_SCALE_MAX)) } },
                enabled = enabled && value != null && value < CRAFT_VIDEO_SCALE_MAX,
            )
        }
        val explanation = when {
            !singleSelection -> state.text(
                "Select exactly one clip to edit its scale.",
                "اختر مقطعاً واحداً لتعديل حجمه.",
                "请选择一个剪辑以编辑缩放。",
            )
            clip.trackLocked == null || clip.trackEnabled == null || clip.enabled == null -> state.text(
                "Clip or track state is unavailable.",
                "حالة المقطع أو المسار غير متاحة.",
                "无法获取剪辑或轨道状态。",
            )
            clip.trackLocked != false || clip.trackEnabled != true -> state.text(
                "Unlock and enable this track to edit the clip.",
                "افتح المسار وفعّله لتعديل المقطع.",
                "请解锁并启用此轨道以编辑剪辑。",
            )
            clip.enabled != true -> state.text(
                "Enable this clip to preview its scale.",
                "فعّل هذا المقطع لمعاينة حجمه.",
                "请启用此剪辑以预览缩放。",
            )
            tool?.enabled != true || !tool.previewable -> state.text(
                "Scale preview is unavailable in this session.",
                "معاينة الحجم غير متاحة في هذه الجلسة.",
                "此会话无法预览缩放。",
            )
            snapshot?.animated == true -> state.text(
                "Keyframed scale cannot be edited here yet.",
                "لا يمكن تعديل الحجم ذي الإطارات الرئيسية هنا بعد.",
                "此处暂不能编辑带关键帧的缩放。",
            )
            snapshot?.uniform == false -> state.text(
                "This clip uses separate width and height scales; they cannot be edited here yet.",
                "يستخدم هذا المقطع حجمين مختلفين للعرض والارتفاع ولا يمكن تعديله هنا بعد.",
                "此剪辑的宽高缩放不同，暂不能在此编辑。",
            )
            otherDrafts -> state.text(
                "Apply or cancel the other preview before changing this clip.",
                "طبّق المعاينة الأخرى أو ألغها قبل تعديل هذا المقطع.",
                "请先应用或取消其他预览，再编辑此剪辑。",
            )
            !inClip -> state.text(
                "Move the playhead onto this clip to preview scale.",
                "انقل رأس التشغيل إلى المقطع لمعاينة الحجم.",
                "将播放头移到此剪辑上以预览缩放。",
            )
            committed == null || snapshot == null -> state.text(
                "Scale information is unavailable for this clip.",
                "معلومات حجم هذا المقطع غير متاحة.",
                "无法获取此剪辑的缩放信息。",
            )
            else -> state.text(
                "100% is the clip's neutral scale. Preview, then apply or cancel.",
                "١٠٠٪ هو الحجم الأصلي للمقطع. عاين ثم طبّق أو ألغِ.",
                "100% 为剪辑的默认缩放。预览后应用或取消。",
            )
        }
        Text(explanation, style = HearthType.caption, color = HearthColors.textSecondary)
    }
}

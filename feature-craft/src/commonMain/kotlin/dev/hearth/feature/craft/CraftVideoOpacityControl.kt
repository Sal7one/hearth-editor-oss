package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType

/**
 * A focused control for the selected clip's intrinsic FilmCraft opacity.
 * `snapshot` must come from this clip's native inspection; unknown, disabled or animated
 * values stay disabled until a keyframe-aware inspector can represent them.
 */
@Composable
internal fun CraftVideoOpacityControl(
    state: CraftWorkspaceState,
    clip: CraftClip,
    snapshot: CraftVideoOpacitySnapshot?,
    onAction: (CraftAction) -> Unit,
) {
    val tool = state.tools.firstOrNull { it.id == CRAFT_VIDEO_OPACITY_COMMAND }
    val key = CraftVideoParameterKey(clip.id, CraftVideoProperty.OPACITY)
    val draft = state.videoParameterDrafts[key] as? CraftVideoParameterValue.Opacity
    val otherDrafts = !craftVideoParameterDraftsCompatible(clip.id, state.draftCount, state.videoParameterDrafts)
    val committed = snapshot?.value?.takeIf { it.isFinite() && it in 0f..100f }
    val animated = snapshot?.animated
    val value = draft?.percent ?: committed
    val inClip = craftVideoClipContains(clip.start, clip.duration, state.time)
    val singleSelection = craftVideoParameterSingleSelection(state.clips, clip.id)
    val enabled = !state.photo && singleSelection && clip.selected && clip.track.startsWith("V") && clip.enabled == true &&
        clip.trackLocked == false && clip.trackEnabled == true &&
        !state.busy && !state.playing && state.timelineSeekReady && inClip &&
        tool?.enabled == true && tool.previewable && committed != null && animated == false &&
        !otherDrafts && value != null
    Column(Modifier.fillMaxWidth()) {
        HearthRulerSlider(
            value ?: 100f,
            { opacity ->
                onAction(CraftAction.SetVideoParameter(key, CraftVideoParameterValue.Opacity(opacity)))
            },
            state.text("Clip opacity", "شفافية المقطع", "剪辑不透明度"),
            value?.let { "$it%" } ?: "—",
            range = 0f..100f,
            step = 1f,
            enabled = enabled,
        )
        if (draft != null)
            HearthButton(
                state.text("Remove opacity change", "إزالة تغيير الشفافية", "移除不透明度更改"),
                { onAction(CraftAction.RemoveVideoParameter(key)) },
                variant = HearthButtonVariant.Quiet,
                enabled = !state.busy,
                compact = true,
            )
        val explanation = when {
            !singleSelection -> state.text(
                "Select exactly one clip to edit its opacity.",
                "اختر مقطعاً واحداً لتعديل شفافيته.",
                "请选择一个剪辑以编辑不透明度。",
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
                "Enable this clip to preview its opacity.",
                "فعّل هذا المقطع لمعاينة شفافيته.",
                "请启用此剪辑以预览不透明度。",
            )
            tool?.enabled != true || !tool.previewable -> state.text(
                "Opacity preview is unavailable in this session.",
                "معاينة الشفافية غير متاحة في هذه الجلسة.",
                "此会话无法预览不透明度。",
            )
            animated == true -> state.text(
                "Keyframed opacity cannot be edited here yet.",
                "لا يمكن تعديل الشفافية ذات الإطارات الرئيسية هنا بعد.",
                "此处暂不能编辑带关键帧的不透明度。",
            )
            otherDrafts -> state.text(
                "Apply or cancel the other preview before changing this clip.",
                "طبّق المعاينة الأخرى أو ألغها قبل تعديل هذا المقطع.",
                "请先应用或取消其他预览，再编辑此剪辑。",
            )
            !inClip -> state.text(
                "Move the playhead onto this clip to preview opacity.",
                "انقل رأس التشغيل إلى المقطع لمعاينة الشفافية.",
                "将播放头移到此剪辑上以预览不透明度。",
            )
            committed == null || animated == null -> state.text(
                "Opacity information is unavailable for this clip.",
                "معلومات الشفافية غير متاحة لهذا المقطع.",
                "无法获取此剪辑的不透明度信息。",
            )
            else -> state.text(
                "Preview changes here, then apply or cancel them.",
                "عاين التغييرات هنا، ثم طبّقها أو ألغها.",
                "在此预览更改，然后应用或取消。",
            )
        }
        Text(explanation, style = HearthType.caption, color = HearthColors.textSecondary)
    }
}

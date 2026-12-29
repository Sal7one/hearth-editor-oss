package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthChoiceChip
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType

/** Slider uses an inspected static Motion value; keyframed or unknown values remain read-only. */
@Composable
internal fun CraftVideoRotationControl(
    state: CraftWorkspaceState,
    clip: CraftClip,
    snapshot: CraftVideoRotationSnapshot?,
    onAction: (CraftAction) -> Unit,
) {
    val tool = state.tools.firstOrNull { it.id == CRAFT_VIDEO_ROTATION_COMMAND }
    val key = CraftVideoParameterKey(clip.id, CraftVideoProperty.ROTATION)
    val draft = state.videoParameterDrafts[key] as? CraftVideoParameterValue.Rotation
    val otherDrafts = !craftVideoParameterDraftsCompatible(clip.id, state.draftCount, state.videoParameterDrafts)
    val committed = snapshot?.degrees?.takeIf { it.isFinite() && it in -180f..180f }
    val animated = snapshot?.animated
    val value = draft?.degrees ?: committed
    val inClip = craftVideoClipContains(clip.start, clip.duration, state.time)
    val singleSelection = craftVideoParameterSingleSelection(state.clips, clip.id)
    val enabled = !state.photo && singleSelection && clip.selected && clip.track.startsWith("V") && clip.enabled == true &&
        clip.trackLocked == false && clip.trackEnabled == true &&
        !state.busy && !state.playing && state.timelineSeekReady && inClip &&
        tool?.enabled == true && tool.previewable && committed != null && animated == false &&
        !otherDrafts && value != null
    Column(Modifier.fillMaxWidth()) {
        HearthRulerSlider(
            value ?: 0f,
            { degrees ->
                onAction(CraftAction.SetVideoParameter(key, CraftVideoParameterValue.Rotation(degrees)))
            },
            state.text("Clip rotation", "تدوير المقطع", "剪辑旋转"),
            value?.let { "$it°" } ?: "—",
            range = -180f..180f,
            step = .1f,
            enabled = enabled,
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(-90, -45, 0, 45, 90, 180).forEach { angle ->
                HearthChoiceChip("$angle°", value == angle.toFloat(), {
                    onAction(CraftAction.SetVideoParameter(key, CraftVideoParameterValue.Rotation(angle.toFloat())))
                }, enabled = enabled)
            }
        }
        if (draft != null)
            HearthButton(
                state.text("Remove rotation change", "إزالة تغيير التدوير", "移除旋转更改"),
                { onAction(CraftAction.RemoveVideoParameter(key)) },
                variant = HearthButtonVariant.Quiet,
                enabled = !state.busy,
                compact = true,
            )
        val explanation = when {
            !singleSelection -> state.text(
                "Select exactly one clip to edit its rotation.",
                "اختر مقطعاً واحداً لتعديل تدويره.",
                "请选择一个剪辑以编辑旋转。",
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
                "Enable this clip to preview its rotation.",
                "فعّل هذا المقطع لمعاينة تدويره.",
                "请启用此剪辑以预览旋转。",
            )
            tool?.enabled != true || !tool.previewable -> state.text(
                "Rotation preview is unavailable in this session.",
                "معاينة التدوير غير متاحة في هذه الجلسة.",
                "此会话无法预览旋转。",
            )
            animated == true -> state.text(
                "Keyframed rotation cannot be edited here yet.",
                "لا يمكن تعديل التدوير ذي الإطارات الرئيسية هنا بعد.",
                "此处暂不能编辑带关键帧的旋转。",
            )
            otherDrafts -> state.text(
                "Apply or cancel the other preview before changing this clip.",
                "طبّق المعاينة الأخرى أو ألغها قبل تعديل هذا المقطع.",
                "请先应用或取消其他预览，再编辑此剪辑。",
            )
            !inClip -> state.text(
                "Move the playhead onto this clip to preview rotation.",
                "انقل رأس التشغيل إلى المقطع لمعاينة التدوير.",
                "将播放头移到此剪辑上以预览旋转。",
            )
            committed == null || animated == null -> state.text(
                "Rotation is unavailable here for this clip.",
                "لا يمكن تعديل تدوير هذا المقطع هنا.",
                "此处无法编辑此剪辑的旋转。",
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

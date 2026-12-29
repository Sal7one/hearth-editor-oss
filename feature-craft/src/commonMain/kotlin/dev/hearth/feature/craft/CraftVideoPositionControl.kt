package dev.hearth.feature.craft

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlin.math.round

/** Nudge a selected clip's inspected, static Motion position in sequence-frame pixels. */
@Composable
internal fun CraftVideoPositionControl(
    state: CraftWorkspaceState,
    clip: CraftClip,
    snapshot: CraftVideoPositionSnapshot?,
    onAction: (CraftAction) -> Unit,
) {
    val tool = state.tools.firstOrNull { it.id == CRAFT_VIDEO_POSITION_COMMAND }
    val key = CraftVideoParameterKey(clip.id, CraftVideoProperty.POSITION)
    val draft = state.videoParameterDrafts[key] as? CraftVideoParameterValue.Position
    val otherDrafts = !craftVideoParameterDraftsCompatible(clip.id, state.draftCount, state.videoParameterDrafts)
    val value = draft?.point ?: snapshot?.point
    val inClip = craftVideoClipContains(clip.start, clip.duration, state.time)
    val singleSelection = craftVideoParameterSingleSelection(state.clips, clip.id)
    val enabled = craftEditableVideoPosition(state, clip.id) != null
    var step by rememberSaveable(state.projectId, clip.id) { mutableIntStateOf(10) }
    @Composable
    fun RowScope.Nudge(label: String, dx: Double, dy: Double) {
        val next = value?.let { craftVideoPositionMove(it, dx, dy) }
        val available = enabled && next != null
        val move: () -> Unit = {
            next?.let { onAction(CraftAction.SetVideoParameter(key, CraftVideoParameterValue.Position(it))) }
        }
        PhotoHoldRepeatButton(
            label, "$label · $step px", available,
            onStep = move,
            modifier = Modifier.weight(1f).semantics {
                role = Role.Button
                if (available) onClick { move(); true } else disabled()
            },
        )
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(state.text("Clip position", "موضع المقطع", "剪辑位置"), style = HearthType.label, color = HearthColors.textPrimary)
        Text(
            value?.let { "X ${round(it.x * 100) / 100} px   ·   Y ${round(it.y * 100) / 100} px" } ?: "—",
            style = HearthType.numeric,
            color = HearthColors.textSecondary,
        )
        if (!inClip && singleSelection && !state.busy && !state.playing && state.draftCount == 0) {
            HearthButton(
                state.text("Go to clip start", "انتقل إلى بداية المقطع", "跳到剪辑开头"),
                { onAction(CraftAction.Seek(clip.start)) },
                enabled = !state.previewBusy && state.timelineSeekReady,
                variant = HearthButtonVariant.Secondary,
                compact = true,
            )
        }
        if (enabled && state.width > 0 && state.height > 0) {
            val center = CraftVideoPosition(state.width * .5, state.height * .5)
            HearthButton(
                state.text("Center anchor", "توسيط نقطة الارتكاز", "居中锚点"),
                { onAction(CraftAction.SetVideoParameter(key, CraftVideoParameterValue.Position(center))) },
                enabled = !state.previewBusy && value != center,
                variant = HearthButtonVariant.Secondary,
                compact = true,
            )
        }
        if (draft != null)
            HearthButton(
                state.text("Remove position change", "إزالة تغيير الموضع", "移除位置更改"),
                { onAction(CraftAction.RemoveVideoParameter(key)) },
                variant = HearthButtonVariant.Quiet,
                enabled = !state.busy,
                compact = true,
            )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(1, 10, 100).forEach { option ->
                HearthChoiceChip("$option px", option == step, { step = option })
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Nudge(state.text("← Left", "← يسار", "← 左"), -step.toDouble(), 0.0)
            Nudge(state.text("→ Right", "→ يمين", "→ 右"), step.toDouble(), 0.0)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Nudge(state.text("↑ Up", "↑ أعلى", "↑ 上"), 0.0, -step.toDouble())
            Nudge(state.text("↓ Down", "↓ أسفل", "↓ 下"), 0.0, step.toDouble())
        }
        val explanation = when {
            !singleSelection -> state.text(
                "Select exactly one clip to edit its position.",
                "اختر مقطعاً واحداً لتعديل موضعه.",
                "请选择一个剪辑以编辑位置。",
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
                "Enable this clip to preview its position.",
                "فعّل هذا المقطع لمعاينة موضعه.",
                "请启用此剪辑以预览位置。",
            )
            tool?.enabled != true || !tool.previewable -> state.text(
                "Position preview is unavailable in this session.",
                "معاينة الموضع غير متاحة في هذه الجلسة.",
                "此会话无法预览位置。",
            )
            snapshot?.animated == true -> state.text(
                "Keyframed position cannot be edited here yet.",
                "لا يمكن تعديل الموضع ذي الإطارات الرئيسية هنا بعد.",
                "此处暂不能编辑带关键帧的位置。",
            )
            otherDrafts -> state.text(
                "Apply or cancel the other preview before changing this clip.",
                "طبّق المعاينة الأخرى أو ألغها قبل تعديل هذا المقطع.",
                "请先应用或取消其他预览，再编辑此剪辑。",
            )
            !inClip -> state.text(
                "Move the playhead onto this clip to preview its position.",
                "انقل رأس التشغيل إلى المقطع لمعاينة موضعه.",
                "将播放头移到此剪辑上以预览位置。",
            )
            snapshot == null -> state.text(
                "Position information is unavailable for this clip.",
                "معلومات موضع هذا المقطع غير متاحة.",
                "无法获取此剪辑的位置信息。",
            )
            else -> state.text(
                "Drag the anchor on the monitor. Release to preview. Fine turns off center snapping.",
                "اسحب نقطة الارتكاز على الشاشة وأفلت للمعاينة. الوضع الدقيق يعطّل المحاذاة للمركز.",
                "在监视器上拖动锚点，松手后预览。微调模式关闭中心吸附。",
            )
        }
        Text(explanation, style = HearthType.caption, color = HearthColors.textSecondary)
    }
}

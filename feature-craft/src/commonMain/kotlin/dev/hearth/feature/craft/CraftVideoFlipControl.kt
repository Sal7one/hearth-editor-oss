package dev.hearth.feature.craft

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** Adds one flip to a known effect stack as a staged edit, never on entry. */
@Composable
internal fun CraftVideoFlipControl(
    state: CraftWorkspaceState,
    clip: CraftClip,
    snapshot: CraftVideoFlipSnapshot?,
    onAction: (CraftAction) -> Unit,
) {
    val tool = state.tools.firstOrNull { it.id == CRAFT_VIDEO_FLIP_COMMAND }
    val raw = state.parameters[CRAFT_VIDEO_FLIP_COMMAND]
    val draft = raw?.let { craftVideoFlipDraft(clip.id, it) }
    val safeDraft = craftVideoFlipDraftsSafe(clip.id, state.draftCount, state.stagedTools, raw)
    val target = !state.photo && craftVideoParameterSingleSelection(state.clips, clip.id) &&
        clip.selected && clip.track.startsWith("V") && clip.enabled == true &&
        clip.trackLocked == false && clip.trackEnabled == true && clip.id.toLongOrNull()?.let { it > 0 } == true
    val inClip = craftVideoClipContains(clip.start, clip.duration, state.time)
    val available = target && snapshot != null && safeDraft && !state.busy && !state.previewBusy &&
        !state.playing && state.timelineSeekReady && inClip && tool?.enabled == true && tool.previewable
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(state.text("Flip clip", "عكس المقطع", "翻转剪辑"), style = HearthType.title, color = HearthColors.textPrimary)
        if (!target || snapshot == null || !safeDraft || tool?.enabled != true || tool.previewable != true) {
            Text(
                tool?.reason?.takeIf { it.isNotBlank() } ?: state.text(
                    "Select one enabled video clip with a known effect stack. Apply or cancel other changes first.",
                    "اختر مقطع فيديو مفعلاً بمؤثرات معروفة، وطبّق التغييرات الأخرى أو ألغِها أولاً.",
                    "请选择一个效果堆栈已知的已启用视频剪辑，并先应用或取消其他更改。",
                ),
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
        } else {
            for (axis in CraftVideoFlipAxis.entries) {
                val present = snapshot.contains(axis)
                val label = when (axis) {
                    CraftVideoFlipAxis.HORIZONTAL -> state.text("Horizontal flip", "عكس أفقي", "水平翻转")
                    CraftVideoFlipAxis.VERTICAL -> state.text("Vertical flip", "عكس رأسي", "垂直翻转")
                }
                HearthButton(
                    label,
                    { craftVideoFlipParameters(clip.id, axis)?.let {
                        onAction(CraftAction.Parameters(CRAFT_VIDEO_FLIP_COMMAND, it))
                    } },
                    enabled = available && !present,
                    variant = HearthButtonVariant.Secondary, compact = true,
                )
                if (present) Text(
                    state.text("Already in the effect stack; adding it twice could reverse the result.", "موجود بالفعل في قائمة المؤثرات؛ قد تؤدي إضافته مرتين إلى عكس النتيجة.", "效果堆栈中已有此效果；重复添加可能抵消效果。"),
                    style = HearthType.caption, color = HearthColors.textSecondary,
                )
            }
            if (draft != null) HearthButton(
                state.text("Remove staged flip", "إزالة العكس المجهز", "移除暂存翻转"),
                { onAction(CraftAction.RemoveDraft(CRAFT_VIDEO_FLIP_COMMAND)) },
                enabled = available, variant = HearthButtonVariant.Quiet, compact = true,
            )
            Text(
                state.text(
                    "Adds a flip effect to this clip. Preview the frame, then apply or cancel; it does not flip the whole timeline.",
                    "يضيف مؤثر عكس لهذا المقطع. عاين الإطار ثم طبّق أو ألغِ؛ لا يعكس الخط الزمني كله.",
                    "为此剪辑添加翻转效果。预览画面后应用或取消；不会翻转整个时间线。",
                ),
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
            if (!inClip) Text(
                state.text("Move the playhead onto this clip to preview the flip.", "انقل المؤشر إلى المقطع لمعاينة العكس.", "将播放头移到此剪辑以预览翻转。"),
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
        }
    }
}

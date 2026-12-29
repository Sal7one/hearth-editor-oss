package dev.hearth.feature.craft

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** Explicitly limited to one unlinked video clip; browsing never mutates the project. */
@Composable
internal fun CraftClipEnabledInspector(
    state: CraftWorkspaceState,
    clip: CraftClip,
    committedEnabled: Boolean?,
    onAction: (CraftAction) -> Unit,
) {
    val command = state.tools.firstOrNull { it.id == CRAFT_CLIP_ENABLED_COMMAND }
    val draft = craftClipEnabledDraft(
        clip.id,
        committedEnabled,
        state.draftCount,
        state.stagedTools,
        state.parameters[CRAFT_CLIP_ENABLED_COMMAND],
    )
    val oneSelected = state.clips.count { it.selected } == 1 && clip.selected
    val targetReady = draft != null && craftClipToggleValid(state.clipToggleContext, state.revision, state.clips, state.time, draft.parameters())
    val canEdit = !state.photo && !state.busy && !state.playing && state.timelineSeekReady && oneSelected && targetReady &&
        command?.enabled == true && command?.previewable == true
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(state.text("Enable clip", "تفعيل المقطع", "启用剪辑"), style = HearthType.title, color = HearthColors.textPrimary)
        if (!oneSelected || draft == null || !targetReady || command?.enabled != true || command?.previewable != true) {
            Text(
                command?.reason?.takeIf { it.isNotBlank() } ?: state.text(
                    "Choose one unlinked video clip on an enabled, unlocked track without transitions. Place the playhead on it and apply or cancel other previews first.",
                    "اختر مقطع فيديو واحداً غير مرتبط على مسار مفعّل وغير مقفل وبلا انتقالات. ضع المؤشر عليه وطبّق المعاينات الأخرى أو ألغها أولاً.",
                    "请选择启用且未锁定、无转场轨道上的一个未链接视频剪辑。将播放头放在剪辑上，并先应用或取消其他预览。",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
        } else {
            Text(
                when {
                    draft.staged && draft.previewEnabled -> state.text("Enable is staged", "تم تجهيز التفعيل", "已暂存启用")
                    draft.staged -> state.text("Disable is staged", "تم تجهيز التعطيل", "已暂存停用")
                    draft.committedEnabled -> state.text("Clip is enabled", "المقطع مفعّل", "剪辑已启用")
                    else -> state.text("Clip is disabled", "المقطع معطّل", "剪辑已停用")
                },
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            HearthButton(
                when {
                    draft.staged -> state.text("Remove staged toggle", "إزالة التغيير المجهز", "移除暂存的切换")
                    draft.committedEnabled -> state.text("Preview disabling", "معاينة التعطيل", "预览停用")
                    else -> state.text("Preview enabling", "معاينة التفعيل", "预览启用")
                },
                {
                    if (draft.staged) onAction(CraftAction.RemoveDraft(CRAFT_CLIP_ENABLED_COMMAND))
                    else onAction(CraftAction.Parameters(CRAFT_CLIP_ENABLED_COMMAND, draft.parameters()))
                },
                enabled = canEdit,
                variant = HearthButtonVariant.Secondary,
                compact = true,
            )
            Text(
                state.text(
                    "Only this video clip is toggled. Linked clips and audio-only clips are unavailable here. Preview shows one frame; Apply saves the change.",
                    "يُبدّل مقطع الفيديو هذا فقط. المقاطع المرتبطة والصوت وحده غير متاحة هنا. تعرض المعاينة إطاراً واحداً ويحفظ التطبيق التغيير.",
                    "只切换此视频剪辑。关联剪辑和纯音频剪辑暂不可用。预览显示一帧，应用保存更改。",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
        }
    }
}

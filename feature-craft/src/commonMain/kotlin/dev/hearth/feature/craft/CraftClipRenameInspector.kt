package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** Text previews a proposed label; the native timeline remains unchanged until Apply. */
@Composable
internal fun CraftClipRenameInspector(
    state: CraftWorkspaceState,
    clip: CraftClip,
    context: CraftClipRenameContext?,
    onAction: (CraftAction) -> Unit,
) {
    val tool = state.tools.firstOrNull { it.id == CRAFT_CLIP_RENAME_COMMAND }
    val raw = state.parameters[CRAFT_CLIP_RENAME_COMMAND]
    val params = when {
        context == null -> null
        raw == null -> craftClipRenameParameters(context, context.name)
        else -> parseCraftParameters(raw)
    }
    val name = if (context != null && params != null) craftClipRenameName(context, params) else null
    val compatible = (state.draftCount == 0 && state.stagedTools.isEmpty()) ||
        (state.draftCount == 1 && state.stagedTools == setOf(CRAFT_CLIP_RENAME_COMMAND))
    val enabled = !state.photo && !state.busy && !state.playing && state.timelineSeekReady &&
        context != null && context.clipId == clip.id && name != null && compatible &&
        tool?.enabled == true && tool.previewable && state.revision == context.revision &&
        state.clips.singleOrNull { it.selected }?.id == context.clipId &&
        clip.track == context.track && clip.trackLocked == false && clip.trackEnabled == true
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(state.text("Rename clip", "إعادة تسمية المقطع", "重命名剪辑"),
            style = HearthType.title, color = HearthColors.textPrimary)
        if (context == null || name == null) {
            Text(state.text("Select one clip on an unlocked, enabled track.",
                "اختر مقطعاً واحداً على مسار مفعّل وغير مقفل.", "请选择启用且未锁定轨道上的一个剪辑。"),
                style = HearthType.caption, color = HearthColors.textSecondary)
            return@Column
        }
        HearthTextField(
            name,
            { text -> craftClipRenameParameters(context, text)?.let { onAction(CraftAction.Parameters(CRAFT_CLIP_RENAME_COMMAND, it.toString())) } },
            state.text("Clip name", "اسم المقطع", "剪辑名称"), Modifier.fillMaxWidth(),
            enabled = enabled,
            error = if (name.isBlank()) state.text("Enter a name", "أدخل اسماً", "请输入名称") else null,
        )
        Text(state.text("The proposed name is shown here. Apply saves it; Cancel keeps the original.",
            "يظهر الاسم المقترح هنا. طبّق لحفظه أو ألغِ للإبقاء على الاسم الأصلي.",
            "此处显示拟定名称。应用后保存，取消则保留原名称。"),
            style = HearthType.caption, color = HearthColors.textSecondary)
    }
}

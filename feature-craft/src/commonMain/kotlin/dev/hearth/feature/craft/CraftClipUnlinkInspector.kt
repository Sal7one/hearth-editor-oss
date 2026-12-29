package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

@Composable
internal fun CraftClipUnlinkInspector(state: CraftWorkspaceState, clip: CraftClip, onAction: (CraftAction) -> Unit) {
    val context = state.clipUnlinkContext
    val command = state.tools.firstOrNull { it.id == CRAFT_CLIP_UNLINK_COMMAND }
    val staged = state.draftCount == 1 && state.stagedTools == setOf(CRAFT_CLIP_UNLINK_COMMAND)
    val compatible = (state.draftCount == 0 && state.stagedTools.isEmpty()) || staged
    val parameters = context?.let(::craftClipUnlinkParameters)
    val ready = context != null && parameters != null && context.selectedId == clip.id &&
        craftClipUnlinkValid(context, state.revision, state.clips, parameters)
    val canEdit = !state.photo && !state.busy && !state.playing && state.timelineSeekReady &&
        compatible && ready && command?.enabled == true && command.previewable
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(state.text("Unlink clip", "فصل ارتباط المقطع", "取消剪辑链接"), style = HearthType.title, color = HearthColors.textPrimary)
        if (context == null || !ready || !compatible || command?.enabled != true || command.previewable != true) {
            Text(
                state.text(
                    "Select one linked clip on unlocked, enabled tracks. Apply or cancel other changes first.",
                    "اختر مقطعاً مرتبطاً على مسارات مفعّلة وغير مقفلة. طبّق التغييرات الأخرى أو ألغها أولاً.",
                    "请选择一个已链接的剪辑，相关轨道须启用且未锁定。请先应用或取消其他更改。",
                ),
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
        } else {
            val partners = context.members.filter { it.clipId != clip.id }.joinToString(", ") {
                "${it.track}: ${it.name.ifBlank { it.clipId }}"
            }
            Text(
                state.text("Linked partners: $partners", "المقاطع المرتبطة: $partners", "链接的伙伴：$partners"),
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
            Text(
                if (context.members.size == 2)
                    state.text("Both clips become independent. Their positions and media stay unchanged.",
                        "سيصبح المقطعان مستقلين، دون تغيير مواضعهما أو وسائطهما.", "两个剪辑将独立，位置和媒体保持不变。")
                else state.text("The selected clip becomes independent; the remaining partners stay linked.",
                    "سيصبح المقطع المحدد مستقلاً؛ وتبقى المقاطع الأخرى مرتبطة.", "所选剪辑将独立，其余伙伴保持链接。"),
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
            if (staged) Text(state.text("Unlink staged · Apply to save", "فصل الارتباط جاهز · طبّق للحفظ", "已暂存取消链接 · 应用以保存"),
                style = HearthType.caption, color = HearthColors.ember)
            HearthButton(
                if (staged) state.text("Remove staged unlink", "إزالة الفصل المجهّز", "移除暂存的取消链接")
                else state.text("Preview unlink", "معاينة فصل الارتباط", "预览取消链接"),
                { if (staged) onAction(CraftAction.RemoveDraft(CRAFT_CLIP_UNLINK_COMMAND))
                  else onAction(CraftAction.Parameters(CRAFT_CLIP_UNLINK_COMMAND, requireNotNull(parameters))) },
                enabled = canEdit, variant = HearthButtonVariant.Secondary, compact = true,
            )
        }
    }
}

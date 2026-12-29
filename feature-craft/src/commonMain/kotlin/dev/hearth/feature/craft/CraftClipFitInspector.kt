package dev.hearth.feature.craft

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** One native selection-bound toggle, reviewed as a draft before it is committed. */
@Composable
internal fun CraftClipFitInspector(
    state: CraftWorkspaceState,
    clip: CraftClip,
    onAction: (CraftAction) -> Unit,
) {
    val context = state.clipFitContext
    val command = state.tools.firstOrNull { it.id == CRAFT_CLIP_FIT_COMMAND }
    val staged = state.draftCount == 1 && state.stagedTools == setOf(CRAFT_CLIP_FIT_COMMAND)
    val compatible = (state.draftCount == 0 && state.stagedTools.isEmpty()) || staged
    val ready = context?.clipId == clip.id && craftClipFitValid(context, state.revision, state.clips, state.time, "{}")
    val enabled = !state.photo && !state.busy && !state.playing && state.timelineSeekReady &&
        compatible && ready && command?.enabled == true && command.previewable
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(state.text("Fit to frame", "الملاءمة مع الإطار", "适合画面"), style = HearthType.title, color = HearthColors.textPrimary)
        if (!compatible || !ready || command?.enabled != true || command.previewable != true) {
            Text(
                state.text(
                    "Select one enabled video clip on an unlocked track, place the playhead on it, and apply or cancel other changes first.",
                    "اختر مقطع فيديو مفعّلاً على مسار غير مقفل، وضع المؤشر عليه، ثم طبّق التغييرات الأخرى أو ألغها أولاً.",
                    "请选择启用且轨道未锁定的视频剪辑，将播放头放在剪辑上，并先应用或取消其他更改。",
                ),
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
        } else {
            Text(
                if (staged) state.text("Fit change staged · Apply to save", "تغيير الملاءمة جاهز · طبّق للحفظ", "已暂存适配更改 · 应用保存")
                else if (context?.fitted == true) state.text("Fit is on", "الملاءمة مفعّلة", "适配已开启")
                else state.text("Fit is off", "الملاءمة متوقفة", "适配已关闭"),
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
            HearthButton(
                when {
                    staged -> state.text("Remove staged fit change", "إزالة تغيير الملاءمة", "移除暂存的适配更改")
                    context?.fitted == true -> state.text("Preview fit off", "معاينة إيقاف الملاءمة", "预览关闭适配")
                    else -> state.text("Preview fit to frame", "معاينة الملاءمة مع الإطار", "预览适合画面")
                },
                {
                    if (staged) onAction(CraftAction.RemoveDraft(CRAFT_CLIP_FIT_COMMAND))
                    else onAction(CraftAction.Parameters(CRAFT_CLIP_FIT_COMMAND, "{}"))
                },
                enabled = enabled, variant = HearthButtonVariant.Secondary, compact = true,
            )
            Text(
                state.text(
                    "Fit preserves the image proportions and combines with the clip’s existing position, rotation and scale. Preview shows one frame.",
                    "تحافظ الملاءمة على أبعاد الصورة وتعمل مع موضع المقطع ودورانه وحجمه الحالي. تعرض المعاينة إطاراً واحداً.",
                    "适配保持图像比例，并结合剪辑现有的位置、旋转和缩放。预览显示一帧。",
                ),
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
        }
    }
}

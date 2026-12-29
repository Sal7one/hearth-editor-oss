package dev.hearth.feature.craft

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.hearth.core.ui.*

@Composable
internal fun CraftVideoMediaSheet(
    state: CraftWorkspaceState,
    close: () -> Unit,
    choose: (CraftAction) -> Unit,
) {
    val time = timelineTime(state.time)
    val ready = !state.busy && !state.previewBusy && !state.playing && state.timelineSeekReady &&
        state.activeVideoSequenceId != null && state.draftCount == 0 && !state.exportActive
    HearthSheet(
        state.text("Add media", "إضافة وسائط", "添加媒体"),
        close, state.text("Close", "إغلاق", "关闭"),
    ) {
        if (!ready) Text(
            if (state.draftCount > 0) state.text("Apply or cancel the current edit first.", "طبّق التعديل الحالي أو ألغِه أولًا.", "请先应用或取消当前编辑。")
            else state.text("Pause and wait for the preview.", "أوقف التشغيل وانتظر المعاينة.", "请暂停并等待预览。"),
            color = HearthColors.ember, style = HearthType.body,
        )
        HearthButton(
            state.text("Insert clips", "إدراج مقاطع", "插入剪辑"), { choose(CraftAction.AddMedia) },
            Modifier.fillMaxWidth().hearthTag("craft.video.insert"), icon = HearthIconName.Video, enabled = ready,
        )
        Text(state.text("Add photos or videos at the cut or after the current clip.",
            "أضف الصور أو الفيديو عند نقطة القص أو بعد المقطع الحالي.", "在剪辑点或当前剪辑之后添加照片或视频。"),
            modifier = Modifier.padding(top = 4.dp, bottom = 14.dp),
            style = HearthType.caption, color = HearthColors.textSecondary)
        HearthButton(
            state.text("Overlay at $time", "تراكب عند $time", "在 $time 叠加"), { choose(CraftAction.AddOverlay) },
            Modifier.fillMaxWidth().hearthTag("craft.video.overlay"), icon = HearthIconName.Layers,
            variant = HearthButtonVariant.Secondary, enabled = ready,
        )
        Text(state.text("Place a photo or silent video on V2 or above. Use Transform to resize and position it.",
            "ضع صورة أو فيديو دون صوت على V2 أو أعلى. استخدم التحويل لتغيير الحجم والموضع.",
            "在 V2 或更高轨道上放置照片或静音视频，使用变换调整大小和位置。"),
            modifier = Modifier.padding(top = 4.dp, bottom = 14.dp),
            style = HearthType.caption, color = HearthColors.textSecondary)
        HearthButton(
            state.text("Audio at $time", "صوت عند $time", "在 $time 添加音频"), { choose(CraftAction.AddSoundtrack) },
            Modifier.fillMaxWidth().hearthTag("craft.video.soundtrack"), icon = HearthIconName.Audio,
            variant = HearthButtonVariant.Secondary, enabled = ready,
        )
        Text(state.text("Mix an audio file on a separate track with the original sound.",
            "امزج ملفًا صوتيًا على مسار مستقل مع الصوت الأصلي.", "在独立轨道上混合音频文件和原声。"),
            modifier = Modifier.padding(top = 4.dp, bottom = 14.dp),
            style = HearthType.caption, color = HearthColors.textSecondary)
    }
}

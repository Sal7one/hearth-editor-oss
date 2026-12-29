package dev.hearth.feature.photo

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import dev.hearth.core.ui.*

/** P06 "As": a flattened still, or a still linked to this photo project for later updates. */
@Composable
internal fun PhotoVideoModeRow(state: PhotoState, linked: Boolean, onLinked: (Boolean) -> Unit) {
    Text(state.text("As", "كـ", "方式"), style = HearthType.label, color = HearthColors.textPrimary)
    PhotoChoiceCard(
        state.text("Flattened image", "صورة مسطحة", "合并图片"),
        state.text(
            "A snapshot of the photo right now, with every layer merged.",
            "لقطة للصورة الآن مع دمج كل الطبقات.",
            "照片当前的快照，所有图层已合并。",
        ),
        !linked,
        !state.busy,
        null,
        "photo.video.mode.flattened",
    ) {
        onLinked(false)
    }
    PhotoChoiceCard(
        state.text("Linked photo project", "مشروع صورة مرتبط", "关联照片项目"),
        state.text(
            "Edits in Photo update the video after you confirm.",
            "تُحدِّث تعديلات الصورة الفيديو بعد تأكيدك.",
            "确认后，照片中的编辑会更新视频。",
        ),
        linked,
        !state.busy,
        null,
        "photo.video.mode.linked",
    ) {
        onLinked(true)
    }
}

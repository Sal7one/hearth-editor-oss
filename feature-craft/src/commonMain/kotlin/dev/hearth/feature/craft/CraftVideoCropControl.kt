package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.hearth.core.ui.*
import kotlin.math.roundToInt

/** A new crop-effect draft; the host must bind it to one reviewed native transaction. */
@Composable
internal fun CraftVideoCropControl(
    state: CraftWorkspaceState,
    clip: CraftClip,
    context: CraftVideoCropContext?,
    draft: CraftVideoCropDraft?,
    compatible: Boolean,
    onDraft: (CraftVideoCropDraft?) -> Unit,
) {
    val draftValid = draft == null || (draft.clipId == clip.id &&
        listOf(draft.left, draft.top, draft.right, draft.bottom).all { it in 0..99 } &&
        draft.left + draft.right < 100 && draft.top + draft.bottom < 100)
    val current = draft?.takeIf { draftValid } ?: CraftVideoCropDraft(clip.id)
    val add = state.tools.firstOrNull { it.id == "effects.apply" }
    val set = state.tools.firstOrNull { it.id == "effects.setParam" }
    val toolsReady = add?.let { it.enabled && it.previewable } == true &&
        set?.let { it.enabled && it.previewable } == true
    // A one-percent candidate tests the same target gates even when all controls are neutral.
    val usable = craftVideoCropPlan(context, state.revision, state.clips, state.time,
        CraftVideoCropDraft(clip.id, left = 1)) != null
    val enabled = !state.photo && !state.busy && !state.playing && state.timelineSeekReady &&
        compatible && draftValid && toolsReady && usable
    fun change(value: CraftVideoCropDraft) {
        if (!enabled) return
        if (value.left == 0 && value.top == 0 && value.right == 0 && value.bottom == 0) {
            onDraft(null)
        } else if (craftVideoCropPlan(context, state.revision, state.clips, state.time, value) != null) {
            onDraft(value)
        }
    }
    Column(Modifier.fillMaxWidth()) {
        Text(state.text("Crop effect", "تأثير القص", "裁剪效果"), style = HearthType.label, color = HearthColors.textPrimary)
        listOf(
            Triple(state.text("Left", "اليسار", "左"), current.left, 99 - current.right) to { n: Int -> current.copy(left = n) },
            Triple(state.text("Top", "الأعلى", "上"), current.top, 99 - current.bottom) to { n: Int -> current.copy(top = n) },
            Triple(state.text("Right", "اليمين", "右"), current.right, 99 - current.left) to { n: Int -> current.copy(right = n) },
            Triple(state.text("Bottom", "الأسفل", "下"), current.bottom, 99 - current.top) to { n: Int -> current.copy(bottom = n) },
        ).forEach { (row, update) ->
            val (label, value, maximum) = row
            HearthRulerSlider(
                value.toFloat(),
                { raw -> if (raw.isFinite()) change(update(raw.roundToInt().coerceIn(0, maximum))) },
                label, "$value%", range = 0f..maximum.coerceAtLeast(1).toFloat(), step = 1f,
                enabled = enabled && maximum > 0,
            )
        }
        if (draft != null)
            HearthButton(
                state.text("Remove crop preview", "إزالة معاينة القص", "移除裁剪预览"),
                { onDraft(null) }, variant = HearthButtonVariant.Quiet, enabled = !state.busy, compact = true,
            )
        val message = when {
            !draftValid -> state.text("The crop draft changed. Cancel and review it again.", "تغيرت مسودة القص. ألغها وراجعها مجدداً.", "裁剪草稿已更改。请取消并重新检查。")
            !compatible -> state.text("Apply or cancel the other preview first.", "طبّق المعاينة الأخرى أو ألغها أولاً.", "请先应用或取消其他预览。")
            !toolsReady -> state.text("Crop preview is unavailable in this session.", "معاينة القص غير متاحة في هذه الجلسة.", "此会话无法预览裁剪。")
            !usable -> state.text(
                "Select one enabled video clip on an unlocked track, with the playhead on it and no existing crop effect.",
                "اختر مقطع فيديو واحداً مفعّلاً على مسار غير مقفل، وضع رأس التشغيل عليه، دون تأثير قص موجود.",
                "请选择未锁定轨道上一个已启用且没有裁剪效果的视频剪辑，并将播放头放在该剪辑上。",
            )
            else -> state.text(
                "Masks the clip edges without changing the sequence size. Preview all sides, then Apply or Cancel.",
                "يحجب حواف المقطع دون تغيير حجم التسلسل. عاين كل الجهات ثم طبّق أو ألغِ.",
                "遮盖剪辑边缘，不改变序列尺寸。预览所有边后应用或取消。",
            )
        }
        Text(message, style = HearthType.caption, color = HearthColors.textSecondary)
    }
}

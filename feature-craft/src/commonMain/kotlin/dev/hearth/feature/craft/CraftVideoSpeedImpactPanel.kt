package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthType

internal fun speedImpactTime(ticks: Long): String {
    val ticksPerSecond = 254_016_000_000L
    val ticksPerMs = ticksPerSecond / 1000
    val ms = ticks / ticksPerMs + if (ticks % ticksPerMs >= ticksPerMs / 2) 1L else 0L
    return "${ms / 1000}.${(ms % 1000).toString().padStart(3, '0')} s"
}

/** Read-only timing review for the speed inspector; it never creates or applies a draft. */
@Composable
internal fun CraftVideoSpeedImpactPanel(
    state: CraftWorkspaceState,
    clip: CraftClip,
    snapshot: CraftVideoSpeedImpactSnapshot?,
    speedPercent: Float,
    ripple: Boolean,
) {
    val target = !state.photo && craftVideoParameterSingleSelection(state.clips, clip.id) &&
        snapshot != null && clip.id == snapshot.clipId && clip.start == snapshot.start && clip.duration == snapshot.duration &&
        clip.selected && clip.track.startsWith("V") && clip.enabled == true &&
        clip.trackLocked == false && clip.trackEnabled == true
    val impact = if (target && snapshot != null)
        craftVideoSpeedImpact(snapshot, state.revision, speedPercent, ripple) else null
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(state.text("Timing review", "مراجعة التوقيت", "时长预览"), style = HearthType.label, color = HearthColors.textPrimary)
        if (impact == null || snapshot == null) {
            Text(
                if (ripple) state.text(
                    "Ripple can move other clips. Timing is not calculated here.",
                    "قد يحرك تحريك التالي مقاطع أخرى. لا يُحسب التوقيت هنا.",
                    "波纹调整可能移动其他剪辑，此处不计算时长。",
                ) else state.text(
                    "Timing review needs an enabled clip with known source and neighboring clip details.",
                    "تتطلب مراجعة التوقيت مقطعاً مفعلاً مع بيانات المصدر والمقطع التالي.",
                    "时长预览需要一个已启用的剪辑，并知道源片段及相邻剪辑信息。",
                ),
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
        } else {
            Text(
                "${speedImpactTime(impact.beforeDuration)} → ${speedImpactTime(impact.proposedDuration)}",
                style = HearthType.label, color = HearthColors.textPrimary,
            )
            val frame = snapshot.minDuration
            val before = (impact.beforeDuration - 1) / frame + 1
            val after = impact.frameCount(frame)
            val end = speedImpactTime(snapshot.start + impact.proposedDuration)
            Text(
                state.text("$before → $after frames · Ends at $end",
                    "$before → $after إطار · ينتهي عند $end",
                    "$before → $after 帧 · 结束于 $end"),
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
            if (impact.clippedByNext) Text(
                state.text(
                    "The next clip limits this duration. The end of the source will be omitted.",
                    "يحد المقطع التالي هذه المدة؛ سيُحذف بعض محتوى المصدر من المقطع.",
                    "下一个剪辑限制了时长；部分源素材将不会出现在剪辑中。",
                ),
                style = HearthType.caption, color = HearthColors.ember,
            )
            Text(
                state.text(
                    "Other clips stay in place. Apply to play the new speed.",
                    "تبقى المقاطع الأخرى في مكانها. طبّق التعديل للتشغيل بالسرعة الجديدة.",
                    "其他剪辑保持原位。应用后可按新速度播放。",
                ),
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
        }
    }
}

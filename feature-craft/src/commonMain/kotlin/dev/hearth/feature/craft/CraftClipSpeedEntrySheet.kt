package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** The sheet is local input. Only Preview sends a native command, preserving reverse and the audio pair. */
@Composable
internal fun CraftSpeedEntrySheet(
    state: CraftWorkspaceState,
    snapshot: CraftVideoSpeedImpactSnapshot,
    draft: CraftClipSpeedDraft,
    mode: SpeedEntry,
    enabled: Boolean,
    close: () -> Unit,
    stage: (Float) -> Unit,
) {
    val frames = mode == SpeedEntry.FRAMES
    val current = craftVideoSpeedImpact(snapshot, state.revision, draft.speedPercent, false)
    val initial = if (frames) current?.frameCount(snapshot.minDuration)?.toString().orEmpty()
        else speedEntryLabel(draft.speedPercent)
    var raw by remember(mode) { mutableStateOf(initial) }
    val rate = snapshot.entryRate(state.revision, mode, raw)
    val proposed = rate?.let { craftVideoSpeedImpact(snapshot, state.revision, it, false) }
    val canPreview = enabled && rate != null && rate != draft.speedPercent && (raw != initial || current?.clippedByNext == true)
    fun submit() {
        if (rate != null && canPreview) stage(rate)
    }
    HearthSheet(
        if (frames) state.text("Set duration", "حدّد المدة", "设置时长")
        else state.text("Set speed", "حدّد السرعة", "设置速度"),
        close, state.text("Close", "إغلاق", "关闭"),
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthTextField(
                raw, { if (it.length <= 14) raw = it },
                if (frames) state.text("Length in frames", "المدة بالإطارات", "时长（帧）")
                else state.text("Speed (%)", "السرعة (%)", "速度 (%)"),
                Modifier.fillMaxWidth().hearthTag("craft.speed.entry"),
                enabled = enabled, numeric = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (frames) KeyboardType.Number else KeyboardType.Decimal,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                supportingText = if (frames) snapshot.frameBounds()?.let { "${it.first} – ${it.last}" } else "25 – 400%",
                error = when {
                    raw.isBlank() || rate != null -> null
                    frames -> state.text("Enter a whole frame count in range.", "أدخل عدد إطارات صحيحًا ضمن النطاق.", "请输入范围内的整数帧数。")
                    else -> state.text("Use up to two decimals and leave room before the next cut.",
                        "استخدم منزلتين عشريتين على الأكثر واترك مساحة قبل القطع التالي.",
                        "最多保留两位小数，并在下个剪辑点前留出空间。")
                },
            )
            if (frames) {
                val entered = normalizeDigitsAndUnits(raw).toLongOrNull()
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (delta in listOf(-1L, 1L)) {
                        val target = entered?.plus(delta)
                        val step = if (delta < 0) "−1" else "+1"
                        HearthButton(
                            state.text("$step f", "$step إطار", "$step 帧"), { raw = target.toString() },
                            enabled = enabled && target != null && snapshot.speedForFrames(state.revision, target) != null,
                            variant = HearthButtonVariant.Secondary, compact = true,
                        )
                    }
                    snapshot.nextCutFrames(state.revision)?.let { next ->
                        HearthButton(
                            state.text("Fit to next cut", "حتى القطع التالي", "适配下个剪辑点"),
                            { raw = next.toString() }, Modifier.hearthTag("craft.speed.fit"),
                            enabled = enabled && entered != next, variant = HearthButtonVariant.Secondary, compact = true,
                        )
                    }
                }
            }
            if (proposed != null && rate != null) {
                val count = proposed.frameCount(snapshot.minDuration)
                val length = speedImpactTime(proposed.proposedDuration)
                val speed = speedEntryLabel(rate)
                Text(state.text("$speed% · $count frames · $length", "$speed% · $count إطار · $length",
                    "$speed% · $count 帧 · $length"), style = HearthType.label, color = HearthColors.textPrimary)
            }
            HearthButton(state.text("Preview", "معاينة", "预览"), { submit() },
                Modifier.fillMaxWidth().hearthTag("craft.speed.preview"), enabled = canPreview)
        }
    }
}

package dev.hearth.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

enum class HearthFeedbackTone {
    Info,
    Success,
    Warning,
    Error,
}

@Composable
fun HearthFeedback(
    message: String,
    modifier: Modifier = Modifier,
    tone: HearthFeedbackTone = HearthFeedbackTone.Info,
) {
    val (tint, icon) =
        when (tone) {
            HearthFeedbackTone.Info -> HearthColors.video to HearthIconName.Info
            HearthFeedbackTone.Success -> HearthColors.success to HearthIconName.Shield
            HearthFeedbackTone.Warning -> HearthColors.warning to HearthIconName.Warning
            HearthFeedbackTone.Error -> HearthColors.danger to HearthIconName.Error
        }
    Surface(
        modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = tint.copy(alpha = .08f),
        shape = HearthShapes.field,
        border = BorderStroke(1.dp, tint.copy(alpha = .4f)),
    ) {
        Row(
            Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HearthIcon(icon, null, tint = tint)
            Text(message, style = HearthType.body, color = HearthColors.textPrimary)
        }
    }
}

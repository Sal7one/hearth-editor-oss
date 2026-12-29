package dev.hearth.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** Remains visible when no healthy projects can be listed. */
@Composable
internal fun ProjectAttentionCard(count: Int, copy: HomeCopy, onReview: () -> Unit) {
    if (count <= 0) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HearthButton(
            copy.attention(count),
            onReview,
            Modifier.fillMaxWidth().hearthTag("home.recovery"),
            icon = HearthIconName.Warning,
            variant = HearthButtonVariant.Secondary,
        )
        Text(copy.recoveryHint, style = HearthType.caption, color = HearthColors.textSecondary)
    }
}

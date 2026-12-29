package dev.hearth.feature.workflows

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthCard
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthIconButton
import dev.hearth.core.ui.HearthIconName
import dev.hearth.core.ui.HearthType

@Composable
internal fun StudioCard(
    title: String,
    detail: String,
    deleteLabel: String,
    onDelete: () -> Unit,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    HearthCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        title,
                        style = HearthType.headline,
                        color = HearthColors.textPrimary,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(detail, style = HearthType.caption, color = HearthColors.textSecondary)
                }
                HearthIconButton(HearthIconName.Delete, deleteLabel, onDelete)
            }
            content()
        }
    }
}

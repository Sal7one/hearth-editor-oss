package dev.hearth.core.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun HearthSelectionHeader(
    title: String,
    subtitle: String?,
    kind: HearthMediaKind,
    doneLabel: String,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val largeText = LocalDensity.current.fontScale >= 1.5f
    if (largeText) {
        Column(
            modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HearthIcon(kind.icon, null, tint = kind.tint)
                Column(Modifier.weight(1f)) {
                    Text(title, style = HearthType.headline, color = HearthColors.textPrimary)
                    subtitle?.let {
                        Text(it, style = HearthType.caption, color = HearthColors.textSecondary)
                    }
                }
            }
            HearthButton(
                doneLabel,
                onDone,
                modifier = Modifier.align(Alignment.End),
                variant = HearthButtonVariant.Secondary,
                icon = HearthIconName.Check,
                compact = true,
            )
        }
        return
    }
    Row(
        modifier.fillMaxWidth().padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HearthIcon(kind.icon, null, tint = kind.tint)
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = HearthType.headline,
                color = HearthColors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            subtitle?.let {
                Text(it, style = HearthType.caption, color = HearthColors.textSecondary)
            }
        }
        HearthButton(
            doneLabel,
            onDone,
            variant = HearthButtonVariant.Secondary,
            icon = HearthIconName.Check,
            compact = true,
        )
    }
}

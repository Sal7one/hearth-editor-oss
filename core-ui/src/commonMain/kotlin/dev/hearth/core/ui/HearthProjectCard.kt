package dev.hearth.core.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun HearthProjectCard(
    title: String,
    subtitle: String,
    kind: HearthMediaKind,
    kindLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    attention: String? = null,
    thumbnail: (@Composable BoxScope.() -> Unit)? = null,
) {
    HearthCard(modifier, onClick) {
        Box {
            HearthThumbnailSlot(
                kind,
                title,
                Modifier.fillMaxWidth().aspectRatio(4f / 3f),
                thumbnail,
            )
            HearthBadge(
                kindLabel,
                Modifier.align(Alignment.TopStart).padding(6.dp),
                kind.icon,
                kind.tint,
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            title,
            style = HearthType.headline,
            color = HearthColors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(subtitle, style = HearthType.caption, color = HearthColors.textSecondary)
        attention?.let {
            HearthBadge(
                it,
                Modifier.padding(top = 6.dp),
                HearthIconName.Warning,
                HearthColors.warning,
            )
        }
    }
}

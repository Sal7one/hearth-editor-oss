package dev.hearth.feature.home

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.*
import dev.hearth.core.model.*
import dev.hearth.core.ui.*

@Composable
internal fun WorkspaceCard(
    photo: Boolean,
    copy: HomeCopy,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = if (photo) HearthColors.photo else HearthColors.video
    Column(
        modifier
            .clip(RoundedCornerShape(26.dp))
            .background(HearthColors.surface2)
            .border(1.dp, accent.copy(alpha = .25f), RoundedCornerShape(26.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(6.dp)
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(.85f).clip(RoundedCornerShape(21.dp))) {
            WorkspaceArtwork(photo, Modifier.fillMaxSize())
            MediaTypeBadge(photo, if (photo) copy.photo else copy.video, Modifier.padding(10.dp))
            if (!photo)
                HearthIcon(
                    HearthIconName.Play,
                    null,
                    Modifier.align(Alignment.Center).size(44.dp),
                    HearthColors.textPrimary,
                )
        }
        Column(
            Modifier.padding(horizontal = 10.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                if (photo) copy.photo else copy.video,
                style = HearthType.displayLarge,
                color = HearthColors.textPrimary,
            )
            Text(
                if (photo) copy.photoCaption else copy.videoCaption,
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (photo) copy.openPhoto else copy.openVideo,
                    style = HearthType.label,
                    color = accent,
                    modifier = Modifier.weight(1f),
                )
                HearthIcon(HearthIconName.Forward, null, tint = accent)
            }
        }
    }
}

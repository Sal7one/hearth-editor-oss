package dev.hearth.feature.home

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.*
import dev.hearth.core.model.*
import dev.hearth.core.ui.*

@Composable
internal fun MediaTypeBadge(photo: Boolean, label: String, modifier: Modifier = Modifier) {
    Row(
        modifier
            .background(HearthColors.background.copy(alpha = .8f), RoundedCornerShape(40.dp))
            .border(
                1.dp,
                (if (photo) HearthColors.photo else HearthColors.video).copy(alpha = .6f),
                RoundedCornerShape(40.dp),
            )
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        HearthIcon(
            if (photo) HearthIconName.Photo else HearthIconName.Video,
            null,
            Modifier.size(15.dp),
        )
        Text(label, style = HearthType.caption, color = HearthColors.textPrimary)
    }
}

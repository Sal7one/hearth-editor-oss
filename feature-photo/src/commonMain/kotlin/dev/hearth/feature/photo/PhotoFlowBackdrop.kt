package dev.hearth.feature.photo

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** Read-only context behind export and handoff sheets; all actions live in the sheet. */
@Composable
internal fun PhotoFlowBackdrop(
    state: PhotoState,
    image: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    val largeText = LocalDensity.current.fontScale >= 1.5f
    Column(modifier.alpha(.46f).padding(horizontal = 16.dp)) {
        if (!largeText) {
            Text(
                state.project.title,
                style = HearthType.title,
                color = HearthColors.textPrimary,
                modifier = Modifier.padding(top = 16.dp),
            )
            Text(
                state.text("Saved photo", "صورة محفوظة", "已保存的照片"),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
        }
        Box(
            Modifier.fillMaxWidth().weight(1f).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            image(Modifier.fillMaxSize())
        }
    }
}

package dev.hearth.feature.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics

/** The enclosing card names the project and owns its action; its pixels are decorative. */
@Composable
internal fun DecorativeProjectThumbnail(
    projectId: String,
    modifier: Modifier = Modifier,
    thumbnail: @Composable (String, Modifier) -> Unit,
) {
    Box(modifier.clearAndSetSemantics {}) { thumbnail(projectId, Modifier.fillMaxSize()) }
}

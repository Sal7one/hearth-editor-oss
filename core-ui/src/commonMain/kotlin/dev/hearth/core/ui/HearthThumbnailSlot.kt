package dev.hearth.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * Callers supply real media; absent content is an explicit kind placeholder, never a stock preview.
 */
@Composable
fun HearthThumbnailSlot(
    kind: HearthMediaKind,
    label: String,
    modifier: Modifier = Modifier,
    content: (@Composable BoxScope.() -> Unit)? = null,
) {
    Box(
        modifier.clip(HearthShapes.image).background(kind.fill).semantics {
            contentDescription = label
        },
        contentAlignment = Alignment.Center,
    ) {
        if (content == null) HearthIcon(kind.icon, null, Modifier.size(32.dp), kind.tint)
        else content()
    }
}

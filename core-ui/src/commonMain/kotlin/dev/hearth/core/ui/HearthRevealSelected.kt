package dev.hearth.core.ui

import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced

/** Keep the selected item visible inside a scrolling row after layout or text-size changes. */
@Composable
internal fun Modifier.revealWhenSelected(id: String, selected: Boolean, sizeKey: Any): Modifier {
    val requester = remember(id) { BringIntoViewRequester() }
    var placed by remember(id) { mutableStateOf(false) }
    LaunchedEffect(selected, sizeKey, placed) {
        if (selected && placed) requester.bringIntoView()
    }
    return bringIntoViewRequester(requester).onPlaced { placed = true }
}

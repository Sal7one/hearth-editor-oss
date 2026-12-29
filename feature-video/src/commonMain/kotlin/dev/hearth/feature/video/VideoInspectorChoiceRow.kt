package dev.hearth.feature.video

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/** A single-choice inspector strip that keeps full labels available at large text sizes. */
private val LocalFocusedInspectorChoice =
    compositionLocalOf<MutableState<String?>> { error("VideoInspectorChoiceRow is required") }

@Composable
internal fun VideoInspectorChoiceRow(content: @Composable RowScope.() -> Unit) {
    val focusedChoice = remember { mutableStateOf<String?>(null) }
    CompositionLocalProvider(LocalFocusedInspectorChoice provides focusedChoice) {
        Row(
            Modifier.selectableGroup().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

/** Reveal both restored selection and keyboard focus within an inspector choice strip. */
@Composable
internal fun Modifier.revealInspectorChoice(
    id: String,
    selected: Boolean,
    focused: Boolean,
): Modifier {
    val fontScale = LocalDensity.current.fontScale
    val focusedChoice = LocalFocusedInspectorChoice.current
    val requester = remember(id) { BringIntoViewRequester() }
    var placed by remember(id) { mutableStateOf(false) }
    val shouldReveal = focused || (selected && focusedChoice.value == null)
    LaunchedEffect(shouldReveal, fontScale, placed) {
        if (shouldReveal && placed) requester.bringIntoView()
    }
    return bringIntoViewRequester(requester)
        .onPlaced { placed = true }
        .onFocusChanged {
            if (it.isFocused) focusedChoice.value = id
            else if (focusedChoice.value == id) focusedChoice.value = null
        }
}

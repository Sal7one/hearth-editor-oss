package dev.hearth.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

enum class HearthSheetHeight(val fraction: Float) {
    Peek(.30f),
    Half(.55f),
    Full(.92f),
}

/**
 * Focus starts on Close. Pass [focusReturnRequester] when the invoking control stays mounted.
 * [header] stays above the scrolling body for current operation feedback.
 * [footer] stays below the scrolling body for peer actions that need separate button variants.
 * With [dismissOnDrag] false the sheet ignores drags and flings, so a fast scroll inside a long
 * body cannot close it; it then closes with the system Back button or its own Back control.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HearthSheet(
    title: String,
    onDismissRequest: () -> Unit,
    closeLabel: String,
    modifier: Modifier = Modifier,
    height: HearthSheetHeight = HearthSheetHeight.Half,
    primaryAction: HearthAction? = null,
    focusReturnRequester: FocusRequester? = null,
    footer: (@Composable () -> Unit)? = null,
    header: (@Composable () -> Unit)? = null,
    dismissOnDrag: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val closeFocusRequester = remember { FocusRequester() }
    DisposableEffect(focusReturnRequester) {
        onDispose {
            // The invoking route may have disappeared while the modal was open.
            focusReturnRequester?.let { runCatching { it.requestFocus() } }
        }
    }
    val fraction = if (LocalDensity.current.fontScale >= 1.5f) .92f else height.fraction
    val body: @Composable (Modifier) -> Unit = { placement ->
        LaunchedEffect(closeFocusRequester) { closeFocusRequester.requestFocus() }
        Column(
            modifier
                .then(placement)
                .fillMaxWidth()
                .fillMaxHeight(fraction)
                .background(HearthColors.surface2, HearthShapes.sheet)
                .semantics { paneTitle = title }
                .padding(16.dp)
        ) {
            // The pill invites a drag; do not show it on a sheet that ignores drags.
            if (dismissOnDrag) Box(
                Modifier.align(Alignment.CenterHorizontally)
                    .width(32.dp)
                    .height(4.dp)
                    .background(HearthColors.line, HearthShapes.pill)
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (!dismissOnDrag) HearthIconButton(
                    HearthIconName.Back,
                    closeLabel,
                    onDismissRequest,
                    Modifier.focusRequester(closeFocusRequester),
                )
                Text(
                    title,
                    Modifier.weight(1f),
                    style = HearthType.title,
                    color = HearthColors.textPrimary,
                )
                if (dismissOnDrag) HearthIconButton(
                    HearthIconName.Close,
                    closeLabel,
                    onDismissRequest,
                    Modifier.focusRequester(closeFocusRequester),
                )
            }
            header?.invoke()
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), content = content)
            primaryAction?.let {
                HearthButton(
                    it.label,
                    it.onClick,
                    Modifier.fillMaxWidth().padding(top = 12.dp),
                    icon = it.icon,
                    enabled = it.enabled,
                )
            }
            footer?.let { fixedFooter ->
                Column(Modifier.fillMaxWidth().padding(top = 12.dp)) { fixedFooter() }
            }
        }
    }
    // A sheet that must not be dragged uses the plain dialog: it has no drag or fling
    // handling at all, and Back and the scrim still close it.
    if (LocalHearthReducedMotion.current || !dismissOnDrag) {
        Dialog(
            onDismissRequest = onDismissRequest,
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Box(
                    Modifier.matchParentSize().pointerInput(onDismissRequest) {
                        detectTapGestures(onTap = { onDismissRequest() })
                    }
                )
                body(
                    Modifier.align(Alignment.BottomCenter).pointerInput(Unit) {
                        // Keep taps in blank sheet space from dismissing through the scrim.
                        detectTapGestures(onTap = {})
                    }
                )
            }
        }
    } else
        ModalBottomSheet(
            onDismissRequest = onDismissRequest,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            shape = HearthShapes.sheet,
            containerColor = HearthColors.surface2,
            dragHandle = null,
        ) {
            body(Modifier)
        }
}

package dev.hearth.feature.photo

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlinx.coroutines.delay

/**
 * P05: format, size, quality and location choices for the SAF save and the share sheet. The host
 * receives the complete choice with each action; the size estimate is shown only once the host has
 * measured it.
 */
@Composable
fun PhotoExportScreen(
    state: PhotoState,
    onAction: (PhotoAction) -> Unit,
    modifier: Modifier = Modifier,
    image: @Composable (Modifier) -> Unit,
) {
    var settings by
        rememberSaveable(stateSaver = PhotoExportSettingsSaver) {
            mutableStateOf(PhotoExportSettings())
        }
    var customInputValid by rememberSaveable { mutableStateOf(true) }
    val target = settings.target(state.width, state.height)
    val pixels = target as? PhotoExportTarget.Pixels
    val ready = pixels != null && (settings.size != PhotoExportSize.CUSTOM || customInputValid)
    val latestAction by rememberUpdatedState(onAction)
    LaunchedEffect(settings, ready, state.project, state.width, state.height, state.busy) {
        if (!ready || state.busy || pixels == null) return@LaunchedEffect
        if (state.exportEstimate?.matches(settings, pixels) == true) return@LaunchedEffect
        // Restarting this effect on every change debounces slider drags and typing.
        delay(ESTIMATE_DEBOUNCE_MS)
        latestAction(PhotoAction.EstimateExport(settings))
    }
    BoxWithConstraints(
        modifier.fillMaxSize().background(HearthColors.background).safeDrawingPadding()
    ) {
        val largeText = LocalDensity.current.fontScale >= 1.5f
        val maxSheetHeight = maxHeight * (if (largeText) .90f else .78f)
        Column(Modifier.fillMaxSize()) {
            PhotoFlowBackdrop(state, image, Modifier.weight(1f))
            Column(
                Modifier.fillMaxWidth()
                    .heightIn(max = maxSheetHeight)
                    .clip(HearthShapes.sheet)
                    .background(HearthColors.surface2)
                    .semantics {
                        paneTitle = state.text("Export photo", "تصدير الصورة", "导出照片")
                    }
                    .padding(16.dp)
            ) {
                PhotoFlowSheetHeader(
                    state.text("Export photo", "تصدير الصورة", "导出照片"),
                    state.text("Close export", "إغلاق التصدير", "关闭导出"),
                ) {
                    onAction(PhotoAction.Page(PhotoPage.EDITOR))
                }
                Column(
                    Modifier.weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    PhotoExportSummaryRow(state, settings, target, image)
                    PhotoExportOptions(
                        state,
                        settings,
                        target,
                        { settings = it },
                        { customInputValid = it },
                    )
                    PhotoExportMetadataRow(state, settings) { settings = it }
                    PhotoExportSecondaryActions(state, onAction)
                }
                PhotoExportPrimaryActions(state, settings, ready, onAction)
            }
        }
    }
}

private const val ESTIMATE_DEBOUNCE_MS = 500L

/** Process death restores the same choice; anything unreadable falls back to the defaults. */
internal val PhotoExportSettingsSaver =
    Saver<PhotoExportSettings, Any>(
        save = { it.encode() },
        restore = { PhotoExportSettings.decode(it as? List<*>) },
    )

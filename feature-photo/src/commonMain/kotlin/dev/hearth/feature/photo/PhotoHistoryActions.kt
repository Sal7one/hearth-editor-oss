package dev.hearth.feature.photo

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.*
import dev.hearth.core.ui.*
import dev.hearth.editor.core.*

@Composable
internal fun PhotoHistoryActions(
    state: PhotoState,
    onAction: (PhotoAction) -> Unit,
    draftDirty: Boolean = false,
) {
    HearthIconButton(
        HearthIconName.Undo,
        state.text("Undo", "تراجع", "撤销"),
        { onAction(PhotoAction.Undo) },
        enabled = !state.busy && !draftDirty && state.project.photoEdits.isNotEmpty(),
    )
    HearthIconButton(
        HearthIconName.Redo,
        state.text("Redo", "إعادة", "重做"),
        { onAction(PhotoAction.Redo) },
        enabled = !state.busy && !draftDirty && state.project.redoEdits.isNotEmpty(),
    )
    HearthButton(
        state.text("Export", "تصدير", "导出"),
        { onAction(PhotoAction.Page(PhotoPage.EXPORT)) },
        Modifier.hearthTag("photo.export"),
        compact = true,
        enabled = !state.busy && !draftDirty,
    )
}

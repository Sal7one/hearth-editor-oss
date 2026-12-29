package dev.hearth.feature.photo

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import dev.hearth.core.ui.*
import dev.hearth.editor.core.*

@Composable
internal fun PhotoEditorHeader(
    state: PhotoState,
    onAction: (PhotoAction) -> Unit,
    draftDirty: Boolean = false,
) {
    val large = androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.4f
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            HearthIconButton(
                HearthIconName.Back,
                state.text("Back", "رجوع", "返回"),
                { onAction(PhotoAction.Back) },
                enabled = !state.busy,
            )
            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                Text(
                    state.project.title,
                    style = HearthType.headline,
                    color = HearthColors.textPrimary,
                    maxLines = if (large) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!state.busy && !draftDirty)
                        HearthIcon(
                            HearthIconName.Check,
                            null,
                            Modifier.size(14.dp),
                            HearthColors.success,
                        )
                    Text(
                        if (state.busy) state.text("Saving…", "جارٍ الحفظ…", "正在保存…")
                        else if (draftDirty)
                            state.text("Preview · not saved", "معاينة · لم تُحفظ", "预览 · 未保存")
                        else state.text("Saved", "محفوظ", "已保存"),
                        style = HearthType.caption,
                        color = HearthColors.textTertiary,
                        modifier = Modifier.padding(start = if (state.busy) 0.dp else 4.dp),
                    )
                }
            }
            if (!large) PhotoHistoryActions(state, onAction, draftDirty)
        }
        if (large)
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.End,
            ) {
                PhotoHistoryActions(state, onAction, draftDirty)
            }
    }
}

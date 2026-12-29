package dev.hearth.feature.craft

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

@Composable
internal fun CraftExportScreen(
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    HearthScaffold(
        modifier.hearthTag("screen.craft.export"),
        topBar = {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HearthIconButton(
                    HearthIconName.Back,
                    state.text("Back to editor", "العودة إلى المحرر", "返回编辑器"),
                    onBack,
                    enabled = !state.busy,
                )
                Text(
                    if (state.photo) state.text("Export photo", "تصدير الصورة", "导出照片")
                    else state.text("Export video", "تصدير الفيديو", "导出视频"),
                    style = HearthType.title,
                    color = HearthColors.textPrimary,
                )
            }
        },
    ) {
        val scroll = rememberScrollState()
        LaunchedEffect(state.exportActive, state.exportRetryAvailable) {
            if (state.exportActive || state.exportRetryAvailable) scroll.scrollTo(0)
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val image = if (state.photo) state.committedImage ?: state.image else state.image
                if (image != null) {
                    Image(
                        image, null,
                        Modifier.size(88.dp, 68.dp).clip(HearthShapes.field).background(HearthColors.surface2),
                        contentScale = ContentScale.Fit,
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(state.title, style = HearthType.label, color = HearthColors.textPrimary)
                    if (state.width > 0 && state.height > 0) {
                        Text("${state.width} × ${state.height}", style = HearthType.caption, color = HearthColors.textSecondary)
                    }
                }
            }
            CraftWorkspaceStatus(state, onAction)
            CraftExportPanel(
                state = state,
                onAction = onAction,
                onExportLayersZip = if (state.photo && state.layers.size > 1) {
                    { visibleOnly -> onAction(CraftAction.ExportAllLayersZip(visibleOnly)) }
                } else null,
            )
        }
    }
}

@Composable
internal fun CraftDraftExportConfirmation(
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
    onClose: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(state.text("Apply edits before export?", "تطبيق التعديلات قبل التصدير؟", "导出前应用编辑？")) },
        text = { Text(state.text(
            "Apply the current preview to include these edits in your file.",
            "طبّق المعاينة الحالية لتضمين هذه التعديلات في ملفك.",
            "应用当前预览以在文件中包含这些编辑。",
        )) },
        confirmButton = {
            HearthButton(
                state.text("Apply and continue", "تطبيق ومتابعة", "应用并继续"),
                { onClose(); onAction(CraftAction.ApplyAndOpenExport) },
                enabled = craftCanApply(state),
                compact = true,
            )
        },
        dismissButton = {
            HearthButton(
                state.text("Keep editing", "متابعة التحرير", "继续编辑"),
                onClose,
                variant = HearthButtonVariant.Quiet,
                compact = true,
            )
        },
    )
}

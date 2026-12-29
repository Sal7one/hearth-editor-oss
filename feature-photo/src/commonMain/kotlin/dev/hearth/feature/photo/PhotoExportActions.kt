package dev.hearth.feature.photo

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

@Composable
internal fun PhotoExportPrimaryActions(
    state: PhotoState,
    settings: PhotoExportSettings,
    ready: Boolean,
    onAction: (PhotoAction) -> Unit,
) {
    val save = state.text("Save to Gallery", "حفظ في المعرض", "保存到相册")
    val enabled = !state.busy && ready
    if (LocalDensity.current.fontScale >= 1.5f) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthButton(
                save,
                { onAction(PhotoAction.SaveImageAs(settings)) },
                Modifier.fillMaxWidth().hearthTag("photo.export.save"),
                icon = HearthIconName.Download,
                enabled = enabled,
            )
            HearthButton(
                state.text("Share", "مشاركة", "分享"),
                { onAction(PhotoAction.ShareImageAs(settings)) },
                Modifier.fillMaxWidth().hearthTag("photo.export.share"),
                icon = HearthIconName.Share,
                variant = HearthButtonVariant.Secondary,
                enabled = enabled,
                compact = true,
            )
        }
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthButton(
                save,
                { onAction(PhotoAction.SaveImageAs(settings)) },
                Modifier.weight(1f).hearthTag("photo.export.save"),
                icon = HearthIconName.Download,
                enabled = enabled,
            )
            HearthButton(
                state.text("Share", "مشاركة", "分享"),
                { onAction(PhotoAction.ShareImageAs(settings)) },
                Modifier.hearthTag("photo.export.share"),
                icon = HearthIconName.Share,
                variant = HearthButtonVariant.Secondary,
                enabled = enabled,
            )
        }
    }
}

@Composable
internal fun PhotoExportSecondaryActions(state: PhotoState, onAction: (PhotoAction) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (state.projectBundleAvailable)
            HearthButton(
                state.text("Save editable project", "حفظ مشروع قابل للتعديل", "保存可编辑项目"),
                { onAction(PhotoAction.SaveProject) },
                Modifier.fillMaxWidth(),
                icon = HearthIconName.Library,
                variant = HearthButtonVariant.Secondary,
                enabled = !state.busy,
            )
        PhotoExportVideoCard(state) { onAction(PhotoAction.Page(PhotoPage.USE_IN_VIDEO)) }
    }
}

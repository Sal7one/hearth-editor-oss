package dev.hearth.feature.home

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** A normal platform file request; no project exists until validated import succeeds. */
@Composable
internal fun FirstLaunchFileActions(
    copy: HomeCopy,
    editableProjectsAvailable: Boolean,
    onAction: (HomeAction) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val browse: @Composable (Modifier) -> Unit = { modifier ->
            HearthButton(
                copy.browseFiles,
                { onAction(HomeAction.BrowseFiles) },
                modifier.hearthTag("home.browse_files"),
                icon = HearthIconName.Folder,
                variant = HearthButtonVariant.Secondary,
            )
        }
        val sample: @Composable (Modifier) -> Unit = { modifier ->
            HearthButton(
                copy.sample,
                {},
                modifier.hearthTag("home.sample"),
                icon = HearthIconName.Video,
                variant = HearthButtonVariant.Secondary,
                enabled = false,
            )
        }
        if (LocalDensity.current.fontScale > 1.35f) {
            browse(Modifier.fillMaxWidth())
            sample(Modifier.fillMaxWidth())
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                browse(Modifier.weight(1f))
                sample(Modifier.weight(1f))
            }
        }
        if (editableProjectsAvailable) {
            HearthButton(
                copy.openEditableProject,
                { onAction(HomeAction.OpenEditableProject) },
                Modifier.fillMaxWidth().hearthTag("home.open_editable_project"),
                icon = HearthIconName.Library,
                variant = HearthButtonVariant.Secondary,
            )
            Text(
                copy.openEditableProjectHint,
                style = HearthType.caption,
                color = HearthColors.textTertiary,
            )
        }
        Text(copy.sampleUnavailable, style = HearthType.caption, color = HearthColors.textTertiary)
    }
}

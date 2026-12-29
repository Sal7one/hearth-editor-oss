package dev.hearth.feature.home

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

@Composable
internal fun LibraryEmptyState(
    emptyLibrary: Boolean,
    copy: HomeCopy,
    onAction: (HomeAction) -> Unit,
    onClearFilters: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 16.dp).hearthTag("library.empty"),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        HearthEmptyState(
            if (emptyLibrary) copy.empty else copy.noResults,
            if (emptyLibrary) copy.emptyHint else copy.noResultsHint,
            HearthIconName.Library,
        )
        if (emptyLibrary) {
            HomeQuickActions(copy, onAction)
            HearthButton(
                copy.browseFiles,
                { onAction(HomeAction.BrowseFiles) },
                Modifier.fillMaxWidth().hearthTag("library.browse_files"),
                icon = HearthIconName.Folder,
                variant = HearthButtonVariant.Secondary,
            )
        } else
            HearthButton(
                copy.clearFilters,
                onClearFilters,
                Modifier.fillMaxWidth().hearthTag("library.clear_filters"),
                icon = HearthIconName.Close,
                variant = HearthButtonVariant.Secondary,
            )
    }
}

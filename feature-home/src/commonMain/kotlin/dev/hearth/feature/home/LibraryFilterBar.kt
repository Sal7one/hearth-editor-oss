package dev.hearth.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.hearthTag

@Composable
internal fun LibraryFilterBar(
    selected: LibraryFilter,
    copy: HomeCopy,
    onSelect: (LibraryFilter) -> Unit,
) {
    // Reflow the three choices instead of hiding the active filter beyond a scroll edge.
    // No bring-into-view request: restoring a filter must preserve the Library's vertical position.
    FlowRow(
        Modifier.fillMaxWidth().selectableGroup().hearthTag("library.filters"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LibraryFilter.entries.forEach { filter ->
            HearthChoiceChip(
                when (filter) {
                    LibraryFilter.ALL -> copy.allMedia
                    LibraryFilter.PHOTOS -> copy.photos
                    LibraryFilter.VIDEOS -> copy.videos
                },
                filter == selected,
                { onSelect(filter) },
                Modifier.hearthTag("library.filter.${filter.name.lowercase()}").semantics {
                    role = Role.RadioButton
                },
            )
        }
    }
}

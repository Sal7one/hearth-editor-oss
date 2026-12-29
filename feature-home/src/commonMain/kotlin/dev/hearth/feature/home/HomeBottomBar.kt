package dev.hearth.feature.home

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthBottomNav
import dev.hearth.core.ui.HearthIconName
import dev.hearth.core.ui.HearthNavItem

/** Content-sized items scroll at large text sizes instead of truncating in fixed thirds. */
@Composable
internal fun HomeBottomBar(selected: Int, copy: HomeCopy, onAction: (HomeAction) -> Unit) {
    val items =
        listOf(
            HearthNavItem("home", copy.home, HearthIconName.Home),
            HearthNavItem("agents", copy.agents, HearthIconName.Sparkles),
            HearthNavItem("library", copy.library, HearthIconName.Library),
            HearthNavItem("jobs", copy.jobs, HearthIconName.Jobs),
        )
    HearthBottomNav(
        items,
        items[selected.coerceIn(items.indices)].id,
        { id ->
            onAction(
                when (id) {
                    "agents" -> HomeAction.Agents
                    "library" -> HomeAction.Library
                    "jobs" -> HomeAction.Jobs
                    else -> HomeAction.Home
                }
            )
        },
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

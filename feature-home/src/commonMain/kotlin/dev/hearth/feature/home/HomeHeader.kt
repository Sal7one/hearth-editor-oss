package dev.hearth.feature.home

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hearth.core.ui.*

@Composable
internal fun HomeHeader(
    copy: HomeCopy,
    onSettings: () -> Unit,
    onSearch: (() -> Unit)? = null,
    languageLabel: String? = null,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        val stackActions = maxWidth < 420.dp && LocalDensity.current.fontScale > 1.35f
        val actions: @Composable () -> Unit = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (languageLabel != null)
                    HearthButton(
                        languageLabel,
                        onSettings,
                        Modifier.hearthTag("home.language"),
                        icon = HearthIconName.Globe,
                        variant = HearthButtonVariant.Quiet,
                        compact = true,
                    )
                else {
                    onSearch?.let {
                        HearthIconButton(
                            HearthIconName.Search,
                            copy.search,
                            it,
                            Modifier.hearthTag("home.search"),
                        )
                    }
                    HearthIconButton(
                        HearthIconName.Settings,
                        copy.settings,
                        onSettings,
                        Modifier.hearthTag("home.settings"),
                    )
                }
            }
        }
        if (stackActions)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                HomeWordmark()
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) { actions() }
            }
        else
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HomeWordmark(Modifier.weight(1f))
                actions()
            }
    }
}

// See TRADEMARKS.md for use of the editor wordmark as branding.
@Composable
private fun HomeWordmark(modifier: Modifier = Modifier) {
    Row(
        modifier.hearthTag("home.wordmark"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HearthLogo(Modifier.size(28.dp))
        Text(
            "Hearth",
            style = HearthType.displayLarge.copy(fontSize = 22.sp, lineHeight = 26.sp),
            color = HearthColors.textPrimary,
        )
    }
}

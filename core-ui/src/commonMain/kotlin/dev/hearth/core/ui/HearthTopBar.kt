package dev.hearth.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun HearthTopBar(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    backLabel: String = "Back",
    actions: List<HearthAction> = emptyList(),
    modifier: Modifier = Modifier,
) {
    val largeText = LocalDensity.current.fontScale >= 1.5f
    if (largeText) {
        val primary = actions.firstOrNull { it.emphasized }
        val secondary = actions.filterNot { it.id == primary?.id }
        Column(
            modifier.fillMaxWidth().background(HearthColors.background).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                onBack?.let { HearthIconButton(HearthIconName.Back, backLabel, it) }
                Column(Modifier.weight(1f)) {
                    Text(title, color = HearthColors.textPrimary, style = HearthType.headline)
                    subtitle?.let {
                        Text(it, color = HearthColors.textSecondary, style = HearthType.caption)
                    }
                }
            }
            if (actions.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        secondary.forEach { action -> TopBarAction(action, labelled = true) }
                    }
                    primary?.let { TopBarAction(it, labelled = true) }
                }
            }
        }
        return
    }
    Row(
        modifier
            .fillMaxWidth()
            .background(HearthColors.background)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        onBack?.let { HearthIconButton(HearthIconName.Back, backLabel, it) }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = HearthColors.textPrimary,
                style = HearthType.headline,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            subtitle?.let {
                Text(
                    it,
                    color = HearthColors.textSecondary,
                    style = HearthType.caption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(
            Modifier.widthIn(max = 192.dp).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            actions.forEach { action -> TopBarAction(action, labelled = false) }
        }
    }
}

@Composable
private fun TopBarAction(action: HearthAction, labelled: Boolean) {
    if (labelled || action.emphasized)
        HearthButton(
            action.label,
            action.onClick,
            icon = if (labelled) action.icon else null,
            variant =
                if (action.emphasized) HearthButtonVariant.Primary
                else HearthButtonVariant.Secondary,
            enabled = action.enabled,
            compact = true,
        )
    else
        HearthIconButton(
            action.icon,
            action.label,
            action.onClick,
            enabled = action.enabled,
            selected = action.selected,
        )
}

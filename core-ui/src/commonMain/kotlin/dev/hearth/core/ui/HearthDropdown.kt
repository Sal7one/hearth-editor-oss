package dev.hearth.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

data class HearthDropdownOption(val id: String, val label: String, val detail: String = "")

private fun dropdownOptionTag(id: String): String {
    val tag = "dropdown.option.$id"
    // Option IDs can come from native labels or external catalogs. Keep supported selectors
    // stable and give other IDs a bounded suffix without changing the ID sent to onSelect.
    return if (isHearthAutomationTag(tag)) tag
        else "dropdown.option.id.${id.hashCode().toUInt().toString(16)}"
}

/** A labelled, keyboard-accessible choice with a bounded scrolling popup and wrapping labels. */
@Composable
fun HearthDropdown(
    label: String,
    options: List<HearthDropdownOption>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var expanded by remember { mutableStateOf(false) }
    val current = options.firstOrNull { it.id == selectedId }
    LaunchedEffect(enabled) { if (!enabled) expanded = false }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        Surface(
            onClick = { expanded = !expanded },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            shape = HearthShapes.card,
            color = HearthColors.surface3,
            border =
                BorderStroke(1.dp, if (expanded) HearthColors.selection else HearthColors.line),
        ) {
            Row(
                Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(label, style = HearthType.caption, color = HearthColors.textSecondary)
                    Text(
                        current?.label.orEmpty(),
                        style = HearthType.body,
                        color = HearthColors.textPrimary,
                    )
                }
                HearthIcon(
                    HearthIconName.ChevronDown,
                    null,
                    Modifier.size(20.dp),
                    HearthColors.textSecondary,
                )
            }
        }
        DropdownMenu(
            expanded,
            { expanded = false },
            Modifier.width(maxWidth).heightIn(max = 360.dp),
            containerColor = HearthColors.surface2,
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(
                                option.label,
                                style = HearthType.body,
                                color = HearthColors.textPrimary,
                            )
                            if (option.detail.isNotEmpty())
                                Text(
                                    option.detail,
                                    style = HearthType.caption,
                                    color = HearthColors.textSecondary,
                                )
                        }
                    },
                    onClick = {
                        expanded = false
                        onSelect(option.id)
                    },
                    modifier =
                        Modifier.semantics { selected = selectedId == option.id }
                            .hearthTag(dropdownOptionTag(option.id)),
                    trailingIcon =
                        if (selectedId == option.id)
                            ({
                                HearthIcon(
                                    HearthIconName.Check,
                                    null,
                                    Modifier.size(20.dp),
                                    HearthColors.photo,
                                )
                            })
                        else null,
                )
            }
        }
    }
}

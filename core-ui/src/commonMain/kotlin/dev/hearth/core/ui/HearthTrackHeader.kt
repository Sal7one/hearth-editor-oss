package dev.hearth.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
fun HearthTrackHeader(
    id: String,
    name: String,
    kind: HearthMediaKind,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    muted: Boolean = false,
    locked: Boolean = false,
    accessibilityLabel: String = "$id $name",
) {
    Surface(
        onClick = onClick,
        color = if (selected) HearthColors.surface3 else HearthColors.surface1,
        shape = HearthShapes.image,
        border = if (selected) BorderStroke(2.dp, HearthColors.selection) else null,
        modifier =
            modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp).semantics {
                this.selected = selected
                contentDescription = accessibilityLabel
            },
    ) {
        Column(
            Modifier.padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            HearthIcon(kind.icon, null, Modifier.size(20.dp), kind.tint)
            HearthTimecode(id)
            if (name.isNotEmpty())
                Text(name, style = HearthType.caption, color = HearthColors.textSecondary)
            if (muted) HearthIcon(HearthIconName.Mute, null, Modifier.size(14.dp), kind.tint)
            if (locked) HearthIcon(HearthIconName.Lock, null, Modifier.size(14.dp), kind.tint)
        }
    }
}

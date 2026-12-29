package dev.hearth.feature.photo

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

@Composable
internal fun PhotoFlowSheetHeader(title: String, closeLabel: String, onClose: () -> Unit) {
    Column {
        Box(
            Modifier.align(Alignment.CenterHorizontally)
                .width(36.dp)
                .height(4.dp)
                .background(HearthColors.surface4, HearthShapes.pill)
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                Modifier.weight(1f),
                style = HearthType.title,
                color = HearthColors.textPrimary,
            )
            HearthIconButton(HearthIconName.Close, closeLabel, onClose)
        }
    }
}

package dev.hearth.core.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

data class HearthTransportLabels(
    val play: String,
    val pause: String,
    val previous: String,
    val next: String,
)

@Composable
fun HearthTransport(
    position: String,
    duration: String,
    playing: Boolean,
    onPlayPause: () -> Unit,
    labels: HearthTransportLabels,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onPrevious: (() -> Unit)? = null,
    onNext: (() -> Unit)? = null,
    actions: List<HearthAction> = emptyList(),
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HearthTimecode("$position / $duration", Modifier.weight(1f))
        // Playback direction always follows physical media time, including in RTL chrome.
        HearthMediaLtr {
            onPrevious?.let {
                HearthIconButton(HearthIconName.Back, labels.previous, it, enabled = enabled)
            }
            HearthIconButton(
                if (playing) HearthIconName.Pause else HearthIconName.Play,
                if (playing) labels.pause else labels.play,
                onPlayPause,
                Modifier.size(48.dp),
                enabled,
                emphasized = true,
            )
            onNext?.let {
                HearthIconButton(HearthIconName.Forward, labels.next, it, enabled = enabled)
            }
        }
        actions.forEach {
            HearthIconButton(
                it.icon,
                it.label,
                it.onClick,
                enabled = it.enabled,
                selected = it.selected,
            )
        }
    }
}

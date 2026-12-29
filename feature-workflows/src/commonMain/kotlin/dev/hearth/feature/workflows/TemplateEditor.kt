package dev.hearth.feature.workflows

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.MediaProjectKind
import dev.hearth.core.ui.*

@Composable
internal fun TemplateEditor(
    strings: StudioStrings,
    onSave: (String, MediaProjectKind, Int, Int) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var video by rememberSaveable { mutableStateOf(false) }
    var width by rememberSaveable { mutableStateOf("1080") }
    var height by rememberSaveable { mutableStateOf("1920") }
    val kind = if (video) MediaProjectKind.VIDEO else MediaProjectKind.PHOTO
    val w = templateDimension(width)
    val h = templateDimension(height)
    val focus = LocalFocusManager.current
    HearthCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                strings.newTemplate,
                style = HearthType.headline,
                color = HearthColors.textPrimary,
                modifier = Modifier.semantics { heading() },
            )
            HearthTextField(
                name,
                { name = it.take(1025) },
                strings.name,
                Modifier.fillMaxWidth().hearthTag("templates.name"),
                error = strings.nameTooLong.takeIf { name.trim().length > 1024 },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            )
            Row(
                Modifier.horizontalScroll(rememberScrollState()).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MediaProjectKind.entries.forEach { item ->
                    HearthChip(
                        strings.kind(item),
                        kind == item,
                        { video = item == MediaProjectKind.VIDEO },
                        Modifier.hearthTag("templates.kind.${item.name.lowercase()}"),
                    )
                }
            }
            // Full-width fields remain readable at large text sizes and with long localized labels.
            HearthTextField(
                width,
                { width = it.take(8) },
                strings.width,
                Modifier.fillMaxWidth().hearthTag("templates.width"),
                numeric = true,
                error = strings.invalidDimension.takeIf { width.isNotEmpty() && w == null },
                keyboardOptions =
                    KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
            )
            HearthTextField(
                height,
                { height = it.take(8) },
                strings.height,
                Modifier.fillMaxWidth().hearthTag("templates.height"),
                numeric = true,
                error = strings.invalidDimension.takeIf { height.isNotEmpty() && h == null },
                keyboardOptions =
                    KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            )
            Text(
                strings.dimensionsHint,
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            HearthButton(
                strings.saveTemplate,
                {
                    if (w != null && h != null && validStudioName(name)) {
                        focus.clearFocus()
                        onSave(name.trim(), kind, w, h)
                    }
                },
                Modifier.fillMaxWidth().hearthTag("templates.save"),
                icon = HearthIconName.Check,
                enabled = validStudioName(name) && w != null && h != null,
            )
            // Dispatch is not an acknowledgement: preserve the draft if repository persistence
            // fails.
            if (name.isNotEmpty())
                HearthButton(
                    strings.clearForm,
                    {
                        name = ""
                        width = "1080"
                        height = "1920"
                        video = false
                    },
                    Modifier.fillMaxWidth().hearthTag("templates.clear"),
                    variant = HearthButtonVariant.Quiet,
                )
        }
    }
}

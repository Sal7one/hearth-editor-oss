package dev.hearth.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.UserPreferences
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthShapes
import dev.hearth.core.ui.HearthType
import dev.hearth.core.ui.hearthTag

@Composable
internal fun LanguageSettings(
    preferences: UserPreferences,
    strings: SettingsStrings,
    onChange: (AppLanguage) -> Unit,
) {
    SettingsSection(strings.language, Modifier.selectableGroup()) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(AppLanguage.EN to "English", AppLanguage.AR to "العربية", AppLanguage.ZH to "简体中文")
                .forEach { (language, label) ->
                    val selected = preferences.language == language
                    Box(
                        Modifier.weight(1f)
                            .heightIn(min = 44.dp)
                            .clip(HearthShapes.pill)
                            .background(if (selected) HearthColors.ember.copy(alpha = .16f) else HearthColors.surface3)
                            .border(
                                1.dp,
                                if (selected) HearthColors.ember else HearthColors.line.copy(alpha = .6f),
                                HearthShapes.pill,
                            )
                            .hearthTag("settings.language.${language.name.lowercase()}")
                            .selectable(
                                selected,
                                role = Role.RadioButton,
                                onClick = { if (!selected) onChange(language) },
                            )
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            style = HearthType.label,
                            color = if (selected) HearthColors.textPrimary else HearthColors.textSecondary,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
        }
    }
}

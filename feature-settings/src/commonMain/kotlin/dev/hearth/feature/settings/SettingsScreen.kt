package dev.hearth.feature.settings

import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.UserPreferences
import dev.hearth.core.ui.*

@Composable
fun SettingsScreen(
    preferences: UserPreferences,
    onAction: (SettingsAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = SettingsStrings(preferences.language)
    CompositionLocalProvider(
        LocalLayoutDirection provides
            if (preferences.language == AppLanguage.AR) LayoutDirection.Rtl else LayoutDirection.Ltr
    ) {
        HearthScaffold(
            modifier.safeDrawingPadding(),
            topBar = {
                HearthTopBar(
                    strings.title,
                    onBack = { onAction(SettingsAction.Back) },
                    backLabel = strings.back,
                )
            },
        ) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier.widthIn(max = 680.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp)
                        .hearthTag("settings.content"),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    LanguageSettings(preferences, strings) {
                        onAction(SettingsAction.Preferences(PreferenceChange.Language(it)))
                    }
                    SettingsSection(strings.accessibility) {
                        HearthToggle(
                            strings.reduceMotion,
                            preferences.reducedMotion,
                            {
                                onAction(
                                    SettingsAction.Preferences(PreferenceChange.ReducedMotion(it))
                                )
                            },
                            Modifier.fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .hearthTag("settings.reduced_motion"),
                        )
                        Text(
                            strings.motionHint,
                            style = HearthType.caption,
                            color = HearthColors.textSecondary,
                        )
                    }
                    SettingsSection(strings.editing) {
                        HearthToggle(
                            strings.showGrid,
                            preferences.showGrid,
                            {
                                onAction(SettingsAction.Preferences(PreferenceChange.ShowGrid(it)))
                            },
                            Modifier.fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .hearthTag("settings.grid"),
                        )
                        HearthToggle(
                            strings.snap,
                            preferences.snapToGrid,
                            {
                                onAction(
                                    SettingsAction.Preferences(PreferenceChange.SnapToGrid(it))
                                )
                            },
                            Modifier.fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .hearthTag("settings.snap"),
                        )
                        Text(
                            strings.saveHint,
                            style = HearthType.caption,
                            color = HearthColors.textSecondary,
                        )
                    }
                    SettingsSection(strings.studio) {
                        Text(
                            strings.studioHint,
                            style = HearthType.caption,
                            color = HearthColors.textSecondary,
                        )
                        SettingsLinkRow(
                            strings.aiModels,
                            strings.aiModelsHint,
                            HearthIconName.Download,
                            { onAction(SettingsAction.AiModels) },
                            Modifier.fillMaxWidth().hearthTag("settings.ai_models"),
                        )
                        SettingsLinkRow(
                            strings.templates,
                            strings.templateHint,
                            HearthIconName.Library,
                            { onAction(SettingsAction.Templates) },
                            Modifier.fillMaxWidth().hearthTag("settings.templates"),
                        )
                        SettingsLinkRow(
                            strings.workflows,
                            strings.workflowHint,
                            HearthIconName.Adjust,
                            { onAction(SettingsAction.Workflows) },
                            Modifier.fillMaxWidth().hearthTag("settings.workflows"),
                        )
                    }
                    var showAdvanced by rememberSaveable { mutableStateOf(false) }
                    SettingsSection(strings.advanced) {
                        HearthButton(
                            strings.advanced,
                            { showAdvanced = !showAdvanced },
                            Modifier.fillMaxWidth().hearthTag("settings.advanced_toggle"),
                            icon = if (showAdvanced) HearthIconName.Close else HearthIconName.ChevronDown,
                            variant = HearthButtonVariant.Quiet,
                            compact = true,
                        )
                        androidx.compose.animation.AnimatedVisibility(
                            visible = showAdvanced,
                            enter = fadeIn(hearthMotionSpec(HearthMotion.standardMillis)) + expandVertically(hearthMotionSpec(HearthMotion.standardMillis)),
                            exit = fadeOut(hearthMotionSpec(HearthMotion.quickMillis)) + shrinkVertically(hearthMotionSpec(HearthMotion.quickMillis)),
                        ) {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                SettingsLinkRow(
                                    strings.automation,
                                    strings.automationHint,
                                    HearthIconName.Shield,
                                    { onAction(SettingsAction.Automation) },
                                    Modifier.fillMaxWidth().hearthTag("settings.automation"),
                                )
                                SettingsLinkRow(
                                    strings.engineBench,
                                    strings.engineBenchHint,
                                    HearthIconName.Check,
                                    { onAction(SettingsAction.EngineBench) },
                                    Modifier.fillMaxWidth().hearthTag("settings.engine_bench"),
                                )
                            }
                        }
                    }
                    Text(
                        "Hearth",
                        style = HearthType.caption,
                        color = HearthColors.textSecondary,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
            }
        }
    }
}

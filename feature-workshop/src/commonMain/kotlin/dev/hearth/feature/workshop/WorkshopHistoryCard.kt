package dev.hearth.feature.workshop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.automation.WorkshopAppliedEdit
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.CraftEditRecipe
import dev.hearth.core.ui.*

@Composable
internal fun WorkshopHistoryCard(
    applied: WorkshopAppliedEdit,
    language: AppLanguage,
    onSave: (String, CraftEditRecipe) -> Unit,
) {
    fun tr(en: String, ar: String, zh: String) = language.workshopText(en, ar, zh)
    var expanded by rememberSaveable { mutableStateOf(false) }
    val count = applied.steps.count { it.enabled }
    HearthCard(Modifier.fillMaxWidth().hearthTag("workshop.history.applied")) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            HearthButton(
                if (count == 1) tr("Applied · 1 step", "تم التطبيق · خطوة واحدة", "已应用 · 1 步")
                else tr("Applied · $count steps", "تم التطبيق · $count خطوات", "已应用 · $count 步"),
                { expanded = !expanded },
                icon = HearthIconName.Check,
                variant = HearthButtonVariant.Quiet,
                compact = true,
            )
            if (expanded) {
                applied.steps.forEach { step ->
                    Text(
                        if (step.enabled) step.label
                        else
                            tr(
                                "Skipped · ${step.label}",
                                "تم التخطي · ${step.label}",
                                "已跳过 · ${step.label}",
                            ),
                        style = HearthType.caption,
                        color =
                            if (step.enabled) HearthColors.textPrimary
                            else HearthColors.textSecondary,
                    )
                }
                applied.recipe?.let { recipe ->
                    HearthButton(
                        tr("Save recipe", "احفظ الوصفة", "保存配方"),
                        { onSave(applied.steps.first { it.enabled }.label.take(100), recipe) },
                        variant = HearthButtonVariant.Secondary,
                        compact = true,
                    )
                }
            }
        }
    }
}

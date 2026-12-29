package dev.hearth.feature.export

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthIcon
import dev.hearth.core.ui.HearthIconName
import dev.hearth.core.ui.HearthType

@Composable
internal fun RecoveryProjectIssueRow(issue: ProjectRecoveryIssue, language: AppLanguage) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        HearthIcon(HearthIconName.Warning, null, Modifier.size(28.dp), HearthColors.warning)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                language.copy(
                    "Project ${issue.id.take(8)} could not open",
                    "تعذّر فتح المشروع ${issue.id.take(8)}",
                    "无法打开项目 ${issue.id.take(8)}",
                ),
                style = HearthType.headline,
                color = HearthColors.textPrimary,
            )
            SelectionContainer {
                Text(issue.detail, style = HearthType.body, color = HearthColors.textSecondary)
            }
        }
    }
}

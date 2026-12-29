package dev.hearth.feature.export

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthIcon
import dev.hearth.core.ui.HearthIconName
import dev.hearth.core.ui.HearthType

@Composable
internal fun RecoveryVersionCard(
    version: PreservedVersion,
    language: AppLanguage,
    onReview: () -> Unit,
) {
    ExportCard(accent = HearthColors.warning) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            HearthIcon(
                HearthIconName.History,
                null,
                Modifier,
                HearthColors.warning,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    language.copy(
                        "Preserved version: ${version.title}",
                        "نسخة محفوظة: ${version.title}",
                        "保留的版本：${version.title}",
                    ),
                    style = HearthType.headline,
                    color = HearthColors.textPrimary,
                )
                Text(
                    language.copy(
                        "Saved: ${language.recoveryEditCount(version.savedEdits)} · revision ${version.savedRevision}",
                        "المحفوظة: ${language.recoveryEditCount(version.savedEdits)} · المراجعة ${version.savedRevision}",
                        "已保存：${language.recoveryEditCount(version.savedEdits)} · 修订 ${version.savedRevision}",
                    ),
                    style = HearthType.body,
                    color = HearthColors.textSecondary,
                )
                Text(
                    language.copy(
                        "Project ${version.projectId.take(8)}",
                        "المشروع ${version.projectId.take(8)}",
                        "项目 ${version.projectId.take(8)}",
                    ),
                    style = HearthType.caption,
                    color = HearthColors.textTertiary,
                )
                HearthButton(
                    language.copy("Review version", "مراجعة النسخة", "查看版本"),
                    onReview,
                    icon = HearthIconName.Forward,
                    variant = HearthButtonVariant.Secondary,
                    compact = true,
                )
            }
        }
    }
}

internal fun AppLanguage.recoveryEditCount(count: Int): String =
    when (this) {
        AppLanguage.EN -> if (count == 1) "1 edit" else "$count edits"
        AppLanguage.AR ->
            when (count) {
                1 -> "تعديل واحد"
                2 -> "تعديلان"
                in 3..10 -> "$count تعديلات"
                else -> "$count تعديلًا"
            }
        AppLanguage.ZH -> "$count 项编辑"
    }

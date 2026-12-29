package dev.hearth.feature.export

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.JobEvent
import dev.hearth.core.model.JobKind
import dev.hearth.core.model.JobRecord
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthShapes
import dev.hearth.core.ui.HearthType

/** Read-only persisted job facts. A history record does not imply a running executor. */
@Composable
internal fun JobDetailsPanel(job: JobRecord, events: List<JobEvent>, language: AppLanguage) {
    Column(
        Modifier.fillMaxWidth()
            .background(HearthColors.surface1, HearthShapes.field)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            when (job.kind) {
                JobKind.IMPORT -> language.copy("Import", "استيراد", "导入")
                JobKind.EXPORT -> language.copy("Export", "تصدير", "导出")
                JobKind.DOWNLOAD -> language.copy("Download", "تنزيل", "下载")
                JobKind.ANALYSIS -> language.copy("Analysis", "تحليل", "分析")
            } + " · " + job.state.label(language),
            style = HearthType.label,
            color = HearthColors.textPrimary,
        )
        job.error?.let { error ->
            SelectionContainer {
                Text(error, style = HearthType.body, color = HearthColors.danger)
            }
        }
        if (events.isNotEmpty()) {
            Text(
                language.copy("Activity", "النشاط", "活动"),
                style = HearthType.headline,
                color = HearthColors.textSecondary,
            )
            events.takeLast(6).forEach { event ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "${event.sequence + 1}",
                        style = HearthType.numeric,
                        color = HearthColors.textTertiary,
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            event.state.label(language),
                            style = HearthType.body,
                            color = HearthColors.textPrimary,
                        )
                        event.message?.let {
                            Text(it, style = HearthType.caption, color = HearthColors.textSecondary)
                        }
                    }
                }
            }
        }
    }
}

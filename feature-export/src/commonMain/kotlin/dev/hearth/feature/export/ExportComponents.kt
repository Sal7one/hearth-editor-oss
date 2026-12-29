package dev.hearth.feature.export

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.JobState
import dev.hearth.core.ui.*

internal fun AppLanguage.copy(en: String, ar: String, zh: String) =
    when (this) {
        AppLanguage.EN -> en
        AppLanguage.AR -> ar
        AppLanguage.ZH -> zh
    }

@Composable
internal fun ExportFrame(
    title: String,
    backLabel: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier.fillMaxSize().background(HearthColors.background),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(Modifier.widthIn(max = 680.dp).fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HearthIconButton(HearthIconName.Back, backLabel, onBack)
                Text(
                    title,
                    style = HearthType.title,
                    color = HearthColors.textPrimary,
                    modifier = Modifier.weight(1f).padding(start = 6.dp),
                )
                action?.invoke()
            }
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                content = content,
            )
            if (footer != null)
                Column(
                    Modifier.fillMaxWidth()
                        .background(HearthColors.background)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    content = footer,
                )
        }
    }
}

@Composable
internal fun ExportCard(
    modifier: Modifier = Modifier,
    accent: Color? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(HearthShapes.card)
            .background(HearthColors.surface2)
            .border(
                1.dp,
                accent?.copy(alpha = .45f) ?: HearthColors.line.copy(alpha = .65f),
                HearthShapes.card,
            )
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        content = content,
    )
}

@Composable
internal fun ExportNotice(
    text: String,
    icon: HearthIconName = HearthIconName.Info,
    tint: Color = HearthColors.textSecondary,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
        HearthIcon(icon, null, Modifier.size(20.dp), tint)
        Text(text, style = HearthType.body, color = tint, modifier = Modifier.weight(1f))
    }
}

internal fun JobState.label(l: AppLanguage): String =
    when (this) {
        JobState.QUEUED -> l.copy("Waiting", "في الانتظار", "等待中")
        JobState.RUNNING -> l.copy("In progress", "قيد التنفيذ", "进行中")
        JobState.CANCEL_REQUESTED -> l.copy("Cancelling…", "جارٍ الإلغاء…", "正在取消…")
        JobState.SUCCEEDED -> l.copy("Completed", "اكتمل", "已完成")
        JobState.FAILED -> l.copy("Failed", "فشل", "失败")
        JobState.CANCELLED -> l.copy("Cancelled", "ملغى", "已取消")
        JobState.INTERRUPTED -> l.copy("Interrupted", "توقّف", "已中断")
    }

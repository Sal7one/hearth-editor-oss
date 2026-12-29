package com.sal7one.heartheditor

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*

@Composable
internal fun AppStorageNotice(
    detail: String,
    language: AppLanguage,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val title =
        when (language) {
            AppLanguage.EN -> "Library storage is unavailable"
            AppLanguage.AR -> "تخزين المكتبة غير متاح"
            AppLanguage.ZH -> "媒体库存储不可用"
        }
    val retry =
        when (language) {
            AppLanguage.EN -> "Try again"
            AppLanguage.AR -> "إعادة المحاولة"
            AppLanguage.ZH -> "重试"
        }
    HearthCard(modifier.fillMaxWidth().hearthTag("storage.unavailable")) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = HearthType.headline, color = HearthColors.textPrimary)
            Text(detail, style = HearthType.caption, color = HearthColors.textSecondary)
            HearthButton(
                retry,
                onRetry,
                Modifier.fillMaxWidth(),
                icon = HearthIconName.Refresh,
                variant = HearthButtonVariant.Secondary,
            )
        }
    }
}

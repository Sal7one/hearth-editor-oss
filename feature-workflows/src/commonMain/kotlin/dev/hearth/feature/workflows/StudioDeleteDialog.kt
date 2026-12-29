package dev.hearth.feature.workflows

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthType

@Composable
internal fun StudioDeleteDialog(
    title: String,
    strings: StudioStrings,
    language: AppLanguage,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    CompositionLocalProvider(
        LocalLayoutDirection provides
            if (language == AppLanguage.AR) LayoutDirection.Rtl else LayoutDirection.Ltr
    ) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(strings.deleteTitle, style = HearthType.title) },
            text = {
                Text(
                    "$title\n\n${strings.deleteMessage}",
                    style = HearthType.body,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                HearthButton(strings.delete, onDelete, variant = HearthButtonVariant.Danger)
            },
            dismissButton = {
                HearthButton(strings.cancel, onDismiss, variant = HearthButtonVariant.Secondary)
            },
            containerColor = HearthColors.surface2,
            titleContentColor = HearthColors.textPrimary,
            textContentColor = HearthColors.textSecondary,
        )
    }
}

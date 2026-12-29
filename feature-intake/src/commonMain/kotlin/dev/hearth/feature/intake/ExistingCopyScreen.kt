package dev.hearth.feature.intake

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

@Composable
fun ExistingCopyScreen(
    state: ExistingCopyState,
    onAction: (ExistingCopyAction) -> Unit,
    modifier: Modifier = Modifier,
    preview: (@Composable () -> Unit)? = null,
) {
    val l = state.language
    IntakeFrame(
        l.copy("Import from link", "استيراد من رابط", "从链接导入"),
        l.copy("Back", "رجوع", "返回"),
        { onAction(ExistingCopyAction.Back) },
        modifier,
    ) {
        IntakeCard(accent = if (state.verified) HearthColors.success else HearthColors.warning) {
            HearthIcon(
                if (state.verified) HearthIconName.Shield else HearthIconName.Warning,
                null,
                Modifier.size(42.dp),
                if (state.verified) HearthColors.success else HearthColors.warning,
            )
            Text(
                if (state.verified) l.copy("You already have this", "لديك نسخة بالفعل", "您已有此文件")
                else l.copy("Copy needs checking", "النسخة تحتاج إلى تحقق", "副本需要验证"),
                style = HearthType.displayLarge,
                color = HearthColors.textPrimary,
            )
            IntakeMediaCard(state.media, preview = preview)
            IntakeNotice(
                state.verificationDetail,
                if (state.verified) HearthIconName.Check else HearthIconName.Info,
                if (state.verified) HearthColors.success else HearthColors.textSecondary,
            )
            IntakeButton(
                l.copy("Use my copy", "استخدام نسختي", "使用已有文件"),
                { onAction(ExistingCopyAction.UseCopy) },
                Modifier.fillMaxWidth(),
                HearthIconName.Check,
                state.verified,
                primary = true,
            )
            IntakeButton(
                l.copy("Download as a new copy", "تنزيل نسخة جديدة", "下载新副本"),
                { onAction(ExistingCopyAction.DownloadAgain) },
                Modifier.fillMaxWidth(),
                enabled = state.canDownloadAgain,
            )
        }
        state.duplicateDetail?.let { IntakeCard { IntakeNotice(it, HearthIconName.Download) } }
        IntakeButton(
            l.copy("Show in library", "عرض في المكتبة", "在媒体库中查看"),
            { onAction(ExistingCopyAction.ShowInLibrary) },
            icon = HearthIconName.Library,
        )
    }
}

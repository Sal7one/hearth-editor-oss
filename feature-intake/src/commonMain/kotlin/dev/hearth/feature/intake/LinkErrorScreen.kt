package dev.hearth.feature.intake

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

@Composable
fun LinkErrorScreen(
    state: LinkErrorState,
    onAction: (LinkErrorAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val l = state.language
    IntakeFrame(
        l.copy("Import from link", "استيراد من رابط", "从链接导入"),
        l.copy("Back", "رجوع", "返回"),
        { onAction(LinkErrorAction.Back) },
        modifier,
        footer = {
            IntakeButton(
                l.copy("Try again", "إعادة المحاولة", "重试"),
                { onAction(LinkErrorAction.Retry) },
                Modifier.fillMaxWidth(),
                HearthIconName.Refresh,
                state.canRetry,
                primary = true,
            )
        },
    ) {
        IntakeUrlField(state.url, l, { onAction(LinkErrorAction.ChangeUrl(it)) }, error = true)
        IntakeNotice(
            l.copy("Couldn’t download", "تعذّر التنزيل", "无法下载"),
            HearthIconName.Warning,
            HearthColors.danger,
        )
        IntakeCard(accent = HearthColors.danger) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                HearthIcon(HearthIconName.Error, null, Modifier.size(32.dp), HearthColors.danger)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(state.title, style = HearthType.title, color = HearthColors.textPrimary)
                    Text(
                        state.explanation,
                        style = HearthType.body,
                        color = HearthColors.textSecondary,
                    )
                }
            }
            Column(
                Modifier.fillMaxWidth()
                    .clip(HearthShapes.field)
                    .background(HearthColors.surface1)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        l.copy("Message from the importer", "رسالة المستورد", "导入工具的消息"),
                        style = HearthType.label,
                        color = HearthColors.textSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    IntakeButton(
                        l.copy("Copy", "نسخ", "复制"),
                        { onAction(LinkErrorAction.CopyError) },
                        icon = HearthIconName.Copy,
                        enabled = state.providerError.isNotBlank(),
                        compact = true,
                    )
                }
                if (state.providerError.isBlank())
                    Text(
                        l.copy(
                            "No importer message was recorded.",
                            "لم تُسجَّل رسالة من المستورد.",
                            "未记录导入工具的消息。",
                        ),
                        style = HearthType.body,
                        color = HearthColors.textSecondary,
                    )
                else
                    HearthMediaLtr {
                        SelectionContainer {
                            Text(
                                state.providerError,
                                style = HearthType.numeric,
                                color = HearthColors.textSecondary,
                            )
                        }
                    }
                state.attemptDetail?.let {
                    Text(it, style = HearthType.caption, color = HearthColors.textTertiary)
                }
            }
        }
        state.savedProjectDetail?.let {
            IntakeCard(accent = HearthColors.success) {
                IntakeNotice(it, HearthIconName.Shield, HearthColors.success)
            }
        }
        if (LocalDensity.current.fontScale >= 1.5f) {
            LinkErrorOptions(state, onAction, stacked = true)
        } else LinkErrorOptions(state, onAction, stacked = false)
    }
}

@Composable
private fun LinkErrorOptions(
    state: LinkErrorState,
    onAction: (LinkErrorAction) -> Unit,
    stacked: Boolean,
) {
    val choices =
        listOf(
            LinkErrorAction.TryAudio,
            LinkErrorAction.SaveLink,
            LinkErrorAction.OpenBrowser,
            LinkErrorAction.CheckForUpdate,
        )
    if (stacked)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            choices.forEach { ErrorChoice(state, it, Modifier.fillMaxWidth(), onAction) }
        }
    else
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            choices.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { ErrorChoice(state, it, Modifier.weight(1f), onAction) }
                }
            }
        }
}

@Composable
private fun ErrorChoice(
    state: LinkErrorState,
    action: LinkErrorAction,
    modifier: Modifier,
    onAction: (LinkErrorAction) -> Unit,
) {
    val l = state.language
    val (label, icon, enabled) =
        when (action) {
            LinkErrorAction.TryAudio ->
                Triple(
                    l.copy("Try audio only", "تجربة الصوت فقط", "尝试仅音频"),
                    HearthIconName.Audio,
                    state.canTryAudio,
                )
            LinkErrorAction.SaveLink ->
                Triple(
                    l.copy("Save link", "حفظ الرابط", "保存链接"),
                    HearthIconName.History,
                    state.canSaveLink && isWebUrl(state.url),
                )
            LinkErrorAction.OpenBrowser ->
                Triple(
                    l.copy("Open in browser", "فتح في المتصفح", "在浏览器打开"),
                    HearthIconName.Globe,
                    isWebUrl(state.url),
                )
            LinkErrorAction.CheckForUpdate ->
                Triple(
                    l.copy("Check for update", "التحقق من تحديث", "检查更新"),
                    HearthIconName.Refresh,
                    state.canCheckForUpdate,
                )
            else -> return
        }
    IntakeButton(label, { onAction(action) }, modifier, icon, enabled)
}

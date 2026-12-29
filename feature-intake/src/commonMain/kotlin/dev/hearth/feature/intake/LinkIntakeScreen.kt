package dev.hearth.feature.intake

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

@Composable
fun LinkIntakeScreen(
    state: LinkIntakeState,
    onAction: (LinkIntakeAction) -> Unit,
    modifier: Modifier = Modifier,
    preview: (@Composable () -> Unit)? = null,
) {
    val l = state.language
    IntakeFrame(
        l.copy("Import from link", "استيراد من رابط", "从链接导入"),
        l.copy("Back", "رجوع", "返回"),
        { onAction(LinkIntakeAction.Back) },
        modifier,
        footer =
            if (state.providerAvailable) {
                {
                    if (state.hasCurrentMetadata)
                        IntakeButton(
                            l.copy("Download", "تنزيل", "下载") +
                                (state.selectedFormat?.estimatedSize?.let { " · $it" } ?: ""),
                            { onAction(LinkIntakeAction.Download) },
                            Modifier.fillMaxWidth(),
                            HearthIconName.Download,
                            state.canDownload,
                            primary = true,
                        )
                    else
                        IntakeButton(
                            l.copy("Check link", "فحص الرابط", "检查链接"),
                            { onAction(LinkIntakeAction.Resolve) },
                            Modifier.fillMaxWidth(),
                            HearthIconName.Link,
                            state.canResolve,
                            primary = true,
                        )
                }
            } else null,
    ) {
        IntakeUrlField(
            state.url,
            l,
            { onAction(LinkIntakeAction.ChangeUrl(it)) },
            state.error != null,
        )
        state.providerDetail?.let { IntakeNotice(it, HearthIconName.Info) }
        if (state.url.isEmpty())
            IntakeButton(
                l.copy("Paste link", "لصق الرابط", "粘贴链接"),
                { onAction(LinkIntakeAction.Paste) },
                icon = HearthIconName.Copy,
                compact = true,
            )
        when {
            state.resolving ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IntakeSpinner()
                    Text(
                        l.copy("Checking link…", "جارٍ فحص الرابط…", "正在检查链接…"),
                        style = HearthType.body,
                        color = HearthColors.textSecondary,
                    )
                }
            state.error != null ->
                IntakeNotice(state.error, HearthIconName.Error, HearthColors.danger)
            state.hasCurrentMetadata ->
                IntakeNotice(
                    l.copy("Link recognized", "تم التعرف على الرابط", "已识别链接"),
                    HearthIconName.Check,
                    HearthColors.success,
                )
        }
        if (!state.providerAvailable) {
            IntakeNotice(
                l.copy(
                    "Link downloads are unavailable in this build. Your link remains in the field while you choose what to do next.",
                    "تنزيل الروابط غير متاح في هذا الإصدار. سيبقى الرابط في الحقل حتى تختار خطوتك التالية.",
                    "此版本暂不支持链接下载。链接会保留在输入框中，供您决定下一步。",
                ),
                HearthIconName.Info,
            )
            IntakeLocalMediaChoices(
                l,
                { onAction(LinkIntakeAction.ImportLocalPhoto) },
                { onAction(LinkIntakeAction.ImportLocalVideo) },
            )
        }
        state.media
            ?.takeIf { state.hasCurrentMetadata }
            ?.let { IntakeMediaCard(it, preview = preview) }
        if (state.hasCurrentMetadata) {
            Text(
                l.copy("What do you need?", "ماذا تحتاج؟", "需要哪些内容？"),
                style = HearthType.headline,
                color = HearthColors.textPrimary,
            )
            IntakeModePicker(state.mode, l) { onAction(LinkIntakeAction.SelectMode(it)) }
            val formats = state.formats.filter { it.mode == state.mode }
            if (formats.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth().selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    (if (state.showAllFormats) formats else formats.take(3)).forEach { format ->
                        FormatRow(format, state.selectedFormatId == format.id) {
                            onAction(LinkIntakeAction.SelectFormat(format.id))
                        }
                    }
                }
            }
            if (formats.isEmpty())
                Text(
                    l.copy(
                        "No formats available for this choice.",
                        "لا توجد صيغ متاحة لهذا الخيار.",
                        "此选项没有可用格式。",
                    ),
                    style = HearthType.body,
                    color = HearthColors.textTertiary,
                )
            if (formats.size > 3)
                IntakeButton(
                    if (state.showAllFormats) l.copy("Show fewer formats", "عرض صيغ أقل", "收起格式")
                    else
                        l.copy(
                            "All ${formats.size} formats",
                            "كل الصيغ (${formats.size})",
                            "全部 ${formats.size} 种格式",
                        ),
                    { onAction(LinkIntakeAction.ToggleFormats) },
                    icon = HearthIconName.ChevronDown,
                    compact = true,
                )
        }
        if (state.providerAvailable) {
            IntakeCard {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HearthIcon(HearthIconName.Folder, null, tint = HearthColors.textSecondary)
                    Column(Modifier.weight(1f)) {
                        Text(
                            l.copy("Save to", "الحفظ في", "保存到"),
                            style = HearthType.caption,
                            color = HearthColors.textTertiary,
                        )
                        Text(
                            state.destination,
                            style = HearthType.body,
                            color = HearthColors.textPrimary,
                        )
                    }
                    if (state.canChooseDestination)
                        IntakeButton(
                            l.copy("Change", "تغيير", "更改"),
                            { onAction(LinkIntakeAction.ChooseDestination) },
                            compact = true,
                        )
                }
            }
            Text(
                l.copy(
                    "Download only what you have the right to use. Sizes are the site’s estimates.",
                    "نزّل ما يحق لك استخدامه فقط. الأحجام تقديرات من الموقع.",
                    "仅下载您有权使用的内容。文件大小由网站估算。",
                ),
                style = HearthType.caption,
                color = HearthColors.textTertiary,
            )
        }
    }
}

@Composable
private fun IntakeModePicker(
    selectedMode: IntakeMode,
    language: dev.hearth.core.model.AppLanguage,
    onSelect: (IntakeMode) -> Unit,
) {
    val stacked = LocalDensity.current.fontScale >= 1.5f
    @Composable
    fun ModeChoice(mode: IntakeMode, modifier: Modifier) {
        val selected = selectedMode == mode
        var focused by remember { mutableStateOf(false) }
        Box(
            modifier
                .heightIn(min = 48.dp)
                .clip(HearthShapes.image)
                .background(if (selected) HearthColors.textPrimary else HearthColors.surface1)
                .border(
                    if (focused) 2.dp else 1.dp,
                    if (focused) HearthColors.ember else HearthColors.line,
                    HearthShapes.image,
                )
                .onFocusChanged { focused = it.isFocused }
                .selectable(selected, role = Role.RadioButton) { onSelect(mode) }
                .padding(horizontal = 8.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(14.dp)) {
                    if (selected)
                        HearthIcon(
                            HearthIconName.Check,
                            null,
                            Modifier.fillMaxSize(),
                            HearthColors.background,
                        )
                }
                Text(
                    when (mode) {
                        IntakeMode.VIDEO_AUDIO ->
                            language.copy("Video + audio", "فيديو وصوت", "视频和音频")
                        IntakeMode.AUDIO -> language.copy("Audio only", "صوت فقط", "仅音频")
                        IntakeMode.VIDEO -> language.copy("Video only", "فيديو فقط", "仅视频")
                    },
                    style = HearthType.label,
                    color = if (selected) HearthColors.background else HearthColors.textSecondary,
                )
            }
        }
    }
    if (stacked)
        Column(
            Modifier.fillMaxWidth()
                .clip(HearthShapes.field)
                .background(HearthColors.surface1)
                .border(1.dp, HearthColors.line, HearthShapes.field)
                .selectableGroup()
                .padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IntakeMode.entries.forEach { ModeChoice(it, Modifier.fillMaxWidth()) }
        }
    else
        Row(
            Modifier.fillMaxWidth()
                .clip(HearthShapes.field)
                .background(HearthColors.surface1)
                .border(1.dp, HearthColors.line, HearthShapes.field)
                .selectableGroup()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IntakeMode.entries.forEach { ModeChoice(it, Modifier.weight(1f)) }
        }
}

@Composable
private fun FormatRow(format: IntakeFormat, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clip(HearthShapes.card)
            .background(
                if (selected) HearthColors.ember.copy(alpha = .08f) else HearthColors.surface1
            )
            .border(
                1.dp,
                if (selected) HearthColors.ember else HearthColors.line,
                HearthShapes.card,
            )
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(22.dp)
                .border(
                    2.dp,
                    if (selected) HearthColors.ember else HearthColors.textTertiary,
                    CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Box(Modifier.size(11.dp).background(HearthColors.ember, CircleShape))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(format.title, style = HearthType.headline, color = HearthColors.textPrimary)
            Text(
                format.warning ?: format.detail,
                style = HearthType.caption,
                color =
                    if (format.warning != null) HearthColors.warning else HearthColors.textTertiary,
            )
        }
        format.estimatedSize?.let {
            Text(it, style = HearthType.numeric, color = HearthColors.textPrimary)
        }
    }
}

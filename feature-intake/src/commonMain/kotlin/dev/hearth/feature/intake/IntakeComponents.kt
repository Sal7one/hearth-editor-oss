package dev.hearth.feature.intake

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*

internal fun AppLanguage.copy(en: String, ar: String, zh: String) =
    when (this) {
        AppLanguage.EN -> en
        AppLanguage.AR -> ar
        AppLanguage.ZH -> zh
    }

@Composable
internal fun IntakeFrame(
    title: String,
    backLabel: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    close: Boolean = true,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier.fillMaxSize().background(HearthColors.background),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(44.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    HearthIcon(if (close) HearthIconName.Close else HearthIconName.Back, backLabel)
                }
                Text(
                    title,
                    style = HearthType.title,
                    color = HearthColors.textPrimary,
                    modifier = Modifier.weight(1f).padding(start = 6.dp).semantics { heading() },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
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
internal fun IntakeButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: HearthIconName? = null,
    enabled: Boolean = true,
    primary: Boolean = false,
    danger: Boolean = false,
    compact: Boolean = false,
) {
    HearthButton(
        text,
        onClick,
        modifier,
        icon,
        variant =
            when {
                danger -> HearthButtonVariant.Danger
                primary -> HearthButtonVariant.Primary
                else -> HearthButtonVariant.Secondary
            },
        enabled = enabled,
        compact = compact,
    )
}

@Composable
internal fun IntakeCard(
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
internal fun IntakeNotice(
    text: String,
    icon: HearthIconName = HearthIconName.Info,
    tint: Color = HearthColors.textSecondary,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
        HearthIcon(icon, null, Modifier.size(20.dp), tint)
        Text(text, style = HearthType.body, color = tint, modifier = Modifier.weight(1f))
    }
}

/** The same local-first escape hatch is used by the link form and unowned routes. */
@Composable
fun IntakeLocalMediaChoices(
    language: AppLanguage,
    onPhoto: () -> Unit,
    onVideo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val directions = intakeLocalMediaDirections(LocalLayoutDirection.current)
    IntakeCard(modifier) {
        Text(
            language.copy("Start with a file", "ابدأ بملف", "从本地文件开始"),
            style = HearthType.title,
            color = HearthColors.textPrimary,
        )
        Text(
            language.copy(
                "Choose a photo or video on this device. Local editing works without link downloads.",
                "اختر صورة أو فيديو من هذا الجهاز. يعمل التحرير المحلي دون تنزيل الروابط.",
                "选择此设备上的照片或视频。无需链接下载也可进行本地编辑。",
            ),
            style = HearthType.body,
            color = HearthColors.textSecondary,
        )
        if (
            intakeLocalChoiceLayout(LocalDensity.current.fontScale) ==
                IntakeLocalChoiceLayout.STACKED
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                intakeLocalMediaPhysicalOrder.forEach { kind ->
                    IntakeLocalMediaTile(
                        kind,
                        language,
                        if (kind == IntakeLocalMediaKind.PHOTO) onPhoto else onVideo,
                        Modifier.fillMaxWidth(),
                        horizontal = true,
                    )
                }
            }
        } else {
            // The media workspaces keep the owner's physical Photo-left/Video-right order.
            // Tile contents still follow the surrounding language direction.
            CompositionLocalProvider(LocalLayoutDirection provides directions.row) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    intakeLocalMediaPhysicalOrder.forEach { kind ->
                        val tileModifier = Modifier.weight(1f)
                        CompositionLocalProvider(LocalLayoutDirection provides directions.content) {
                            IntakeLocalMediaTile(
                                kind,
                                language,
                                if (kind == IntakeLocalMediaKind.PHOTO) onPhoto else onVideo,
                                tileModifier,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun IntakeUrlField(
    value: String,
    language: AppLanguage,
    onChange: (String) -> Unit,
    error: Boolean = false,
    readOnly: Boolean = false,
) {
    val label = language.copy("Link", "الرابط", "链接")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = HearthType.label, color = HearthColors.textTertiary)
        HearthMediaLtr {
            Row(
                Modifier.fillMaxWidth()
                    .heightIn(min = 54.dp)
                    .clip(HearthShapes.field)
                    .background(HearthColors.surface1)
                    .border(
                        1.dp,
                        if (error) HearthColors.danger else HearthColors.line,
                        HearthShapes.field,
                    )
                    .padding(start = 14.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HearthIcon(HearthIconName.Link, null, tint = HearthColors.textTertiary)
                BasicTextField(
                    value,
                    onChange,
                    Modifier.weight(1f).padding(12.dp).semantics { contentDescription = label },
                    readOnly = readOnly,
                    singleLine = true,
                    textStyle = HearthType.body.copy(color = HearthColors.textPrimary),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    cursorBrush = SolidColor(HearthColors.ember),
                    decorationBox = { field ->
                        if (value.isEmpty())
                            Text(
                                "https://",
                                style = HearthType.body,
                                color = HearthColors.textTertiary,
                            )
                        field()
                    },
                )
                if (value.isNotEmpty() && !readOnly)
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button) {
                            onChange("")
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        HearthIcon(
                            HearthIconName.Close,
                            language.copy("Clear link", "مسح الرابط", "清除链接"),
                            tint = HearthColors.textTertiary,
                        )
                    }
            }
        }
    }
}

@Composable
internal fun IntakeMediaCard(
    media: IntakeMedia,
    hero: Boolean = false,
    preview: (@Composable () -> Unit)? = null,
) {
    if (hero) {
        Column(Modifier.fillMaxWidth().clip(HearthShapes.card).background(HearthColors.surface2)) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(16f / 8f).background(HearthColors.surface1),
                contentAlignment = Alignment.Center,
            ) {
                if (preview != null) preview()
                else
                    HearthIcon(HearthIconName.Video, null, Modifier.size(42.dp), HearthColors.video)
            }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                MediaLabels(media)
            }
        }
    } else
        IntakeCard {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(width = 100.dp, height = 68.dp)
                        .clip(HearthShapes.image)
                        .background(HearthColors.surface1),
                    contentAlignment = Alignment.Center,
                ) {
                    if (preview != null) preview()
                    else HearthIcon(HearthIconName.Video, null, tint = HearthColors.video)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    MediaLabels(media)
                }
            }
        }
}

@Composable
private fun MediaLabels(media: IntakeMedia) {
    Text(
        media.title,
        style = HearthType.headline,
        color = HearthColors.textPrimary,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    if (media.subtitle.isNotBlank())
        Text(media.subtitle, style = HearthType.body, color = HearthColors.textSecondary)
    if (media.detail.isNotBlank())
        Text(media.detail, style = HearthType.caption, color = HearthColors.textSecondary)
    if (media.source.isNotBlank())
        HearthMediaLtr {
            Text(media.source, style = HearthType.caption, color = HearthColors.textTertiary)
        }
}

@Composable
internal fun IntakeSpinner() {
    CircularProgressIndicator(Modifier.size(20.dp), color = HearthColors.ember, strokeWidth = 2.dp)
}

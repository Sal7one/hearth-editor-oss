package dev.hearth.feature.video

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*

internal fun VideoTextColor.color(): Color =
    when (this) {
        VideoTextColor.WARM_WHITE -> HearthColors.textPrimary
        VideoTextColor.EMBER -> HearthColors.ember
        VideoTextColor.PHOTO -> HearthColors.photo
        VideoTextColor.VIDEO -> HearthColors.video
        VideoTextColor.AUDIO -> HearthColors.audio
        VideoTextColor.ROSE -> HearthColors.text
        VideoTextColor.DARK -> HearthColors.background
    }

@Composable
internal fun TextFontChoices(draft: TextDraft, enabled: Boolean, onChange: (TextDraft) -> Unit) {
    VideoInspectorChoiceRow {
        VideoTextFont.entries.forEach { font ->
            var focused by remember(font) { mutableStateOf(false) }
            val name =
                when (font) {
                    VideoTextFont.BRICOLAGE -> "Bricolage"
                    VideoTextFont.READEX -> "Readex"
                    VideoTextFont.PLEX_MONO -> "Plex Mono"
                }
            Surface(
                onClick = { onChange(draft.copy(font = font)) },
                enabled = enabled,
                shape = HearthShapes.field,
                color =
                    if (draft.font == font) HearthColors.ember.copy(alpha = .12f)
                    else HearthColors.surface1,
                border =
                    BorderStroke(
                        if (focused || draft.font == font) 2.dp else 1.dp,
                        if (focused) HearthColors.selection
                        else if (draft.font == font) HearthColors.ember else HearthColors.line,
                    ),
                modifier =
                    Modifier.widthIn(min = 108.dp)
                        .heightIn(min = 92.dp)
                        .onFocusChanged { focused = it.isFocused }
                        .revealInspectorChoice(name, draft.font == font, focused)
                        .semantics {
                            contentDescription = name
                            selected = draft.font == font
                            role = Role.RadioButton
                        },
            ) {
                Column(
                    Modifier.padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(
                            "Aa",
                            style =
                                when (font) {
                                    VideoTextFont.BRICOLAGE -> HearthType.displayLarge
                                    VideoTextFont.READEX -> HearthType.title
                                    VideoTextFont.PLEX_MONO -> HearthType.numeric
                                },
                            color = HearthColors.textPrimary,
                        )
                        if (draft.font == font)
                            HearthIcon(
                                HearthIconName.Check,
                                null,
                                Modifier.align(Alignment.TopEnd).size(16.dp),
                                HearthColors.ember,
                            )
                    }
                    Text(name, style = HearthType.caption)
                }
            }
        }
    }
}

@Composable
internal fun TextColorChoices(
    language: AppLanguage,
    draft: TextDraft,
    enabled: Boolean,
    onChange: (TextDraft) -> Unit,
) {
    VideoInspectorChoiceRow {
        VideoTextColor.entries.forEach { color ->
            var focused by remember(color) { mutableStateOf(false) }
            val name =
                when (color) {
                    VideoTextColor.WARM_WHITE ->
                        language.videoText("Warm white", "أبيض دافئ", "暖白色")
                    VideoTextColor.EMBER -> language.videoText("Orange", "برتقالي", "橙色")
                    VideoTextColor.PHOTO -> language.videoText("Yellow", "أصفر", "黄色")
                    VideoTextColor.VIDEO -> language.videoText("Violet", "بنفسجي", "紫色")
                    VideoTextColor.AUDIO -> language.videoText("Mint", "نعناعي", "薄荷绿")
                    VideoTextColor.ROSE -> language.videoText("Rose", "وردي", "粉色")
                    VideoTextColor.DARK -> language.videoText("Dark", "داكن", "深色")
                }
            Surface(
                onClick = { onChange(draft.copy(color = color)) },
                enabled = enabled,
                color = if (draft.color == color) HearthColors.surface3 else HearthColors.surface1,
                shape = HearthShapes.pill,
                border =
                    BorderStroke(
                        if (focused || draft.color == color) 2.dp else 1.dp,
                        if (focused || draft.color == color) HearthColors.selection
                        else HearthColors.line,
                    ),
                modifier =
                    Modifier.heightIn(min = 48.dp)
                        .onFocusChanged { focused = it.isFocused }
                        .revealInspectorChoice(name, draft.color == color, focused)
                        .semantics {
                            contentDescription = name
                            selected = draft.color == color
                            role = Role.RadioButton
                        },
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        Modifier.size(22.dp),
                        shape = HearthShapes.pill,
                        color = color.color(),
                        border = BorderStroke(1.dp, HearthColors.selection),
                    ) {}
                    Text(name, style = HearthType.label, color = HearthColors.textPrimary)
                    if (draft.color == color)
                        HearthIcon(
                            HearthIconName.Check,
                            null,
                            Modifier.size(16.dp),
                            tint = HearthColors.ember,
                        )
                }
            }
        }
    }
}

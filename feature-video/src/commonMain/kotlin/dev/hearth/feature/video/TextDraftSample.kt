package dev.hearth.feature.video

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*

/** Local type/color sample for the form; it is deliberately outside the video preview. */
@Composable
internal fun TextDraftSample(language: AppLanguage, draft: TextDraft) {
    val families = LocalHearthFonts.current
    val family =
        when (draft.font) {
            VideoTextFont.BRICOLAGE -> families.display
            VideoTextFont.READEX -> families.ui
            VideoTextFont.PLEX_MONO -> families.mono
        }
    val size = draft.sizePt.toIntOrNull()?.coerceIn(16, 64) ?: 32
    val lineHeight = draft.lineHeight.toFloatOrNull()?.coerceIn(.5f, 3f) ?: 1.1f
    val tracking = draft.trackingPercent.toFloatOrNull()?.coerceIn(-100f, 100f) ?: 0f
    Column(
        Modifier.fillMaxWidth()
            .background(HearthColors.surface1, HearthShapes.field)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            language.videoText(
                "Local draft sample · display capped at 16–64 pt",
                "عينة مسودة محلية · العرض بين 16 و64 نقطة",
                "本地草稿示例 · 显示字号限制为 16–64 pt",
            ),
            style = HearthType.caption,
            color = HearthColors.textTertiary,
        )
        Box(
            Modifier.fillMaxWidth()
                .heightIn(min = 72.dp)
                .background(
                    if (draft.color == VideoTextColor.DARK) HearthColors.textPrimary
                    else HearthColors.surface1,
                    HearthShapes.field,
                )
                .padding(8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                draft.text.ifBlank {
                    language.videoText("Your text", "نصك", "你的文字")
                },
                style =
                    HearthType.title.copy(
                        fontFamily = family,
                        fontSize = size.sp,
                        lineHeight = (size * lineHeight).sp,
                        letterSpacing = (size * tracking / 100f).sp,
                    ),
                color = draft.color.color(),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

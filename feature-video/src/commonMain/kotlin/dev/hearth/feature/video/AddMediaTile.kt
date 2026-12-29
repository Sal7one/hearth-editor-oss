package dev.hearth.feature.video

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*

/** One optional media choice. The source tile remains a draft selection until insertion exists. */
@Composable
internal fun AddMediaTile(
    item: VideoMediaItem,
    selected: Boolean,
    language: AppLanguage,
    onClick: () -> Unit,
    thumbnail: @Composable (VideoMediaItem, Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val kindLabel =
        when (item.kind) {
            HearthMediaKind.Photo -> language.videoText("Photo", "صورة", "照片")
            HearthMediaKind.Video -> language.videoText("Video", "فيديو", "视频")
            HearthMediaKind.Audio -> language.videoText("Audio", "صوت", "音频")
            HearthMediaKind.Text -> language.videoText("Text", "نص", "文字")
            HearthMediaKind.Caption -> language.videoText("Caption", "ترجمة نصية", "字幕")
        }
    Surface(
        modifier =
            modifier
                .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                .pointerInput(onClick) { detectTapGestures(onTap = { onClick() }) }
                .onKeyEvent {
                    if (
                        it.type == KeyEventType.KeyUp &&
                            (it.key == Key.Enter ||
                                it.key == Key.NumPadEnter ||
                                it.key == Key.Spacebar)
                    ) {
                        onClick()
                        true
                    } else false
                }
                .onFocusChanged { focused = it.isFocused }
                .focusable()
                .clearAndSetSemantics {
                    contentDescription = "$kindLabel, ${item.title}"
                    this.selected = selected
                    stateDescription =
                        if (selected) language.videoText("Selected", "محدد", "已选择")
                        else language.videoText("Not selected", "غير محدد", "未选择")
                    role = Role.Button
                    onClick {
                        onClick()
                        true
                    }
                },
        shape = HearthShapes.image,
        color = HearthColors.surface3,
        border =
            BorderStroke(
                if (focused) 2.dp else if (selected) 3.dp else 1.dp,
                when {
                    focused -> HearthColors.selection
                    selected -> HearthColors.ember
                    else -> HearthColors.line
                },
            ),
    ) {
        // This is one selectable accessibility target; the image, badge and filename are visual
        // parts of the same choice and must not become separate TalkBack stops.
        Column(Modifier.clearAndSetSemantics {}) {
            Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
                thumbnail(item, Modifier.fillMaxSize())
                Row(
                    Modifier.align(Alignment.BottomStart)
                        .padding(8.dp)
                        .background(HearthColors.background.copy(alpha = .88f), HearthShapes.pill)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    HearthIcon(item.kind.icon, null, Modifier.size(14.dp), item.kind.tint)
                    Text(kindLabel, style = HearthType.caption, color = HearthColors.textPrimary)
                }
                if (selected)
                    Box(
                        Modifier.align(Alignment.TopEnd)
                            .padding(8.dp)
                            .size(28.dp)
                            .background(HearthColors.ember, HearthShapes.pill),
                        contentAlignment = Alignment.Center,
                    ) {
                        HearthIcon(
                            HearthIconName.Check,
                            null,
                            Modifier.size(18.dp),
                            HearthColors.onEmber,
                        )
                    }
            }
            Text(
                item.title,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                style = HearthType.caption,
                color = HearthColors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

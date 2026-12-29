package dev.hearth.feature.craft

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

@Composable
internal fun CraftWorkspaceHeader(
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
    onAssistant: (() -> Unit)? = null,
    onBack: () -> Unit = { onAction(CraftAction.Back) },
    onExport: (() -> Unit)? = null,
    onTitleClick: (() -> Unit)? = null,
) {
    val kindLabel =
        if (state.photo) state.text("Photo", "صورة", "照片")
        else state.text("Video", "فيديو", "视频")
    val statusSuffix =
        when {
            state.busy -> state.text("Working…", "جارٍ العمل…", "处理中…")
            state.previewBusy -> state.text("Updating…", "جارٍ التحديث…", "更新中…")
            state.draftCount == 1 -> state.text("1 edit", "تعديل واحد", "1 项编辑")
            state.draftCount > 1 ->
                state.text("${state.draftCount} edits", "${state.draftCount} تعديلات", "${state.draftCount} 项编辑")
            state.image != null -> state.text("Saved", "محفوظ", "已保存")
            else -> null
        }
    val statusActive = state.draftCount > 0 || state.previewBusy || state.busy
    val statusColor by animateColorAsState(
        if (statusActive) HearthColors.ember else HearthColors.textTertiary,
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "header status color",
    )
    val pulseAlpha = if ((state.previewBusy || state.busy) && !LocalHearthReducedMotion.current) {
        val pulse = rememberInfiniteTransition(label = "header pulse")
        val a by pulse.animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
            label = "header pulse alpha",
        )
        a
    } else 1f

    Column(Modifier.fillMaxWidth().background(HearthColors.background)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HearthIconButton(
                HearthIconName.Back,
                state.text("Back", "رجوع", "返回"),
                onBack,
            )
            Column(
                Modifier
                    .weight(1f)
                    .then(
                        if (onTitleClick != null) {
                            Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(
                                    onClickLabel = state.text("Open session history", "فتح سجل الجلسة", "打开会话历史"),
                                    onClick = onTitleClick,
                                )
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                                .hearthTag("craft.header.title")
                        } else {
                            Modifier
                        }
                    ),
            ) {
                Text(
                    state.title,
                    style = HearthType.label,
                    color = HearthColors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        kindLabel,
                        style = HearthType.caption,
                        color = if (state.photo) HearthColors.photo else HearthColors.video,
                        maxLines = 1,
                    )
                    if (state.previewBusy || state.busy) {
                        Box(
                            Modifier
                                .size(6.dp)
                                .alpha(pulseAlpha)
                                .clip(CircleShape)
                                .background(HearthColors.ember),
                        )
                    }
                    val statusFade = hearthMotionSpec<Float>(HearthMotion.quickMillis)
                    AnimatedContent(
                        targetState = statusSuffix.orEmpty(),
                        transitionSpec = {
                            fadeIn(statusFade) togetherWith fadeOut(statusFade)
                        },
                        label = "header status",
                    ) { label ->
                        if (label.isNotEmpty()) {
                            Text(
                                "· $label",
                                style = HearthType.caption,
                                color = statusColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            if (onAssistant != null)
                HearthButton(
                    state.text("Chat", "محادثة", "对话"),
                    onAssistant,
                    variant = HearthButtonVariant.Secondary,
                    compact = true,
                    enabled = !state.busy && !state.previewBusy && !state.playing && state.draftCount == 0 &&
                        (state.photo || state.timelineSeekReady),
                )
            HearthIconButton(
                HearthIconName.Undo,
                state.text("Undo", "تراجع", "撤销"),
                { onAction(CraftAction.Undo) },
                Modifier.hearthTag("craft.header.undo"),
                enabled = !state.busy && (state.canUndoDraft || (state.draftCount == 0 && state.canUndo)),
            )
            HearthIconButton(
                HearthIconName.Redo,
                state.text("Redo", "إعادة", "重做"),
                { onAction(CraftAction.Redo) },
                Modifier.hearthTag("craft.header.redo"),
                enabled = !state.busy && (state.canRedoDraft || (state.draftCount == 0 && state.canRedo)),
            )
            HearthIconButton(
                HearthIconName.Export,
                state.text("Export", "تصدير", "导出"),
                onExport ?: { onAction(CraftAction.Panel(CraftPanel.EXPORT)) },
                enabled = !state.busy && (onExport != null || state.draftCount == 0),
                emphasized = true,
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(HearthColors.line.copy(alpha = .35f)))
    }
}

package dev.hearth.feature.intake

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.MediaProjectKind
import dev.hearth.core.ui.*

@Composable
fun ReadyScreen(
    state: ReadyState,
    onAction: (ReadyAction) -> Unit,
    modifier: Modifier = Modifier,
    preview: (@Composable () -> Unit)? = null,
) {
    val l = state.language
    IntakeFrame(
        l.copy("Import from link", "استيراد من رابط", "从链接导入"),
        l.copy("Back", "رجوع", "返回"),
        { onAction(ReadyAction.Back) },
        modifier,
    ) {
        IntakeMediaCard(state.media, hero = true, preview = preview)
        HearthIcon(
            if (state.verified) HearthIconName.Check else HearthIconName.Warning,
            null,
            Modifier.size(44.dp),
            if (state.verified) HearthColors.success else HearthColors.warning,
        )
        Text(
            if (state.verified) l.copy("Ready in your library", "جاهز في مكتبتك", "已保存到媒体库")
            else l.copy("File needs checking", "يحتاج الملف إلى فحص", "文件需要检查"),
            style = HearthType.displayLarge,
            color = HearthColors.textPrimary,
        )
        if (!state.verified)
            Text(
                l.copy(
                    "The file must finish verification before editing.",
                    "يجب اكتمال التحقق من الملف قبل تحريره.",
                    "编辑前需要完成文件验证。",
                ),
                style = HearthType.body,
                color = HearthColors.textSecondary,
            )
        Text(
            l.copy("What next?", "ماذا بعد؟", "接下来做什么？"),
            style = HearthType.headline,
            color = HearthColors.textPrimary,
        )
        val stacked = LocalDensity.current.fontScale >= 1.5f
        if (stacked) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ReadyTile(state, ReadyAction.Edit, Modifier.fillMaxWidth(), onAction)
                ReadyTile(state, ReadyAction.UseAudio, Modifier.fillMaxWidth(), onAction)
                ReadyTile(state, ReadyAction.AddToProject, Modifier.fillMaxWidth(), onAction)
                ReadyTile(state, ReadyAction.KeepInLibrary, Modifier.fillMaxWidth(), onAction)
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ReadyTile(state, ReadyAction.Edit, Modifier.weight(1f), onAction)
                    ReadyTile(state, ReadyAction.UseAudio, Modifier.weight(1f), onAction)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ReadyTile(state, ReadyAction.AddToProject, Modifier.weight(1f), onAction)
                    ReadyTile(state, ReadyAction.KeepInLibrary, Modifier.weight(1f), onAction)
                }
            }
        }
    }
}

@Composable
private fun ReadyTile(
    state: ReadyState,
    action: ReadyAction,
    modifier: Modifier,
    onAction: (ReadyAction) -> Unit,
) {
    val l = state.language
    val photo = state.kind == MediaProjectKind.PHOTO
    val title: String
    val subtitle: String
    val icon: HearthIconName
    val tint: Color
    val enabled: Boolean
    when (action) {
        ReadyAction.Edit -> {
            title =
                if (photo) l.copy("Edit photo", "تحرير الصورة", "编辑照片")
                else l.copy("Edit video", "تحرير الفيديو", "编辑视频")
            subtitle = l.copy("Start a new project", "بدء مشروع جديد", "创建新项目")
            icon = if (photo) HearthIconName.Photo else HearthIconName.Video
            tint = if (photo) HearthColors.photo else HearthColors.video
            enabled = state.verified
        }
        ReadyAction.UseAudio -> {
            title = l.copy("Use audio", "استخدام الصوت", "使用音频")
            subtitle =
                if (state.canUseAudio)
                    l.copy("Extract the soundtrack", "استخراج المسار الصوتي", "提取音轨")
                else l.copy("Not available yet", "غير متاح بعد", "暂不可用")
            icon = HearthIconName.Audio
            tint = HearthColors.audio
            enabled = state.verified && state.canUseAudio
        }
        ReadyAction.AddToProject -> {
            title = l.copy("Add to project", "إضافة إلى المشروع", "添加到项目")
            subtitle =
                state.openProjectTitle
                    ?: l.copy("No project open", "لا يوجد مشروع مفتوح", "没有打开的项目")
            icon = HearthIconName.Add
            tint = HearthColors.ember
            enabled = state.verified && state.canAddToProject
        }
        ReadyAction.KeepInLibrary -> {
            title = l.copy("Keep in library", "الاحتفاظ في المكتبة", "保留在媒体库")
            subtitle = l.copy("Decide later", "الاختيار لاحقًا", "稍后决定")
            icon = HearthIconName.Library
            tint = HearthColors.textSecondary
            enabled = state.verified
        }
        ReadyAction.Back -> return
    }
    NextAction(title, subtitle, icon, tint, enabled, modifier) { onAction(action) }
}

@Composable
private fun NextAction(
    title: String,
    subtitle: String,
    icon: HearthIconName,
    tint: Color,
    enabled: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier
            .heightIn(min = 154.dp)
            .clip(HearthShapes.card)
            .background(HearthColors.surface2)
            .border(
                1.dp,
                if (enabled) tint.copy(alpha = .5f) else HearthColors.line,
                HearthShapes.card,
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.background(tint.copy(alpha = .13f), CircleShape).padding(12.dp)) {
            HearthIcon(icon, null, tint = if (enabled) tint else HearthColors.textTertiary)
        }
        Column {
            Text(
                title,
                style = HearthType.headline,
                color = if (enabled) HearthColors.textPrimary else HearthColors.textTertiary,
            )
            Text(subtitle, style = HearthType.caption, color = HearthColors.textTertiary)
        }
    }
}

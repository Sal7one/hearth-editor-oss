package dev.hearth.feature.export

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

@Composable
fun RecoveryScreen(
    state: RecoveryState,
    onAction: (RecoveryAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val l = state.language
    var reviewId by remember { mutableStateOf<String?>(null) }
    val reviewedVersion = state.preservedVersions.firstOrNull { it.id == reviewId }
    val incidents =
        state.error != null ||
            state.autosaveDetail != null ||
            state.projectIssues.isNotEmpty() ||
            state.preservedVersions.isNotEmpty() ||
            state.missingMedia.isNotEmpty() ||
            state.failedExport != null
    ExportFrame(
        state.projectTitle,
        l.copy("Back", "رجوع", "返回"),
        { onAction(RecoveryAction.Back) },
        modifier,
        footer = {
            HearthButton(
                if (state.canOpenProject) l.copy("Open project", "فتح المشروع", "打开项目")
                else l.copy("Open library", "فتح المكتبة", "打开媒体库"),
                {
                    onAction(
                        if (state.canOpenProject) RecoveryAction.OpenProject
                        else RecoveryAction.Library
                    )
                },
                Modifier.fillMaxWidth(),
                if (state.canOpenProject) HearthIconName.Forward else HearthIconName.Library,
            )
        },
    ) {
        Text(
            if (incidents) l.copy("A few things need you", "بعض الأمور تحتاج انتباهك", "有些事项需要您处理")
            else l.copy("Project recovery", "استعادة المشروع", "项目恢复"),
            style = HearthType.displayLarge,
            color = HearthColors.textPrimary,
        )
        if (state.missingMedia.isNotEmpty())
            Text(
                l.copy(
                    "Find missing source files to restore their media.",
                    "حدد ملفات المصدر المفقودة لاستعادة الوسائط.",
                    "找到丢失的源文件以恢复媒体。",
                ),
                style = HearthType.body,
                color = HearthColors.textSecondary,
            )
        else if (state.projectIssues.isNotEmpty())
            Text(
                l.copy(
                    "Some project records could not be read. Other projects remain in your library; no files were changed.",
                    "تعذّرت قراءة بعض سجلات المشاريع. تبقى المشاريع الأخرى في مكتبتك ولم تتغير أي ملفات.",
                    "部分项目记录无法读取。其他项目仍在媒体库中，文件未被更改。",
                ),
                style = HearthType.body,
                color = HearthColors.textSecondary,
            )
        if (!incidents)
            ExportCard {
                HearthIcon(
                    HearthIconName.History,
                    null,
                    Modifier.size(36.dp),
                    HearthColors.textSecondary,
                )
                Text(
                    l.copy("No recovery items", "لا توجد عناصر للاستعادة", "没有恢复事项"),
                    style = HearthType.title,
                    color = HearthColors.textPrimary,
                )
                Text(
                    l.copy(
                        "Recovery notices for this project appear here.",
                        "تظهر هنا إشعارات استعادة هذا المشروع.",
                        "此项目的恢复提示会显示在这里。",
                    ),
                    style = HearthType.body,
                    color = HearthColors.textSecondary,
                )
            }
        state.error?.let { ExportNotice(it, HearthIconName.Error, HearthColors.danger) }
        state.preservedVersions.forEach { version ->
            key(version.id) { RecoveryVersionCard(version, l) { reviewId = version.id } }
        }
        if (state.projectIssues.isNotEmpty())
            ExportCard(accent = HearthColors.warning) {
                Text(
                    l.copy(
                        "${state.projectIssues.size} projects need attention",
                        "${state.projectIssues.size} مشاريع تحتاج انتباهك",
                        "${state.projectIssues.size} 个项目需要处理",
                    ),
                    style = HearthType.title,
                    color = HearthColors.textPrimary,
                )
                state.projectIssues.forEach { issue ->
                    key(issue.id) { RecoveryProjectIssueRow(issue, l) }
                }
            }
        state.autosaveDetail?.let { detail ->
            ExportCard {
                RecoveryHeading(
                    l.copy("Autosave", "الحفظ التلقائي", "自动保存"),
                    detail,
                    HearthIconName.History,
                    HearthColors.success,
                )
                if (state.canViewHistory)
                    HearthButton(
                        l.copy("See history", "عرض السجل", "查看历史"),
                        { onAction(RecoveryAction.History) },
                        icon = HearthIconName.History,
                        variant = HearthButtonVariant.Quiet,
                        compact = true,
                    )
            }
        }
        if (state.missingMedia.isNotEmpty())
            ExportCard {
                RecoveryHeading(
                    l.copy(
                        "${state.missingMedia.size} missing files",
                        "${state.missingMedia.size} ملفات مفقودة",
                        "${state.missingMedia.size} 个文件丢失",
                    ),
                    null,
                    HearthIconName.Link,
                    HearthColors.danger,
                )
                state.missingMedia.forEach { media ->
                    key(media.id) {
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(HearthShapes.field)
                                .background(HearthColors.surface1)
                                .border(1.dp, HearthColors.line, HearthShapes.field)
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MissingThumbnail()
                            Column(
                                Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(
                                    media.name,
                                    style = HearthType.label,
                                    color = HearthColors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (media.detail.isNotBlank())
                                    Text(
                                        media.detail,
                                        style = HearthType.caption,
                                        color = HearthColors.textTertiary,
                                    )
                            }
                            HearthButton(
                                l.copy("Relink", "إعادة الربط", "重新链接"),
                                { onAction(RecoveryAction.Relink(media.id)) },
                                icon = HearthIconName.Link,
                                variant = HearthButtonVariant.Secondary,
                                compact = true,
                                enabled = media.canRelink,
                            )
                        }
                    }
                }
                if (state.canFindFolder)
                    HearthButton(
                        l.copy("Find all in a folder", "البحث عن الكل في مجلد", "在文件夹中查找全部"),
                        { onAction(RecoveryAction.FindFolder) },
                        icon = HearthIconName.Folder,
                        variant = HearthButtonVariant.Quiet,
                        compact = true,
                    )
            }
        state.failedExport?.let { job ->
            ExportCard {
                RecoveryHeading(
                    l.copy("Export needs attention", "التصدير يحتاج انتباهك", "导出需要处理"),
                    job.error ?: job.state.label(l),
                    HearthIconName.Warning,
                    HearthColors.warning,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.canRetryExport)
                        HearthButton(
                            l.copy("Retry", "إعادة المحاولة", "重试"),
                            { onAction(RecoveryAction.RetryExport) },
                            icon = HearthIconName.Refresh,
                            variant = HearthButtonVariant.Secondary,
                            compact = true,
                        )
                    if (state.canChangeExportSettings)
                        HearthButton(
                            l.copy("Export settings", "إعدادات التصدير", "导出设置"),
                            { onAction(RecoveryAction.ExportSettings) },
                            variant = HearthButtonVariant.Quiet,
                            compact = true,
                        )
                }
            }
        }
    }
    reviewedVersion?.let { version ->
        AlertDialog(
            onDismissRequest = { reviewId = null },
            title = {
                Text(l.copy("Review preserved version", "مراجعة النسخة المحفوظة", "查看保留的版本"))
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        l.copy(
                            "Current: revision ${version.currentRevision}, ${l.recoveryEditCount(version.currentEdits)}.",
                            "الحالية: المراجعة ${version.currentRevision}، ${l.recoveryEditCount(version.currentEdits)}.",
                            "当前：修订 ${version.currentRevision}，${l.recoveryEditCount(version.currentEdits)}。",
                        )
                    )
                    Text(
                        l.copy(
                            "Preserved: revision ${version.savedRevision}, ${l.recoveryEditCount(version.savedEdits)}.",
                            "المحفوظة: المراجعة ${version.savedRevision}، ${l.recoveryEditCount(version.savedEdits)}.",
                            "保留：修订 ${version.savedRevision}，${l.recoveryEditCount(version.savedEdits)}。",
                        )
                    )
                    Text(
                        if (state.canRestorePreserved)
                            l.copy(
                                "Restoring creates a new revision and keeps a copy of the current project.",
                                "الاستعادة تنشئ مراجعة جديدة وتحتفظ بنسخة من المشروع الحالي.",
                                "恢复将创建新修订并保留当前项目的副本。",
                            )
                        else
                            l.copy(
                                "This version is preserved, but restoring it is unavailable in this build.",
                                "هذه النسخة محفوظة، لكن استعادتها غير متاحة في هذا الإصدار.",
                                "此版本已保留，但当前构建无法恢复。",
                            )
                    )
                }
            },
            confirmButton = {
                HearthButton(
                    l.copy("Restore version", "استعادة النسخة", "恢复版本"),
                    {
                        reviewId = null
                        onAction(RecoveryAction.RestorePreserved(version.id))
                    },
                    enabled = state.canRestorePreserved,
                    compact = true,
                )
            },
            dismissButton = {
                HearthButton(
                    l.copy("Close", "إغلاق", "关闭"),
                    { reviewId = null },
                    variant = HearthButtonVariant.Quiet,
                    compact = true,
                )
            },
        )
    }
}

@Composable
private fun RecoveryHeading(
    title: String,
    detail: String?,
    icon: HearthIconName,
    tint: androidx.compose.ui.graphics.Color,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        HearthIcon(icon, null, Modifier.size(28.dp), tint)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, style = HearthType.headline, color = HearthColors.textPrimary)
            detail?.let { Text(it, style = HearthType.body, color = HearthColors.textSecondary) }
        }
    }
}

@Composable
private fun MissingThumbnail() {
    Canvas(
        Modifier.size(34.dp)
            .clip(HearthShapes.clip)
            .background(HearthColors.surface1)
            .border(1.dp, HearthColors.danger, HearthShapes.clip)
    ) {
        val spacing = 10.dp.toPx()
        var x = -size.height
        while (x < size.width) {
            drawLine(
                HearthColors.danger.copy(alpha = .35f),
                Offset(x, size.height),
                Offset(x + size.height, 0f),
                4.dp.toPx(),
            )
            x += spacing
        }
    }
}

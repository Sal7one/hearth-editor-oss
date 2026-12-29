package com.sal7one.heartheditor

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.LegacyCraftBlocker
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A read-only survey, not an import or a native migration action. */
@Composable
internal fun LegacyCraftSurveyDialog(projects: List<EditorProject>, language: AppLanguage, onClose: () -> Unit) {
    fun text(en: String, ar: String, zh: String) = when (language) {
        AppLanguage.EN -> en
        AppLanguage.AR -> ar
        AppLanguage.ZH -> zh
    }
    val context = LocalContext.current.applicationContext
    var showInventory by remember { mutableStateOf(false) }
    if (showInventory) {
        LegacyPreservedInventoryDialog(language) { showInventory = false }
        return
    }
    var selected by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<LegacyCraftSurvey?>(null) }
    LaunchedEffect(selected) {
        result = null
        val id = selected ?: return@LaunchedEffect
        result = withContext(Dispatchers.IO) { LegacyCraftSurveyor.inspect(File(context.filesDir, "projects"), id) }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(text("Legacy project migration", "نقل المشاريع القديمة", "旧项目迁移")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text("No editable conversion to Craft is available yet. This review only reads the legacy project mirror; it never copies or changes the project.",
                    "لا يتوفر تحويل قابل للتحرير إلى Craft بعد. تقرأ هذه المراجعة نسخة المشروع القديمة فقط ولا تنسخ المشروع أو تغيره.",
                    "目前尚无法将旧项目转换为可编辑的 Craft 项目。此检查仅读取旧项目镜像，不会复制或修改项目。"))
                Text(text("The Library's normal scan may already have reconciled project files before this review opened.",
                    "قد يكون الفحص المعتاد للمكتبة قد سوّى ملفات المشروع قبل فتح هذه المراجعة.",
                    "打开本次检查前，资料库的常规扫描可能已协调项目文件。"))
                if (selected == null) {
                    HearthButton(text("Review preserved files", "مراجعة الملفات المحفوظة", "检查保留的文件"),
                        { showInventory = true }, Modifier.fillMaxWidth(), variant = HearthButtonVariant.Secondary)
                    Text(text("Choose a project to inspect:", "اختر مشروعاً لفحصه:", "选择要检查的项目："))
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(projects, key = { it.id }) { project ->
                            HearthButton(project.title, { selected = project.id }, Modifier.fillMaxWidth(),
                                variant = HearthButtonVariant.Secondary)
                        }
                    }
                } else when (val observed = result) {
                    null -> Text(text("Reading the project mirror…", "جارٍ قراءة نسخة المشروع…", "正在读取项目镜像…"))
                    is LegacyCraftSurvey.Unavailable -> Text(text(
                        "The mirror could not be safely read or uses an unsupported format. No repair or conversion was attempted.",
                        "تعذرت قراءة النسخة بأمان أو أن تنسيقها غير مدعوم. لم تُجرَ أي محاولة إصلاح أو تحويل.",
                        "无法安全读取镜像，或其格式不受支持。未尝试修复或转换。"))
                    is LegacyCraftSurvey.Observed -> {
                        val report = observed.report
                        val edits = report.appliedPhotoEditKinds.values.sum()
                        Text(observed.title)
                        Text(text("Assets listed: ${report.assetCount}; asset files have not been verified.",
                            "الأصول المدرجة: ${report.assetCount}؛ لم يتم التحقق من ملفات الأصول.",
                            "列出的素材：${report.assetCount}；尚未验证素材文件。"))
                        Text(text("Mirror contains $edits photo edits, ${report.redoPhotoEditCount} redo edits and ${report.timelineClipCount} timeline clips.",
                            "تحتوي النسخة على $edits تعديلات صور و${report.redoPhotoEditCount} إعادة و${report.timelineClipCount} مقاطع زمنية.",
                            "镜像包含 $edits 个照片编辑、${report.redoPhotoEditCount} 个重做编辑和 ${report.timelineClipCount} 个时间线片段。"))
                        if (LegacyCraftBlocker.CHECKPOINT_OR_JOURNAL_NOT_RECONCILED in report.blockers)
                            Text(text("Checkpoint or journal data may contain additional changes; this review did not replay or reconcile it.",
                                "قد تحتوي نقطة الحفظ أو السجل على تغييرات إضافية؛ لم تُعِد هذه المراجعة تشغيلها أو تسويتها.",
                                "检查点或日志可能包含其他更改；本次检查未重放或协调它们。"))
                        if (LegacyCraftBlocker.INTERRUPTED_MIRROR_WRITE_POSSIBLE in report.blockers)
                            Text(text("A mirror recovery file may be present; it was left untouched.",
                                "قد يكون هناك ملف استعادة للنسخة؛ تُرك كما هو.", "可能存在镜像恢复文件；未对其作任何修改。"))
                        Text(text("Editable history, effects and output parity have not been migrated or verified. The original remains in its current library.",
                            "لم يتم نقل أو التحقق من سجل التحرير والمؤثرات وتطابق النتيجة. يبقى الأصل في مكتبته الحالية.",
                            "尚未迁移或验证编辑历史、效果及输出一致性。原项目保留在当前资料库中。"))
                    }
                }
            }
        },
        confirmButton = { HearthButton(text("Close", "إغلاق", "关闭"), onClose) },
        dismissButton = {
            if (selected != null) HearthButton(text("Choose another", "اختر مشروعاً آخر", "选择其他项目"),
                { selected = null }, variant = HearthButtonVariant.Quiet)
        },
    )
}

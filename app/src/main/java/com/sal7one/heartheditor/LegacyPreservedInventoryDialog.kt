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
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Inspection only: no recovery, import or file deletion action is offered here. */
@Composable
internal fun LegacyPreservedInventoryDialog(language: AppLanguage, onClose: () -> Unit) {
    fun text(en: String, ar: String, zh: String) = when (language) {
        AppLanguage.EN -> en
        AppLanguage.AR -> ar
        AppLanguage.ZH -> zh
    }
    val context = LocalContext.current.applicationContext
    var report by remember { mutableStateOf<LegacyPreservedInventory?>(null) }
    var selected by remember { mutableStateOf<LegacyPreservedProject?>(null) }
    var stages by remember { mutableStateOf<LegacyOriginalStageInventory?>(null) }
    var selectedStage by remember { mutableStateOf<LegacyOriginalStageIncident?>(null) }
    var stageReview by remember { mutableStateOf<LegacyStageReview?>(null) }
    LaunchedEffect(Unit) {
        report = withContext(Dispatchers.IO) {
            LegacyPreservedInventoryReader.inspect(File(context.filesDir, "projects"))
        }
        stages = withContext(Dispatchers.IO) {
            LegacyOriginalPhotoStage.inventory(File(context.filesDir, "legacy-photo-stage"))
        }
    }
    LaunchedEffect(selectedStage) {
        stageReview = null
        val stage = selectedStage ?: return@LaunchedEffect
        stageReview = withContext(Dispatchers.IO) {
            LegacyStageReviewer.review(File(context.filesDir, "legacy-photo-stage"), stage.directory.name)
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(text("Preserved legacy files", "ملفات قديمة محفوظة", "保留的旧文件")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text(
                    "Read-only snapshot. Files not listed in the mirror can belong to history or an interrupted save; nothing here is confirmed safe to delete.",
                    "لقطة للقراءة فقط. قد تنتمي الملفات غير المدرجة إلى السجل أو عملية حفظ متوقفة؛ لا يوجد هنا ما ثبت أنه آمن للحذف.",
                    "只读快照。未列入镜像的文件可能属于历史记录或中断的保存；此处没有确认可删除的文件。",
                ))
                val snapshot = report
                val project = selected
                val stage = selectedStage
                if (snapshot == null) Text(text("Inspecting…", "جارٍ الفحص…", "正在检查…"))
                else if (stage != null) {
                    Text(stage.directory.name)
                    when (val checked = stageReview) {
                        null -> Text(text("Checking the copy…", "جارٍ فحص النسخة…", "正在检查副本…"))
                        is LegacyStageReview.Consistent -> Text(text(
                            "The saved copy matches its marker (${checked.bytes} bytes). This does not verify the source, its current state, or permission to import.",
                            "تطابق النسخة المحفوظة علامتها (${checked.bytes} بايت). لا يتحقق هذا من المصدر أو حالته الحالية أو صلاحية الاستيراد.",
                            "保存的副本与标记一致（${checked.bytes} 字节）。这不能验证来源、当前状态或导入许可。"))
                        LegacyStageReview.IncompleteOrUnsafe -> Text(text(
                            "This copy is incomplete, changed or unreadable. Its files remain untouched.",
                            "هذه النسخة غير مكتملة أو تغيرت أو تعذرت قراءتها. بقيت ملفاتها كما هي.",
                            "此副本不完整、已更改或无法读取；其文件保持不变。"))
                    }
                } else if (project == null) {
                    if (snapshot.incomplete) Text(text("Project list is incomplete.", "قائمة المشاريع غير مكتملة.", "项目列表不完整。"))
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                        stages?.let { stageList ->
                            if (stageList.unreadable || stageList.truncated) item {
                                Text(text("Staged-copy list is incomplete.", "قائمة النسخ المرحلية غير مكتملة.", "暂存副本列表不完整。"))
                            }
                            items(stageList.incidents) { item ->
                                HearthButton(text("Staged copy: ", "نسخة مرحلية: ", "暂存副本：") + item.directory.name,
                                    { selectedStage = item }, Modifier.fillMaxWidth(), variant = HearthButtonVariant.Secondary)
                            }
                        }
                        items(snapshot.projects) { item ->
                            HearthButton(item.directory, { selected = item }, Modifier.fillMaxWidth(), variant = HearthButtonVariant.Secondary)
                        }
                    }
                } else {
                    Text(project.directory)
                    if (!project.mirrorReadable) Text(text("Project mirror missing, unsafe or unreadable; preserved files need review.", "نسخة المشروع مفقودة أو غير آمنة أو غير قابلة للقراءة؛ تحتاج الملفات المحفوظة للمراجعة.", "项目镜像缺失、不安全或无法读取；保留文件需要检查。"))
                    if (project.assetsIncomplete) Text(text("Asset list is incomplete.", "قائمة الأصول غير مكتملة.", "素材列表不完整。"))
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                        items(project.assets) { asset ->
                            val state = when (asset.observation) {
                                LegacyAssetObservation.MIRROR_REFERENCED -> text("Listed in mirror", "مدرج في النسخة", "镜像中已列出")
                                LegacyAssetObservation.UNCERTAIN -> text("Uncertain", "غير مؤكد", "不确定")
                                LegacyAssetObservation.UNREADABLE -> text("Unreadable or not a regular file", "غير قابل للقراءة أو ليس ملفاً عادياً", "无法读取或不是普通文件")
                            }
                            Text("${asset.name} · $state")
                        }
                    }
                }
            }
        },
        confirmButton = { HearthButton(text("Close", "إغلاق", "关闭"), onClose) },
        dismissButton = {
            if (selected != null || selectedStage != null) HearthButton(text("Projects", "المشاريع", "项目"),
                { selected = null; selectedStage = null }, variant = HearthButtonVariant.Quiet)
        },
    )
}

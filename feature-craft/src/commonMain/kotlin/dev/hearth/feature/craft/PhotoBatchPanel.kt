package dev.hearth.feature.craft

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

const val PHOTO_BATCH_LIMIT = 32

/** Batch settings are independent of the open canvas and its export settings. */
@Composable
internal fun PhotoBatchPanel(state: CraftWorkspaceState, onAction: (CraftAction) -> Unit) {
    var expanded by rememberSaveable(state.projectId) { mutableStateOf(false) }
    var format by rememberSaveable(state.projectId) { mutableStateOf("jpg") }
    var maxEdge by rememberSaveable(state.projectId) { mutableIntStateOf(0) }
    var recipeId by rememberSaveable(state.projectId) { mutableStateOf<String?>(null) }
    val enabled = !state.busy && !state.exportActive && state.draftCount == 0
    val recipes = state.savedPhotoRecipes
    val selected = recipes.singleOrNull { it.id == recipeId }
    val unavailablePreset = recipeId != null && selected == null
    Column(
        Modifier.fillMaxWidth().background(HearthColors.surface2, HearthShapes.field).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HearthChoiceChip(state.text("Batch photos", "معالجة مجموعة صور", "批量处理照片"), expanded,
            { expanded = !expanded })
        if (state.draftCount > 0) {
            Text(state.text(
                "Apply or cancel the preview to start a batch.",
                "طبّق المعاينة أو ألغها لبدء معالجة مجموعة صور.",
                "请先应用或取消预览，再开始批量处理。",
            ), color = HearthColors.textSecondary, style = HearthType.caption)
        }
        if (!expanded) return@Column
        Text(
            state.text(
                "Choose up to $PHOTO_BATCH_LIMIT photos, up to 64 MiB each. All photos must finish before you can save the ZIP. EXIF and XMP are removed. Your canvas stays unchanged.",
                "اختر حتى $PHOTO_BATCH_LIMIT صورة بحد أقصى 64 ميبيبايت لكل صورة. يمكنك حفظ ملف ZIP بعد نجاح معالجة جميع الصور. تُحذف بيانات EXIF وXMP وتبقى اللوحة المفتوحة كما هي.",
                "可选择最多 $PHOTO_BATCH_LIMIT 张照片，每张不超过 64 MiB。所有照片处理成功后即可保存 ZIP 文件。会移除 EXIF 和 XMP，当前画布保持不变。",
            ),
            color = HearthColors.textSecondary, style = HearthType.caption,
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((id, label) in listOf("jpg" to "JPEG 90%", "png" to "PNG", "webp" to "WebP 90%")) {
                HearthChoiceChip(label, format == id, { format = id }, enabled = enabled)
            }
        }
        Text(state.text("Maximum long edge", "الحد الأقصى للضلع الأطول", "最长边上限"),
            color = HearthColors.textPrimary, style = HearthType.label)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (edge in listOf(0, 1080, 2048, 3840)) {
                HearthChoiceChip(if (edge == 0) state.text("No limit", "بلا حد", "不限") else "$edge px",
                    maxEdge == edge, { maxEdge = edge }, enabled = enabled)
            }
        }
        if (recipes.isNotEmpty() || recipeId != null) {
            Text(state.text("Saved preset", "إعداد مسبق محفوظ", "已保存的预设"),
                color = HearthColors.textPrimary, style = HearthType.label)
            if (unavailablePreset) {
                Text(state.text(
                    "This preset is unavailable. Choose another or select No preset.",
                    "هذا الإعداد غير متاح. اختر إعدادًا آخر أو اختر «بدون إعداد مسبق».",
                    "此预设不可用。请选择其他预设或“无预设”。",
                ), color = HearthColors.textSecondary, style = HearthType.caption)
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HearthChoiceChip(state.text("No preset", "بدون إعداد مسبق", "无预设"), recipeId == null,
                    { recipeId = null }, enabled = enabled)
                recipes.forEach { saved ->
                    HearthChoiceChip(saved.name, saved == selected, { recipeId = saved.id }, enabled = enabled)
                }
            }
        }
        HearthButton(
            state.text("Choose photos for ZIP", "اختر صورًا لملف ZIP", "选择照片并打包"),
            { onAction(CraftAction.PickPhotoBatch(format, maxEdge.takeIf { it > 0 }, recipeId)) },
            Modifier.fillMaxWidth().hearthTag("craft.export.batch"), variant = HearthButtonVariant.Secondary,
            enabled = enabled && !unavailablePreset, compact = true,
        )
    }
}

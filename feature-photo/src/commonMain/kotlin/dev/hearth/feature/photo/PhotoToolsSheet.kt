package dev.hearth.feature.photo

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** Supplemental tool discovery; selecting a row only opens an existing inspector or page. */
@Composable
internal fun PhotoToolsSheet(
    state: PhotoState,
    enabled: Boolean,
    onSelect: (PhotoToolsEntry) -> Unit,
    onDismiss: () -> Unit,
    focusReturnRequester: FocusRequester,
) {
    var query by rememberSaveable(state.project.id) { mutableStateOf("") }
    var categoryName by rememberSaveable(state.project.id) { mutableStateOf("") }
    val category = PhotoToolCategory.entries.firstOrNull { it.name == categoryName }
    val results =
        remember(query, category, state.language, state.videoInsertAvailable) {
            photoToolsMatching(query, state.language, state.videoInsertAvailable, category)
        }
    HearthSheet(
        state.text("Photo tools", "أدوات الصور", "照片工具"),
        onDismiss,
        state.text("Close tools", "إغلاق الأدوات", "关闭工具"),
        Modifier.hearthTag("photo.tools.sheet"),
        height = HearthSheetHeight.Full,
        focusReturnRequester = focusReturnRequester,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            HearthTextField(
                query,
                { if (it.length <= 128) query = it },
                state.text("Search tools", "ابحث عن أداة", "搜索工具"),
                Modifier.fillMaxWidth().hearthTag("photo.tools.search"),
                supportingText =
                    state.text(
                        "Try crop, black & white, PNG or measure.",
                        "جرّب قص أو أبيض وأسود أو PNG أو قياس.",
                        "试试裁剪、黑白、PNG 或测量。",
                    ),
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HearthChoiceChip(
                    state.text("All", "الكل", "全部"),
                    category == null,
                    { categoryName = "" },
                    Modifier.hearthTag("photo.tools.category.all"),
                )
                PhotoToolCategory.entries.forEach {
                    HearthChoiceChip(
                        it.label(state.language),
                        category == it,
                        { categoryName = it.name },
                        Modifier.hearthTag("photo.tools.category.${it.name.lowercase()}"),
                    )
                }
            }
            Text(
                if (enabled)
                    state.text(
                        "Opening tools never saves an edit.",
                        "فتح الأدوات لا يحفظ أي تعديل.",
                        "打开工具不会保存编辑。",
                    )
                else
                    state.text(
                        "Finish the current edit before opening another tool.",
                        "أكمل التعديل الحالي قبل فتح أداة أخرى.",
                        "打开其他工具前，请先完成当前编辑。",
                    ),
                style = HearthType.caption,
                color = if (enabled) HearthColors.textTertiary else HearthColors.warning,
            )
            if (results.isEmpty()) {
                HearthEmptyState(
                    title = state.text("No matching tools", "لا توجد أدوات مطابقة", "没有匹配的工具"),
                    message =
                        state.text(
                            "Try another word or choose All. Only available tools are listed.",
                            "جرّب كلمة أخرى أو اختر الكل. تُعرض الأدوات المتاحة فقط.",
                            "换个词或选择全部。这里只列出可用工具。",
                        ),
                    icon = HearthIconName.Search,
                )
            } else {
                PhotoToolCategory.entries.forEach { group ->
                    val entries = results.filter { it.category == group }
                    if (entries.isNotEmpty()) {
                        Text(
                            group.label(state.language),
                            Modifier.padding(top = 4.dp).semantics { heading() },
                            style = HearthType.label,
                            color = HearthColors.textSecondary,
                        )
                        entries.forEach { entry ->
                            PhotoToolRow(entry, state, enabled) { onSelect(entry) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhotoToolRow(
    entry: PhotoToolsEntry,
    state: PhotoState,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier =
            Modifier.fillMaxWidth()
                .heightIn(min = 64.dp)
                .hearthTag("photo.tools.item.${entry.id}")
                .onFocusChanged { focused = it.isFocused },
        shape = HearthShapes.field,
        color = HearthColors.surface1,
        border =
            BorderStroke(
                if (focused) 2.dp else 1.dp,
                if (focused) HearthColors.selection else HearthColors.line,
            ),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HearthIcon(
                entry.icon,
                null,
                tint = HearthColors.ember.copy(alpha = if (enabled) 1f else .5f),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    entry.title.inLanguage(state.language),
                    style = HearthType.label,
                    color = HearthColors.textPrimary.copy(alpha = if (enabled) 1f else .5f),
                )
                Text(
                    entry.detail.inLanguage(state.language),
                    style = HearthType.caption,
                    color = HearthColors.textTertiary,
                )
            }
            HearthIcon(HearthIconName.Forward, null, tint = HearthColors.textTertiary)
        }
    }
}

package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

@Composable
internal fun CraftToolsPanel(
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
    modifier: Modifier,
) {
    Column(
        modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HearthTextField(
            state.query,
            { onAction(CraftAction.Query(it)) },
            state.text("Search every tool", "البحث في كل الأدوات", "搜索所有工具"),
            Modifier.fillMaxWidth(),
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HearthChoiceChip(
                state.text("All", "الكل", "全部"),
                state.category == null,
                { onAction(CraftAction.Category(null)) },
            )
            state.tools
                .map { it.category }
                .distinct()
                .forEach { category ->
                    HearthChoiceChip(
                        category,
                        state.category == category,
                        { onAction(CraftAction.Category(category)) },
                    )
                }
        }
        val tools =
            state.tools.filter {
                (craftIsUsefulMobileTool(it) || it.id in state.stagedTools || it.id == state.selectedTool) &&
                    (state.category == null || it.category == state.category) &&
                    (state.query.isBlank() ||
                        "${it.title} ${it.path} ${it.id}".contains(state.query, true))
            }
        LazyColumn(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            state.error?.let { item { CraftErrorCard(it, state, onAction) } }
            if (state.selectedTool != null) item { CraftCommandForm(state, onAction) }
            items(tools, key = { it.id }) { tool ->
                CraftToolRow(
                    tool,
                    state.selectedTool == tool.id,
                    state.text(
                        "Not available for the current selection",
                        "غير متاح للتحديد الحالي",
                        "不适用于当前选择",
                    ),
                    { onAction(CraftAction.SelectTool(tool.id)) },
                )
            }
            if (tools.isEmpty())
                item {
                    Text(
                        state.text(
                            "No tools match this search.",
                            "لا توجد أدوات مطابقة.",
                            "没有匹配的工具。",
                        ),
                        color = HearthColors.textSecondary,
                    )
                }
        }
    }
}

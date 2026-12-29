package com.sal7one.heartheditor

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.data.RecordRepository
import dev.hearth.core.data.getOrThrow
import dev.hearth.core.model.*
import dev.hearth.core.ui.*
import dev.hearth.feature.workshop.WorkshopRecipeEditor
import dev.hearth.feature.workshop.WorkshopStarterTemplates
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun WorkshopRecipeLibrary(
    repository: RecordRepository<SavedCraftRecipe>,
    language: AppLanguage,
    initialCollection: CraftRecipeCollection?,
    projectKind: MediaProjectKind?,
    onClose: () -> Unit,
    onUse: (String, CraftEditRecipe) -> Unit,
) {
    val items by repository.records.collectAsState()
    var collection by rememberSaveable {
        mutableStateOf((initialCollection ?: CraftRecipeCollection.TEMPLATE).name)
    }
    var starterKind by rememberSaveable { mutableStateOf(MediaProjectKind.PHOTO.name) }
    var editing by remember { mutableStateOf<RecipeSaveEntry?>(null) }
    var delete by remember { mutableStateOf<SavedCraftRecipe?>(null) }
    var removing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val category = CraftRecipeCollection.valueOf(collection)
    fun tr(en: String, ar: String, zh: String) = aiText(language, en, ar, zh)
    val visible =
        items
            .filter {
                it.collection == category && (projectKind == null || it.recipe.kind == projectKind)
            }
            .sortedByDescending { it.updatedAtEpochMs }
    HearthSheet(
        tr("Saved recipes", "الوصفات المحفوظة", "已保存的配方"),
        onClose,
        tr("Close", "إغلاق", "关闭"),
        height = HearthSheetHeight.Full,
        dismissOnDrag = false,
        header = {
            HearthSegmentedControl(
                listOf(tr("Templates", "القوالب", "模板"), tr("Workflows", "سير العمل", "工作流")),
                category.ordinal,
                { collection = CraftRecipeCollection.entries[it].name },
            )
        },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HearthButton(
                if (category == CraftRecipeCollection.TEMPLATE)
                    tr("Create template", "أنشئ قالبًا", "创建模板")
                else tr("Create workflow", "أنشئ سير عمل", "创建工作流"),
                { editing = RecipeSaveEntry("", category, kind = projectKind) },
                icon = HearthIconName.Add,
                compact = true,
            )
            if (visible.isEmpty() && category == CraftRecipeCollection.WORKFLOW)
                Text(
                    tr(
                        "Save a recipe here to reuse its edits on a compatible project.",
                        "احفظ وصفة هنا لإعادة استخدام تعديلاتِها في مشروع متوافق.",
                        "在这里保存配方，可在兼容项目中重用编辑。",
                    ),
                    style = HearthType.body,
                    color = HearthColors.textSecondary,
                )
            error?.let { Text(it, style = HearthType.caption, color = HearthColors.warning) }
            visible.forEach { saved ->
                HearthCard(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(saved.name, style = HearthType.title, color = HearthColors.textPrimary)
                        Text(
                            "${if (saved.recipe.kind == MediaProjectKind.PHOTO) tr("Photo", "صورة", "照片") else tr("Video", "فيديو", "视频")} · ${saved.recipe.steps.size}",
                            style = HearthType.caption,
                            color = HearthColors.textSecondary,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            HearthButton(
                                tr("Use recipe", "استخدم الوصفة", "使用配方"),
                                { onUse(saved.name, saved.recipe) },
                                compact = true,
                            )
                            HearthIconButton(
                                HearthIconName.Adjust,
                                tr("Edit recipe", "عدّل الوصفة", "编辑配方"),
                                {
                                    editing =
                                        RecipeSaveEntry(
                                            saved.name,
                                            saved.collection,
                                            saved.recipe.kind,
                                            saved.recipe,
                                            saved.id,
                                        )
                                },
                            )
                            HearthIconButton(
                                HearthIconName.Delete,
                                tr("Delete recipe", "احذف الوصفة", "删除配方"),
                                { delete = saved },
                            )
                        }
                    }
                }
            }
            if (category == CraftRecipeCollection.TEMPLATE) {
                Text(
                    tr("Starter templates", "قوالب جاهزة", "入门模板"),
                    style = HearthType.title,
                    color = HearthColors.textPrimary,
                )
                if (projectKind == null)
                    HearthSegmentedControl(
                        listOf(tr("Photo", "صورة", "照片"), tr("Video", "فيديو", "视频")),
                        MediaProjectKind.valueOf(starterKind).ordinal,
                        { starterKind = MediaProjectKind.entries[it].name },
                    )
                WorkshopStarterTemplates(
                    projectKind ?: MediaProjectKind.valueOf(starterKind),
                    language,
                    onUse,
                )
            }
        }
    }
    editing?.let { entry ->
        WorkshopSaveRecipeSheet(repository, entry, language, onClose = { editing = null })
    }
    delete?.let { item ->
        HearthSheet(
            tr("Delete recipe?", "هل تحذف الوصفة؟", "删除配方？"),
            { if (!removing) delete = null },
            tr("Close", "إغلاق", "关闭"),
            dismissOnDrag = false,
            primaryAction =
                HearthAction(
                    "delete",
                    tr("Delete", "احذف", "删除"),
                    HearthIconName.Delete,
                    {
                        if (!removing) {
                            removing = true
                            scope.launch {
                                try {
                                    repository.delete(item.id).getOrThrow()
                                    delete = null
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    error = failure.message
                                    delete = null
                                } finally {
                                    removing = false
                                }
                            }
                        }
                    },
                    enabled = !removing,
                ),
        ) {
            Text(item.name, style = HearthType.body, color = HearthColors.textPrimary)
        }
    }
}

internal data class RecipeSaveEntry(
    val name: String,
    val collection: CraftRecipeCollection = CraftRecipeCollection.TEMPLATE,
    val kind: MediaProjectKind? = null,
    val recipe: CraftEditRecipe? = null,
    val id: String? = null,
)

@Composable
internal fun WorkshopSaveRecipeSheet(
    repository: RecordRepository<SavedCraftRecipe>,
    entry: RecipeSaveEntry,
    language: AppLanguage,
    onClose: () -> Unit,
    onSaved: (SavedCraftRecipe) -> Unit = {},
    editSteps: Boolean = true,
) {
    fun tr(en: String, ar: String, zh: String) = aiText(language, en, ar, zh)
    var name by rememberSaveable(entry.name) { mutableStateOf(entry.name) }
    var category by rememberSaveable { mutableStateOf(entry.collection.name) }
    var selectedKind by rememberSaveable {
        mutableStateOf((entry.kind ?: MediaProjectKind.PHOTO).name)
    }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun save(recipe: CraftEditRecipe) {
        if (saving) return
        val title = name.trim()
        if (title.isBlank()) {
            error = tr("Name your recipe.", "سمِّ وصفتك.", "为配方命名。")
            return
        }
        error = null
        saving = true
        scope.launch {
            try {
                val saved =
                    repository
                        .upsert(
                            SavedCraftRecipe(
                                entry.id ?: UUID.randomUUID().toString(),
                                title,
                                CraftRecipeCollection.valueOf(category),
                                recipe,
                                System.currentTimeMillis(),
                            )
                        )
                        .getOrThrow()
                onSaved(saved)
                onClose()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "Couldn't save the recipe."
            } finally {
                saving = false
            }
        }
    }
    HearthSheet(
        tr("Save recipe", "احفظ الوصفة", "保存配方"),
        { if (!saving) onClose() },
        tr("Close", "إغلاق", "关闭"),
        height = if (editSteps) HearthSheetHeight.Full else HearthSheetHeight.Half,
        dismissOnDrag = false,
        primaryAction =
            entry.recipe
                ?.takeUnless { editSteps }
                ?.let { recipe ->
                    HearthAction(
                        "save",
                        tr("Save", "احفظ", "保存"),
                        HearthIconName.Check,
                        { save(recipe) },
                        enabled = !saving && name.isNotBlank(),
                    )
                },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HearthTextField(
                name,
                { name = it.take(100) },
                tr("Recipe name", "اسم الوصفة", "配方名称"),
                Modifier.fillMaxWidth().hearthTag("workshop.recipe.name"),
                enabled = !saving,
            )
            HearthSegmentedControl(
                listOf(tr("Template", "قالب", "模板"), tr("Workflow", "سير عمل", "工作流")),
                CraftRecipeCollection.valueOf(category).ordinal,
                { category = CraftRecipeCollection.entries[it].name },
                enabled = !saving,
            )
            if (entry.kind == null)
                HearthSegmentedControl(
                    listOf(tr("Photo", "صورة", "照片"), tr("Video", "فيديو", "视频")),
                    MediaProjectKind.valueOf(selectedKind).ordinal,
                    { selectedKind = MediaProjectKind.entries[it].name },
                    enabled = !saving,
                )
            error?.let { Text(it, style = HearthType.caption, color = HearthColors.warning) }
            if (saving) HearthProgress(tr("Saving recipe", "جارٍ حفظ الوصفة", "正在保存配方"), null)
            if (editSteps)
                key(selectedKind) {
                    WorkshopRecipeEditor(
                        tr("Edit steps", "عدّل الخطوات", "编辑步骤"),
                        MediaProjectKind.valueOf(selectedKind),
                        entry.recipe,
                        language,
                        onSave = ::save,
                        ready = !saving,
                    )
                }
        }
    }
}

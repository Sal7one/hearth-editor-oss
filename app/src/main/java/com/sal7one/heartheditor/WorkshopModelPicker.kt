package com.sal7one.heartheditor

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.automation.WorkshopCloudModel
import dev.hearth.core.automation.WorkshopProvider
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*
import kotlinx.coroutines.CancellationException

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkshopModelPicker(
    craft: CraftViewModel,
    selected: WorkshopCloudModel?,
    local: CraftAssistantBackend,
    language: AppLanguage,
    onClose: () -> Unit,
    onSetup: () -> Unit,
    studio: Boolean = false,
) {
    val keys by craft.workshopCredentials.configured.collectAsState()
    val models by AiModelDownloads.state.collectAsState()
    var tab by rememberSaveable {
        val default = if (!studio) WorkshopProvider.LOCAL
            else if (WorkshopProvider.DEEPSEEK in keys) WorkshopProvider.DEEPSEEK else WorkshopProvider.OPENROUTER
        mutableStateOf((selected?.provider ?: default).name)
    }
    var filter by rememberSaveable(tab) { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    val provider = WorkshopProvider.valueOf(tab)
    var catalog by
        remember(provider) {
            mutableStateOf(
                if (provider == WorkshopProvider.DEEPSEEK) WorkshopCloudModel.deepSeekDefaults
                else emptyList()
            )
        }
    var failure by remember(provider) { mutableStateOf<String?>(null) }
    var loading by remember(provider) { mutableStateOf(false) }
    val canFetch =
        provider == WorkshopProvider.OPENROUTER ||
            provider == WorkshopProvider.DEEPSEEK && provider in keys
    LaunchedEffect(provider, refresh, canFetch) {
        if (!canFetch) return@LaunchedEffect
        loading = true
        failure = null
        try {
            catalog = craft.cloudWorkshop.models(provider)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failure = error.message ?: "Couldn't load models."
        } finally {
            loading = false
        }
    }
    fun tr(en: String, ar: String, zh: String) = aiText(language, en, ar, zh)
    HearthSheet(
        tr("Choose model", "اختر النموذج", "选择模型"),
        onClose,
        tr("Close", "إغلاق", "关闭"),
        Modifier.hearthTag("workshop.model_picker"),
        height =
            if (provider == WorkshopProvider.LOCAL) HearthSheetHeight.Half
            else HearthSheetHeight.Full,
        dismissOnDrag = false,
        header = {
            FlowRow(
                Modifier.fillMaxWidth().padding(vertical = 4.dp).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                WorkshopProvider.entries.filter { !studio || it.isCloud }.forEach { option ->
                    HearthChoiceChip(
                        if (option == WorkshopProvider.LOCAL) tr("On device", "على الجهاز", "设备端")
                        else option.label,
                        selected = option == provider,
                        onClick = { tab = option.name },
                        modifier =
                            Modifier.hearthTag("workshop.provider." + option.name.lowercase()),
                    )
                }
            }
        },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (provider == WorkshopProvider.LOCAL) {
                val copy = remember(language) { LocalAssistantCopy(language) }
                CraftAssistantBackend.entries.forEach { backend ->
                    val supported = craft.canRankLooks(backend)
                    val installing = models.progress?.backend == backend
                    val status = models.status(backend)
                    val available = supported && !installing && status != CraftAssistantModelStatus.MISSING
                    WorkshopModelRow(
                        backend.label,
                        when {
                            !supported -> copy.incompatible(backend)
                            installing -> tr("Setup in progress", "الإعداد جارٍ", "正在设置")
                            status == CraftAssistantModelStatus.MISSING ->
                                tr("Set up in AI models", "أعدّه في نماذج الذكاء الاصطناعي", "请在 AI 模型中设置")
                            else -> copy.capability(backend)
                        },
                        HearthIconName.Phone,
                        selected == null && local == backend && available,
                        {
                            craft.selectWorkshopLocal(backend)
                            onClose()
                        },
                        Modifier.fillMaxWidth()
                            .hearthTag("workshop.model.local." + backend.name.lowercase()),
                        enabled = available,
                    )
                }
                HearthButton(
                    tr("Set up local models", "إعداد النماذج المحلية", "设置本地模型"),
                    {
                        onClose()
                        onSetup()
                    },
                    variant = HearthButtonVariant.Quiet,
                )
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    HearthTextField(
                        filter,
                        { filter = it.take(120) },
                        tr("Search models", "ابحث عن نموذج", "搜索模型"),
                        Modifier.weight(1f).hearthTag("workshop.models.search"),
                    )
                    HearthIconButton(
                        HearthIconName.Refresh,
                        tr("Refresh models", "حدّث النماذج", "刷新模型"),
                        { refresh++ },
                        Modifier.hearthTag("workshop.models.refresh"),
                        enabled = canFetch && !loading,
                    )
                }
                if (provider !in keys)
                    HearthButton(
                        tr(
                            "Add ${provider.label} key",
                            "أضف مفتاح ${provider.label}",
                            "添加 ${provider.label} 密钥",
                        ),
                        {
                            onClose()
                            onSetup()
                        },
                        variant = HearthButtonVariant.Quiet,
                        compact = true,
                    )
                Text(
                    tr(
                        "Cloud turns send the conversation and editor context to ${provider.label}.",
                        "ترسل الأدوار السحابية المحادثة وسياق المحرر إلى ${provider.label}.",
                        "云端对话会将消息和编辑上下文发送到 ${provider.label}。",
                    ),
                    style = HearthType.caption,
                    color = HearthColors.textSecondary,
                )
                if (loading)
                    HearthProgress(tr("Loading models", "جارٍ تحميل النماذج", "正在加载模型"), null)
                failure?.let { Text(it, style = HearthType.caption, color = HearthColors.warning) }
                val matching =
                    remember(catalog, filter) {
                        catalog.filter { !studio || it.genUi }.filter {
                            it.id.contains(filter.trim(), true) ||
                                it.name.contains(filter.trim(), true)
                        }
                    }
                if (!loading && matching.isEmpty() && failure == null)
                    Text(
                        tr("No matching models", "لا توجد نماذج مطابقة", "没有匹配的模型"),
                        style = HearthType.body,
                        color = HearthColors.textSecondary,
                    )
                if (matching.size > 40)
                    Text(
                        tr("Search to see more models", "ابحث لعرض نماذج أخرى", "搜索查看更多模型"),
                        style = HearthType.caption,
                        color = HearthColors.textSecondary,
                    )
                matching.take(40).forEach { model ->
                    WorkshopModelRow(
                        model.name,
                        when {
                            model.supportsVisualReview -> tr("Editing tools and visual comparison", "أدوات تحرير ومقارنة بصرية", "编辑工具和图像对比")
                            model.genUi -> tr("Chat and editing tools", "محادثة وأدوات تحرير", "聊天和编辑工具")
                            else -> tr("Text chat", "محادثة نصية", "文字聊天")
                        },
                        HearthIconName.Globe,
                        model.id == selected?.id && provider == selected.provider,
                        {
                            if (studio) craft.selectStudioModel(model) else craft.selectWorkshopCloud(model)
                            onClose()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun WorkshopModelRow(
    name: String,
    detail: String,
    icon: HearthIconName,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    HearthCard(modifier.fillMaxWidth(), onClick.takeIf { enabled }, selected) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HearthIcon(icon, null, Modifier.size(20.dp), HearthColors.textSecondary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    name,
                    style = HearthType.label,
                    color = if (enabled) HearthColors.textPrimary else HearthColors.textTertiary,
                )
                Text(detail, style = HearthType.caption, color = HearthColors.textSecondary)
            }
            if (selected)
                HearthIcon(HearthIconName.Check, null, Modifier.size(18.dp), HearthColors.ember)
        }
    }
}

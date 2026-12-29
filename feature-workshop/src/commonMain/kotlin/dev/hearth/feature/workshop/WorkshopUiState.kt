package dev.hearth.feature.workshop

import dev.hearth.core.automation.BragStory
import dev.hearth.core.automation.WorkshopCard
import dev.hearth.core.automation.WorkshopCloudModel
import dev.hearth.core.automation.WorkshopMessage
import dev.hearth.core.automation.WorkshopProvider
import dev.hearth.core.automation.WorkshopShortcut
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.CraftEditRecipe
import dev.hearth.core.model.CraftRecipeTool

data class WorkshopUiState(
    val projectId: String? = null,
    val provider: WorkshopProvider = WorkshopProvider.LOCAL,
    val cloudModel: WorkshopCloudModel? = null,
    val loading: Boolean = false,
    val cloudWorking: Boolean = false,
    val cloudError: String? = null,
    val storageError: String? = null,
    val liveReviewId: Long? = null,
    val liveCardIndex: Int? = null,
    val liveRecipe: CraftEditRecipe? = null,
    val messages: List<WorkshopMessage> = emptyList(),
    val cloudTools: List<String> = emptyList(),
    // A combined edit and follow-up is actionable only in the session that prepared it.
    val pairedMessageId: Long? = null,
)

data class WorkshopEditorUi(
    val name: String,
    val photo: Boolean,
    val language: AppLanguage,
    val localName: String,
    val localConfigured: Boolean,
    val nativeReady: Boolean,
    val cloudConfigured: Boolean,
    val status: String?,
    val error: String?,
    val canStop: Boolean,
    val allowLocalImage: Boolean,
    val useLocalImage: Boolean,
    val targetLabel: String? = null,
    val canRamp: Boolean = false,
    val effectCount: Int = 0,
)

internal fun AppLanguage.workshopText(en: String, ar: String, zh: String): String =
    when (this) {
        AppLanguage.EN -> en
        AppLanguage.AR -> ar
        AppLanguage.ZH -> zh
    }

/** Use only known status labels. Provider-supplied names and arguments are never UI text. */
internal fun WorkshopUiState.cloudProgress(language: AppLanguage): String {
    fun tr(en: String, ar: String, zh: String) = language.workshopText(en, ar, zh)
    val model = cloudModel?.name ?: provider.label
    return when (cloudTools.lastOrNull()) {
        "select_clip" -> tr("Focusing the requested clip", "جارٍ تحديد المقطع المطلوب", "正在选择所需片段")
        "inspect_project" -> tr("Checking your selection", "جارٍ فحص التحديد", "正在检查当前选择")
        "list_edits" -> tr("Finding available edits", "جارٍ البحث عن التعديلات المتاحة", "正在查找可用编辑")
        "list_presets" -> tr("Checking presets", "جارٍ فحص الإعدادات المسبقة", "正在检查预设")
        "list_templates" -> tr("Finding matching templates", "جارٍ البحث عن قوالب مناسبة", "正在查找匹配模板")
        "continuous_speed_ramp" -> tr("Checking the speed curve", "جارٍ فحص منحنى السرعة", "正在检查速度曲线")
        "reorder_effect" -> tr("Checking effect order", "جارٍ فحص ترتيب التأثيرات", "正在检查效果顺序")
        "review_playback" -> tr("Checking the playback position", "جارٍ فحص موضع التشغيل", "正在检查播放位置")
        "prepare_export" -> tr("Checking export settings", "جارٍ فحص إعدادات التصدير", "正在检查导出设置")
        "check_recipe" -> tr("Checking edit steps", "جارٍ التحقق من خطوات التعديل", "正在检查编辑步骤")
        "preview_recipe", "preview_native", "preview_template", "show_ui" ->
            tr("Preparing your review", "جارٍ تحضير المراجعة", "正在准备审阅")
        else -> tr("Waiting for $model", "في انتظار $model", "正在等待 $model")
    }
}

/** In a combined request the second card describes what Apply will do, with no independent tap. */
fun List<WorkshopCard>.isPairedOffer(): Boolean {
    if (size != 2 || (last() !is WorkshopCard.Export && last() !is WorkshopCard.Playback)) return false
    return when (val edit = first()) {
        is WorkshopCard.Native, is WorkshopCard.TimelineOp -> true
        is WorkshopCard.Workflow -> edit.recipe?.steps?.none { it.tool == CraftRecipeTool.PHOTO_VECTORIZE } == true
        else -> false
    }
}

internal val WorkshopMessage.followUp: WorkshopCard?
    get() = interactiveCards.takeIf { it.isPairedOffer() }?.last()

internal fun WorkshopUiState.canReviewPair(message: WorkshopMessage): Boolean =
    message.id == pairedMessageId && message == messages.lastOrNull() &&
        message.applied == null && message.followUp != null

fun WorkshopCard.applyLabel(language: AppLanguage): String = when (this) {
    is WorkshopCard.Playback -> if (play)
        language.workshopText("Apply & play", "طبّق وشغّل", "应用并播放")
    else language.workshopText("Apply & go to frame", "طبّق وانتقل إلى الإطار", "应用并跳转到帧")
    is WorkshopCard.Export -> language.workshopText("Apply & review export", "طبّق وراجع التصدير", "应用并检查导出")
    else -> language.workshopText("Apply edits", "طبّق التعديلات", "应用编辑")
}

internal fun WorkshopUiState.canSend(editor: WorkshopEditorUi, draft: String): Boolean {
    val text = draft.trim()
    if (text.isEmpty() || cloudWorking || loading || editor.status != null) return false
    if (provider.isCloud && editor.cloudConfigured && cloudModel?.provider == provider) return true
    if (!editor.photo && (text == "/brag" || BragStory.fromCommand(text) != null)) return true
    return editor.nativeReady && ((!provider.isCloud && editor.localConfigured) ||
        WorkshopShortcut.recognizes(text) || WorkshopShortcut.natural(text))
}

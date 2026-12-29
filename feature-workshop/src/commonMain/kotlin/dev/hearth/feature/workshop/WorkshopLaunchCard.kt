package dev.hearth.feature.workshop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.automation.*
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkshopLaunchCard(
    card: WorkshopCard.Launch, language: AppLanguage, ready: Boolean, localModel: Boolean,
    reviewing: Boolean, onAction: (WorkshopAction) -> Boolean,
) {
    fun tr(en: String, ar: String, zh: String) = language.workshopText(en, ar, zh)
    var lines by rememberSaveable(card) { mutableStateOf(ArrayList(card.story?.beats ?: List(5) { "" })) }
    var style by rememberSaveable(card) { mutableStateOf(card.story?.style ?: "polished") }
    var auto by rememberSaveable(card) { mutableStateOf(false) }
    if (reviewing) return // The review below shows exactly the script used by the renderer.
    val labels = listOf(
        tr("Hook", "البداية", "开场"),
        tr("Product reveal", "اسم المنتج", "产品亮相"),
        tr("First highlight", "الميزة الأولى", "亮点一"),
        tr("Second highlight", "الميزة الثانية", "亮点二"),
        tr("Closing line", "الخاتمة", "结尾"),
    )
    Text(
        tr("Use 1–4 words per scene. Animate the first 7–20 seconds of V1 and keep the original audio.",
            "استخدم من كلمة إلى أربع كلمات لكل مشهد. أضف عناوين متحركة لأول ٧–٢٠ ثانية من V1 مع إبقاء الصوت الأصلي.",
            "每幕使用简短文案。在 V1 开头的 7–20 秒添加动态字幕，保留原声。"),
        style = HearthType.caption, color = HearthColors.textSecondary,
    )
    labels.forEachIndexed { i, label ->
        HearthTextField(
            lines[i], { value ->
                if (value.length <= 48 && value.none { it.isISOControl() || it in "|\u2028\u2029" })
                    lines = ArrayList(lines).also { it[i] = value }
            }, "${i + 1} · $label", Modifier.fillMaxWidth().hearthTag("brag.line.$i"), enabled = ready,
        )
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (localModel) HearthChoiceChip(tr("Local AI picks", "اختيار الذكاء المحلي", "本地 AI 选择"),
            auto, { auto = !auto }, enabled = ready)
        listOf(
            "polished" to tr("Polished", "أنيق", "精致"),
            "cinematic" to tr("Cinematic", "سينمائي", "电影感"),
            "app-store" to tr("App demo", "عرض التطبيق", "应用演示"),
        ).forEach { (id, label) ->
            HearthChoiceChip(label, style == id && !(auto && localModel), { style = id; auto = false }, enabled = ready)
        }
    }
    val story = BragStory(lines.map(String::trim), style)
    HearthButton(
        tr("Preview five scenes", "معاينة المشاهد الخمسة", "预览五幕"),
        { onAction(WorkshopAction.Launch(story, auto && localModel)) },
        Modifier.fillMaxWidth().hearthTag("brag.preview"), enabled = ready && story.valid(),
    )
}

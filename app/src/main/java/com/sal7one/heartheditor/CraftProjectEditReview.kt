package com.sal7one.heartheditor

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import dev.hearth.core.automation.WorkshopCard
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*

/** FilmCraft renders the two frames at the same sequence time in separate projects. */
internal data class CraftProjectEditReview(
    val title: String,
    val detail: String,
    val before: ImageBitmap,
    val after: ImageBitmap,
    val followUp: WorkshopCard? = null,
    val busy: Boolean = false,
    val error: String? = null,
)

@Composable
internal fun CraftProjectEditReviewDialog(
    review: CraftProjectEditReview,
    onApply: () -> Unit,
    onDiscard: () -> Unit,
    language: AppLanguage = AppLanguage.EN,
    craft: CraftViewModel? = null,
) {
    fun tr(en: String, ar: String, zh: String) = aiText(language, en, ar, zh)
    val discard = tr("Discard", "تجاهل", "舍弃")
    val apply = when (val next = review.followUp) {
        is WorkshopCard.Export ->
            tr("Copy and review export", "انسخ وراجع التصدير", "创建副本并检查导出设置")
        is WorkshopCard.Playback ->
            if (next.play) tr("Copy and play", "انسخ وشغّل", "创建副本并播放")
            else tr("Copy and seek", "انسخ وانتقل", "创建副本并跳转")
        else -> tr("Apply as copy", "طبّق على نسخة", "应用到副本")
    }
    HearthSheet(
        title = review.title,
        onDismissRequest = { if (!review.busy) onDiscard() },
        closeLabel = discard,
        modifier = Modifier.semantics { testTagsAsResourceId = true }.hearthTag("craft.copy.review"),
        height = HearthSheetHeight.Full,
        dismissOnDrag = false,
        footer = {
            review.error?.let {
                Text(
                    it,
                    Modifier.padding(bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    style = HearthType.body,
                    color = HearthColors.warning,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HearthButton(
                    discard,
                    onDiscard,
                    Modifier.weight(1f).hearthTag("craft.copy.discard"),
                    variant = HearthButtonVariant.Quiet,
                    enabled = !review.busy,
                )
                HearthButton(
                    if (review.busy) tr("Saving copy…", "جارٍ حفظ النسخة…", "正在保存副本…") else apply,
                    onApply,
                    Modifier.weight(1.8f).hearthTag("craft.copy.apply"),
                    enabled = !review.busy && review.error == null,
                    loading = review.busy,
                )
            }
        },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(review.detail, style = HearthType.body, color = HearthColors.textPrimary)
            val labels = listOf(tr("Before", "قبل", "编辑前"), tr("After", "بعد", "编辑后"))
            var index by remember(review.before, review.after) { mutableIntStateOf(1) }
            Image(
                bitmap = if (index == 0) review.before else review.after,
                contentDescription = labels[index],
                modifier = Modifier.fillMaxWidth().heightIn(max = 340.dp)
                    .aspectRatio(review.after.width.toFloat() / review.after.height)
                    .clip(HearthShapes.image).background(HearthColors.background)
                    .hearthTag("craft.copy.frame")
                    .clickable(onClickLabel = labels[1 - index]) { index = 1 - index },
                contentScale = ContentScale.Fit,
            )
            HearthSegmentedControl(
                options = labels,
                selectedIndex = index,
                onSelect = { index = it },
                modifier = Modifier.align(Alignment.CenterHorizontally),
                revealSelection = false,
            )
            Text(
                tr(
                    "Compare one frame at the same point in both timelines. Applying opens a new editable copy and keeps the original project unchanged.",
                    "قارن لقطة واحدة عند نفس الموضع في المخطّطين الزمنيين. يفتح التطبيق نسخة قابلة للتعديل ويُبقي المشروع الأصلي كما هو.",
                    "比较两个时间线在同一时刻的画面。应用后将打开一个可编辑的副本，原项目保持不变。",
                ),
                style = HearthType.body,
                color = HearthColors.textSecondary,
            )
            review.followUp?.let {
                Text(it.title, style = HearthType.label, color = HearthColors.ember)
            }
            if (craft != null && !review.busy && review.error == null) {
                val session by craft.workshopUi.collectAsState()
                val configured by craft.workshopCredentials.configured.collectAsState()
                val vision = session.cloudModel
                if (vision != null && vision.supportsVisualReview && vision.provider in configured && !session.cloudWorking) {
                    WorkshopVisualReview(craft.cloudWorkshop, vision, review.before, review.after, language, photo = false)
                }
            }
        }
    }
}

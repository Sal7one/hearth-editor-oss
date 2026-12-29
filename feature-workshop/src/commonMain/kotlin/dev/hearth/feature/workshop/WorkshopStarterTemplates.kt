package dev.hearth.feature.workshop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.CraftEditRecipe
import dev.hearth.core.model.CraftPhotoFormat
import dev.hearth.core.model.CraftStarterTemplate
import dev.hearth.core.model.MediaProjectKind
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthIcon
import dev.hearth.core.ui.HearthIconName
import dev.hearth.core.ui.HearthShapes
import dev.hearth.core.ui.HearthType
import dev.hearth.core.ui.hearthTag

@Composable
fun WorkshopStarterTemplates(
    kind: MediaProjectKind,
    language: AppLanguage,
    onUse: (String, CraftEditRecipe) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    offered: List<String>? = null,
) {
    fun tr(en: String, ar: String, zh: String) = language.workshopText(en, ar, zh)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        (offered?.mapNotNull { id -> CraftStarterTemplate.entries.find { it.id == id } }
                ?: CraftStarterTemplate.entries)
            .filter { it.recipe.kind == kind }
            .forEach { template ->
                val (icon, title, detail) =
                    when (template) {
                        CraftStarterTemplate.AUTO_ENHANCE ->
                            Triple(
                                HearthIconName.Exposure,
                                tr("Auto enhance", "تحسين تلقائي", "自动增强"),
                                tr("Auto tone, vibrance and crisp sharpening", "ضبط تلقائي وحيوية وحدة", "自动色调、自然饱和度与锐化"),
                            )
                        CraftStarterTemplate.REMOVE_BACKGROUND ->
                            Triple(
                                HearthIconName.Select,
                                tr("Remove background", "إزالة الخلفية", "移除背景"),
                                tr("Cut out the main subject cleanly", "قص العنصر الرئيسي بدقة", "精准抠出主体"),
                            )
                        CraftStarterTemplate.PORTRAIT_BOKEH ->
                            Triple(
                                HearthIconName.Filter,
                                tr("Portrait bokeh", "بوكيه بورتريه", "人像虚化"),
                                tr("Blur the background with warm glow", "تمويه الخلفية مع دفء ناعم", "背景虚化与暖调暗角"),
                            )
                        CraftStarterTemplate.CINEMATIC_MOODY ->
                            Triple(
                                HearthIconName.Contrast,
                                tr("Cinematic moody", "طابع سينمائي", "电影氛围"),
                                tr("Clarity, contrast, vignette and film grain", "وضوح وتباين وتحبّب فيلم", "清晰度、对比度、暗角与胶片颗粒"),
                            )
                        CraftStarterTemplate.ARABIC_CALLIGRAPHY_TITLE ->
                            Triple(
                                HearthIconName.Text,
                                tr("Arabic calligraphy title", "عنوان بالخط العربي", "阿拉伯书法标题"),
                                tr("Amiri Naskh headline with drop shadow", "خط أميري نسخ مع ظل ناعم", "Amiri 书法标题配投影"),
                            )
                        CraftStarterTemplate.VECTORIZE_LOGO ->
                            Triple(
                                HearthIconName.Vectorize,
                                tr("Vectorize logo & gold foil", "تحويل الشعار لـ SVG وتذهيب", "徽标矢量化与烫金"),
                                tr("Unlimited-SVG logo trace with gold gradient FX", "تتبع Unlimited-SVG للشعار مع تأثير تذهيب", "Unlimited-SVG 徽标矢量化配金色渐变"),
                            )
                        CraftStarterTemplate.VECTORIZE_STICKER ->
                            Triple(
                                HearthIconName.Vectorize,
                                tr("Cutout sticker SVG", "ملصق SVG مفرغ", "抠图贴纸 SVG"),
                                tr("Remove background, trace to SVG & add sticker outline", "إزالة الخلفية ثم تحويل لـ SVG مع حدود ملصق", "移除背景、转为 SVG 并添加贴纸描边"),
                            )
                        CraftStarterTemplate.BOOST_COLORS ->
                            Triple(
                                HearthIconName.Adjust,
                                tr("Boost colors", "عزّز الألوان", "增强色彩"),
                                tr("Saturation and contrast", "التشبّع والتباين", "饱和度和对比度"),
                            )
                        CraftStarterTemplate.SOFT_MONOCHROME ->
                            Triple(
                                HearthIconName.Contrast,
                                tr("Soft monochrome", "أحادي اللون ناعم", "柔和黑白"),
                                tr(
                                    "Black & white with light blur",
                                    "أسود وأبيض مع تمويه خفيف",
                                    "黑白与轻微模糊",
                                ),
                            )
                        CraftStarterTemplate.SQUARE_CROP ->
                            Triple(
                                HearthIconName.Crop,
                                tr("Square crop", "قصّ مربّع", "正方形裁剪"),
                                tr(
                                    "Center the image in a square",
                                    "وسّط الصورة في مربّع",
                                    "将照片居中裁成正方形",
                                ),
                            )
                        CraftStarterTemplate.X_HEADER ->
                            Triple(
                                HearthIconName.Resize,
                                tr("X / Twitter header", "غلاف إكس / تويتر", "X / Twitter 横幅"),
                                CraftPhotoFormat.X_HEADER.dimensions + " px · 3:1",
                            )
                        CraftStarterTemplate.WHATSAPP_STICKER_SIZE ->
                            Triple(
                                HearthIconName.Resize,
                                tr("WhatsApp sticker size", "مقاس ملصق واتساب", "WhatsApp 贴纸尺寸"),
                                CraftPhotoFormat.WHATSAPP_STICKER_SIZE.dimensions + " px · 1:1",
                            )
                        CraftStarterTemplate.CINEMATIC_CLIP ->
                            Triple(
                                HearthIconName.Contrast,
                                tr("Cinematic grade", "تلوين سينمائي", "电影调色"),
                                tr("Warm contrast, faded film and subtle grain", "تباين دافئ وفيلم كلاسيكي وتحبّب خفيف", "暖调对比、胶片褪色与微颗粒"),
                            )
                        CraftStarterTemplate.VIVID_CLIP ->
                            Triple(
                                HearthIconName.Adjust,
                                tr("Vivid pop", "ألوان حيوية", "鲜艳增强"),
                                tr("Rich saturation, punchy contrast and sharpening", "تشبّع غني وتباين واضح وحدة", "高饱和、强对比与锐化"),
                            )
                        CraftStarterTemplate.RETRO_FILM_CLIP ->
                            Triple(
                                HearthIconName.Filter,
                                tr("Retro film", "فيلم كلاسيكي", "复古胶片"),
                                tr("Washed vintage look, warm tint and film grain", "مظهر فيلم قديم دافئ مع تحبّب", "复古褪色、暖色温与胶片颗粒"),
                            )
                        CraftStarterTemplate.MONO_CLIP ->
                            Triple(
                                HearthIconName.Contrast,
                                tr("Black & white clip", "مقطع بالأبيض والأسود", "黑白片段"),
                                tr(
                                    "Set a grayscale look and range",
                                    "اضبط تأثير الرمادي ونطاقه",
                                    "设置黑白效果及范围",
                                ),
                            )
                        CraftStarterTemplate.BRIGHTEN_CLIP ->
                            Triple(
                                HearthIconName.Exposure,
                                tr("Brighten clip", "أضئ المقطع", "提亮片段"),
                                tr("Adjust brightness and range", "اضبط السطوع ونطاقه", "调整亮度及范围"),
                            )
                        CraftStarterTemplate.SOFTEN_CLIP ->
                            Triple(
                                HearthIconName.Filter,
                                tr("Soften clip", "نعّم المقطع", "柔化片段"),
                                tr("Adjust blur and range", "اضبط التمويه ونطاقه", "调整模糊及范围"),
                            )
                    }
                Surface(
                    onClick = { onUse(title, template.recipe) },
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth().hearthTag("workshop.starter.${template.id}"),
                    color = HearthColors.surface2,
                    shape = HearthShapes.field,
                ) {
                    Row(
                        Modifier.fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(36.dp)
                                .background(HearthColors.surface4, HearthShapes.pill),
                            contentAlignment = Alignment.Center,
                        ) {
                            HearthIcon(
                                icon,
                                null,
                                Modifier.size(19.dp),
                                if (enabled) HearthColors.ember else HearthColors.textTertiary,
                            )
                        }
                        Column(
                            Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                title,
                                style = HearthType.label,
                                color =
                                    if (enabled) HearthColors.textPrimary
                                    else HearthColors.textTertiary,
                            )
                            Text(
                                detail,
                                style = HearthType.caption,
                                color = HearthColors.textSecondary,
                            )
                        }
                        HearthIcon(
                            HearthIconName.Forward,
                            null,
                            Modifier.size(18.dp),
                            HearthColors.textSecondary,
                        )
                    }
                }
            }
    }
}

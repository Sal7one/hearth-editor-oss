package dev.hearth.feature.photo

import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.HearthIconName
import dev.hearth.editor.core.PhotoFilterKind

/** Tools describe existing destinations, never a command that can modify the document. */
internal sealed interface PhotoToolDestination {
    data class Page(val page: PhotoPage) : PhotoToolDestination

    data class Adjustment(val kind: PhotoFilterKind) : PhotoToolDestination

    data object Resize : PhotoToolDestination

    /** Opens Adjust's existing Black & white / None choices without changing either. */
    data object ColorFilter : PhotoToolDestination
}

internal enum class PhotoToolCategory {
    GEOMETRY,
    COLOR,
    FILTERS,
    LAYERS,
    UTILITIES;

    fun label(language: AppLanguage): String =
        when (this) {
            GEOMETRY -> toolText(language, "Geometry", "الشكل والحجم", "形状与尺寸")
            COLOR -> toolText(language, "Color", "الألوان", "色彩")
            FILTERS -> toolText(language, "Filters", "المرشحات", "滤镜")
            LAYERS -> toolText(language, "Layers", "الطبقات", "图层")
            UTILITIES -> toolText(language, "Utilities", "الأدوات المساعدة", "实用工具")
        }
}

internal data class PhotoToolText(val english: String, val arabic: String, val chinese: String) {
    fun inLanguage(language: AppLanguage): String = toolText(language, english, arabic, chinese)

    val searchText: String
        get() = "$english $arabic $chinese"
}

internal data class PhotoToolsEntry(
    val id: String,
    val category: PhotoToolCategory,
    val title: PhotoToolText,
    val detail: PhotoToolText,
    val icon: HearthIconName,
    val destination: PhotoToolDestination,
    val keywords: String = "",
    val requiresVideoRenderer: Boolean = false,
) {
    fun matches(query: String, language: AppLanguage): Boolean {
        val words = normalizeToolQuery(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val searchable =
            normalizeToolQuery(
                "${title.searchText} ${detail.searchText} ${category.label(language)} $keywords"
            )
        return words.all { it in searchable }
    }
}

/** This is deliberately finite: a tool appears only while its existing consumer is available. */
internal val PHOTO_TOOLS_CATALOG: List<PhotoToolsEntry> = buildList {
    val crop = PhotoToolDestination.Page(PhotoPage.CROP)
    add(
        PhotoToolsEntry(
            "crop",
            PhotoToolCategory.GEOMETRY,
            PhotoToolText("Crop, rotate & flip", "قص وتدوير وعكس", "裁剪、旋转与翻转"),
            PhotoToolText(
                "Frame, ratio, rotation and exact edges",
                "الإطار والنسبة والتدوير والحواف الدقيقة",
                "画框、比例、旋转与精确边缘",
            ),
            HearthIconName.Crop,
            crop,
            "trim half square portrait aspect rotate orientation flip mirror reflect قص نصف مربع تدوير اتجاه عكس مرآة انعكاس 裁切 一半 方形 比例 旋转 方向 翻转 镜像",
        )
    )
    add(
        PhotoToolsEntry(
            "resize",
            PhotoToolCategory.GEOMETRY,
            PhotoToolText("Resize", "تغيير الحجم", "调整尺寸"),
            PhotoToolText(
                "Set the saved photo's pixel dimensions",
                "حدد أبعاد الصورة المحفوظة بالبكسل",
                "设置保存照片的像素尺寸",
            ),
            HearthIconName.Resize,
            PhotoToolDestination.Resize,
            "resolution dimensions width height smaller size دقة عرض ارتفاع أصغر 分辨率 宽度 高度 缩小",
        )
    )
    addAdjustment(
        PhotoFilterKind.EXPOSURE,
        PhotoToolCategory.COLOR,
        PhotoToolText("Exposure", "التعريض", "曝光"),
        PhotoToolText(
            "Lighten or darken with an EV preview",
            "معاينة التفتيح أو التعتيم بوحدة EV",
            "以 EV 预览调亮或调暗",
        ),
        HearthIconName.Exposure,
        "brightness light dark سطوع إضاءة داكن 亮度 明亮 暗",
    )
    addAdjustment(
        PhotoFilterKind.CONTRAST,
        PhotoToolCategory.COLOR,
        PhotoToolText("Contrast", "التباين", "对比度"),
        PhotoToolText(
            "Adjust separation between light and dark",
            "اضبط الفرق بين الفاتح والداكن",
            "调整明暗之间的差异",
        ),
        HearthIconName.Contrast,
    )
    addAdjustment(
        PhotoFilterKind.HIGHLIGHTS,
        PhotoToolCategory.COLOR,
        PhotoToolText("Highlights", "الإضاءات", "高光"),
        PhotoToolText("Adjust bright areas", "اضبط المناطق المضيئة", "调整明亮区域"),
    )
    addAdjustment(
        PhotoFilterKind.SHADOWS,
        PhotoToolCategory.COLOR,
        PhotoToolText("Shadows", "الظلال", "阴影"),
        PhotoToolText("Adjust dark areas", "اضبط المناطق الداكنة", "调整暗部区域"),
    )
    addAdjustment(
        PhotoFilterKind.SATURATION,
        PhotoToolCategory.COLOR,
        PhotoToolText("Saturation", "التشبع", "饱和度"),
        PhotoToolText("Adjust color intensity", "اضبط شدة الألوان", "调整色彩强度"),
    )
    addAdjustment(
        PhotoFilterKind.HUE,
        PhotoToolCategory.COLOR,
        PhotoToolText("Hue", "تدرج اللون", "色相"),
        PhotoToolText(
            "Shift colors around the color wheel",
            "غيّر الألوان على عجلة الألوان",
            "沿色轮移动颜色",
        ),
    )
    add(
        PhotoToolsEntry(
            "black-and-white",
            PhotoToolCategory.FILTERS,
            PhotoToolText("Black & white / None", "أبيض وأسود / بلا مرشح", "黑白 / 无滤镜"),
            PhotoToolText(
                "Open the saved base-photo color choice",
                "افتح اختيار لون الصورة الأساسية",
                "打开底图已保存的色彩选项",
            ),
            HearthIconName.Filter,
            PhotoToolDestination.ColorFilter,
            "black white grayscale original color mono grey gray اسود رمادي أصلي 黑白 灰度 原始颜色",
        )
    )
    addAdjustment(
        PhotoFilterKind.SEPIA,
        PhotoToolCategory.FILTERS,
        PhotoToolText("Sepia", "سيبيا", "棕褐色"),
        PhotoToolText(
            "Preview a warm, old-photo tone",
            "عاين لونًا دافئًا يشبه الصور القديمة",
            "预览温暖的老照片色调",
        ),
        HearthIconName.Filter,
        "vintage brown warm قديم بني دافئ 复古 棕色 暖色",
    )
    addAdjustment(
        PhotoFilterKind.INVERT,
        PhotoToolCategory.FILTERS,
        PhotoToolText("Invert", "عكس الألوان", "反相"),
        PhotoToolText("Preview opposite colors", "عاين الألوان المعكوسة", "预览反色"),
        HearthIconName.Filter,
        "negative سالب 底片",
    )
    addAdjustment(
        PhotoFilterKind.BLUR,
        PhotoToolCategory.FILTERS,
        PhotoToolText("Blur", "تمويه", "模糊"),
        PhotoToolText("Soften image detail", "لطّف تفاصيل الصورة", "柔化图像细节"),
        HearthIconName.Filter,
        "soft soften تنعيم 柔化",
    )
    addAdjustment(
        PhotoFilterKind.SHARPEN,
        PhotoToolCategory.FILTERS,
        PhotoToolText("Sharpen", "زيادة الحدة", "锐化"),
        PhotoToolText("Bring out edges and detail", "أبرز الحواف والتفاصيل", "增强边缘与细节"),
        HearthIconName.Filter,
        "sharp detail حدة تفاصيل 清晰 细节",
    )
    add(
        PhotoToolsEntry(
            "layers",
            PhotoToolCategory.LAYERS,
            PhotoToolText("Layers", "الطبقات", "图层"),
            PhotoToolText(
                "Images, text, paint, masks and layer filters",
                "صور ونص ورسم وأقنعة ومرشحات الطبقات",
                "图片、文字、绘画、蒙版与图层滤镜",
            ),
            HearthIconName.Layers,
            PhotoToolDestination.Page(PhotoPage.LAYERS),
            "overlay opacity blend sticker stamp كتابة شفافية دمج ملصق 叠加 不透明度 混合 贴纸",
        )
    )
    add(
        PhotoToolsEntry(
            "compare",
            PhotoToolCategory.UTILITIES,
            PhotoToolText("Compare images", "مقارنة الصور", "对比图片"),
            PhotoToolText(
                "Side by side, overlay, rulers and calibrated units",
                "جنبًا إلى جنب وتراكب ومساطر ووحدات معايرة",
                "并排、叠加、标尺与校准单位",
            ),
            HearthIconName.Compare,
            PhotoToolDestination.Page(PhotoPage.COMPARE),
            "distance measure dp px cm inch مسافة قياس بكسل سم بوصة 测量 距离 厘米 英寸",
        )
    )
    add(
        PhotoToolsEntry(
            "export",
            PhotoToolCategory.UTILITIES,
            PhotoToolText("Export & share", "تصدير ومشاركة", "导出与分享"),
            PhotoToolText(
                "Format, size, quality and location metadata",
                "التنسيق والحجم والجودة وبيانات الموقع",
                "格式、尺寸、质量与位置元数据",
            ),
            HearthIconName.Export,
            PhotoToolDestination.Page(PhotoPage.EXPORT),
            "jpeg jpg png webp convert compress compression save remove location gps metadata تحويل ضغط حفظ إزالة موقع بيانات 压缩 转换 保存 移除 位置",
        )
    )
    add(
        PhotoToolsEntry(
            "use-in-video",
            PhotoToolCategory.UTILITIES,
            PhotoToolText("Use in video", "استخدام في فيديو", "用于视频"),
            PhotoToolText(
                "Review adding this photo to a video timeline",
                "راجع إضافة هذه الصورة إلى خط زمني للفيديو",
                "预览将此照片加入视频时间线",
            ),
            HearthIconName.Video,
            PhotoToolDestination.Page(PhotoPage.USE_IN_VIDEO),
            "still slideshow timeline صورة ثابتة عرض شرائح 静态图片 幻灯片 时间线",
            requiresVideoRenderer = true,
        )
    )
}

internal fun photoToolsMatching(
    query: String,
    language: AppLanguage,
    videoInsertAvailable: Boolean,
    category: PhotoToolCategory? = null,
): List<PhotoToolsEntry> = PHOTO_TOOLS_CATALOG.filter {
    (!it.requiresVideoRenderer || videoInsertAvailable) &&
        (category == null || it.category == category) &&
        it.matches(query, language)
}

/** Recheck the current guards at selection time, including a callback from an older sheet frame. */
internal fun photoToolSelection(
    id: String,
    busy: Boolean,
    draftDirty: Boolean,
    videoInsertAvailable: Boolean,
): PhotoToolDestination? {
    if (busy || draftDirty) return null
    val entry = PHOTO_TOOLS_CATALOG.firstOrNull { it.id == id } ?: return null
    return entry.destination.takeIf { !entry.requiresVideoRenderer || videoInsertAvailable }
}

private fun MutableList<PhotoToolsEntry>.addAdjustment(
    kind: PhotoFilterKind,
    category: PhotoToolCategory,
    title: PhotoToolText,
    detail: PhotoToolText,
    icon: HearthIconName = HearthIconName.Adjust,
    keywords: String = "",
) {
    require(kind in BASE_ADJUST_KINDS)
    add(
        PhotoToolsEntry(
            kind.name.lowercase(),
            category,
            title,
            detail,
            icon,
            PhotoToolDestination.Adjustment(kind),
            keywords,
        )
    )
}

private fun toolText(
    language: AppLanguage,
    english: String,
    arabic: String,
    chinese: String,
): String =
    when (language) {
        AppLanguage.EN -> english
        AppLanguage.AR -> arabic
        AppLanguage.ZH -> chinese
    }

private fun normalizeToolQuery(value: String): String =
    value
        .lowercase()
        .mapNotNull {
            when {
                it in '\u064b'..'\u065f' || it == '\u0670' || it == '\u0640' -> null
                it in "أإآ" -> 'ا'
                it == 'ى' -> 'ي'
                it.isLetterOrDigit() -> it
                else -> ' '
            }
        }
        .joinToString("")
        .split(Regex("\\s+"))
        .joinToString(" ")
        .trim()

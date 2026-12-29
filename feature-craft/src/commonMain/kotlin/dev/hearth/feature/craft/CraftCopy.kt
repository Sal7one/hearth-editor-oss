package dev.hearth.feature.craft

import dev.hearth.core.model.AppLanguage

internal fun CraftWorkspaceState.text(en: String, ar: String, zh: String): String =
    when (language) {
        AppLanguage.AR -> ar
        AppLanguage.ZH -> zh
        else -> en
    }

internal fun CraftWorkspaceState.panelName(panel: CraftPanel): String =
    when (panel) {
        CraftPanel.ADJUST -> text("Adjust", "ضبط", "调整")
        CraftPanel.CROP -> text("Crop & geometry", "القص والهندسة", "裁剪与几何")
        CraftPanel.PAINT -> text("Paint", "رسم", "画笔")
        CraftPanel.SELECT -> text("Select", "تحديد", "选区")
        CraftPanel.LAYERS -> text("Layers", "الطبقات", "图层")
        CraftPanel.TIMELINE -> text("Timeline", "الخط الزمني", "时间线")
        CraftPanel.AUDIO -> text("Audio", "الصوت", "音频")
        CraftPanel.TEXT -> text("Text & captions", "النص والترجمة", "文字与字幕")
        CraftPanel.TOOLS -> text("All tools", "كل الأدوات", "所有工具")
        CraftPanel.EXPORT -> text("Export", "تصدير", "导出")
    }

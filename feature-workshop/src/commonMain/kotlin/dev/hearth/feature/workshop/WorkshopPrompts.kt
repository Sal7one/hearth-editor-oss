package dev.hearth.feature.workshop

import dev.hearth.core.model.AppLanguage

internal data class WorkshopPrompt(val id: String, val label: String, val text: String)

/**
 * Only suggest clip operations advertised by the current selection. The offline parser
 * accepts English, so keep the control localized while showing the exact draft to send.
 */
internal fun WorkshopEditorUi.projectPrompts(cloudTools: Boolean): List<WorkshopPrompt> = buildList {
    if (!nativeReady) return@buildList
    fun label(en: String, ar: String, zh: String) = language.workshopText(en, ar, zh)
    val promptLanguage = if (cloudTools) language else AppLanguage.EN
    fun prompt(en: String, ar: String, zh: String) = promptLanguage.workshopText(en, ar, zh)
    if (photo) {
        if (cloudTools) add(WorkshopPrompt(
            "enhance", label("Enhance & export", "تحسين وتصدير", "增强并导出"),
            prompt(
                "Brighten the shadows, then prepare a PNG export.",
                "افتح الظلال، ثم جهّز التصدير بصيغة PNG.",
                "提亮阴影，然后准备导出 PNG。",
            ),
        ))
        add(WorkshopPrompt(
            "export", label("Export PNG", "تصدير PNG", "导出 PNG"),
            prompt("Export as PNG", "صدّر بصيغة PNG", "导出为 PNG"),
        ))
        return@buildList
    }
    if (canRamp) add(WorkshopPrompt(
        "ramp", label("Ramp & play", "تسريع وتشغيل", "变速并播放"),
        prompt(
            "Speed up gradually and play from start",
            "زِد السرعة تدريجيًا ثم شغّل من البداية",
            "平滑加速，然后从头播放",
        ),
    ))
    if (effectCount > 1) add(WorkshopPrompt(
        "reorder", label("Reorder effects", "ترتيب التأثيرات", "调整效果顺序"),
        prompt("Move effect 2 to 1", "انقل التأثير الثاني إلى الموضع الأول", "将第 2 个效果移至第 1 位"),
    ))
    if (cloudTools) add(WorkshopPrompt(
        "grade", label("Grade & export", "تلوين وتصدير", "调色并导出"),
        prompt(
            "Give this clip a warm film look and prepare a 1080p export.",
            "أضف طابع فيلم دافئ للمقطع وجهّز التصدير بدقة 1080p.",
            "为这段视频添加暖色胶片风格，并准备导出为 1080p。",
        ),
    ))
    add(WorkshopPrompt(
        "playback", label("Play from start", "تشغيل من البداية", "从头播放"),
        prompt("Play from start", "شغّل من البداية", "从头播放"),
    ))
    add(WorkshopPrompt(
        "export", label("Export MP4", "تصدير MP4", "导出 MP4"),
        prompt("Export as MP4", "صدّر بصيغة MP4", "导出为 MP4"),
    ))
}

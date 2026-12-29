package dev.hearth.feature.workflows

import dev.hearth.core.model.AppLanguage

internal data class AgenticPromptExample(val id: String, val label: String, val request: String)

/** A starter fills the draft. Only Send can open the project and dispatch the message. */
internal fun agenticPromptExamples(
    photo: Boolean,
    language: AppLanguage,
    cloud: Boolean,
): List<AgenticPromptExample> {
    fun label(en: String, ar: String, zh: String) = agenticText(language, en, ar, zh)
    // Keep offline examples within the English grammar even if the interface is localized.
    fun request(en: String, ar: String, zh: String) = if (cloud) label(en, ar, zh) else en
    return if (photo) listOf(
        AgenticPromptExample(
            "mono", label("B&W + JPEG", "أبيض وأسود وJPEG", "黑白 + JPEG"),
            request(
                "Apply black and white, then export as JPEG",
                "حوّل الصورة إلى الأبيض والأسود وصدّرها بصيغة JPEG",
                "将照片转为黑白并导出为 JPEG",
            ),
        ),
        AgenticPromptExample(
            "png", label("Export PNG", "تصدير PNG", "导出 PNG"),
            request("Export as PNG", "صدّر الصورة بصيغة PNG", "导出为 PNG"),
        ),
        AgenticPromptExample(
            "jpeg", label("Export JPEG", "تصدير JPEG", "导出 JPEG"),
            request("Export as JPEG", "صدّر الصورة بصيغة JPEG", "导出为 JPEG"),
        ),
    ) else listOf(
        AgenticPromptExample(
            "ramp", label("Ramp + play", "تدرّج وتشغيل", "变速并播放"),
            request(
                "Add a continuous slow-to-fast speed ramp at 75% strength and play it",
                "زد سرعة المقطع تدريجيًا من البطيء إلى السريع بشدة 75٪ ثم شغّله",
                "添加强度为 75% 的由慢到快连续变速，然后播放",
            ),
        ),
        AgenticPromptExample(
            "order", label("Reorder effects", "ترتيب التأثيرات", "调整效果顺序"),
            request(
                "Move effect 2 to position 1",
                "انقل التأثير الثاني إلى أول القائمة",
                "把第 2 个效果移到第 1 位",
            ),
        ),
        AgenticPromptExample(
            "play", label("Play", "تشغيل", "播放"),
            request("Play from the start", "شغّل الفيديو من البداية", "从头播放"),
        ),
        AgenticPromptExample(
            "neon", label("Neon + 720p", "نيون و720p", "霓虹 + 720p"),
            request(
                "Apply Neon glitch and export at 720p",
                "طبّق تأثير Neon glitch وصدّر الفيديو بدقة 720p",
                "应用 Neon glitch 效果并以 720p 导出",
            ),
        ),
        AgenticPromptExample(
            "export", label("Export 1080p", "تصدير 1080p", "导出 1080p"),
            request("Export in 1080p", "صدّر الفيديو بدقة 1080p", "以 1080p 导出"),
        ),
    )
}

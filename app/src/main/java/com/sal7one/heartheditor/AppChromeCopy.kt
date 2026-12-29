package com.sal7one.heartheditor

import dev.hearth.core.model.AppLanguage

/** App-owned chrome copy. Provider and native error text is displayed verbatim elsewhere. */
internal class AppChromeCopy(private val language: AppLanguage) {
    private fun label(en: String, ar: String, zh: String) =
        when (language) {
            AppLanguage.EN -> en
            AppLanguage.AR -> ar
            AppLanguage.ZH -> zh
        }

    val openingLibrary
        get() = label("Opening your library…", "جارٍ فتح مكتبتك…", "正在打开媒体库…")

    val projectRecovery
        get() = label("Project recovery", "استعادة المشروع", "项目恢复")

    val projectUnavailable
        get() = label("Project unavailable", "المشروع غير متاح", "项目不可用")

    val discardTitle
        get() =
            label("Discard unsaved changes?", "هل تريد تجاهل التغييرات غير المحفوظة؟", "放弃未保存的更改？")

    val discardDetail
        get() =
            label(
                "Your saved project is safe. Changes in the open tool have not been applied.",
                "مشروعك المحفوظ آمن. لم تُطبَّق تغييرات الأداة المفتوحة.",
                "已保存的项目安全。当前工具中的更改尚未应用。",
            )

    val discard
        get() = label("Discard", "تجاهل", "放弃")

    val keepEditing
        get() = label("Keep editing", "متابعة التحرير", "继续编辑")

    val shareUnavailable
        get() = label("Cannot open the share sheet", "تعذّر فتح قائمة المشاركة", "无法打开分享界面")
}

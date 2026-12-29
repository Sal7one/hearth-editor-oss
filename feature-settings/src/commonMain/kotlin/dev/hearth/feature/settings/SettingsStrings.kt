package dev.hearth.feature.settings

import dev.hearth.core.model.AppLanguage

internal class SettingsStrings(language: AppLanguage) {
    private val lang = language

    private fun text(en: String, ar: String, zh: String) =
        when (lang) {
            AppLanguage.EN -> en
            AppLanguage.AR -> ar
            AppLanguage.ZH -> zh
        }

    val title = text("Settings", "الإعدادات", "设置")
    val back = text("Back", "رجوع", "返回")
    val language = text("Language", "اللغة", "语言")
    val accessibility = text("Accessibility", "إمكانية الوصول", "无障碍")
    val reduceMotion = text("Reduce motion", "تقليل الحركة", "减少动态效果")
    val motionHint =
        text(
            "Use quieter transitions throughout Hearth. System motion preferences also apply.",
            "استخدم انتقالات أكثر هدوءًا في Hearth. تُراعى أيضًا تفضيلات الحركة في النظام.",
            "在 Hearth 中使用更平缓的过渡。同时遵循系统的动态效果设置。",
        )
    val editing = text("Editing", "التحرير", "编辑")
    val showGrid = text("Show canvas grid", "إظهار شبكة اللوحة", "显示画布网格")
    val snap = text("Snap to guides", "المحاذاة إلى الأدلة", "吸附到参考线")
    val saveHint =
        text(
            "Apply an edit to save it. Unapplied changes remain drafts. Your originals stay unchanged.",
            "طبّق التعديل لحفظه. تبقى التغييرات غير المطبقة مسودات. تظل ملفاتك الأصلية دون تغيير.",
            "应用修改后才会保存。尚未应用的修改仍为草稿。原始文件保持不变。",
        )
    val studio = text("Your studio", "مساحتك الإبداعية", "你的创作空间")
    val templates = text("Templates", "القوالب", "模板")
    val workflows = text("Workflows", "سير العمل", "工作流")
    val automation = text("Automation review", "مراجعة الأتمتة", "自动化审核")
    val aiModels = text("AI models", "نماذج الذكاء الاصطناعي", "AI 模型")
    val aiModelsHint = text("Set up local decisions for the editors", "إعداد نماذج القرار المحلية للمحررات", "为编辑器设置本地决策模型")
    val engineBench = text("Engine bench", "اختبار المحركات", "引擎测试台")
    val engineBenchHint = text("Run every Rust engine command on this phone", "شغّل كل أوامر محركات Rust على هذا الهاتف", "在本机运行每个 Rust 引擎命令")
    val templateHint = text("Manage saved canvas plans", "إدارة خطط اللوحة المحفوظة", "管理已保存的画布计划")
    val workflowHint =
        text(
            "Build reusable editing plans",
            "إنشاء خطط تحرير قابلة لإعادة الاستخدام",
            "创建可重复使用的编辑计划",
        )
    val automationHint =
        text(
            "Review proposals before applying changes",
            "مراجعة المقترحات قبل تطبيق التغييرات",
            "应用修改前审核建议",
        )
    val advanced = text("Advanced & diagnostics", "متقدم وتشخيص", "高级与诊断")
    val studioHint =
        text(
            "Save reusable plans and manage local or cloud AI models.",
            "احفظ خططًا قابلة لإعادة الاستخدام وأدِر نماذج الذكاء الاصطناعي.",
            "保存可重复使用的计划并管理本地或云端 AI 模型。",
        )
}

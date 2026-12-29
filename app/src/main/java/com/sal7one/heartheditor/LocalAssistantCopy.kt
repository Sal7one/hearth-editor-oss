package com.sal7one.heartheditor

import dev.hearth.core.model.AppLanguage

internal class LocalAssistantCopy(private val language: AppLanguage) {
    private fun pick(en: String, ar: String, zh: String) =
        when (language) {
            AppLanguage.AR -> ar
            AppLanguage.ZH -> zh
            else -> en
        }

    val title = pick("Local editing assistant", "مساعد التحرير المحلي", "本地编辑助手")
    val close = pick("Close", "إغلاق", "关闭")
    val instruction = pick("What should change?", "ما التغيير المطلوب؟", "需要怎样修改？")
    val preview = pick("Preview selected edit", "معاينة التعديل المحدد", "预览所选编辑")
    val apply = pick("Apply reviewed edit", "تطبيق التعديل بعد المراجعة", "应用已审核编辑")
    val cancel = pick("Cancel operation", "إلغاء العملية", "取消操作")
    val quick = pick("Use quick command", "استخدام أمر سريع", "使用快捷指令")
    val rank = pick("Suggest with local model", "اقتراح بالنموذج المحلي", "使用本地模型建议")
    val half = pick("Which half should stay?", "أي نصف تريد الاحتفاظ به؟", "保留哪一半？")
    val choose = pick("Available edit", "تعديل متاح", "可用编辑")
    val clip = pick("Target clip", "المقطع المستهدف", "目标片段")
    val includeImage =
        pick(
            "Include this photo in local inference",
            "استخدام الصورة في الاستدلال المحلي",
            "将照片用于本地推理",
        )
    val download =
        pick(
            "Download verified model · 388 MB",
            "تنزيل النموذج الموثق · ٣٨٨ م.ب",
            "下载已验证模型 · 388 MB",
        )
    val importModel = pick("Install model file", "تثبيت ملف النموذج", "安装模型文件")
    val reviewNotice =
        pick(
            "Review the pixels and geometry. A model suggestion can be wrong. Nothing saves until Apply.",
            "راجع الصورة والأبعاد. قد يخطئ النموذج. لا يتم الحفظ قبل التطبيق.",
            "请核对像素和几何位置。模型可能出错。点击应用前不会保存。",
        )
    val blockedDraft =
        pick(
            "Apply or reset the current tool draft before opening the assistant.",
            "طبّق أو أعد ضبط مسودة الأداة قبل فتح المساعد.",
            "打开助手前，请应用或重置当前工具草稿。",
        )
    val experimental =
        pick(
            "EmbeddingGemma 2 compares your request with the available edits. You can include a photo. A closer match can still be wrong, so check the preview.",
            "يقارن EmbeddingGemma 2 طلبك بالتعديلات المتاحة. يمكنك تضمين صورة. راجع المعاينة فقد يخطئ النموذج حتى مع ارتفاع التشابه.",
            "EmbeddingGemma 2 会将请求与可用编辑进行比较。可附上照片。匹配度高仍可能有误，请检查预览。",
        )

    fun capability(backend: CraftAssistantBackend) =
        when (backend) {
            CraftAssistantBackend.D3_EDGE ->
                pick(
                    "Ranks edits and can plan several steps using available tools.",
                    "يرتّب التعديلات ويمكنه اقتراح عدة خطوات باستخدام الأدوات المتاحة.",
                    "可对编辑排序，并使用可用工具规划多个步骤。",
                )
            CraftAssistantBackend.EMBEDDING_GEMMA ->
                pick(
                    "Matches your request and optional preview to an available edit.",
                    "يطابق طلبك والمعاينة الاختيارية مع أحد التعديلات المتاحة.",
                    "根据请求和可选预览匹配一项可用编辑。",
                )
        }

    fun incompatible(backend: CraftAssistantBackend) =
        when (backend) {
            CraftAssistantBackend.D3_EDGE ->
                pick(
                    "D3 Edge requires a compatible ARM64 device and a build with D3 enabled.",
                    "يحتاج D3 Edge إلى جهاز ARM64 متوافق وإصدار يدعم D3.",
                    "D3 Edge 需要兼容的 ARM64 设备和启用了 D3 的应用版本。",
                )
            CraftAssistantBackend.EMBEDDING_GEMMA ->
                pick(
                    "This processor cannot run EmbeddingGemma 2. Try D3 Edge or another device.",
                    "لا يدعم هذا المعالج EmbeddingGemma 2. جرّب D3 Edge أو جهازًا آخر.",
                    "此处理器无法运行 EmbeddingGemma 2。请尝试 D3 Edge 或其他设备。",
                )
        }
    val quickHelp =
        pick(
            "Try “make this photo black and white and crop half of it.” Choose the half to keep. This shortcut works without a model.",
            "تستخدم الأوامر السريعة كلمات إنجليزية محدودة وقواعد لا ذكاءً اصطناعيًا: حوّل الصورة للأبيض والأسود واقصص نصفها، ثم حدد النصف. استخدم النموذج أو قائمة التعديلات للطلبات الأخرى.",
            "快捷指令使用规则而非 AI：“make this photo black and white and crop half of it”。请选择保留部分。其他请求可使用模型或编辑列表。",
        )
    val unsupported =
        pick(
            "No supported quick command matched. Select an edit or ask the local model.",
            "لم يطابق الطلب أمرًا سريعًا مدعومًا. اختر تعديلًا أو استخدم النموذج المحلي.",
            "未匹配支持的快捷指令。请选择编辑或使用本地模型。",
        )
    val stale =
        pick(
            "The project changed. Close and review its current version.",
            "تغيّر المشروع. أغلق النافذة وراجع الإصدار الحالي.",
            "项目已更改。请关闭后重新审核当前版本。",
        )
}

/** Installed files are verified by the runtime before the first request. */
internal fun AiModelSetupState.preferredLocalModel(
    supported: (CraftAssistantBackend) -> Boolean,
): CraftAssistantBackend? {
    fun eligible(backend: CraftAssistantBackend) =
        status(backend) != CraftAssistantModelStatus.MISSING && supported(backend)
    return preferred?.takeIf(::eligible)
        ?: CraftAssistantBackend.D3_EDGE.takeIf(::eligible)
        ?: CraftAssistantBackend.EMBEDDING_GEMMA.takeIf(::eligible)
}

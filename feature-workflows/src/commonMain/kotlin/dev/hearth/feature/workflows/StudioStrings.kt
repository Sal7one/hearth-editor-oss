package dev.hearth.feature.workflows

import dev.hearth.core.model.AnalysisKind
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.MediaProjectKind
import dev.hearth.core.model.ProposalStatus

/** User-authored names, rationale and model identifiers remain unchanged. */
internal class StudioStrings(private val language: AppLanguage) {
    private fun text(en: String, ar: String, zh: String): String =
        when (language) {
            AppLanguage.EN -> en
            AppLanguage.AR -> ar
            AppLanguage.ZH -> zh
        }

    val back = text("Back", "رجوع", "返回")
    val templates = text("Templates", "القوالب", "模板")
    val templateHeading = text("Start with your own canvas", "ابدأ بمقاسك المفضل", "从自己的画布开始")
    val templateDescription =
        text(
            "Save canvas sizes. After review, a photo template can crop a saved photo to its shape. Its exact pixel size and steps are not applied.",
            "احفظ مقاسات اللوحة. بعد المراجعة، يمكن لقالب الصور قص صورة محفوظة إلى شكله. لا يُطبَّق مقاسه الدقيق بالبكسل ولا خطواته.",
            "保存画布尺寸。检查后，照片模板可以将已保存的照片裁剪为其形状，但不会应用精确像素尺寸或模板步骤。",
        )
    val noTemplates = text("No saved templates", "لا توجد قوالب محفوظة", "还没有保存的模板")
    val templateEmpty =
        text("Create a canvas preset below.", "أنشئ مقاسًا مسبقًا أدناه.", "在下方创建画布预设。")
    val newTemplate = text("New template", "قالب جديد", "新建模板")
    val name = text("Name", "الاسم", "名称")
    val width = text("Width · px", "العرض · بكسل", "宽度 · 像素")
    val height = text("Height · px", "الارتفاع · بكسل", "高度 · 像素")
    val dimensionsHint =
        text(
            "Each dimension must be between 1 and 32,768 pixels.",
            "يجب أن يكون كل بُعد بين 1 و32,768 بكسل.",
            "每个尺寸必须介于 1 和 32,768 像素之间。",
        )
    val invalidDimension =
        text(
            "Enter a whole number from 1 to 32,768.",
            "أدخل عددًا صحيحًا من 1 إلى 32,768.",
            "请输入 1 到 32,768 之间的整数。",
        )
    val nameTooLong =
        text(
            "Use no more than 1,024 characters.",
            "استخدم 1,024 حرفًا كحد أقصى.",
            "名称不能超过 1,024 个字符。",
        )
    val saveTemplate = text("Save template", "حفظ القالب", "保存模板")
    val clearForm = text("Clear form", "مسح النموذج", "清空表单")
    val originalSize = text("Original size", "المقاس الأصلي", "原始尺寸")
    val templateStoredOnly =
        text(
            "Saved canvas preset · applying it to a video is not available yet",
            "مقاس محفوظ · تطبيقه على فيديو غير متاح بعد",
            "画布预设已保存 · 暂不支持应用到视频",
        )
    val workflows = text("Workflows", "سير العمل", "工作流")
    val workflowHeading = text("Keep your process ready", "احفظ خطواتك لوقت الحاجة", "保存常用步骤")
    val workflowDescription =
        text(
            "Save a reusable plan and review each step. Running workflows is not available yet.",
            "احفظ خطة قابلة لإعادة الاستخدام وراجع كل خطوة. تشغيل سير العمل غير متاح بعد.",
            "保存可重复使用的计划，并检查每一步。目前还不能运行工作流。",
        )
    val noWorkflows = text("No saved workflows", "لا يوجد سير عمل محفوظ", "还没有保存的工作流")
    val workflowEmpty =
        text(
            "Choose a starting plan below and give it a name.",
            "اختر خطة أولية أدناه وسمّها.",
            "在下方选择起始计划并为其命名。",
        )
    val newWorkflow = text("New workflow", "سير عمل جديد", "新建工作流")
    val workflowName = text("Workflow name", "اسم سير العمل", "工作流名称")
    val startingPlan = text("Starting plan", "الخطة الأولية", "起始计划")
    val planOnly =
        text(
            "Saving this plan does not edit or export a project.",
            "حفظ هذه الخطة لا يعدّل مشروعًا ولا يصدّره.",
            "保存计划不会编辑或导出项目。",
        )
    val saveWorkflow = text("Save workflow", "حفظ سير العمل", "保存工作流")
    val savedPlan = text("Saved plan", "خطة محفوظة", "已保存的计划")
    val viewPlan = text("Inspect plan", "عرض الخطة", "查看计划")
    val planDetail =
        text(
            "This is a saved sequence of steps. Inspect its inputs and required features before using it in a future workflow runner.",
            "هذه سلسلة خطوات محفوظة. راجع المدخلات والميزات المطلوبة قبل استخدامها لاحقًا في مشغّل سير العمل.",
            "这是一组已保存的步骤。未来使用工作流执行器前，请检查输入和所需功能。",
        )
    val missingWorkflow = text("Workflow unavailable", "سير العمل غير متاح", "工作流不可用")
    val missingWorkflowDetail =
        text(
            "This saved plan was removed or its link is no longer valid. Your media projects have not changed.",
            "حُذفت هذه الخطة المحفوظة أو لم يعد رابطها صالحًا. لم تتغير مشاريع الوسائط.",
            "此计划已被删除，或其链接已失效。媒体项目没有变化。",
        )
    val backToWorkflows = text("Browse workflows", "تصفح سير العمل", "浏览工作流")
    val automation = text("Automation review", "مراجعة الأتمتة", "自动化审核")
    val reviewHeading = text("You decide what changes", "أنت تقرر ما يتغير", "由你决定如何修改")
    val reviewDescription =
        text(
            "Review each suggestion before approving it. Approval saves your decision; it does not run the plan or change your project.",
            "راجع كل اقتراح قبل الموافقة عليه. الموافقة تحفظ قرارك؛ ولا تشغّل الخطة أو تغيّر مشروعك.",
            "批准前请逐项检查建议。批准只会保存决定，不会运行计划或修改项目。",
        )
    val noProposals = text("No proposed edits", "لا توجد تعديلات مقترحة", "还没有修改建议")
    val proposalEmpty =
        text(
            "Suggestions will appear here when an available service creates a plan for your project.",
            "ستظهر الاقتراحات هنا عندما تنشئ خدمة متاحة خطة لمشروعك.",
            "可用服务为项目生成计划后，建议会显示在这里。",
        )
    val reject = text("Reject", "رفض", "拒绝")
    val approve = text("Approve plan", "الموافقة على الخطة", "批准计划")
    val reviewDecisionTitle = text("Record this review?", "تسجيل هذه المراجعة؟", "记录此审核决定？")
    val reviewDecisionDetail =
        text(
            "This records your decision for the saved proposal. It will not run the workflow or change project media.",
            "يسجّل هذا قرارك بشأن الاقتراح المحفوظ. لن يشغّل سير العمل أو يغيّر وسائط المشروع.",
            "这只会记录您对已保存建议的决定，不会运行工作流或更改项目媒体。",
        )
    val recordApproval = text("Record approval", "تسجيل الموافقة", "记录批准")
    val recordRejection = text("Record rejection", "تسجيل الرفض", "记录拒绝")
    val cancel = text("Keep", "إبقاء", "保留")
    val delete = text("Delete", "حذف", "删除")
    val deleteTitle = text("Delete saved item?", "حذف العنصر المحفوظ؟", "删除已保存的项目？")
    val deleteMessage =
        text(
            "This removes the saved template or plan. Your media and editing projects stay unchanged.",
            "سيُحذف القالب أو الخطة المحفوظة. لن تتغير ملفات الوسائط أو مشاريع التحرير.",
            "这只会删除已保存的模板或计划，不会更改媒体文件和编辑项目。",
        )
    val resize = text("Resize photo", "تغيير مقاس الصورة", "调整照片尺寸")
    val crop = text("Crop photo", "قص الصورة", "裁剪照片")
    val newerHistory =
        text(
            "Editing history saved by a newer Hearth version",
            "سجل تعديل حفظه إصدار أحدث من Hearth",
            "由更新版本 Hearth 保存的编辑历史",
        )
    val templatePhotoCaption =
        text(
            "Crops a photo to this shape after you review it · no resize",
            "يقص صورة إلى هذا الشكل بعد مراجعتك · دون تغيير المقاس",
            "检查后将照片裁剪为此形状 · 不调整尺寸",
        )
    val applyToPhoto = text("Apply to a photo…", "تطبيق على صورة…", "应用到照片…")
    val chooseTemplatePhoto = text("Choose a photo", "اختر صورة", "选择照片")
    val noTemplatePhotos =
        text(
            "Import a photo first. Templates apply to saved photo projects.",
            "استورد صورة أولًا. تُطبَّق القوالب على مشاريع الصور المحفوظة.",
            "请先导入照片。模板只能应用到已保存的照片项目。",
        )
    val close = text("Close", "إغلاق", "关闭")
    val reviewTemplateTitle = text("Review template change", "مراجعة تغيير القالب", "检查模板更改")
    val templateApplyUnavailable =
        text(
            "Applying templates is not available here.",
            "تطبيق القوالب غير متاح هنا.",
            "此处无法应用模板。",
        )
    val preparingTemplatePreview = text("Preparing preview…", "جارٍ تجهيز المعاينة…", "正在准备预览…")
    val applyTemplate = text("Apply", "تطبيق", "应用")
    val reviewAgain = text("Review again", "راجِع مرة أخرى", "重新检查")
    val currentPhoto = text("Now", "الآن", "当前")
    val afterTemplate = text("After", "بعد التطبيق", "应用后")
    val undoRemovesTemplate =
        text(
            "This adds one crop to the photo's history. Undo in the photo editor removes it.",
            "يضيف هذا قصًّا واحدًا إلى سجل الصورة. التراجع في محرر الصور يزيله.",
            "这会在照片历史中添加一次裁剪。在照片编辑器中撤销即可移除。",
        )
    val trim = text("Trim video", "قص الفيديو", "裁剪视频")
    val exportSettings = text("Saved export settings", "إعدادات التصدير المحفوظة", "已保存的导出设置")
    val chooseModel =
        text("Choose a compatible model later", "اختر نموذجًا متوافقًا لاحقًا", "稍后选择兼容的模型")
    val requiredFeatures = text("Required features", "الميزات المطلوبة", "所需功能")
    val project = text("Project", "المشروع", "项目")
    val revision = text("Based on revision", "استنادًا إلى المراجعة", "基于修订版本")
    val rationale = text("Why this plan", "سبب هذه الخطة", "计划理由")

    fun kind(value: MediaProjectKind): String =
        when (value) {
            MediaProjectKind.PHOTO -> text("Photo", "صورة", "照片")
            MediaProjectKind.VIDEO -> text("Video", "فيديو", "视频")
        }

    fun status(value: ProposalStatus): String =
        when (value) {
            ProposalStatus.PROPOSED -> text("Awaiting review", "بانتظار المراجعة", "待审核")
            ProposalStatus.ACCEPTED ->
                text("Approved · not executed", "تمت الموافقة · لم تُنفّذ", "已批准 · 未执行")
            ProposalStatus.REJECTED -> text("Rejected", "مرفوضة", "已拒绝")
            ProposalStatus.STALE ->
                text(
                    "Project changed · new review needed",
                    "تغيّر المشروع · تلزم مراجعة جديدة",
                    "项目已更改 · 需要重新审核",
                )
        }

    fun analysis(value: AnalysisKind): String =
        when (value) {
            AnalysisKind.CAPTIONS -> text("Suggest captions", "اقتراح ترجمة مكتوبة", "建议字幕")
            AnalysisKind.SHOT_BOUNDARIES ->
                text("Find shot boundaries", "تحديد حدود اللقطات", "查找镜头边界")
            AnalysisKind.TYPED_DECISIONS ->
                text("Suggest an edit plan", "اقتراح خطة تحرير", "建议编辑计划")
        }

    fun export(format: String) = text("Export $format", "تصدير $format", "导出 $format")

    fun seconds(range: String) = text("$range seconds", "$range ثانية", "$range 秒")

    fun deleteLabel(title: String) = text("Delete $title", "حذف $title", "删除 $title")

    fun templateOnPhoto(template: String, photo: String): String {
        val name = isolateStudioValue(template)
        val target = isolateStudioValue(photo)
        return text(
            "Template $name on $target",
            "القالب $name على $target",
            "将模板 $name 应用于 $target",
        )
    }

    fun cropSummary(
        aspectWidth: Int,
        aspectHeight: Int,
        fromWidth: Int,
        fromHeight: Int,
        toWidth: Int,
        toHeight: Int,
    ): String {
        val aspect = isolateStudioValue("$aspectWidth:$aspectHeight")
        val from = isolateStudioValue("$fromWidth × $fromHeight")
        val to = isolateStudioValue("$toWidth × $toHeight")
        return text(
            "Centre crop to $aspect: $from px becomes $to px.",
            "قص من المنتصف إلى نسبة $aspect: تصبح $from بكسل $to بكسل.",
            "居中裁剪为 $aspect：$from 像素变为 $to 像素。",
        )
    }

    fun noResize(width: Int, height: Int): String {
        val size = isolateStudioValue("$width × $height")
        return text(
            "Only the shape is applied. The template's $size px size is not used.",
            "يُطبَّق الشكل فقط. لا يُستخدم مقاس القالب $size بكسل.",
            "仅应用形状，不使用模板的 $size 像素尺寸。",
        )
    }

    fun basedOnRevision(revision: Long): String {
        val value = isolateStudioValue(revision.toString())
        return text(
            "Based on saved revision $value",
            "استنادًا إلى المراجعة المحفوظة $value",
            "基于已保存的修订 $value",
        )
    }

    fun blocked(reason: dev.hearth.core.automation.TemplateBlock): String =
        when (reason) {
            dev.hearth.core.automation.TemplateBlock.NotPhotoTemplate ->
                text(
                    "Only photo templates can be applied.",
                    "يمكن تطبيق قوالب الصور فقط.",
                    "只能应用照片模板。",
                )
            dev.hearth.core.automation.TemplateBlock.NotPhotoProject ->
                text("Choose a photo project.", "اختر مشروع صورة.", "请选择照片项目。")
            dev.hearth.core.automation.TemplateBlock.NoCanvas ->
                text(
                    "This template has no canvas shape to apply.",
                    "لا يحتوي هذا القالب على شكل لوحة لتطبيقه.",
                    "此模板没有可应用的画布形状。",
                )
            is dev.hearth.core.automation.TemplateBlock.MissingCapabilities -> {
                val missing = reason.missing.sorted().joinToString { capability(it) }
                text(
                    "This template needs features that are not available: $missing",
                    "يحتاج هذا القالب إلى ميزات غير متاحة: $missing",
                    "此模板需要尚不可用的功能：$missing",
                )
            }
            dev.hearth.core.automation.TemplateBlock.AlreadyMatches ->
                text(
                    "This photo already has the template's shape, so nothing would change.",
                    "هذه الصورة لها شكل القالب بالفعل، فلن يتغير شيء.",
                    "这张照片已经是模板的形状，不会有任何更改。",
                )
            is dev.hearth.core.automation.TemplateBlock.StaleRevision -> {
                val from = isolateStudioValue(reason.reviewed.toString())
                val to = isolateStudioValue(reason.current.toString())
                text(
                    "The photo changed after this preview (revision $from, now $to). Review it again before applying.",
                    "تغيرت الصورة بعد هذه المعاينة (المراجعة $from، والآن $to). راجِعها مرة أخرى قبل التطبيق.",
                    "此预览之后照片已更改（修订 $from，现在为 $to）。请重新检查后再应用。",
                )
            }
            dev.hearth.core.automation.TemplateBlock.PreviewChanged ->
                text(
                    "The photo changed after this preview. Review it again before applying.",
                    "تغيرت الصورة بعد هذه المعاينة. راجِعها مرة أخرى قبل التطبيق.",
                    "此预览之后照片已更改。请重新检查后再应用。",
                )
            dev.hearth.core.automation.TemplateBlock.TemplateChanged ->
                text(
                    "The template changed after this preview. Review it again before applying.",
                    "تغير القالب بعد هذه المعاينة. راجِعه مرة أخرى قبل التطبيق.",
                    "此预览之后模板已更改。请重新检查后再应用。",
                )
        }

    fun stepCount(count: Int) =
        when (language) {
            AppLanguage.EN -> if (count == 1) "1 step" else "$count steps"
            AppLanguage.AR ->
                when (count) {
                    1 -> "خطوة واحدة"
                    2 -> "خطوتان"
                    in 3..10 -> "$count خطوات"
                    else -> "$count خطوة"
                }
            AppLanguage.ZH -> "$count 个步骤"
        }

    fun capability(id: String) =
        when (id) {
            "photo.resize" -> resize
            "photo.crop" -> crop
            "document.schema.newer" -> newerHistory
            "video.trim" -> trim
            "analysis.captions" -> analysis(AnalysisKind.CAPTIONS)
            "analysis.shot_boundaries" -> analysis(AnalysisKind.SHOT_BOUNDARIES)
            "analysis.typed_decisions" -> analysis(AnalysisKind.TYPED_DECISIONS)
            else ->
                if (id.startsWith("export.")) export(id.substringAfter('.').uppercase())
                else isolateStudioValue(id)
        }
}

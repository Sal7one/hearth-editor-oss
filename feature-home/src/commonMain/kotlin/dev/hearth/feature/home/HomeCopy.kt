package dev.hearth.feature.home

import dev.hearth.core.model.AppLanguage

/** Every application-owned Home/Library label has an EN/AR/ZH value. */
internal data class HomeCopy(
    val question: String,
    val intro: String,
    val photo: String,
    val video: String,
    val newPhoto: String,
    val newVideo: String,
    val openPhoto: String,
    val openVideo: String,
    val photoCaption: String,
    val videoCaption: String,
    val link: String,
    val linkCaption: String,
    val recent: String,
    val all: String,
    val continueLabel: String,
    val home: String,
    val library: String,
    val jobs: String,
    val search: String,
    val clearSearch: String,
    val settings: String,
    val templates: String,
    val workflows: String,
    val languageName: String,
    val offline: String,
    val empty: String,
    val noResults: String,
    val language: AppLanguage = AppLanguage.EN,
) {
    private fun text(en: String, ar: String, zh: String) =
        when (language) {
            AppLanguage.EN -> en
            AppLanguage.AR -> ar
            AppLanguage.ZH -> zh
        }

    val browseFiles
        get() = text("Browse files", "تصفّح الملفات", "浏览文件")

    val blankCanvas: String
        get() = text("Blank canvas", "لوحة جديدة", "空白画布")

    val blankCanvasCaption: String
        get() =
            text(
                "Choose a size and background",
                "اختر المقاس والخلفية",
                "选择画布尺寸和背景",
            )

    val agents: String
        get() = text("Agents", "الوكلاء", "智能体")

    val agentsStudioTitle: String
        get() = text("Agentic Studio", "استوديو الوكلاء", "智能体工作室")

    val agentsStudioSubtitle: String
        get() =
            text(
                "Chat with a project or build a reusable edit",
                "تحدّث مع مشروعك أو أنشئ تعديلاً لإعادة استخدامه",
                "与项目对话或创建可复用的编辑流程",
            )

    val openEditableProject
        get() = text("Open editable project", "افتح مشروعًا قابلاً للتحرير", "打开可编辑项目")

    val openEditableProjectHint
        get() =
            text(
                "Open a Hearth photo project file (.hearthproj). It is checked before a new project is added.",
                "افتح ملف مشروع صور Hearth ‏(.hearthproj). يُفحص قبل إضافة مشروع جديد.",
                "打开 Hearth 照片项目文件（.hearthproj）。验证通过后才会添加新项目。",
            )

    val sample
        get() = text("Try a sample", "جرّب نموذجًا", "试用示例")

    val sampleUnavailable
        get() =
            text(
                "Sample projects are not available yet. Open your own photo or video to start.",
                "المشاريع النموذجية غير متاحة بعد. افتح صورة أو فيديو من ملفاتك للبدء.",
                "示例项目尚不可用。打开自己的照片或视频即可开始。",
            )

    val allMedia
        get() = text("All", "الكل", "全部")

    val photos
        get() = text("Photos", "الصور", "照片")

    val videos
        get() = text("Videos", "الفيديوهات", "视频")

    val clearFilters
        get() = text("Show all projects", "إظهار كل المشاريع", "显示所有项目")

    val emptyHint
        get() =
            text(
                "Open a photo or video. Your saved projects will appear here.",
                "افتح صورة أو فيديو. ستظهر مشاريعك المحفوظة هنا.",
                "打开照片或视频。已保存的项目将显示在这里。",
            )

    val noResultsHint
        get() =
            text(
                "Try another name or media type. Your projects stay in the library.",
                "جرّب اسمًا آخر أو نوع وسائط مختلفًا. تظل مشاريعك في المكتبة.",
                "试试其他名称或媒体类型。你的项目仍保留在媒体库中。",
            )

    val recoveryHint
        get() =
            text(
                "Review project problems and preserved versions. Opening Recovery does not change a project.",
                "راجع مشكلات المشاريع والنسخ المحفوظة. فتح الاستعادة لا يغيّر أي مشروع.",
                "查看项目问题和保留的版本。打开恢复页面不会更改项目。",
            )

    fun attention(count: Int): String =
        when (language) {
            AppLanguage.EN ->
                if (count == 1) "1 project needs attention" else "$count projects need attention"
            AppLanguage.AR ->
                when (count) {
                    1 -> "مشروع يحتاج إلى مراجعة"
                    2 -> "مشروعان يحتاجان إلى مراجعة"
                    in 3..10 -> "${digits(count)} مشاريع تحتاج إلى مراجعة"
                    else -> "${digits(count)} مشروعًا يحتاج إلى مراجعة"
                }
            AppLanguage.ZH -> "$count 个项目需要处理"
        }

    fun projectCount(count: Int): String =
        when (language) {
            AppLanguage.EN -> if (count == 1) "1 project" else "$count projects"
            AppLanguage.AR ->
                when (count) {
                    0 -> "لا توجد مشاريع"
                    1 -> "مشروع واحد"
                    2 -> "مشروعان"
                    in 3..10 -> "${digits(count)} مشاريع"
                    else -> "${digits(count)} مشروعًا"
                }
            AppLanguage.ZH -> "$count 个项目"
        }

    private fun digits(value: Int) =
        value.toString().map { if (it in '0'..'9') "٠١٢٣٤٥٦٧٨٩"[it - '0'] else it }.joinToString("")

    companion object {
        fun forLanguage(language: AppLanguage) =
            when (language) {
                AppLanguage.EN ->
                    HomeCopy(
                        question = "What are you\nmaking today?",
                        intro =
                            "Photo and video editing in one place. Pick a starting point — you can switch any time.",
                        photo = "Photo",
                        video = "Video",
                        newPhoto = "New photo",
                        newVideo = "New video",
                        openPhoto = "Open a photo",
                        openVideo = "Open a video",
                        photoCaption = "Crop · rotate · edit",
                        videoCaption = "Trim · preview · export",
                        link = "Paste a link",
                        linkCaption =
                            "Bring online media into your library when link import is available.",
                        recent = "Recent",
                        all = "All projects",
                        continueLabel = "Continue",
                        home = "Home",
                        library = "Library",
                        jobs = "Jobs",
                        search = "Search projects",
                        clearSearch = "Clear search",
                        settings = "Settings",
                        templates = "Templates",
                        workflows = "Workflows",
                        languageName = "English",
                        offline = "Editing files on this device works offline",
                        empty = "Your next idea starts here",
                        noResults = "No matching projects",
                    )
                AppLanguage.AR ->
                    HomeCopy(
                        question = "ماذا ستصنع\nاليوم؟",
                        intro =
                            "تحرير الصور والفيديو في مكان واحد. اختر نقطة البداية ويمكنك التبديل في أي وقت.",
                        photo = "صورة",
                        video = "فيديو",
                        newPhoto = "صورة جديدة",
                        newVideo = "فيديو جديد",
                        openPhoto = "افتح صورة",
                        openVideo = "افتح فيديو",
                        photoCaption = "قص · تدوير · تحرير",
                        videoCaption = "اقتطاع · معاينة · تصدير",
                        link = "الصق رابطًا",
                        linkCaption = "أضف وسائط الإنترنت إلى مكتبتك عند توفر الاستيراد من رابط.",
                        recent = "الأخيرة",
                        all = "كل المشاريع",
                        continueLabel = "تابع العمل",
                        home = "الرئيسية",
                        library = "المكتبة",
                        jobs = "المهام",
                        search = "البحث في المشاريع",
                        clearSearch = "مسح البحث",
                        settings = "الإعدادات",
                        templates = "القوالب",
                        workflows = "سير العمل",
                        languageName = "العربية",
                        offline = "تحرير ملفات هذا الجهاز يعمل دون إنترنت",
                        empty = "فكرتك القادمة تبدأ هنا",
                        noResults = "لا توجد مشاريع مطابقة",
                        language = AppLanguage.AR,
                    )
                AppLanguage.ZH ->
                    HomeCopy(
                        question = "今天想\n创作什么？",
                        intro = "照片和视频编辑，尽在一处。选择起点，随时切换。",
                        photo = "照片",
                        video = "视频",
                        newPhoto = "新建照片",
                        newVideo = "新建视频",
                        openPhoto = "打开照片",
                        openVideo = "打开视频",
                        photoCaption = "裁剪 · 旋转 · 编辑",
                        videoCaption = "修剪 · 预览 · 导出",
                        link = "粘贴链接",
                        linkCaption = "链接导入可用时，可将在线媒体添加到媒体库。",
                        recent = "最近",
                        all = "所有项目",
                        continueLabel = "继续编辑",
                        home = "首页",
                        library = "媒体库",
                        jobs = "任务",
                        search = "搜索项目",
                        clearSearch = "清除搜索",
                        settings = "设置",
                        templates = "模板",
                        workflows = "工作流",
                        languageName = "简体中文",
                        offline = "本机文件支持离线编辑",
                        empty = "下一个创意从这里开始",
                        noResults = "没有匹配的项目",
                        language = AppLanguage.ZH,
                    )
            }
    }
}

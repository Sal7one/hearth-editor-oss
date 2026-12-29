package dev.hearth.feature.workflows

import dev.hearth.core.model.*
import dev.hearth.core.model.CraftRecipeTool.*
import kotlin.math.abs
import kotlinx.serialization.Serializable

/** The SVG route adds one smart layer, then optionally styles that layer. */
private val vectorFx = setOf("gold_gradient", "outline", "drop_shadow", "outer_glow")

private fun unsupportedVectorSteps(steps: List<Pair<CraftRecipeTool, String?>>): Boolean {
    if (steps.none { it.first == PHOTO_VECTORIZE }) return false
    return steps.first().first != PHOTO_VECTORIZE ||
        steps.drop(1).any { (tool, option) -> tool != PHOTO_LAYER_FX || option !in vectorFx }
}

fun CraftEditRecipe.hasUnsupportedVectorSteps(): Boolean =
    unsupportedVectorSteps(steps.map { it.tool to it.option })

/** Keep incomplete text and time input until Save, without substituting defaults for invalid edits. */
@Serializable
internal data class AgenticDraftStep(
    val tool: CraftRecipeTool,
    val amount: Double? = null,
    val option: String? = null,
    val text: String? = null,
    val from: String = "0",
    val to: String = "",
) {
    constructor(step: CraftRecipeStep) : this(
        step.tool, step.amount, step.option, step.text,
        step.range?.from?.let(CraftRecipeTime::formatSeconds) ?: "0",
        step.range?.to?.let(CraftRecipeTime::formatSeconds).orEmpty(),
    )

    fun range(): CraftRecipeRange? {
        if (tool.kind == MediaProjectKind.PHOTO) return null
        val start = CraftRecipeTime.parseSeconds(from) ?: return null
        val end = if (to.isBlank()) null else CraftRecipeTime.parseSeconds(to) ?: return null
        if (start >= CraftRecipeTime.MAX_TICKS || (end != null && end <= start)) return null
        return CraftRecipeRange(start, end)
    }

    fun error(language: AppLanguage): String? {
        fun tr(en: String, ar: String, zh: String) = agenticText(language, en, ar, zh)
        if (text?.isBlank() == true) return tr("Enter your text.", "أدخل النص.", "请输入文字。")
        if (tool.kind == MediaProjectKind.VIDEO && range() == null)
            return tr(
                "Use seconds from 0 to 86400. End must follow start.",
                "أدخل الثواني من 0 إلى 86400. يجب أن تكون النهاية بعد البداية.",
                "请输入 0 到 86400 秒，结束时间须晚于开始时间。",
            )
        if (amount != null) {
            // Smaller changes produce no command in the native recipe adapter.
            val minimum = when (tool) {
                PHOTO_EXPOSURE -> 0.05
                VIDEO_VOLUME -> 0.5
                PHOTO_BRIGHTNESS, PHOTO_CONTRAST, PHOTO_WARMTH, PHOTO_VIGNETTE,
                PHOTO_SATURATION, PHOTO_VIBRANCE, PHOTO_DEHAZE, PHOTO_CLARITY -> 3.0
                else -> 0.0
            }
            if (amount == 0.0 || abs(amount) < minimum)
                return tr(
                    "Increase the change or remove this step.",
                    "زِد مقدار التغيير أو احذف الخطوة.",
                    "请加大调整幅度或移除此步骤。",
                )
        }
        return null
    }
}

internal fun CraftRecipeTool.newAgenticStep(): AgenticDraftStep {
    val amount = when (this) {
        PHOTO_EXPOSURE -> 0.35
        PHOTO_BLUR -> 4.0
        PHOTO_BLUR_BG, VIDEO_BLUR, VIDEO_GRAIN -> 12.0
        PHOTO_DENOISE -> 4.0
        PHOTO_GRAIN -> 6.0
        PHOTO_VIGNETTE -> -28.0
        PHOTO_SHARPEN -> 75.0
        VIDEO_SHARPEN -> 30.0
        VIDEO_VOLUME -> -6.0
        VIDEO_FILM_LOOK -> 100.0
        else -> amountRange?.let { 18.0.coerceIn(it) }
    }
    val option = when (this) {
        PHOTO_FORMAT -> CraftPhotoFormat.STORY_REEL.wireId
        else -> options.firstOrNull()
    }
    val text = if (this == VIDEO_TITLE || this == PHOTO_TEXT) "" else null
    return AgenticDraftStep(this, amount, option, text)
}

internal fun List<AgenticDraftStep>.hasVectorConflict() = unsupportedVectorSteps(map { it.tool to it.option })

internal fun List<AgenticDraftStep>.availableOptions(tool: CraftRecipeTool) =
    if (tool == PHOTO_LAYER_FX && any { it.tool == PHOTO_VECTORIZE }) tool.options.filter { it in vectorFx }
    else tool.options

private fun List<AgenticDraftStep>.validOrder(): Boolean {
    if (hasVectorConflict()) return false
    val tools = map { it.tool }
    if (PHOTO_FORMAT in tools &&
        (tools.last() != PHOTO_FORMAT || PHOTO_CROP in tools || PHOTO_ROTATE in tools)) return false
    val crop = tools.indexOf(PHOTO_CROP)
    return crop < 0 || tools.take(crop).none { it == PHOTO_FLIP || it == PHOTO_ROTATE }
}

/** Only insert at a legal position, without deleting or changing the user's existing steps. */
internal fun List<AgenticDraftStep>.adding(tool: CraftRecipeTool): List<AgenticDraftStep>? {
    if (size >= CraftEditRecipe.MAX_STEPS || any { it.tool == tool || it.tool.kind != tool.kind }) return null
    val next = tool.newAgenticStep()
    for (index in size downTo 0) {
        val candidate = take(index) + next + drop(index)
        if (candidate.validOrder()) return candidate
    }
    return null
}

internal fun List<AgenticDraftStep>.moving(index: Int, target: Int): List<AgenticDraftStep>? {
    if (index !in indices || target !in indices || index == target) return null
    return toMutableList().apply { add(target, removeAt(index)) }.takeIf { it.validOrder() }
}

internal fun List<AgenticDraftStep>.buildAgenticRecipe(): CraftEditRecipe? {
    if (isEmpty() || hasVectorConflict() || any { it.error(AppLanguage.EN) != null }) return null
    return try {
        CraftEditRecipe(map { step ->
            CraftRecipeStep(step.tool, step.amount, step.option, step.range(), step.text)
        })
    } catch (_: IllegalArgumentException) {
        null
    }
}

internal fun CraftRecipeTool.agenticAmountLabel(value: Double): String {
    val number = value.toString().removeSuffix(".0")
    val unit = when (this) {
        VIDEO_VOLUME -> " dB"
        PHOTO_EXPOSURE -> " EV"
        VIDEO_FILM_LOOK, PHOTO_SHARPEN, PHOTO_GRAIN -> "%"
        else -> ""
    }
    val sign = if (value > 0 && (amountRange?.start ?: 0.0) < 0) "+" else ""
    return "$sign$number$unit"
}

internal fun CraftRecipeTool.agenticOptionLabel(id: String, language: AppLanguage): String {
    fun tr(en: String, ar: String, zh: String) = agenticText(language, en, ar, zh)
    if (this == VIDEO_FILM_LOOK) return CraftRecipeFilmLook.fromWireId(id)?.label(language) ?: id
    if (this == PHOTO_FORMAT) {
        val format = CraftPhotoFormat.entries.firstOrNull { it.wireId == id } ?: return id
        val label = when (format) {
            CraftPhotoFormat.X_HEADER -> "X"
            CraftPhotoFormat.WHATSAPP_STICKER_SIZE -> "WhatsApp"
            CraftPhotoFormat.INSTAGRAM_SQUARE -> "Instagram 1:1"
            CraftPhotoFormat.INSTAGRAM_PORTRAIT -> "Instagram 4:5"
            CraftPhotoFormat.STORY_REEL -> tr("Story", "قصة", "故事")
            CraftPhotoFormat.YOUTUBE_THUMBNAIL -> "YouTube"
        }
        return "$label · ${format.dimensions}"
    }
    if (this == PHOTO_ROTATE) return when (id) {
        "right" -> tr("90° clockwise", "90° مع عقارب الساعة", "顺时针 90°")
        "left" -> tr("90° counterclockwise", "90° عكس عقارب الساعة", "逆时针 90°")
        else -> "180°"
    }
    return when (id) {
        "amiri" -> "Amiri"
        "aref_ruqaa" -> "Aref Ruqaa"
        "reem_kufi" -> "Reem Kufi"
        "cairo" -> "Cairo"
        "rakkas" -> "Rakkas"
        "drop_shadow" -> tr("Drop shadow", "ظل", "投影")
        "outline" -> tr("Outline", "حدود", "描边")
        "outer_glow" -> tr("Outer glow", "توهّج خارجي", "外发光")
        "gold_gradient" -> tr("Gold gradient", "تدرّج ذهبي", "金色渐变")
        "bevel_3d" -> tr("3D bevel", "بروز ثلاثي الأبعاد", "立体斜面")
        "logo" -> tr("Logo", "شعار", "徽标")
        "diagram" -> tr("Diagram", "مخطط", "图表")
        "sketch" -> tr("Sketch", "رسم", "素描")
        "poster" -> tr("Poster", "ملصق", "海报")
        "sticker" -> tr("Sticker cutout", "ملصق معزول", "贴纸抠图")
        "arc" -> tr("Arc", "قوس", "弧形")
        "wave" -> tr("Wave", "موجة", "波浪")
        "bulge" -> tr("Bulge", "انتفاخ", "凸起")
        "fisheye" -> tr("Fisheye", "عين السمكة", "鱼眼")
        "flag" -> tr("Flag", "علم", "旗帜")
        "twist" -> tr("Twist", "التواء", "扭曲")
        "horizontal" -> tr("Horizontal", "أفقي", "水平")
        "vertical" -> tr("Vertical", "عمودي", "垂直")
        "square" -> "1:1"
        "portrait" -> "4:5"
        "wide" -> "16:9"
        "tall" -> "9:16"
        "header" -> "3:1"
        "left" -> tr("Left half", "النصف الأيسر", "左半部分")
        "right" -> tr("Right half", "النصف الأيمن", "右半部分")
        "top" -> if (this == VIDEO_TITLE) tr("Top", "أعلى", "顶部")
            else tr("Top half", "النصف العلوي", "上半部分")
        "bottom" -> if (this == VIDEO_TITLE) tr("Lower third", "الثلث السفلي", "下三分之一")
            else tr("Bottom half", "النصف السفلي", "下半部分")
        "middle" -> tr("Center", "الوسط", "居中")
        "tighter" -> tr("Trim edges", "قصّ الحواف", "收紧边缘")
        else -> id.replace('_', ' ')
    }
}

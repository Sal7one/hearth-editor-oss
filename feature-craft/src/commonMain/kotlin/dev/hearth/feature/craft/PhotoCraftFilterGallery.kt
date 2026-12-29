package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

const val PHOTO_FILTER_GALLERY = "filter.filterGallery"
private val galleryCategories = listOf(
    listOf("coloredPencil", "cutout", "dryBrush", "filmGrain", "fresco", "neonGlow", "paintDaubs", "paletteKnife", "plasticWrap", "posterEdges", "roughPastels", "smudgeStick", "sponge", "underpainting", "watercolor"),
    listOf("accentedEdges", "angledStrokes", "crosshatch", "darkStrokes", "inkOutlines", "spatter", "sprayedStrokes", "sumiE"),
    listOf("diffuseGlow", "glass", "oceanRipple"),
    listOf("basRelief", "chalkCharcoal", "charcoal", "chrome", "conteCrayon", "graphicPen", "halftonePattern", "notePaper", "photocopy", "plaster", "reticulation", "stamp", "tornEdges", "waterPaper"),
    listOf("glowingEdges"),
    listOf("craquelure", "grain", "mosaicTiles", "patchwork", "stainedGlass", "texturizer"),
)
private val galleryKnown = galleryCategories.flatten().toSet()

/** Parse without normalizing an existing entry: unknown fields and custom filters stay untouched. */
internal fun photoGalleryEffects(params: JsonObject): List<JsonObject>? {
    if ("list" in params) return null
    val list = when (val value = params["effects"]) {
        null -> return emptyList()
        is JsonArray -> value
        else -> return null
    }
    if (list.size > 32) return null
    return list.map { value ->
        val effect = value as? JsonObject ?: return null
        val name = (effect["filter"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        if (name !in galleryKnown) return null
        if (effect["visible"]?.let { (it as? JsonPrimitive)?.takeUnless { p -> p.isString }?.booleanOrNull == null } == true) return null
        if (effect["params"]?.let { it !is JsonObject } == true) return null
        effect
    }
}

fun photoGalleryIsNeutral(params: JsonObject): Boolean =
    photoGalleryEffects(params)?.all { (it["visible"] as? JsonPrimitive)?.booleanOrNull == false } == true

internal fun photoGalleryWithEffects(params: JsonObject, effects: List<JsonObject>): JsonObject = buildJsonObject {
    params.forEach { (name, value) -> if (name != "effects") put(name, value) }
    put("effects", JsonArray(effects))
}

internal fun photoGalleryVisible(effect: JsonObject, visible: Boolean): JsonObject = buildJsonObject {
    effect.forEach { (name, value) -> if (name != "visible") put(name, value) }
    put("visible", visible)
}

@Composable
internal fun PhotoCraftFilterGallery(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val effects = photoGalleryEffects(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (effects == null) {
            Text(state.text("This gallery stack needs exact parameters; its existing entries are preserved.", "تحتاج مجموعة المرشحات هذه إلى المعاملات الدقيقة وتبقى عناصرها محفوظة.", "此滤镜组需要精确参数，现有条目会保留。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun change(next: List<JsonObject>) = onAction(CraftAction.Parameters(PHOTO_FILTER_GALLERY, photoGalleryWithEffects(params, next).toString()))
        var selected by remember(state.projectId) { mutableIntStateOf(-1) }
        var category by remember(state.projectId) { mutableIntStateOf(0) }
        Text(state.text("Add an effect", "أضف تأثيراً", "添加效果"), style = HearthType.label, color = HearthColors.textPrimary)
        val categories = listOf(state.text("Artistic", "فني", "艺术"), state.text("Brush strokes", "ضربات الفرشاة", "画笔描边"), state.text("Distort", "تشويه", "扭曲"), state.text("Sketch", "رسم", "素描"), state.text("Stylize", "تنميق", "风格化"), state.text("Texture", "ملمس", "纹理"))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            categories.forEachIndexed { index, label -> HearthChoiceChip(label, category == index, { category = index }, enabled = enabled) }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            galleryCategories[category].forEach { name ->
                val label = name.replace(Regex("([a-z])([A-Z])")) { "${it.groupValues[1]} ${it.groupValues[2]}" }.replaceFirstChar { it.uppercase() }
                HearthChoiceChip(label, false, {
                    change(effects + buildJsonObject { put("filter", name); put("params", buildJsonObject {}); put("visible", true) })
                }, enabled = enabled && effects.size < 32)
            }
        }
        effects.forEachIndexed { index, effect ->
            val visible = (effect["visible"] as? JsonPrimitive)?.booleanOrNull != false
            val name = effect["filter"]!!.jsonPrimitive.content
            Text("${index + 1}. $name", style = HearthType.label, color = HearthColors.textPrimary)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HearthChoiceChip(state.text("Settings", "الإعدادات", "设置"), selected == index, { selected = if (selected == index) -1 else index }, enabled = enabled)
                HearthButton(if (visible) state.text("Hide", "إخفاء", "隐藏") else state.text("Show", "إظهار", "显示"), {
                    change(effects.mapIndexed { position, item -> if (position == index) photoGalleryVisible(item, !visible) else item })
                }, variant = HearthButtonVariant.Quiet, compact = true, enabled = enabled)
                HearthButton(state.text("Up", "أعلى", "上移"), {
                    change(effects.toMutableList().apply { add(index - 1, removeAt(index)) })
                    selected = -1
                }, variant = HearthButtonVariant.Quiet, compact = true, enabled = enabled && index > 0)
                HearthButton(state.text("Down", "أسفل", "下移"), {
                    change(effects.toMutableList().apply { add(index + 1, removeAt(index)) })
                    selected = -1
                }, variant = HearthButtonVariant.Quiet, compact = true, enabled = enabled && index + 1 < effects.size)
                HearthButton(state.text("Remove", "إزالة", "移除"), {
                    change(effects.filterIndexed { position, _ -> position != index })
                    selected = -1
                }, variant = HearthButtonVariant.Quiet, compact = true, enabled = enabled)
            }
            if (selected == index) {
                val settings = photoGallerySettings(name)
                val values = settings?.let { photoGallerySettingValues(effect, it) }
                if (settings == null || values == null) {
                    Text(state.text("These effect settings need exact parameters; existing values are preserved.", "تحتاج إعدادات هذا التأثير إلى المعاملات الدقيقة وتبقى محفوظة.", "此效果设置需要精确参数，现有值会保留。"), style = HearthType.caption, color = HearthColors.textSecondary)
                } else {
                    settings.forEachIndexed { settingIndex, setting ->
                        HearthRulerSlider(values[settingIndex], { amount ->
                            change(effects.mapIndexed { position, item ->
                                if (position == index) photoGalleryUpdateSetting(item, setting.key, amount.roundToInt()) else item
                            })
                        }, photoGallerySettingLabel(state, setting), values[settingIndex].toString(), range = setting.min..setting.max, step = 1f, enabled = enabled)
                    }
                    photoGalleryChoices(name).forEach { choice ->
                        val current = photoGalleryChoiceValue(effect, choice)
                        Text(state.text(choice.label, "الاختيار", "选项"), style = HearthType.label, color = HearthColors.textPrimary)
                        if (current == null) Text(state.text("Custom value requires exact parameters.", "تحتاج القيمة المخصصة إلى المعاملات الدقيقة.", "自定义值需要精确参数。"), style = HearthType.caption, color = HearthColors.ember)
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            choice.options.forEach { option ->
                                val label = option.replace(Regex("([a-z])([A-Z])")) { "${it.groupValues[1]} ${it.groupValues[2]}" }.replaceFirstChar { it.uppercase() }
                                HearthChoiceChip(label, current == option, {
                                    change(effects.mapIndexed { position, item ->
                                        if (position == index) photoGalleryUpdateSetting(item, choice.key, JsonPrimitive(option)) else item
                                    })
                                }, enabled = enabled && current != null)
                            }
                        }
                    }
                    photoGalleryBooleanKeys(name).forEach { key ->
                        val current = photoGalleryBooleanValue(effect, key)
                        HearthChoiceChip(state.text("Invert", "عكس", "反相"), current == true, {
                            if (current != null) change(effects.mapIndexed { position, item ->
                                if (position == index) photoGalleryUpdateSetting(item, key, JsonPrimitive(!current)) else item
                            })
                        }, enabled = enabled && current != null)
                        if (current == null) Text(state.text("Custom invert setting requires exact parameters.", "يحتاج إعداد العكس المخصص إلى المعاملات الدقيقة.", "自定义反相设置需要精确参数。"), style = HearthType.caption, color = HearthColors.ember)
                    }
                    PhotoCraftGalleryColorControl(state, name, effect, params, enabled) { next ->
                        change(effects.mapIndexed { position, item -> if (position == index) next else item })
                    }
                    if (!visible) Text(state.text("This effect is hidden; show it to preview its settings.", "هذا التأثير مخفي؛ أظهره لمعاينة إعداداته.", "此效果已隐藏；显示后可预览其设置。"), style = HearthType.caption, color = HearthColors.textSecondary)
                    Text(state.text("Additional effect parameters are available in Exact parameters.", "تتوفر إعدادات التأثير الإضافية في المعاملات الدقيقة.", "其他效果参数位于精确参数中。"), style = HearthType.caption, color = HearthColors.textSecondary)
                }
            }
        }
        Text(state.text("Effects run in the listed order. Apply saves them as one filter operation, not independent editable layers. Exact parameters retain custom settings; Cancel discards the draft.", "تعمل التأثيرات بالترتيب المعروض. يحفظها التطبيق كعملية مرشح واحدة لا كطبقات مستقلة. تحتفظ المعاملات الدقيقة بالإعدادات المخصصة ويلغي الإلغاء المسودة.", "效果按所列顺序运行。应用会将其保存为一个滤镜操作，而非独立可编辑图层。精确参数保留自定义设置，取消会丢弃草稿。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}

private fun photoGallerySettingLabel(state: CraftWorkspaceState, setting: PhotoGallerySetting): String = when (setting.key) {
    "pencilWidth" -> state.text(setting.label, "عرض القلم", "铅笔宽度")
    "strokePressure" -> state.text(setting.label, "ضغط الضربة", "笔触压力")
    "paperBrightness" -> state.text(setting.label, "سطوع الورق", "纸张亮度")
    "numberOfLevels" -> state.text(setting.label, "المستويات", "级别")
    "edgeSimplicity" -> state.text(setting.label, "بساطة الحواف", "边缘简化")
    "edgeFidelity" -> state.text(setting.label, "دقة الحواف", "边缘保真")
    "brushSize" -> state.text(setting.label, "حجم الفرشاة", "画笔大小")
    "brushDetail" -> state.text(setting.label, "تفاصيل الفرشاة", "画笔细节")
    "texture" -> state.text(setting.label, "الملمس", "纹理")
    "grain" -> state.text(setting.label, "التحبب", "颗粒")
    "highlightArea" -> state.text(setting.label, "منطقة الإضاءة", "高光区域")
    "intensity", "lightIntensity" -> state.text(setting.label, "الشدة", "强度")
    "shadowIntensity" -> state.text(setting.label, "شدة الظل", "阴影强度")
    "charcoalThickness" -> state.text(setting.label, "سُمك الفحم", "炭笔粗细")
    "detail" -> state.text(setting.label, "التفاصيل", "细节")
    "lightDarkBalance" -> state.text(setting.label, "توازن الإضاءة", "明暗平衡")
    "edgeWidth" -> state.text(setting.label, "عرض الحواف", "边缘宽度")
    "edgeBrightness" -> state.text(setting.label, "سطوع الحواف", "边缘亮度")
    "smoothness" -> state.text(setting.label, "النعومة", "平滑度")
    "cellSize" -> state.text(setting.label, "حجم الخلية", "单元大小")
    "borderThickness" -> state.text(setting.label, "سُمك الحدود", "边框粗细")
    "distortion" -> state.text(setting.label, "التشوه", "扭曲")
    "scaling" -> state.text(setting.label, "المقياس", "缩放")
    "edgeThickness" -> state.text(setting.label, "سُمك الحواف", "边缘粗细")
    "edgeIntensity" -> state.text(setting.label, "شدة الحواف", "边缘强度")
    "posterization" -> state.text(setting.label, "التبسيط اللوني", "色调分离")
    "definition" -> state.text(setting.label, "التحديد", "清晰度")
    "directionBalance" -> state.text(setting.label, "توازن الاتجاه", "方向平衡")
    "strokeLength" -> state.text(setting.label, "طول الضربة", "笔触长度")
    "sharpness" -> state.text(setting.label, "الحدة", "锐度")
    "strength" -> state.text(setting.label, "القوة", "强度")
    "balance", "imageBalance" -> state.text(setting.label, "التوازن", "平衡")
    "blackIntensity" -> state.text(setting.label, "شدة الأسود", "黑色强度")
    "whiteIntensity" -> state.text(setting.label, "شدة الأبيض", "白色强度")
    "darkIntensity" -> state.text(setting.label, "شدة الداكن", "暗部强度")
    "sprayRadius" -> state.text(setting.label, "نصف قطر الرش", "喷溅半径")
    "rippleSize" -> state.text(setting.label, "حجم التموج", "波纹大小")
    "rippleMagnitude" -> state.text(setting.label, "مقدار التموج", "波纹强度")
    "graininess" -> state.text(setting.label, "التحبب", "颗粒度")
    "relief" -> state.text(setting.label, "البروز", "浮雕")
    "darkness" -> state.text(setting.label, "الظلام", "暗度")
    "density" -> state.text(setting.label, "الكثافة", "密度")
    "foregroundLevel" -> state.text(setting.label, "مستوى المقدمة", "前景级别")
    "backgroundLevel" -> state.text(setting.label, "مستوى الخلفية", "背景级别")
    "contrast" -> state.text(setting.label, "التباين", "对比度")
    "fiberLength" -> state.text(setting.label, "طول الألياف", "纤维长度")
    "brightness" -> state.text(setting.label, "السطوع", "亮度")
    "crackSpacing" -> state.text(setting.label, "تباعد الشقوق", "裂纹间距")
    "crackDepth" -> state.text(setting.label, "عمق الشقوق", "裂纹深度")
    "crackBrightness" -> state.text(setting.label, "سطوع الشقوق", "裂纹亮度")
    "tileSize" -> state.text(setting.label, "حجم البلاطة", "瓷砖大小")
    "groutWidth" -> state.text(setting.label, "عرض الفواصل", "缝隙宽度")
    "lightenGrout" -> state.text(setting.label, "سطوع الفواصل", "缝隙亮度")
    "squareSize" -> state.text(setting.label, "حجم المربع", "方块大小")
    "glowSize" -> state.text(setting.label, "حجم التوهج", "发光大小")
    "glowBrightness" -> state.text(setting.label, "سطوع التوهج", "发光亮度")
    "strokeSize" -> state.text(setting.label, "حجم الضربة", "笔触大小")
    "strokeDetail" -> state.text(setting.label, "تفاصيل الضربة", "笔触细节")
    "strokeWidth" -> state.text(setting.label, "عرض الضربة", "笔触宽度")
    "softness" -> state.text(setting.label, "النعومة", "柔和度")
    "highlightStrength" -> state.text(setting.label, "قوة الإضاءة", "高光强度")
    "textureCoverage" -> state.text(setting.label, "تغطية الملمس", "纹理覆盖")
    "glowAmount" -> state.text(setting.label, "مقدار التوهج", "发光强度")
    "clearAmount" -> state.text(setting.label, "مقدار الوضوح", "清晰度")
    "charcoalArea" -> state.text(setting.label, "مساحة الفحم", "炭笔区域")
    "chalkArea" -> state.text(setting.label, "مساحة الطباشير", "粉笔区域")
    "size" -> state.text(setting.label, "الحجم", "大小")
    else -> setting.label
}

package dev.hearth.feature.craft

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.hearth.core.ui.*
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

/*
 * Full Arabic & Graphic Typography Studio powered natively by PhotoCraft's Rust parley + skrifa
 * engine: bundled OFL Arabic calligraphy families (Amiri Naskh, Aref Ruqaa, Reem Kufi, Rakkas
 * Thuluth, Mirza, Scheherazade New, Cairo, Marhey, Qahiri), custom TTF/OTF/variable font import,
 * RTL/BiDi direction, smart Kashida (التطويل) elongation, Tashkeel quick bar, tracking/leading,
 * 15 curved warp styles, Type on a Path, Layer FX (Outline, Shadow, Glow, Gradient), and
 * editable Text-to-Vector shape conversion.
 */

private const val TATWEEL = '\u0640'

private val arabicNonDualJoining = setOf(
    '\u0621', '\u0622', '\u0623', '\u0624', '\u0625', '\u0627', '\u0629',
    '\u062F', '\u0630', '\u0631', '\u0632', '\u0648', '\u0649', '\u0671',
)

private fun isArabicLetter(c: Char): Boolean =
    (c in '\u0621'..'\u063A') || (c in '\u0641'..'\u064A') || c == '\u0671'

private fun isArabicCombiningMark(c: Char): Boolean =
    (c in '\u064B'..'\u065F') || c == '\u0670'

internal fun containsArabic(text: String): Boolean =
    text.any { it in '\u0600'..'\u06FF' || it in '\u0750'..'\u077F' }

/** Strips inserted Arabic tatweel (U+0640) characters cleanly while preserving Tashkeel marks. */
internal fun stripArabicKashida(text: String): String = text.replace(TATWEEL.toString(), "")

/**
 * Inserts typographically valid Arabic Kashida (التطويل) elongation into Arabic words,
 * preserving attached Tashkeel diacritics and never splitting Lam-Alif (لا) ligatures.
 */
internal fun applyArabicKashida(rawText: String, level: Int): String {
    val clean = stripArabicKashida(rawText)
    if (level <= 0 || !containsArabic(clean)) return clean
    val kashidaRun = TATWEEL.toString().repeat(level.coerceIn(1, 4))
    val out = StringBuilder(clean.length + clean.length / 2)
    var i = 0
    while (i < clean.length) {
        val ch = clean[i]
        out.append(ch)
        // Consume any Tashkeel combining marks attached to this base character so tatweel follows them.
        var j = i + 1
        while (j < clean.length && isArabicCombiningMark(clean[j])) {
            out.append(clean[j])
            j++
        }
        val nextLetter = if (j < clean.length && isArabicLetter(clean[j])) clean[j] else null
        val isLamAlif = ch == '\u0644' && nextLetter in setOf('\u0627', '\u0623', '\u0625', '\u0622')
        if (isArabicLetter(ch) && ch !in arabicNonDualJoining && nextLetter != null && !isLamAlif) {
            out.append(kashidaRun)
        }
        i = j
    }
    return out.toString()
}

internal data class CuratedFont(val family: String, val labelEn: String, val labelAr: String, val arabic: Boolean)

internal val curatedArabicFonts: List<CuratedFont> = listOf(
    CuratedFont("Amiri", "Amiri · Naskh", "أميري · نسخ", true),
    CuratedFont("Aref Ruqaa", "Aref Ruqaa", "عارف رقعة", true),
    CuratedFont("Reem Kufi", "Reem Kufi", "ريم كوفي", true),
    CuratedFont("Rakkas", "Rakkas · Thuluth", "رقّاص · ثلث", true),
    CuratedFont("Mirza", "Mirza", "ميرزا · نسخ", true),
    CuratedFont("Scheherazade New", "Scheherazade", "شهرزاد · تشكيل", true),
    CuratedFont("Cairo", "Cairo", "كايرو · حديث", true),
    CuratedFont("Marhey", "Marhey · Diwani", "مرحي · ديواني", true),
    CuratedFont("Qahiri", "Qahiri · Kufi", "قاهري · كوفي", true),
)

private val tashkeelMarks: List<Pair<String, String>> = listOf(
    "\u064E" to "ـَ",
    "\u064F" to "ـُ",
    "\u0650" to "ـِ",
    "\u0651" to "ـّ",
    "\u0652" to "ـْ",
    "\u064B" to "ـً",
    "\u064C" to "ـٌ",
    "\u064D" to "ـٍ",
    "\u0640" to "ـ",
)

internal val warpTextStyles: List<Triple<String, String, String>> = listOf(
    Triple("none", "Straight", "مستقيم"),
    Triple("arc", "Arc", "قوس"),
    Triple("arch", "Arch", "قنطرة"),
    Triple("arcUpper", "Arc Up", "قوس علوي"),
    Triple("arcLower", "Arc Down", "قوس سفلي"),
    Triple("wave", "Wave", "موجة"),
    Triple("flag", "Flag", "علم"),
    Triple("rise", "Rise", "صعود"),
    Triple("bulge", "Bulge", "انتفاخ"),
    Triple("fish", "Fish", "سمكة"),
    Triple("inflate", "Inflate", "تمدد"),
    Triple("squeeze", "Squeeze", "انضغاط"),
    Triple("twist", "Twist", "التفاف"),
)

internal val fxGradientPresets: List<Triple<String, String, String>> = listOf(
    Triple("Gold", "#ffd166", "#b87333"),
    Triple("Sunset", "#ff6b35", "#d55fbc"),
    Triple("Neon", "#2ec4b6", "#7c5cff"),
    Triple("Ocean", "#4e8cff", "#1d3557"),
    Triple("Ember", "#ffbc42", "#e63946"),
    Triple("Silver", "#ffffff", "#7a7a85"),
)

private fun buildRichTypeJson(
    existing: JsonObject,
    width: Int,
    height: Int,
    mutate: MutableMap<String, JsonElement>.() -> Unit,
): JsonObject {
    val map = existing.toMutableMap()
    if (map["x"] == null) map["x"] = JsonPrimitive(width / 2)
    if (map["y"] == null) map["y"] = JsonPrimitive(height / 2)
    if (map["size"] == null) {
        val defSize = round((min(width, height) * 0.08).coerceIn(24.0, 140.0))
        map["size"] = JsonPrimitive(defSize)
    }
    if (map["align"] == null) map["align"] = JsonPrimitive("center")
    if (map["orientation"] == null) map["orientation"] = JsonPrimitive("horizontal")
    map.mutate()
    return JsonObject(map)
}

@Composable
internal fun PhotoTypographyStudioPanel(
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
    pickingColor: Boolean = false,
    onPickColor: (String, String) -> Unit = { _, _ -> },
) {
    val tool = state.tools.firstOrNull { it.id == "type.create" }
    if (tool == null) {
        Text(
            state.text("Typography is unavailable on this document.", "النصوص غير متاحة في هذا المستند.", "此文档无法使用文字工具。"),
            style = HearthType.caption,
            color = HearthColors.ember,
        )
        return
    }
    LaunchedEffect(state.projectId) {
        onAction(CraftAction.LoadFonts)
    }

    val selectedLayer = state.layers.firstOrNull { it.selected }
    val activeType = state.activeTypeInfo?.takeIf { selectedLayer?.id == it.layerId }
    var createNew by rememberSaveable(state.projectId, activeType?.layerId) {
        mutableStateOf(activeType == null)
    }
    val creatingNew = createNew || activeType == null || "type.create" in state.stagedTools
    val editingExisting = !creatingNew && activeType != null

    val raw = state.parameters[tool.id] ?: "{}"
    val params = remember(raw) { parseCraftParameters(raw) ?: JsonObject(emptyMap()) }
    val existingEditJson = state.secondaryDrafts["fx:type_edit"]?.let(::parseCraftParameters)
    val existingStyleJson = state.secondaryDrafts["fx:type_style"]?.let(::parseCraftParameters)

    val compatible = if (editingExisting) {
        !state.busy && state.canvasGeometryStable && "type.create" !in state.stagedTools
    } else {
        photoTextCreateCanStage(state)
    }
    val canEdit = !state.busy && tool.enabled && tool.previewable && compatible

    // Keep canvas gesture mode aligned: disable type.create tap-to-place while editing an existing text layer
    LaunchedEffect(state.projectId, editingExisting) {
        if (editingExisting && state.selectedTool == "type.create") {
            onAction(CraftAction.SelectTool("type.edit"))
        } else if (!editingExisting && state.selectedTool != "type.create") {
            onAction(CraftAction.SelectTool("type.create"))
        }
    }

    // Initialize centered readable typography defaults on first open in create mode
    LaunchedEffect(state.projectId, state.width, state.height, canEdit, creatingNew) {
        if (creatingNew && canEdit && state.parameters[tool.id] == null && state.width > 0 && state.height > 0) {
            val seeded = buildRichTypeJson(params, state.width, state.height) {
                put("text", JsonPrimitive(""))
                put("color", JsonPrimitive("#ffffff"))
                put("font", JsonPrimitive("Amiri"))
            }
            onAction(CraftAction.Parameters(tool.id, seeded.toString()))
        }
    }

    var section by rememberSaveable(state.projectId) { mutableStateOf("font") }
    var showAllFonts by rememberSaveable(state.projectId) { mutableStateOf(false) }
    var kashidaLevel by rememberSaveable(state.projectId) { mutableIntStateOf(0) }

    val currentText = if (editingExisting) {
        (existingEditJson?.get("text") as? JsonPrimitive)?.takeIf { it.isString }?.content ?: activeType!!.text
    } else {
        (params["text"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: ""
    }
    val currentFont = if (editingExisting) {
        (existingStyleJson?.get("font") as? JsonPrimitive)?.takeIf { it.isString }?.content ?: activeType!!.font
    } else {
        (params["font"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "Amiri"
    }
    val currentSize = if (editingExisting) {
        ((existingStyleJson?.get("size") as? JsonPrimitive)?.doubleOrNull ?: activeType!!.size.toDouble()).toFloat()
    } else {
        ((params["size"] as? JsonPrimitive)?.doubleOrNull ?: 64.0).toFloat()
    }
    val currentColor = if (editingExisting) {
        (existingStyleJson?.get("color") as? JsonPrimitive)?.takeIf { it.isString }?.content ?: activeType!!.color
    } else {
        (params["color"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "#ffffff"
    }
    val currentAlign = if (editingExisting) {
        (existingStyleJson?.get("align") as? JsonPrimitive)?.takeIf { it.isString }?.content ?: activeType!!.align
    } else {
        (params["align"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "center"
    }
    val currentDirection = if (editingExisting) {
        (existingStyleJson?.get("direction") as? JsonPrimitive)?.takeIf { it.isString }?.content ?: activeType!!.direction
    } else {
        (params["direction"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "auto"
    }
    val currentTracking = if (editingExisting) {
        ((existingStyleJson?.get("tracking") as? JsonPrimitive)?.doubleOrNull ?: activeType!!.tracking.toDouble()).toFloat()
    } else {
        ((params["tracking"] as? JsonPrimitive)?.doubleOrNull ?: 0.0).toFloat()
    }
    val currentLeading = if (editingExisting) {
        (existingStyleJson?.get("leading") as? JsonPrimitive)?.doubleOrNull?.toFloat() ?: activeType!!.leading
    } else {
        (params["leading"] as? JsonPrimitive)?.doubleOrNull?.toFloat()
    }
    val currentOrient = (params["orientation"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "horizontal"
    val isAllCaps = if (editingExisting) {
        (existingStyleJson?.get("caps") as? JsonPrimitive)?.takeIf { it.isString }?.content == "all"
    } else {
        (params["caps"] as? JsonPrimitive)?.takeIf { it.isString }?.content == "all"
    }
    fun styleFlag(key: String): Boolean = if (editingExisting) {
        (existingStyleJson?.get(key) as? JsonPrimitive)?.booleanOrNull ?: when (key) {
            "fauxBold" -> activeType!!.fauxBold
            "fauxItalic" -> activeType!!.fauxItalic
            "underline" -> activeType!!.underline
            "strikethrough" -> activeType!!.strikethrough
            else -> false
        }
    } else {
        (params[key] as? JsonPrimitive)?.booleanOrNull == true
    }
    val hasText = currentText.isNotEmpty()

    fun updateType(mutate: MutableMap<String, JsonElement>.() -> Unit) {
        if (editingExisting) {
            val patch = mutableMapOf<String, JsonElement>()
            patch.mutate()
            val textVal = patch.remove("text")
            if (textVal != null) {
                val editMap = (existingEditJson ?: JsonObject(emptyMap())).toMutableMap()
                editMap["text"] = textVal
                onAction(CraftAction.StageSecondary("fx:type_edit", "type.edit", JsonObject(editMap).toString()))
            }
            patch.remove("x")
            patch.remove("y")
            patch.remove("orientation")
            if (patch.isNotEmpty()) {
                val styleMap = (existingStyleJson ?: JsonObject(emptyMap())).toMutableMap()
                styleMap.putAll(patch)
                onAction(CraftAction.StageSecondary("fx:type_style", "type.setStyle", JsonObject(styleMap).toString()))
            }
        } else {
            val next = buildRichTypeJson(params, state.width, state.height, mutate)
            onAction(CraftAction.Parameters(tool.id, next.toString()))
        }
    }

    if (!compatible) {
        Text(
            state.text(
                "Apply or cancel other edits before editing text.",
                "طبّق التعديلات الأخرى أو ألغِها قبل تعديل النص.",
                "编辑文字前请先应用或取消其他更改。",
            ),
            style = HearthType.caption,
            color = HearthColors.ember,
        )
        return
    }

    // Mode switcher when an existing Type layer is selected (in-place edit vs new text layer)
    if (activeType != null && "type.create" !in state.stagedTools) {
        val snippet = activeType.text.replace('\n', ' ').trim().take(16).ifEmpty { state.text("Text", "نص", "文字") }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HearthChoiceChip(
                state.text("Edit “$snippet”", "تعديل «$snippet»", "编辑“$snippet”"),
                editingExisting,
                { createNew = false },
                enabled = !state.busy,
            )
            HearthChoiceChip(
                state.text("+ New text", "+ نص جديد", "+ 新建文字"),
                !editingExisting,
                {
                    createNew = true
                    onAction(CraftAction.RemoveSecondary("fx:type_edit"))
                    onAction(CraftAction.RemoveSecondary("fx:type_style"))
                },
                enabled = !state.busy,
            )
        }
    }

    // 1. Always-accessible Text field (auto-switches RTL when Arabic is typed)
    HearthTextField(
        currentText,
        { typed ->
            val autoRtl = containsArabic(typed) && currentDirection == "auto"
            updateType {
                put("text", JsonPrimitive(typed))
                if (autoRtl) put("direction", JsonPrimitive("rtl"))
            }
        },
        state.text("Type text (Arabic or English)…", "اكتب النص هنا (عربي أو إنجليزي)…", "输入文字…"),
        Modifier.fillMaxWidth(),
        enabled = canEdit,
        singleLine = false,
    )

    if (editingExisting) PhotoDynamicTypeActions(state, onAction)

    // 2. Studio sub-tabs: Font · Arabic · Curve · FX · Vector
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        listOf(
            Triple("font", "Font & Style", "الخط والنمط"),
            Triple("arabic", "Arabic · التشكيل", "التطويل والتشكيل"),
            Triple("curve", "Curve & Path", "تقوّس ومسار"),
            Triple("fx", "Outline & FX", "حدود وظلال"),
            Triple("vector", "Vector", "تحويل لمسار"),
        ).forEach { (key, en, ar) ->
            HearthChoiceChip(
                state.text(en, ar, en),
                section == key,
                { section = key },
                Modifier.hearthTag(hearthSafeTag("craft.text.tab", key)),
            )
        }
    }

    val typeFadeIn = hearthMotionSpec<Float>(HearthMotion.standardMillis)
    val typeFadeOut = hearthMotionSpec<Float>(HearthMotion.quickMillis)
    AnimatedContent(
        targetState = section,
        transitionSpec = { fadeIn(typeFadeIn) togetherWith fadeOut(typeFadeOut) },
        label = "typography section",
    ) { activeSection ->
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (activeSection) {
        "font" -> {
            // Curated Arabic calligraphy font chips + All Fonts + Import TTF/OTF
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HearthChoiceChip(
                    state.text("+ Import TTF/OTF", "+ استيراد خط", "+ 导入字体"),
                    false,
                    { onAction(CraftAction.ImportFont) },
                    Modifier.hearthTag("craft.text.import_font"),
                    enabled = !state.busy,
                )
                HearthChoiceChip(
                    state.text("All fonts (${state.availableFonts.size})", "كل الخطوط (${state.availableFonts.size})", "全部字体"),
                    false,
                    { showAllFonts = true },
                    Modifier.hearthTag("craft.text.all_fonts"),
                    enabled = !state.busy,
                )
                curatedArabicFonts.forEach { f ->
                    HearthChoiceChip(
                        state.text(f.labelEn, f.labelAr, f.labelEn),
                        currentFont.equals(f.family, ignoreCase = true),
                        { updateType { put("font", JsonPrimitive(f.family)) } },
                        Modifier.hearthTag(hearthSafeTag("craft.text.font", f.family)),
                        enabled = canEdit,
                    )
                }
            }

            // Visual color swatches + native Eyedropper
            PhotoColorSwatchRow(
                selectedHex = currentColor,
                enabled = canEdit,
                onSelect = { hex -> updateType { put("color", JsonPrimitive(hex)) } },
                pickingColor = pickingColor,
                onPickFromCanvas = { onPickColor(if (editingExisting) "fx:type_style" else "type.create", "color") },
            )

            // Size slider
            val sliderMax = if (currentSize > 360f) 1296f else 360f
            HearthRulerSlider(
                currentSize.coerceIn(8f, sliderMax),
                { v -> updateType { put("size", JsonPrimitive(round(v.toDouble()).coerceAtLeast(8.0))) } },
                state.text("Size", "الحجم", "字号"),
                "${currentSize.roundToInt()} pt",
                range = 8f..sliderMax,
                step = 1f,
                enabled = canEdit,
            )

            // Style + alignment + recenter compact strip
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf("fauxBold" to "B", "fauxItalic" to "I", "underline" to "U", "strikethrough" to "S")
                    .forEach { (key, short) ->
                        val active = styleFlag(key)
                        HearthChoiceChip(short, active, { updateType { put(key, JsonPrimitive(!active)) } }, enabled = canEdit)
                    }
                HearthChoiceChip(
                    "AA",
                    isAllCaps,
                    { updateType { put("caps", JsonPrimitive(if (isAllCaps) "normal" else "all")) } },
                    enabled = canEdit,
                )
                listOf(
                    "left" to state.text("Left", "يسار", "左"),
                    "center" to state.text("Center", "وسط", "中"),
                    "right" to state.text("Right", "يمين", "右"),
                ).forEach { (id, lbl) ->
                    HearthChoiceChip(lbl, currentAlign == id, { updateType { put("align", JsonPrimitive(id)) } }, enabled = canEdit)
                }
                HearthChoiceChip(
                    state.text("Vertical", "عمودي", "竖排"),
                    currentOrient == "vertical",
                    {
                        updateType {
                            put("orientation", JsonPrimitive(if (currentOrient == "vertical") "horizontal" else "vertical"))
                        }
                    },
                    enabled = canEdit,
                )
                HearthChoiceChip(
                    state.text("Recenter", "توسيط", "居中"),
                    false,
                    { updateType { put("x", JsonPrimitive(state.width / 2)); put("y", JsonPrimitive(state.height / 2)) } },
                    enabled = canEdit,
                )
            }

            // Tracking & Leading sliders
            HearthRulerSlider(
                currentTracking.coerceIn(-200f, 600f),
                { v -> updateType { put("tracking", JsonPrimitive(v.roundToInt())) } },
                state.text("Letter spacing", "تباعد الحروف", "字距"),
                "${currentTracking.roundToInt()}",
                range = -200f..600f,
                step = 5f,
                enabled = canEdit,
            )
            HearthRulerSlider(
                (currentLeading ?: (currentSize * 1.25f)).coerceIn(8f, 360f),
                { v -> updateType { put("leading", JsonPrimitive(v.roundToInt())) } },
                state.text("Line spacing", "تباعد الأسطر", "行距"),
                if (currentLeading == null) state.text("Auto", "تلقائي", "自动") else "${currentLeading.roundToInt()} pt",
                range = 8f..360f,
                step = 1f,
                enabled = canEdit,
            )
        }

        "arabic" -> {
            // RTL / LTR direction
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HearthChoiceChip(
                    state.text("RTL (Arabic)", "من اليمين لليسار (RTL)", "从右到左 RTL"),
                    currentDirection == "rtl",
                    { updateType { put("direction", JsonPrimitive("rtl")); put("align", JsonPrimitive("right")) } },
                    enabled = canEdit,
                )
                HearthChoiceChip(
                    state.text("LTR", "من اليسار لليمين (LTR)", "从左到右 LTR"),
                    currentDirection == "ltr",
                    { updateType { put("direction", JsonPrimitive("ltr")); put("align", JsonPrimitive("left")) } },
                    enabled = canEdit,
                )
                HearthChoiceChip(
                    "جمال التفاصيل",
                    false,
                    {
                        kashidaLevel = 0
                        updateType {
                            put("text", JsonPrimitive("جمال التفاصيل"))
                            put("direction", JsonPrimitive("rtl"))
                            put("font", JsonPrimitive("Amiri"))
                        }
                    },
                    enabled = canEdit,
                )
            }

            // Kashida (التطويل) elongation slider
            HearthRulerSlider(
                kashidaLevel.toFloat(),
                { v ->
                    val lvl = v.roundToInt().coerceIn(0, 4)
                    kashidaLevel = lvl
                    if (currentText.isNotEmpty()) {
                        val elongated = applyArabicKashida(currentText, lvl)
                        updateType { put("text", JsonPrimitive(elongated)) }
                    }
                },
                state.text("Kashida · التطويل", "التطويل (Kashida)", "阿拉伯语连笔拉长"),
                when (kashidaLevel) {
                    0 -> state.text("Off", "إيقاف", "关")
                    1 -> "ـ"
                    2 -> "ــ"
                    3 -> "───"
                    else -> "────"
                },
                range = 0f..4f,
                step = 1f,
                enabled = canEdit && hasText,
            )

            // Tashkeel (التشكيل) quick-insert bar
            Text(
                state.text("Tashkeel · التشكيل (tap to append)", "التشكيل (اضغط للإضافة)", "阿拉伯语标音符号"),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                tashkeelMarks.forEach { (mark, display) ->
                    HearthChoiceChip(
                        display,
                        false,
                        { updateType { put("text", JsonPrimitive(currentText + mark)) } },
                        enabled = canEdit,
                    )
                }
            }
        }

        "curve" -> {
            val warpJson = state.secondaryDrafts["fx:warp"]?.let(::parseCraftParameters)
            val curStyle = (warpJson?.get("style") as? JsonPrimitive)?.content ?: "none"
            val curBend = ((warpJson?.get("bend") as? JsonPrimitive)?.doubleOrNull ?: 50.0).toFloat()

            fun setWarp(style: String, bend: Int) {
                if (style == "none") {
                    onAction(CraftAction.RemoveSecondary("fx:warp"))
                } else {
                    val payload = buildJsonObject {
                        put("style", style)
                        put("bend", bend)
                        put("orientation", "horizontal")
                    }.toString()
                    onAction(CraftAction.StageSecondary("fx:warp", "type.warpText", payload))
                }
            }

            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                warpTextStyles.forEach { (id, en, ar) ->
                    HearthChoiceChip(
                        state.text(en, ar, en),
                        curStyle == id,
                        { setWarp(id, curBend.roundToInt().takeIf { it != 0 } ?: 45) },
                        Modifier.hearthTag(hearthSafeTag("craft.text.warp", id)),
                        enabled = canEdit && hasText,
                    )
                }
            }
            if (curStyle != "none") {
                HearthRulerSlider(
                    curBend.coerceIn(-100f, 100f),
                    { v -> setWarp(curStyle, v.roundToInt()) },
                    state.text("Curve bend", "درجة الانحناء", "弯曲度"),
                    "${curBend.roundToInt()}%",
                    range = -100f..100f,
                    step = 1f,
                    enabled = canEdit && hasText,
                )
            }
            if (state.tools.any { it.id == "type.attachToPath" }) {
                HearthButton(
                    state.text("Attach text to active vector path", "ربط النص بالمسار النشط", "将文字附加到路径"),
                    { onAction(CraftAction.StageSecondary("fx:path", "type.attachToPath", """{"start":0}""")) },
                    variant = HearthButtonVariant.Secondary,
                    enabled = canEdit && hasText,
                    compact = true,
                )
            }
        }

        "fx" -> {
            PhotoLayerStyleFxControls(state, enabled = canEdit && hasText, onAction = onAction)
        }

        "vector" -> {
            Text(
                state.text(
                    "Convert this text into editable Bézier vector shapes or a selection mask (available once a text layer is active).",
                    "حوّل النص إلى أشكال متجهة قابلة للتعديل أو قناع تحديد (متاح بعد تطبيق طبقة النص).",
                    "将文字转换为可编辑矢量形状或选区蒙版（应用文字图层后可用）。",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val convertTool = state.tools.firstOrNull { it.id == "type.convertToShape" }
                HearthButton(
                    state.text("Convert to Vector Shape", "تحويل لشكل متجه", "转为矢量形状"),
                    { onAction(CraftAction.Run("type.convertToShape")) },
                    variant = HearthButtonVariant.Secondary,
                    enabled = !state.busy && state.draftCount == 0 && convertTool?.enabled == true,
                    compact = true,
                )
                val maskTool = state.tools.firstOrNull { it.id == "type.createSelection" }
                HearthButton(
                    state.text("Text Selection Mask", "قناع تحديد نصي", "文字选区"),
                    { onAction(CraftAction.Run("type.createSelection")) },
                    variant = HearthButtonVariant.Quiet,
                    enabled = !state.busy && state.draftCount == 0 && maskTool?.enabled == true,
                    compact = true,
                )
            }
        }
        }
        }
    }

    if (showAllFonts) {
        FontPickerDialog(
            state = state,
            currentFont = currentFont,
            onImport = { onAction(CraftAction.ImportFont) },
            onSelect = { family ->
                updateType { put("font", JsonPrimitive(family)) }
                showAllFonts = false
            },
            onDismiss = { showAllFonts = false },
        )
    }
}

/** Shared Layer FX controls: Outline/Stroke, Drop Shadow, Outer Glow, Bevel & Emboss, and Gradient Overlay. */
@Composable
internal fun PhotoLayerStyleFxControls(
    state: CraftWorkspaceState,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val strokeJson = state.secondaryDrafts["fx:stroke"]?.let(::parseCraftParameters)
    val shadowJson = state.secondaryDrafts["fx:shadow"]?.let(::parseCraftParameters)
    val glowJson = state.secondaryDrafts["fx:glow"]?.let(::parseCraftParameters)
    val gradJson = state.secondaryDrafts["fx:gradient"]?.let(::parseCraftParameters)
    val bevelOn = "fx:bevel" in state.secondaryDrafts
    var activeFx by rememberSaveable(state.projectId) { mutableStateOf("stroke") }

    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        HearthChoiceChip(
            state.text("Outline", "حدود", "描边") + if (strokeJson != null) " ●" else "",
            activeFx == "stroke", { activeFx = "stroke" }, enabled = enabled,
        )
        HearthChoiceChip(
            state.text("Shadow", "ظل", "投影") + if (shadowJson != null) " ●" else "",
            activeFx == "shadow", { activeFx = "shadow" }, enabled = enabled,
        )
        HearthChoiceChip(
            state.text("Glow", "توهّج", "发光") + if (glowJson != null) " ●" else "",
            activeFx == "glow", { activeFx = "glow" }, enabled = enabled,
        )
        HearthChoiceChip(
            state.text("Gradient", "تدرج", "渐变") + if (gradJson != null) " ●" else "",
            activeFx == "gradient", { activeFx = "gradient" }, enabled = enabled,
        )
        HearthChoiceChip(
            state.text("Bevel 3D", "بروز 3D", "斜面浮雕") + if (bevelOn) " ●" else "",
            bevelOn,
            {
                if (bevelOn) onAction(CraftAction.RemoveSecondary("fx:bevel"))
                else onAction(CraftAction.StageSecondary("fx:bevel", "layer.layerStyle.bevelEmboss", """{"style":"inner","technique":"smooth","depth":180,"size":8,"add":true}"""))
            },
            enabled = enabled,
        )
    }

    when (activeFx) {
        "stroke" -> {
            val size = ((strokeJson?.get("size") as? JsonPrimitive)?.doubleOrNull ?: 0.0).toFloat()
            val color = (strokeJson?.get("color") as? JsonPrimitive)?.content ?: "#141414"
            fun applyStroke(px: Int, hex: String) {
                if (px <= 0) onAction(CraftAction.RemoveSecondary("fx:stroke"))
                else onAction(
                    CraftAction.StageSecondary(
                        "fx:stroke",
                        "layer.layerStyle.stroke",
                        """{"size":$px,"position":"outside","color":"$hex","add":true}""",
                    )
                )
            }
            PhotoColorSwatchRow(color, enabled) { hex -> applyStroke(size.roundToInt().coerceAtLeast(4), hex) }
            HearthRulerSlider(
                size.coerceIn(0f, 40f),
                { v -> applyStroke(v.roundToInt(), color) },
                state.text("Outline width", "سماكة الحدود", "描边宽度"),
                if (size < 1f) state.text("Off", "إيقاف", "关") else "${size.roundToInt()} px",
                range = 0f..40f,
                step = 1f,
                enabled = enabled,
            )
        }

        "shadow" -> {
            val dist = ((shadowJson?.get("distance") as? JsonPrimitive)?.doubleOrNull ?: 0.0).toFloat()
            val blur = ((shadowJson?.get("size") as? JsonPrimitive)?.doubleOrNull ?: 12.0).toFloat()
            val color = (shadowJson?.get("color") as? JsonPrimitive)?.content ?: "#000000"
            fun applyShadow(d: Int, b: Int, hex: String) {
                if (d <= 0 && b <= 0) onAction(CraftAction.RemoveSecondary("fx:shadow"))
                else onAction(
                    CraftAction.StageSecondary(
                        "fx:shadow",
                        "layer.layerStyle.dropShadow",
                        """{"color":"$hex","opacity":78,"angle":120,"distance":$d,"size":$b,"add":true}""",
                    )
                )
            }
            PhotoColorSwatchRow(color, enabled) { hex -> applyShadow(dist.roundToInt().coerceAtLeast(8), blur.roundToInt(), hex) }
            HearthRulerSlider(
                dist.coerceIn(0f, 60f),
                { v -> applyShadow(v.roundToInt(), blur.roundToInt(), color) },
                state.text("Shadow distance", "مسافة الظل", "阴影距离"),
                if (dist < 1f) state.text("Off", "إيقاف", "关") else "${dist.roundToInt()} px",
                range = 0f..60f,
                step = 1f,
                enabled = enabled,
            )
        }

        "glow" -> {
            val sz = ((glowJson?.get("size") as? JsonPrimitive)?.doubleOrNull ?: 0.0).toFloat()
            val color = (glowJson?.get("color") as? JsonPrimitive)?.content ?: "#ffbc42"
            fun applyGlow(s: Int, hex: String) {
                if (s <= 0) onAction(CraftAction.RemoveSecondary("fx:glow"))
                else onAction(
                    CraftAction.StageSecondary(
                        "fx:glow",
                        "layer.layerStyle.outerGlow",
                        """{"color":"$hex","opacity":85,"blend":"screen","size":$s,"add":true}""",
                    )
                )
            }
            PhotoColorSwatchRow(color, enabled) { hex -> applyGlow(sz.roundToInt().coerceAtLeast(14), hex) }
            HearthRulerSlider(
                sz.coerceIn(0f, 80f),
                { v -> applyGlow(v.roundToInt(), color) },
                state.text("Outer glow", "حجم التوهّج", "外发光"),
                if (sz < 1f) state.text("Off", "إيقاف", "关") else "${sz.roundToInt()} px",
                range = 0f..80f,
                step = 1f,
                enabled = enabled,
            )
        }

        "gradient" -> {
            val curFrom = (gradJson?.get("from") as? JsonPrimitive)?.content
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HearthChoiceChip(
                    state.text("Off", "إيقاف", "关"),
                    gradJson == null,
                    { onAction(CraftAction.RemoveSecondary("fx:gradient")) },
                    enabled = enabled,
                )
                fxGradientPresets.forEach { (name, from, to) ->
                    HearthChoiceChip(
                        name,
                        curFrom.equals(from, ignoreCase = true),
                        {
                            onAction(
                                CraftAction.StageSecondary(
                                    "fx:gradient",
                                    "layer.layerStyle.gradientOverlay",
                                    """{"from":"$from","to":"$to","opacity":100,"angle":90,"add":true}""",
                                )
                            )
                        },
                        enabled = enabled,
                    )
                }
            }
        }
    }
}

@Composable
private fun FontPickerDialog(
    state: CraftWorkspaceState,
    currentFont: String,
    onImport: () -> Unit,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val allFonts = remember(state.availableFonts) {
        val curatedNames = curatedArabicFonts.map { it.family }
        (curatedNames + state.availableFonts).distinct()
    }
    val filtered = remember(allFonts, query) {
        if (query.isBlank()) allFonts
        else allFonts.filter { it.contains(query.trim(), ignoreCase = true) }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxWidth(0.92f)
                .fillMaxHeight(0.8f)
                .background(HearthColors.surface1, HearthShapes.card)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(state.text("Fonts", "الخطوط", "字体"), style = HearthType.title, color = HearthColors.textPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    HearthButton(
                        state.text("Import TTF/OTF", "استيراد خط", "导入字体"),
                        onImport,
                        icon = HearthIconName.Add,
                        variant = HearthButtonVariant.Secondary,
                        compact = true,
                    )
                    HearthIconButton(HearthIconName.Close, state.text("Close", "إغلاق", "关闭"), onDismiss)
                }
            }
            HearthTextField(query, { query = it }, state.text("Search fonts…", "ابحث عن خط…", "搜索字体…"), Modifier.fillMaxWidth())
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(filtered, key = { it }) { family ->
                    val selected = family.equals(currentFont, ignoreCase = true)
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(HearthShapes.image)
                            .background(if (selected) HearthColors.ember.copy(alpha = .16f) else HearthColors.surface2)
                            .clickable(role = Role.Button) { onSelect(family) }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(family, style = HearthType.label, color = if (selected) HearthColors.ember else HearthColors.textPrimary)
                        if (selected) HearthIcon(HearthIconName.Check, null, Modifier.size(16.dp), tint = HearthColors.ember)
                    }
                }
            }
        }
    }
}

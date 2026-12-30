package dev.hearth.feature.craft

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*

/*
 * Pro PhotoCraft Draw Studio: exposes PhotoCraft's real Rust brush engine (Soft Airbrush,
 * Stabilized Ink, Calligraphy nib, Wet-Edge Paper Watercolor, Canvas Charcoal, Scatter Spray,
 * Wet Oil Mixer Brush, Pixel Pencil, Paint Bucket, Gradient, Eraser, Blend modes incl. Behind,
 * and Live Painting Symmetry). Zero pixel math in Kotlin.
 */

internal val photoArtistSwatches: List<Pair<String, Color>> = listOf(
    "#ffffff" to Color(0xFFFFFFFF),
    "#141414" to Color(0xFF141414),
    "#ff6b35" to Color(0xFFFF6B35),
    "#e63946" to Color(0xFFE63946),
    "#ffbc42" to Color(0xFFFFBC42),
    "#52c97f" to Color(0xFF52C97F),
    "#2ec4b6" to Color(0xFF2EC4B6),
    "#4e8cff" to Color(0xFF4E8CFF),
    "#7c5cff" to Color(0xFF7C5CFF),
    "#d55fbc" to Color(0xFFD55FBC),
    "#f4d5b4" to Color(0xFFF4D5B4),
    "#8d5524" to Color(0xFF8D5524),
)

internal fun parseHexColorOrNull(hex: String?): Color? {
    val clean = hex?.trim()?.removePrefix("#") ?: return null
    if (clean.length != 6 || !clean.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
    val rgb = clean.toLongOrNull(16) ?: return null
    return Color((0xFF000000L or rgb).toInt())
}

private fun hsvToColor(h: Float, s: Float, v: Float): Color {
    val hue = ((h % 360f) + 360f) % 360f
    val c = v * s
    val x = c * (1f - abs((hue / 60f) % 2f - 1f))
    val m = v - c
    val (r1, g1, b1) = when {
        hue < 60f -> Triple(c, x, 0f)
        hue < 120f -> Triple(x, c, 0f)
        hue < 180f -> Triple(0f, c, x)
        hue < 240f -> Triple(0f, x, c)
        hue < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Color(r1 + m, g1 + m, b1 + m, 1f)
}

private fun hsvToHex(h: Float, s: Float, v: Float): String {
    val c = hsvToColor(h, s, v)
    val r = (c.red * 255f).roundToInt().coerceIn(0, 255)
    val g = (c.green * 255f).roundToInt().coerceIn(0, 255)
    val b = (c.blue * 255f).roundToInt().coerceIn(0, 255)
    fun byteHex(n: Int) = n.toString(16).padStart(2, '0')
    return "#${byteHex(r)}${byteHex(g)}${byteHex(b)}"
}

private fun hexToHsv(hex: String?): Triple<Float, Float, Float> {
    val c = parseHexColorOrNull(hex) ?: Color(0xFFFF6B35)
    val r = c.red
    val g = c.green
    val b = c.blue
    val mx = max(r, max(g, b))
    val mn = min(r, min(g, b))
    val d = mx - mn
    val h = when {
        d < 1e-5f -> 0f
        mx == r -> 60f * (((g - b) / d) % 6f)
        mx == g -> 60f * (((b - r) / d) + 2f)
        else -> 60f * (((r - g) / d) + 4f)
    }.let { if (it < 0f) it + 360f else it }
    val s = if (mx < 1e-5f) 0f else d / mx
    return Triple(h, s, mx)
}

private val hueSpectrumColors = listOf(
    Color(0xFFFF0000),
    Color(0xFFFFFF00),
    Color(0xFF00FF00),
    Color(0xFF00FFFF),
    Color(0xFF0000FF),
    Color(0xFFFF00FF),
    Color(0xFFFF0000),
)

internal fun normalizeHexColorInput(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val clean = if (trimmed.startsWith("#")) trimmed.substring(1) else trimmed
    if (clean.length != 3 && clean.length != 6) return null
    if (!clean.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
    val lower = clean.lowercase()
    val expanded = if (lower.length == 3) {
        buildString(6) {
            append(lower[0]); append(lower[0])
            append(lower[1]); append(lower[1])
            append(lower[2]); append(lower[2])
        }
    } else {
        lower
    }
    return "#$expanded"
}

/** Done accepts a typed edit, but closing an untouched picker must not emit its fallback color. */
internal data class PhotoHexEdit(val color: String?, val canFinish: Boolean, val needsApply: Boolean)

internal fun photoHexEdit(input: String, edited: Boolean, selectedHex: String?): PhotoHexEdit {
    val color = normalizeHexColorInput(input)
    return PhotoHexEdit(
        color = color,
        canFinish = !edited || color != null,
        needsApply = edited && color != null && color != selectedHex?.let(::normalizeHexColorInput),
    )
}

internal fun recordRecentHexColor(
    recent: List<String>,
    hex: String,
    maxSize: Int = 6,
): List<String> {
    val normalized = normalizeHexColorInput(hex) ?: return recent
    if (maxSize <= 0) return emptyList()
    val deduplicated = recent.filterNot { existing ->
        val normalizedExisting = normalizeHexColorInput(existing)
        (normalizedExisting != null && normalizedExisting.equals(normalized, ignoreCase = true)) ||
            existing.equals(normalized, ignoreCase = true)
    }
    return (listOf(normalized) + deduplicated).take(maxSize)
}

private val recentPhotoHexColors = mutableStateListOf<String>()

private fun isDefaultArtistSwatch(hex: String): Boolean =
    photoArtistSwatches.any { it.first.equals(hex, ignoreCase = true) }

private fun rememberRecentPhotoHexColor(hex: String) {
    val normalized = normalizeHexColorInput(hex) ?: return
    if (isDefaultArtistSwatch(normalized)) return
    val updated = recordRecentHexColor(recentPhotoHexColors.toList(), normalized)
    if (updated != recentPhotoHexColors.toList()) {
        recentPhotoHexColors.clear()
        recentPhotoHexColors.addAll(updated)
    }
}

@Composable
private fun photoSwatchCopy(en: String, ar: String, zh: String): String {
    val lang = Locale.current.language
    return when {
        LocalLayoutDirection.current == LayoutDirection.Rtl || lang.startsWith("ar", ignoreCase = true) -> ar
        lang.startsWith("zh", ignoreCase = true) -> zh
        else -> en
    }
}

@Composable
internal fun PhotoColorSwatchRow(
    selectedHex: String?,
    enabled: Boolean,
    pickingColor: Boolean = false,
    onPickFromCanvas: (() -> Unit)? = null,
    onSelect: (String) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    var pickerOpen by rememberSaveable { mutableStateOf(false) }
    val selectedNormalized = remember(selectedHex) { selectedHex?.let(::normalizeHexColorInput) }
    val initHsv = remember(selectedNormalized) { hexToHsv(selectedNormalized) }
    var hue by remember { mutableFloatStateOf(initHsv.first) }
    var sat by remember { mutableFloatStateOf(initHsv.second) }
    var value by remember { mutableFloatStateOf(initHsv.third) }
    var hexInput by rememberSaveable {
        mutableStateOf((selectedNormalized ?: hsvToHex(initHsv.first, initHsv.second, initHsv.third)).uppercase())
    }
    var lastHsvEmittedHex by remember { mutableStateOf<String?>(null) }
    var hexEdited by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current

    LaunchedEffect(selectedNormalized, pickerOpen) {
        val fromOwnHsvDrag =
            selectedNormalized != null && selectedNormalized.equals(lastHsvEmittedHex, ignoreCase = true)
        if (!fromOwnHsvDrag) {
            // Swatches and eyedropper picks supersede a pending drag, including its delayed recent.
            lastHsvEmittedHex = null
            val matchesCurrentHsv =
                selectedNormalized != null && hsvToHex(hue, sat, value).equals(selectedNormalized, ignoreCase = true)
            if (!pickerOpen || !matchesCurrentHsv) {
                val hsv = hexToHsv(selectedNormalized)
                hue = hsv.first
                sat = hsv.second
                value = hsv.third
                hexEdited = false
                hexInput = (selectedNormalized ?: hsvToHex(hsv.first, hsv.second, hsv.third)).uppercase()
            }
            if (selectedNormalized != null && !isDefaultArtistSwatch(selectedNormalized)) {
                rememberRecentPhotoHexColor(selectedNormalized)
            }
        }
    }

    LaunchedEffect(lastHsvEmittedHex) {
        val emitted = lastHsvEmittedHex ?: return@LaunchedEffect
        delay(500)
        rememberRecentPhotoHexColor(emitted)
    }

    val customHex = selectedNormalized?.takeIf { hex ->
        parseHexColorOrNull(hex) != null && !isDefaultArtistSwatch(hex)
    }
    val edit = photoHexEdit(hexInput, hexEdited, selectedNormalized)
    val typedNormalized = edit.color
    val typedPreviewColor = remember(typedNormalized) { parseHexColorOrNull(typedNormalized) }
    val hexInputInvalid = !edit.canFinish
    val recentCustomColors = recentPhotoHexColors.filterNot(::isDefaultArtistSwatch)

    fun selectSwatch(normalized: String) {
        if (!enabled) return
        hexEdited = false
        focus.clearFocus()
        val hsv = hexToHsv(normalized)
        hue = hsv.first
        sat = hsv.second
        value = hsv.third
        hexInput = normalized.uppercase()
        lastHsvEmittedHex = null
        rememberRecentPhotoHexColor(normalized)
        // Selecting the current color can also enable an inactive stroke or outline.
        onSelect(normalized)
    }

    fun commitTypedHex() {
        typedNormalized?.let(::selectSwatch)
    }

    fun closePicker() {
        focus.clearFocus()
        hexEdited = false
        if (lastHsvEmittedHex != null) {
            rememberRecentPhotoHexColor(hsvToHex(hue, sat, value))
            lastHsvEmittedHex = null
        }
        hexInput = hsvToHex(hue, sat, value).uppercase()
        pickerOpen = false
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onPickFromCanvas != null) {
                Box(
                    Modifier.size(30.dp)
                        .clip(CircleShape)
                        .background(if (pickingColor) HearthColors.ember else HearthColors.surface3)
                        .border(
                            if (pickingColor) 2.dp else 1.dp,
                            if (pickingColor) HearthColors.ember else HearthColors.line.copy(alpha = .85f),
                            CircleShape,
                        )
                        .clickable(enabled = enabled, role = Role.Button) {
                            haptic.hearthTick()
                            onPickFromCanvas()
                        }
                        .hearthTag("craft.swatch.eyedropper"),
                    contentAlignment = Alignment.Center,
                ) {
                    HearthIcon(
                        HearthIconName.Eyedropper,
                        photoSwatchCopy("Pick color from photo", "اختيار لون من الصورة", "从照片取色"),
                        Modifier.size(15.dp),
                        tint = if (pickingColor) HearthColors.background else HearthColors.textPrimary,
                    )
                }
            }
            val pickerDescription = photoSwatchCopy("Custom color", "لون مخصص", "自定义颜色")
            Box(
                Modifier.size(30.dp)
                    .clip(CircleShape)
                    .border(
                        if (pickerOpen) 2.dp else 1.dp,
                        if (pickerOpen) HearthColors.textPrimary else HearthColors.line.copy(alpha = .85f),
                        CircleShape,
                    )
                    .padding(2.dp)
                    .clip(CircleShape)
                    .background(Brush.sweepGradient(hueSpectrumColors))
                    .semantics {
                        contentDescription = pickerDescription
                        selected = pickerOpen
                    }
                    .clickable(enabled = enabled, role = Role.Button) {
                        haptic.hearthTick()
                        if (pickerOpen) closePicker() else pickerOpen = true
                    }
                    .hearthTag("craft.swatch.hsv_picker"),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(11.dp)
                        .clip(CircleShape)
                        .background(if (pickerOpen) hsvToColor(hue, sat, value) else HearthColors.surface1),
                )
            }
            if (customHex != null) {
                val customColor = parseHexColorOrNull(customHex)!!
                AnimatedColorSwatchDot(
                    color = customColor,
                    hex = customHex,
                    isSelected = true,
                    enabled = enabled,
                    tag = "craft.swatch.custom",
                ) { selectSwatch(customHex) }
            }
            photoArtistSwatches.forEach { (hex, color) ->
                val isSelected = hex.equals(selectedNormalized ?: selectedHex, ignoreCase = true)
                AnimatedColorSwatchDot(
                    color = color,
                    hex = hex,
                    isSelected = isSelected,
                    enabled = enabled,
                    tag = hearthSafeTag("craft.swatch", hex.removePrefix("#")),
                ) { selectSwatch(hex) }
            }
        }
        AnimatedVisibility(
            visible = pickerOpen && enabled,
            enter = expandVertically(hearthGentleSpring()) + fadeIn(hearthMotionSpec(HearthMotion.standardMillis)),
            exit = shrinkVertically(hearthMotionSpec(HearthMotion.standardMillis)) + fadeOut(hearthMotionSpec(HearthMotion.quickMillis)),
        ) {
            val drawerCardShape = RoundedCornerShape(10.dp)
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PhotoHsvColorPickerCard(
                    hue = hue,
                    sat = sat,
                    value = value,
                    onChange = { nh, ns, nv ->
                        hue = nh
                        sat = ns
                        value = nv
                        val nextHex = hsvToHex(nh, ns, nv)
                        hexEdited = false
                        lastHsvEmittedHex = nextHex
                        hexInput = nextHex.uppercase()
                        onSelect(nextHex)
                    },
                    canFinish = enabled && edit.canFinish,
                    onDone = {
                        if (hexEdited) commitTypedHex()
                        closePicker()
                    },
                )
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(drawerCardShape)
                        .background(HearthColors.surface2)
                        .border(1.dp, HearthColors.line.copy(alpha = 0.65f), drawerCardShape)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val previewDesc = typedNormalized ?: photoSwatchCopy(
                            "Invalid hex color",
                            "رمز لون غير صالح",
                            "无效色值",
                        )
                        Box(
                            Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(typedPreviewColor ?: HearthColors.surface3)
                                .border(
                                    width = if (hexInputInvalid) 1.5.dp else 1.dp,
                                    color = when {
                                        hexInputInvalid -> HearthColors.danger
                                        typedPreviewColor != null -> HearthColors.line
                                        else -> HearthColors.line.copy(alpha = 0.65f)
                                    },
                                    shape = CircleShape,
                                )
                                .semantics { contentDescription = previewDesc }
                                .hearthTag("craft.swatch.hex_preview"),
                        )
                        HearthTextField(
                            value = hexInput,
                            onValueChange = { raw ->
                                hexEdited = true
                                hexInput = raw.replace("\r", "").replace("\n", "").take(16)
                            },
                            label = photoSwatchCopy("Hex #RRGGBB", "لون #RRGGBB", "色值 #RRGGBB"),
                            modifier = Modifier
                                .weight(1f)
                                .hearthTag("craft.swatch.hex_input"),
                            enabled = enabled,
                            error = if (hexInputInvalid) {
                                photoSwatchCopy(
                                    "Use #RGB or #RRGGBB",
                                    "استخدم #RGB أو #RRGGBB",
                                    "请输入 #RGB 或 #RRGGBB",
                                )
                            } else {
                                null
                            },
                            singleLine = true,
                            numeric = true,
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Characters,
                                autoCorrectEnabled = false,
                                keyboardType = KeyboardType.Ascii,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(
                                onDone = { commitTypedHex() },
                            ),
                        )
                        HearthButton(
                            label = photoSwatchCopy("Apply", "تطبيق", "应用"),
                            onClick = { commitTypedHex() },
                            modifier = Modifier.hearthTag("craft.swatch.hex_apply"),
                            variant = HearthButtonVariant.Primary,
                            enabled = enabled && edit.needsApply,
                            compact = true,
                        )
                    }
                    if (recentCustomColors.isNotEmpty()) {
                        Column(
                            Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                photoSwatchCopy("Recent colors", "الألوان الأخيرة", "最近使用"),
                                style = HearthType.caption,
                                color = HearthColors.textSecondary,
                            )
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .hearthTag("craft.swatch.recent_row"),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                recentCustomColors.forEach { recentHex ->
                                    val recentColor = parseHexColorOrNull(recentHex) ?: return@forEach
                                    AnimatedColorSwatchDot(
                                        color = recentColor,
                                        hex = recentHex,
                                        isSelected = recentHex.equals(selectedNormalized, ignoreCase = true),
                                        enabled = enabled,
                                        tag = hearthSafeTag("craft.swatch.recent", recentHex.removePrefix("#")),
                                    ) { selectSwatch(recentHex) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AnimatedColorSwatchDot(
    color: Color,
    hex: String,
    isSelected: Boolean,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = when {
            pressed && enabled -> 0.86f
            isSelected -> 1.12f
            else -> 1f
        },
        animationSpec = hearthSnappySpring(visibilityThreshold = 0.005f),
        label = "swatch scale",
    )
    Box(
        Modifier.size(30.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .border(
                if (isSelected) 2.dp else 1.dp,
                if (isSelected) HearthColors.ember else HearthColors.line.copy(alpha = .85f),
                CircleShape,
            )
            .padding(if (isSelected) 3.dp else 2.dp)
            .clip(CircleShape)
            .background(color)
            .semantics {
                this.selected = isSelected
                this.contentDescription = hex
            }
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = interaction,
                indication = null,
            ) {
                haptic.hearthTick()
                onClick()
            }
            .hearthTag(tag),
    )
}

@Composable
private fun PhotoHsvColorPickerCard(
    hue: Float,
    sat: Float,
    value: Float,
    onChange: (Float, Float, Float) -> Unit,
    canFinish: Boolean,
    onDone: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val latestHue by rememberUpdatedState(hue)
    val latestSat by rememberUpdatedState(sat)
    val latestVal by rememberUpdatedState(value)
    val latestOnChange by rememberUpdatedState(onChange)
    val activeHex = remember(hue, sat, value) { hsvToHex(hue, sat, value).uppercase() }
    val activeColor = remember(hue, sat, value) { hsvToColor(hue, sat, value) }
    val pureHueColor = remember(hue) { hsvToColor(hue, 1f, 1f) }
    var svSize by remember { mutableStateOf(IntSize.Zero) }
    var hueSize by remember { mutableStateOf(IntSize.Zero) }
    val padShape = RoundedCornerShape(10.dp)

    Column(
        Modifier
            .fillMaxWidth()
            .clip(padShape)
            .background(HearthColors.surface2)
            .border(1.dp, HearthColors.line.copy(alpha = 0.65f), padShape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 2D Saturation x Value pad
        Box(
            Modifier
                .fillMaxWidth()
                .height(112.dp)
                .clip(RoundedCornerShape(8.dp))
                .border(1.dp, HearthColors.line.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                .hearthExcludeSystemBackGesture()
                .onSizeChanged { svSize = it }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (svSize.width <= 0 || svSize.height <= 0) return@awaitEachGesture
                        fun apply(pos: Offset) {
                            val ns = (pos.x / svSize.width.toFloat()).coerceIn(0f, 1f)
                            val nv = (1f - pos.y / svSize.height.toFloat()).coerceIn(0f, 1f)
                            latestOnChange(latestHue, ns, nv)
                        }
                        haptic.hearthTick()
                        apply(down.position)
                        down.consume()
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            apply(change.position)
                            change.consume()
                        }
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                drawRect(pureHueColor)
                drawRect(Brush.horizontalGradient(listOf(Color.White, Color.Transparent)))
                drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                val cx = sat * size.width
                val cy = (1f - value) * size.height
                drawCircle(Color.Black.copy(alpha = 0.7f), 9.dp.toPx(), Offset(cx, cy), style = Stroke(3.dp.toPx()))
                drawCircle(Color.White, 7.5.dp.toPx(), Offset(cx, cy), style = Stroke(2.dp.toPx()))
                drawCircle(activeColor, 5.5.dp.toPx(), Offset(cx, cy))
            }
        }
        // Hue spectrum bar
        Box(
            Modifier
                .fillMaxWidth()
                .height(26.dp)
                .clip(HearthShapes.pill)
                .border(1.dp, HearthColors.line.copy(alpha = 0.5f), HearthShapes.pill)
                .hearthExcludeSystemBackGesture()
                .onSizeChanged { hueSize = it }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (hueSize.width <= 0) return@awaitEachGesture
                        var lastBucket = -1
                        fun apply(x: Float) {
                            val nh = ((x / hueSize.width.toFloat()).coerceIn(0f, 1f) * 360f).coerceIn(0f, 359.5f)
                            val bucket = (nh / 30f).toInt()
                            if (bucket != lastBucket) {
                                lastBucket = bucket
                                haptic.hearthTick()
                            }
                            latestOnChange(nh, latestSat, latestVal)
                        }
                        apply(down.position.x)
                        down.consume()
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            apply(change.position.x)
                            change.consume()
                        }
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                drawRect(Brush.horizontalGradient(hueSpectrumColors))
                val hx = (hue / 360f).coerceIn(0f, 1f) * size.width
                val hy = size.height / 2f
                drawCircle(Color.Black.copy(alpha = 0.65f), 9.dp.toPx(), Offset(hx, hy), style = Stroke(2.5.dp.toPx()))
                drawCircle(Color.White, 7.5.dp.toPx(), Offset(hx, hy), style = Stroke(2.dp.toPx()))
                drawCircle(pureHueColor, 5.5.dp.toPx(), Offset(hx, hy))
            }
        }
        // Hex readout + Done
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(activeColor)
                    .border(1.dp, HearthColors.line, CircleShape),
            )
            Text(activeHex, style = HearthType.numeric, color = HearthColors.textPrimary, modifier = Modifier.weight(1f))
            HearthChoiceChip(
                photoSwatchCopy("Done", "تم", "完成"), true, onDone,
                Modifier.hearthTag("craft.swatch.done"), enabled = canFinish,
            )
        }
    }
}

@Composable
private fun LiveBrushNibPreview(
    sizePx: Float,
    hardness: Float,
    opacity: Float,
    angleDeg: Float,
    roundness: Float,
    colorHex: String,
    isEraser: Boolean,
) {
    val col = if (isEraser) HearthColors.textPrimary else (parseHexColorOrNull(colorHex) ?: HearthColors.ember)
    val normR = ((sizePx - 1f) / 140f).coerceIn(0.14f, 1f)
    val shape = RoundedCornerShape(10.dp)
    Box(
        Modifier
            .size(44.dp)
            .clip(shape)
            .background(HearthColors.surface2)
            .border(1.dp, HearthColors.line.copy(alpha = 0.65f), shape),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val maxR = size.minDimension * 0.42f
            val r = (maxR * normR).coerceAtLeast(3.dp.toPx())
            val center = Offset(size.width / 2f, size.height / 2f)
            withTransform({
                rotate(degrees = -angleDeg, pivot = center)
                scale(scaleX = 1f, scaleY = roundness.coerceIn(0.15f, 1f), pivot = center)
            }) {
                if (isEraser) {
                    drawCircle(col.copy(alpha = 0.16f), r, center)
                    drawCircle(
                        col.copy(alpha = 0.85f),
                        r,
                        center,
                        style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))),
                    )
                } else {
                    val hardStop = (0.12f + hardness.coerceIn(0f, 1f) * 0.86f).coerceIn(0.12f, 0.98f)
                    val op = opacity.coerceIn(0.15f, 1f)
                    val brush = Brush.radialGradient(
                        0f to col.copy(alpha = op),
                        hardStop to col.copy(alpha = op),
                        1f to col.copy(alpha = 0f),
                        center = center,
                        radius = r,
                    )
                    drawCircle(brush, r, center)
                }
            }
        }
    }
}

private data class ProBrushPreset(
    val id: String,
    val command: String,
    val en: String,
    val ar: String,
    val zh: String,
    val defaultSize: Double = 36.0,
    val hardness: Double = 0.75,
    val opacity: Double = 1.0,
    val flow: Double = 1.0,
    val smoothing: Double = 0.2,
    val erase: Boolean = false,
    val brushExtras: JsonObject? = null,
)

internal fun photoDrawStudioSupports(id: String): Boolean =
    id in photoPaintPathCommands || proBrushPresets.any { it.command == id }

private val proBrushPresets: List<ProBrushPreset> = listOf(
    ProBrushPreset(
        id = "round",
        command = "paint.stroke",
        en = "Brush", ar = "فرشاة", zh = "画笔",
        defaultSize = 24.0, hardness = 0.85, opacity = 1.0, flow = 1.0, smoothing = 0.0,
    ),
    ProBrushPreset(
        id = "eraser",
        command = "paint.stroke",
        en = "Eraser", ar = "ممحاة", zh = "橡皮擦",
        defaultSize = 44.0, hardness = 0.65, opacity = 1.0, flow = 1.0, smoothing = 0.0, erase = true,
    ),
    ProBrushPreset(
        id = "history_eraser",
        command = "paint.historyBrush",
        en = "Restore", ar = "مسح للأصل", zh = "还原擦除",
        defaultSize = 44.0, hardness = 0.65, opacity = 1.0, flow = 1.0, smoothing = 0.0, erase = true,
    ),
    ProBrushPreset(
        id = "soft",
        command = "paint.stroke",
        en = "Soft", ar = "ناعم", zh = "柔边",
        defaultSize = 52.0, hardness = 0.0, opacity = 0.9, flow = 0.75, smoothing = 0.0,
    ),
    ProBrushPreset(
        id = "airbrush",
        command = "paint.stroke",
        en = "Airbrush", ar = "بخاخ ناعم", zh = "喷枪柔彩",
        defaultSize = 72.0, hardness = 0.0, opacity = 0.85, flow = 0.28, smoothing = 0.25,
        brushExtras = buildJsonObject {
            put("buildUp", true)
            put("buildUpRate", 28.0)
            put("spacing", 0.1)
        },
    ),
    ProBrushPreset(
        id = "ink",
        command = "paint.stroke",
        en = "Ink", ar = "حبر", zh = "墨水",
        defaultSize = 22.0, hardness = 1.0, opacity = 1.0, flow = 1.0, smoothing = 0.5,
        brushExtras = buildJsonObject {
            put("spacing", 0.08)
            putJsonObject("smoothing") { put("enabled", true); put("amount", 0.5); put("catchUp", true) }
        },
    ),
    ProBrushPreset(
        id = "qalam_naskh",
        command = "paint.stroke",
        en = "Qalam Naskh", ar = "قلم نسخ", zh = "纳斯赫书法笔",
        defaultSize = 36.0, hardness = 0.96, opacity = 1.0, flow = 1.0, smoothing = 0.45,
        brushExtras = buildJsonObject {
            put("roundness", 0.20)
            put("angle", 40.0)
            put("spacing", 0.05)
        },
    ),
    ProBrushPreset(
        id = "qalam_thuluth",
        command = "paint.stroke",
        en = "Qalam Thuluth", ar = "قلم ثلث", zh = "苏鲁斯书法笔",
        defaultSize = 48.0, hardness = 0.95, opacity = 1.0, flow = 1.0, smoothing = 0.5,
        brushExtras = buildJsonObject {
            put("roundness", 0.16)
            put("angle", 32.0)
            put("spacing", 0.05)
            put("pressureSize", true)
        },
    ),
    ProBrushPreset(
        id = "qalam_kufi",
        command = "paint.stroke",
        en = "Qalam Kufi", ar = "قلم كوفي", zh = "库法体平笔",
        defaultSize = 42.0, hardness = 1.0, opacity = 1.0, flow = 1.0, smoothing = 0.35,
        brushExtras = buildJsonObject {
            put("roundness", 0.28)
            put("angle", 45.0)
            put("spacing", 0.05)
        },
    ),
    ProBrushPreset(
        id = "watercolor",
        command = "paint.stroke",
        en = "Watercolor", ar = "ألوان مائية", zh = "水彩",
        defaultSize = 68.0, hardness = 0.35, opacity = 0.75, flow = 0.65, smoothing = 0.25,
        brushExtras = buildJsonObject {
            put("wetEdges", true)
            putJsonObject("texture") {
                put("enabled", true)
                put("depth", 0.45)
                put("scale", 1.0)
                putJsonObject("pattern") {
                    putJsonObject("procedural") { put("style", "paper"); put("size", 128); put("seed", 1) }
                }
            }
        },
    ),
    ProBrushPreset(
        id = "charcoal",
        command = "paint.stroke",
        en = "Charcoal", ar = "فحم", zh = "炭笔",
        defaultSize = 48.0, hardness = 0.55, opacity = 0.88, flow = 0.85, smoothing = 0.15,
        brushExtras = buildJsonObject {
            put("noise", true)
            put("roundness", 0.65)
            put("angle", 25.0)
            put("spacing", 0.16)
            putJsonObject("scattering") {
                put("enabled", true)
                put("count", 2)
                putJsonObject("scatter") { put("jitter", 0.35) }
            }
            putJsonObject("texture") {
                put("enabled", true)
                put("depth", 0.6)
                put("scale", 0.85)
                putJsonObject("pattern") {
                    putJsonObject("procedural") { put("style", "canvas"); put("size", 96); put("seed", 2) }
                }
            }
        },
    ),
    ProBrushPreset(
        id = "spray",
        command = "paint.stroke",
        en = "Spray", ar = "رذاذ", zh = "喷枪",
        defaultSize = 32.0, hardness = 0.25, opacity = 0.85, flow = 0.6, smoothing = 0.0,
        brushExtras = buildJsonObject {
            put("spacing", 0.35)
            putJsonObject("scattering") {
                put("enabled", true)
                put("bothAxes", true)
                put("count", 4)
                putJsonObject("scatter") { put("jitter", 2.0) }
            }
            putJsonObject("shapeDynamics") {
                put("enabled", true)
                putJsonObject("size") { put("jitter", 0.65); put("minimum", 0.2) }
            }
        },
    ),
    ProBrushPreset(
        id = "mixer",
        command = "paint.mixerBrush",
        en = "Oil Mixer", ar = "مزج زيتي", zh = "油画混合",
        defaultSize = 54.0,
    ),
    ProBrushPreset(
        id = "pencil",
        command = "paint.pencil",
        en = "Pencil", ar = "قلم رصاص", zh = "铅笔",
        defaultSize = 10.0, opacity = 1.0,
    ),
    ProBrushPreset(
        id = "bucket",
        command = "paint.bucket",
        en = "Bucket", ar = "تعبئة", zh = "油漆桶",
    ),
    ProBrushPreset(
        id = "gradient",
        command = "paint.gradient",
        en = "Gradient", ar = "تدرج", zh = "渐变",
    ),
)

private val brushBlendModes: List<Triple<String, String, String>> = listOf(
    Triple("normal", "Normal", "عادي"),
    Triple("multiply", "Multiply", "ضرب"),
    Triple("screen", "Screen", "شاشة"),
    Triple("overlay", "Overlay", "تراكب"),
    Triple("softLight", "Soft Light", "ضوء ناعم"),
    Triple("color", "Color", "لون"),
    Triple("behind", "Behind", "خلف"),
)

private val symmetryModes: List<Triple<String, String, String>> = listOf(
    Triple("off", "Off", "إيقاف"),
    Triple("vertical", "Vertical", "رأسي"),
    Triple("horizontal", "Horizontal", "أفقي"),
    Triple("dual", "4-Way", "رباعي"),
    Triple("diagonal", "Diagonal", "قطري"),
)

private fun buildPresetJson(
    preset: ProBrushPreset,
    existingColor: String,
    existingSize: Double?,
    existingMode: String?,
): JsonObject {
    val size = (existingSize ?: preset.defaultSize).coerceIn(1.0, 500.0)
    return when (preset.command) {
        "paint.mixerBrush" -> buildJsonObject {
            put("size", size)
            put("wet", 65)
            put("load", 50)
            put("mix", 60)
            put("flow", 80)
            put("color", existingColor)
        }
        "paint.pencil" -> buildJsonObject {
            put("size", size.coerceAtMost(120.0))
            put("opacity", preset.opacity)
            put("color", existingColor)
            put("mode", existingMode ?: "normal")
        }
        "paint.bucket" -> buildJsonObject {
            put("tolerance", 32)
            put("contiguous", true)
            put("antiAlias", true)
            put("opacity", 100)
            put("color", existingColor)
        }
        "paint.historyBrush" -> buildJsonObject {
            put("size", size)
            put("hardness", (preset.hardness * 100.0).roundToInt())
            put("opacity", (preset.opacity * 100.0).roundToInt().coerceIn(1, 100))
            put("flow", (preset.flow * 100.0).roundToInt().coerceIn(1, 100))
        }
        "paint.gradient" -> buildJsonObject {}
        else -> buildJsonObject {
            put("size", size)
            put("hardness", preset.hardness)
            put("opacity", preset.opacity)
            put("flow", preset.flow)
            put("smoothing", preset.smoothing)
            put("erase", preset.erase)
            if (!preset.erase) {
                put("color", existingColor)
                put("mode", existingMode ?: "normal")
            }
            val mergedBrush = (preset.brushExtras ?: JsonObject(emptyMap())).toMutableMap()
            mergedBrush["smoothing"] = buildJsonObject {
                put("enabled", preset.smoothing > 0.0)
                put("amount", preset.smoothing)
                put("catchUp", true)
                put("catchUpOnEnd", true)
            }
            put("brush", JsonObject(mergedBrush))
        }
    }
}

@Composable
internal fun PhotoDrawStudioPanel(
    state: CraftWorkspaceState,
    activeSymmetry: String,
    onSymmetryChange: (String) -> Unit,
    onAction: (CraftAction) -> Unit,
    pickingColor: Boolean = false,
    onPickColor: (String, String) -> Unit = { _, _ -> },
) {
    val availableCommands = remember(state.tools) {
        state.tools.filter { it.enabled && it.previewable }.map { it.id }.toSet()
    }
    if (state.selectedTool in photoPaintPathCommands) {
        CraftCommandForm(state, onAction, onClose = { onAction(CraftAction.SelectTool("paint.stroke")) })
        return
    }
    PhotoPaintPathActions(state, availableCommands, onAction)
    val presets = remember(availableCommands) {
        proBrushPresets.filter { it.command in availableCommands }
    }
    var selectedPresetId by rememberSaveable(state.projectId) {
        mutableStateOf(presets.firstOrNull { it.command == state.selectedTool }?.id ?: "round")
    }
    var savedColor by rememberSaveable(state.projectId) { mutableStateOf("#ff6b35") }
    var activeControl by rememberSaveable(state.projectId) { mutableStateOf("size") }
    val requestedPreset = presets.firstOrNull { it.id == selectedPresetId }
        ?: presets.firstOrNull { it.command == state.selectedTool }
        ?: presets.firstOrNull()
    val strokeSettings = state.parameters["paint.stroke"]
    val preset = if (requestedPreset?.command == "paint.stroke") {
        val resolved = remember(strokeSettings, requestedPreset.id) {
            photoStrokePresetId(requestedPreset.id, strokeSettings?.let(::parseCraftParameters))
        }
        presets.firstOrNull { it.id == resolved } ?: requestedPreset
    } else requestedPreset

    // Ensure the matching native command and sensible parameters are active whenever entering Draw.
    LaunchedEffect(state.projectId) {
        onAction(CraftAction.LoadBrushPresets)
    }
    LaunchedEffect(state.projectId, preset?.id, state.selectedTool) {
        val target = preset ?: return@LaunchedEffect
        if (state.selectedTool != target.command) {
            onAction(CraftAction.SelectTool(target.command))
        }
        val existing = state.parameters[target.command]?.let(::parseCraftParameters)
        if (existing == null || (target.command != "paint.gradient" && existing.isEmpty())) {
            val init = buildPresetJson(target, existingColor = savedColor, existingSize = null, existingMode = null)
            if (init.isNotEmpty()) onAction(CraftAction.Parameters(target.command, init.toString()))
        }
    }

    if (preset == null) {
        val canRasterize = state.tools.any { it.id == "layer.rasterize.layer" && it.enabled } && state.draftCount == 0
        val canNewLayer = state.tools.any { it.id == "layer.new.layer" && it.enabled } && state.draftCount == 0
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                state.text(
                    "Drawing needs a pixel layer. Create a new paint layer or rasterize this layer.",
                    "الرسم يتطلب طبقة بكسل. أنشئ طبقة رسم جديدة أو حوّل هذه الطبقة لبكسل.",
                    "绘画需要像素图层。请新建绘画图层或栅格化当前图层。",
                ),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (canNewLayer) {
                    HearthButton(
                        state.text("+ Paint layer", "+ طبقة رسم", "+ 新建绘画层"),
                        { onAction(CraftAction.Run("layer.new.layer")) },
                        variant = HearthButtonVariant.Secondary,
                        enabled = !state.busy,
                        compact = true,
                    )
                }
                if (canRasterize) {
                    HearthButton(
                        state.text("Rasterize", "تحويل لبكسل", "栅格化"),
                        { onAction(CraftAction.Run("layer.rasterize.layer")) },
                        variant = HearthButtonVariant.Quiet,
                        enabled = !state.busy,
                        compact = true,
                    )
                }
            }
        }
        return
    }

    val tool = state.tools.firstOrNull { it.id == preset.command }
    val rawParams = state.parameters[preset.command]
    val params = remember(rawParams, preset.id) {
        rawParams?.let(::parseCraftParameters)
            ?: buildPresetJson(preset, "#ff6b35", null, null)
    }
    val enabled = !state.busy && state.canvasGeometryStable && tool?.enabled == true &&
        "type.create" !in state.stagedTools && "layer.setProps" !in state.stagedTools

    fun updateParam(transform: MutableMap<String, JsonElement>.() -> Unit) {
        val map = params.toMutableMap()
        map.transform()
        onAction(CraftAction.Parameters(preset.command, JsonObject(map).toString()))
    }

    val currentColor = (params["color"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: savedColor
    LaunchedEffect(currentColor) {
        if (parseHexColorOrNull(currentColor) != null) savedColor = currentColor
    }
    val isHistoryBrush = preset.command == "paint.historyBrush"
    val currentSize = ((params["size"] as? JsonPrimitive)?.doubleOrNull ?: preset.defaultSize).toFloat().coerceIn(1f, 400f)
    val currentHardness = ((params["hardness"] as? JsonPrimitive)?.doubleOrNull?.let { if (isHistoryBrush || it > 1.0) it / 100.0 else it } ?: preset.hardness).toFloat().coerceIn(0f, 1f)
    val currentOpacity = ((params["opacity"] as? JsonPrimitive)?.doubleOrNull?.let { if (isHistoryBrush || it > 1.0) it / 100.0 else it } ?: preset.opacity).toFloat().coerceIn(0.05f, 1f)
    val currentFlow = ((params["flow"] as? JsonPrimitive)?.doubleOrNull?.let { if (isHistoryBrush || it > 1.0) it / 100.0 else it } ?: preset.flow).toFloat().coerceIn(0.05f, 1f)
    val currentSmoothing = ((params["smoothing"] as? JsonPrimitive)?.doubleOrNull ?: preset.smoothing).toFloat().coerceIn(0f, 1f)
    val currentMode = (params["mode"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "normal"
    val hasSymmetry = "paint.setSymmetry" in availableCommands

    val hasSelection = "select.deselect" !in state.stagedTools &&
        (state.photoSelectionBounds != null ||
            state.photoSelectionContext?.hasSelection == true ||
            state.stagedTools.any { it.startsWith("select.") && it != "select.deselect" })
    if (hasSelection) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                state.text(
                    "Drawing inside active selection only.",
                    "الرسم يتم داخل التحديد النشط فقط.",
                    "仅在当前选区内绘制。",
                ),
                style = HearthType.caption,
                color = HearthColors.ember,
                modifier = Modifier.weight(1f),
            )
            HearthButton(
                state.text("Clear ✕", "إلغاء ✕", "清除 ✕"),
                { onAction(CraftAction.ClearSelection) },
                variant = HearthButtonVariant.Secondary,
                enabled = !state.busy,
                compact = true,
            )
        }
    }

    // 1. Pro brush preset strip (+ custom image stamp & .abr import)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        presets.forEach { item ->
            val selected = item.id == preset.id && (params["preset"] == null)
            HearthChoiceChip(
                state.text(item.en, item.ar, item.zh),
                selected,
                {
                    selectedPresetId = item.id
                    if (state.selectedTool != item.command) onAction(CraftAction.SelectTool(item.command))
                    val carryMode = currentMode.takeIf { !item.erase && it != "clear" }
                    val next = buildPresetJson(item, currentColor, existingSize = null, existingMode = carryMode)
                    if (next.isNotEmpty()) onAction(CraftAction.Parameters(item.command, next.toString()))
                },
                Modifier.hearthTag(hearthSafeTag("craft.draw.preset", item.id)),
                enabled = !state.busy,
            )
        }
        if ("paint.stroke" in availableCommands) state.brushPresets.take(12).forEach { customName ->
            val selected = (params["preset"] as? JsonPrimitive)?.content == customName
            HearthChoiceChip(
                customName,
                selected,
                {
                    selectedPresetId = "soft"
                    if (state.selectedTool != "paint.stroke") onAction(CraftAction.SelectTool("paint.stroke"))
                    val next = buildJsonObject {
                        put("preset", customName)
                        put("size", currentSize.roundToInt().toDouble())
                        put("opacity", currentOpacity.toDouble())
                        put("color", currentColor)
                    }
                    onAction(CraftAction.Parameters("paint.stroke", next.toString()))
                },
                Modifier.hearthTag(hearthSafeTag("craft.draw.custom", customName)),
                enabled = !state.busy,
            )
        }
        HearthChoiceChip(
            state.text("+ Stamp", "+ ختم", "+ 导入印章"),
            false,
            { onAction(CraftAction.ImportBrushImage) },
            Modifier.hearthTag("craft.draw.import_stamp"),
            enabled = !state.busy,
        )
        HearthChoiceChip(
            state.text("+ .ABR", "+ فرش ABR", "+ 导入ABR"),
            false,
            { onAction(CraftAction.ImportBrushAbr) },
            Modifier.hearthTag("craft.draw.import_abr"),
            enabled = !state.busy,
        )
    }

    if (preset.command == "paint.gradient" && tool != null) {
        PhotoCraftGradient(state, tool, onAction)
        return
    }

    // 2. Color swatch dots + native Eyedropper (hidden for Eraser)
    if (!preset.erase) {
        PhotoColorSwatchRow(
            selectedHex = currentColor,
            enabled = enabled,
            onSelect = { hex -> updateParam { put("color", JsonPrimitive(hex)) } },
            pickingColor = pickingColor,
            onPickFromCanvas = { onPickColor(preset.command, "color") },
        )
    }

    // 3. Tool-specific instant controls
    when (preset.command) {
        "paint.bucket" -> {
            val tol = ((params["tolerance"] as? JsonPrimitive)?.doubleOrNull ?: 32.0).toFloat().coerceIn(0f, 255f)
            val contiguous = (params["contiguous"] as? JsonPrimitive)?.booleanOrNull ?: true
            HearthRulerSlider(
                tol,
                { v -> updateParam { put("tolerance", JsonPrimitive(v.roundToInt())) } },
                state.text("Tolerance", "التسامح", "容差"),
                "${tol.roundToInt()}",
                range = 0f..255f,
                step = 1f,
                enabled = enabled,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HearthChoiceChip(
                    state.text("Contiguous", "متصل", "连续"),
                    contiguous,
                    { updateParam { put("contiguous", JsonPrimitive(!contiguous)) } },
                    enabled = enabled,
                )
            }
        }
        "paint.mixerBrush" -> {
            val wet = ((params["wet"] as? JsonPrimitive)?.doubleOrNull ?: 65.0).toFloat().coerceIn(0f, 100f)
            val load = ((params["load"] as? JsonPrimitive)?.doubleOrNull ?: 50.0).toFloat().coerceIn(0f, 100f)
            val mix = ((params["mix"] as? JsonPrimitive)?.doubleOrNull ?: 60.0).toFloat().coerceIn(0f, 100f)
            val mFlow = ((params["flow"] as? JsonPrimitive)?.doubleOrNull ?: 80.0).toFloat().coerceIn(0f, 100f)
            val mixerControl = activeControl.takeIf { it in setOf("wet", "load", "mix", "flow") } ?: "size"
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    "size" to state.text("Size ${currentSize.roundToInt()}", "الحجم ${currentSize.roundToInt()}", "大小 ${currentSize.roundToInt()}"),
                    "wet" to state.text("Wet ${wet.roundToInt()}%", "رطوبة ${wet.roundToInt()}%", "潮湿 ${wet.roundToInt()}%"),
                    "load" to state.text("Load ${load.roundToInt()}%", "شحن ${load.roundToInt()}%", "载入 ${load.roundToInt()}%"),
                    "mix" to state.text("Mix ${mix.roundToInt()}%", "مزج ${mix.roundToInt()}%", "混合 ${mix.roundToInt()}%"),
                    "flow" to state.text("Flow ${mFlow.roundToInt()}%", "تدفق ${mFlow.roundToInt()}%", "流量 ${mFlow.roundToInt()}%"),
                ).forEach { (key, label) ->
                    HearthChoiceChip(label, mixerControl == key, { activeControl = key }, enabled = enabled)
                }
            }
            when (mixerControl) {
                "wet" -> HearthRulerSlider(wet, { v -> updateParam { put("wet", JsonPrimitive(v.roundToInt())) } },
                    state.text("Wetness", "الرطوبة", "潮湿"), "${wet.roundToInt()}%", range = 0f..100f, step = 1f, enabled = enabled, showHeader = false)
                "load" -> HearthRulerSlider(load, { v -> updateParam { put("load", JsonPrimitive(v.roundToInt())) } },
                    state.text("Paint load", "شحن اللون", "载入"), "${load.roundToInt()}%", range = 0f..100f, step = 1f, enabled = enabled, showHeader = false)
                "mix" -> HearthRulerSlider(mix, { v -> updateParam { put("mix", JsonPrimitive(v.roundToInt())) } },
                    state.text("Mix", "المزج", "混合"), "${mix.roundToInt()}%", range = 0f..100f, step = 1f, enabled = enabled, showHeader = false)
                "flow" -> HearthRulerSlider(mFlow, { v -> updateParam { put("flow", JsonPrimitive(v.roundToInt())) } },
                    state.text("Flow", "التدفق", "流量"), "${mFlow.roundToInt()}%", range = 0f..100f, step = 1f, enabled = enabled, showHeader = false)
                else -> HearthRulerSlider(currentSize, { v -> updateParam { put("size", JsonPrimitive(v.roundToInt().toDouble())) } },
                    state.text("Size", "الحجم", "大小"), "${currentSize.roundToInt()} px", range = 2f..300f, step = 1f, enabled = enabled, showHeader = false)
            }
        }
        else -> {
            // Paint Stroke / Pencil / Eraser compact instant slider switcher
            val brushObj = params["brush"] as? JsonObject
            val currentAngle = ((brushObj?.get("angle") as? JsonPrimitive)?.doubleOrNull ?: 0.0).toFloat().coerceIn(0f, 180f)
            val currentRoundness = ((brushObj?.get("roundness") as? JsonPrimitive)?.doubleOrNull ?: 1.0).toFloat().coerceIn(0.1f, 1f)
            fun updateBrushObj(mutate: MutableMap<String, JsonElement>.() -> Unit) {
                updateParam {
                    val inner = ((this["brush"] as? JsonObject) ?: JsonObject(emptyMap())).toMutableMap()
                    inner.mutate()
                    put("brush", JsonObject(inner))
                }
            }
            val ctrlKey = activeControl.takeIf {
                it in setOf("size", "opacity", "hardness", "flow", "smooth", "angle", "roundness", "blend", "symmetry") &&
                    (preset.command == "paint.stroke" ||
                        (preset.command == "paint.historyBrush" && it in setOf("size", "opacity", "hardness", "flow")) ||
                        it in setOf("size", "opacity", "blend", "symmetry")) &&
                    (!preset.erase || it != "blend") && (hasSymmetry || it != "symmetry")
            } ?: "size"

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LiveBrushNibPreview(
                    sizePx = currentSize,
                    hardness = currentHardness,
                    opacity = currentOpacity,
                    angleDeg = currentAngle,
                    roundness = currentRoundness,
                    colorHex = currentColor,
                    isEraser = preset.erase,
                )
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    HearthChoiceChip(
                        state.text("Size ${currentSize.roundToInt()}px", "الحجم ${currentSize.roundToInt()}", "大小 ${currentSize.roundToInt()}"),
                        ctrlKey == "size", { activeControl = "size" }, enabled = enabled,
                    )
                    HearthChoiceChip(
                        state.text("Opacity ${(currentOpacity * 100).roundToInt()}%", "عتامة ${(currentOpacity * 100).roundToInt()}%", "不透明度 ${(currentOpacity * 100).roundToInt()}%"),
                        ctrlKey == "opacity", { activeControl = "opacity" }, enabled = enabled,
                    )
                    if (preset.command == "paint.stroke" || isHistoryBrush) {
                        HearthChoiceChip(
                            state.text("Hard ${(currentHardness * 100).roundToInt()}%", "صلابة ${(currentHardness * 100).roundToInt()}%", "硬度 ${(currentHardness * 100).roundToInt()}%"),
                            ctrlKey == "hardness", { activeControl = "hardness" }, enabled = enabled,
                        )
                        HearthChoiceChip(
                            state.text("Flow ${(currentFlow * 100).roundToInt()}%", "تدفق ${(currentFlow * 100).roundToInt()}%", "流量 ${(currentFlow * 100).roundToInt()}%"),
                            ctrlKey == "flow", { activeControl = "flow" }, enabled = enabled,
                        )
                    }
                    if (preset.command == "paint.stroke") {
                        HearthChoiceChip(
                            state.text("Smooth ${(currentSmoothing * 100).roundToInt()}%", "ثبات ${(currentSmoothing * 100).roundToInt()}%", "平滑 ${(currentSmoothing * 100).roundToInt()}%"),
                            ctrlKey == "smooth", { activeControl = "smooth" }, enabled = enabled,
                        )
                        HearthChoiceChip(
                            state.text("Nib ${currentAngle.roundToInt()}°", "زاوية القلم ${currentAngle.roundToInt()}°", "笔尖角 ${currentAngle.roundToInt()}°"),
                            ctrlKey == "angle", { activeControl = "angle" }, enabled = enabled,
                        )
                        HearthChoiceChip(
                            state.text("Roundness ${(currentRoundness * 100).roundToInt()}%", "الاستدارة ${(currentRoundness * 100).roundToInt()}%", "圆度 ${(currentRoundness * 100).roundToInt()}%"),
                            ctrlKey == "roundness", { activeControl = "roundness" }, enabled = enabled,
                        )
                    }
                    if (!preset.erase) {
                        val modeLabel = brushBlendModes.firstOrNull { it.first == currentMode }?.second ?: currentMode
                        HearthChoiceChip(
                            state.text("Blend · $modeLabel", "دمج · $modeLabel", "混合 · $modeLabel"),
                            ctrlKey == "blend", { activeControl = "blend" }, enabled = enabled,
                        )
                    }
                    if (hasSymmetry) {
                        val symLabel = if (activeSymmetry == "off") state.text("Mirror", "تناظر", "对称")
                        else state.text("Mirror · $activeSymmetry", "تناظر", "对称")
                        HearthChoiceChip(symLabel, ctrlKey == "symmetry" || activeSymmetry != "off", { activeControl = "symmetry" }, enabled = enabled)
                    }
                }
            }

            when (ctrlKey) {
                "opacity" -> HearthRulerSlider(
                    currentOpacity * 100f,
                    { v ->
                        val out = if (isHistoryBrush) JsonPrimitive(v.roundToInt().coerceIn(1, 100)) else JsonPrimitive(round(v.toDouble()) / 100.0)
                        updateParam { put("opacity", out) }
                    },
                    state.text("Opacity", "العتامة", "不透明度"), "${(currentOpacity * 100).roundToInt()}%",
                    range = 5f..100f, step = 1f, enabled = enabled, showHeader = false,
                )
                "hardness" -> HearthRulerSlider(
                    currentHardness * 100f,
                    { v ->
                        val out = if (isHistoryBrush) JsonPrimitive(v.roundToInt().coerceIn(0, 100)) else JsonPrimitive(round(v.toDouble()) / 100.0)
                        updateParam { put("hardness", out) }
                    },
                    state.text("Hardness", "الصلابة", "硬度"), "${(currentHardness * 100).roundToInt()}%",
                    range = 0f..100f, step = 1f, enabled = enabled, showHeader = false,
                )
                "flow" -> HearthRulerSlider(
                    currentFlow * 100f,
                    { v ->
                        val out = if (isHistoryBrush) JsonPrimitive(v.roundToInt().coerceIn(1, 100)) else JsonPrimitive(round(v.toDouble()) / 100.0)
                        updateParam { put("flow", out) }
                    },
                    state.text("Flow", "التدفق", "流量"), "${(currentFlow * 100).roundToInt()}%",
                    range = 5f..100f, step = 1f, enabled = enabled, showHeader = false,
                )
                "smooth" -> HearthRulerSlider(
                    currentSmoothing * 100f,
                    { v ->
                        val amt = round(v.toDouble()) / 100.0
                        updateParam {
                            put("smoothing", JsonPrimitive(amt))
                            val inner = ((this["brush"] as? JsonObject) ?: JsonObject(emptyMap())).toMutableMap()
                            inner["smoothing"] = buildJsonObject {
                                put("enabled", amt > 0.0)
                                put("amount", amt)
                                put("catchUp", true)
                                put("catchUpOnEnd", true)
                            }
                            put("brush", JsonObject(inner))
                        }
                    },
                    state.text("Stabilizer", "مثبّت الخط", "防抖平滑"), "${(currentSmoothing * 100).roundToInt()}%",
                    range = 0f..100f, step = 1f, enabled = enabled, showHeader = false,
                )
                "angle" -> HearthRulerSlider(
                    currentAngle,
                    { v -> updateBrushObj { put("angle", JsonPrimitive(v.roundToInt().toDouble())) } },
                    state.text("Nib angle", "زاوية القلم", "笔尖角度"), "${currentAngle.roundToInt()}°",
                    range = 0f..180f, step = 1f, enabled = enabled, showHeader = false,
                )
                "roundness" -> HearthRulerSlider(
                    currentRoundness * 100f,
                    { v -> updateBrushObj { put("roundness", JsonPrimitive(round(v.toDouble()) / 100.0)) } },
                    state.text("Nib roundness", "استدارة القلم", "笔尖圆度"), "${(currentRoundness * 100).roundToInt()}%",
                    range = 10f..100f, step = 1f, enabled = enabled, showHeader = false,
                )
                "blend" -> Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    brushBlendModes.forEach { (id, en, ar) ->
                        HearthChoiceChip(
                            state.text(en, ar, en),
                            currentMode == id,
                            { updateParam { put("mode", JsonPrimitive(id)) } },
                            enabled = enabled,
                        )
                    }
                }
                "symmetry" -> Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    symmetryModes.forEach { (id, en, ar) ->
                        HearthChoiceChip(
                            state.text(en, ar, en),
                            activeSymmetry == id,
                            {
                                if (activeSymmetry != id) {
                                    onSymmetryChange(id)
                                    if (id == "off") {
                                        onAction(CraftAction.Gesture("paint.symmetryDisable", "{}"))
                                    } else {
                                        onAction(CraftAction.Gesture("paint.setSymmetry", """{"mode":"$id"}"""))
                                    }
                                }
                            },
                            enabled = enabled,
                        )
                    }
                }
                else -> HearthRulerSlider(
                    currentSize,
                    { v -> updateParam { put("size", JsonPrimitive(v.roundToInt().toDouble())) } },
                    state.text("Size", "الحجم", "大小"), "${currentSize.roundToInt()} px",
                    range = 2f..300f, step = 1f, enabled = enabled, showHeader = false,
                )
            }
        }
    }
}

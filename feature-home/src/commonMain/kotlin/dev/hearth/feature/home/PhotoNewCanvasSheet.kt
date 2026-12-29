package dev.hearth.feature.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*
import kotlin.math.ceil
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

const val PHOTO_NEW_CANVAS_MIN_SIDE: Int = 16
const val PHOTO_NEW_CANVAS_MAX_SIDE: Int = 8192
const val PHOTO_NEW_CANVAS_MAX_PIXELS: Long = 36_000_000L
const val PHOTO_NEW_CANVAS_DEFAULT_TITLE: String = "Untitled Canvas"
private const val PHOTO_NEW_CANVAS_MAX_TITLE_LENGTH: Int = 120

/**
 * Background fill options matching PhotoCraft's native `file.new` `background` parameter
 * (`"transparent"`, `"white"`, `"black"`, or `"#rrggbb"`).
 */
enum class PhotoCanvasBackground(val id: String, val nativeValue: String) {
    TRANSPARENT("transparent", "transparent"),
    WHITE("white", "white"),
    BLACK("black", "black"),
    DARK_STUDIO("dark_studio", "#1a1613"),
}

data class PhotoNewCanvasPreset(
    val id: String,
    val labelEn: String,
    val labelAr: String,
    val labelZh: String,
    val width: Int,
    val height: Int,
) {
    fun label(language: AppLanguage): String =
        when (language) {
            AppLanguage.EN -> labelEn
            AppLanguage.AR -> labelAr
            AppLanguage.ZH -> labelZh
        }
}

val photoNewCanvasPresets: List<PhotoNewCanvasPreset> =
    listOf(
        PhotoNewCanvasPreset(
            id = "ig_square",
            labelEn = "1080² IG",
            labelAr = "1080² إنستغرام",
            labelZh = "1080² 方形",
            width = 1080,
            height = 1080,
        ),
        PhotoNewCanvasPreset(
            id = "ig_portrait",
            labelEn = "1080×1350",
            labelAr = "1080×1350 طولي",
            labelZh = "1080×1350 竖图",
            width = 1080,
            height = 1350,
        ),
        PhotoNewCanvasPreset(
            id = "story_9_16",
            labelEn = "9:16 Story",
            labelAr = "9:16 قصة",
            labelZh = "9:16 竖屏故事",
            width = 1080,
            height = 1920,
        ),
        PhotoNewCanvasPreset(
            id = "full_hd",
            labelEn = "1920×1080",
            labelAr = "1920×1080 HD",
            labelZh = "1920×1080 全高清",
            width = 1920,
            height = 1080,
        ),
        PhotoNewCanvasPreset(
            id = "x_header",
            labelEn = "1500×500 X",
            labelAr = "1500×500 غلاف X",
            labelZh = "1500×500 横幅",
            width = 1500,
            height = 500,
        ),
        PhotoNewCanvasPreset(
            id = "sticker_512",
            labelEn = "512² Sticker",
            labelAr = "512² ملصق",
            labelZh = "512² 贴纸",
            width = 512,
            height = 512,
        ),
        PhotoNewCanvasPreset(
            id = "logo_2k",
            labelEn = "2048² Logo",
            labelAr = "2048² شعار",
            labelZh = "2048² 标志",
            width = 2048,
            height = 2048,
        ),
        PhotoNewCanvasPreset(
            id = "uhd_4k",
            labelEn = "4K",
            labelAr = "4K فائق",
            labelZh = "4K 超清",
            width = 3840,
            height = 2160,
        ),
        PhotoNewCanvasPreset(
            id = "a4_print",
            labelEn = "A4",
            labelAr = "A4 طباعة",
            labelZh = "A4 打印",
            width = 2480,
            height = 3508,
        ),
    )

data class PhotoNewCanvasSpec(
    val title: String,
    val width: Int,
    val height: Int,
    val background: PhotoCanvasBackground,
)

/** Mobile-safe canvas bounds: each side in 16..8192 px and total pixel count <= 36 MP. */
fun validatePhotoNewCanvasSize(width: Int?, height: Int?): Boolean {
    if (width == null || height == null) return false
    if (width !in PHOTO_NEW_CANVAS_MIN_SIDE..PHOTO_NEW_CANVAS_MAX_SIDE) return false
    if (height !in PHOTO_NEW_CANVAS_MIN_SIDE..PHOTO_NEW_CANVAS_MAX_SIDE) return false
    return width.toLong() * height.toLong() <= PHOTO_NEW_CANVAS_MAX_PIXELS
}

/**
 * Serializes [spec] into the exact JSON parameter object accepted by PhotoCraft's native
 * `file.new` command via `CraftEngine.create(parameters)`.
 */
fun buildPhotoNewCanvasJson(spec: PhotoNewCanvasSpec): String {
    require(validatePhotoNewCanvasSize(spec.width, spec.height)) {
        "Canvas dimensions ${spec.width}x${spec.height} must be within " +
            "$PHOTO_NEW_CANVAS_MIN_SIDE..$PHOTO_NEW_CANVAS_MAX_SIDE px and <= $PHOTO_NEW_CANVAS_MAX_PIXELS total pixels"
    }
    val resolvedName = spec.title.trim().ifEmpty { PHOTO_NEW_CANVAS_DEFAULT_TITLE }
    return buildJsonObject {
        put("width", spec.width)
        put("height", spec.height)
        put("mode", "rgb")
        put("depth", 8)
        put("resolution", 72)
        put("background", spec.background.nativeValue)
        put("name", resolvedName)
    }.toString()
}

internal fun formatCanvasAspectRatio(width: Int, height: Int): String {
    require(width > 0 && height > 0)
    val divisor = gcd(width, height)
    val rw = width / divisor
    val rh = height / divisor
    if (rw <= 32 && rh <= 32) return "$rw:$rh"
    return if (width >= height) "${formatHundredths(width, height)}:1"
    else "1:${formatHundredths(height, width)}"
}

internal fun formatCanvasMegapixels(width: Int, height: Int): String {
    require(width > 0 && height > 0)
    val pixels = width.toLong() * height.toLong()
    val tenths = ((pixels * 10L) + 500_000L) / 1_000_000L
    return if (tenths < 1L) {
        val hundredths = (((pixels * 100L) + 500_000L) / 1_000_000L).coerceAtLeast(1L)
        "0.${hundredths.toString().padStart(2, '0')} MP"
    } else {
        "${tenths / 10L}.${tenths % 10L} MP"
    }
}

private fun gcd(a: Int, b: Int): Int {
    var x = a
    var y = b
    while (y != 0) {
        val rem = x % y
        x = y
        y = rem
    }
    return x.coerceAtLeast(1)
}

private fun formatHundredths(numerator: Int, denominator: Int): String {
    val hundredths =
        ((numerator.toLong() * 100L) + (denominator.toLong() / 2L)) / denominator.toLong()
    val whole = hundredths / 100L
    val frac = (hundredths % 100L).toString().padStart(2, '0')
    return "$whole.$frac"
}

private fun sanitizeDimensionInput(raw: String): String =
    buildString(raw.length.coerceAtMost(5)) {
        for (ch in raw) {
            if (length >= 5) break
            when (ch) {
                in '0'..'9' -> append(ch)
                in '\u0660'..'\u0669' -> append(('0'.code + (ch.code - '\u0660'.code)).toChar())
            }
        }
    }

@Composable
fun PhotoNewCanvasSheet(
    language: AppLanguage,
    onDismiss: () -> Unit,
    onCreate: (PhotoNewCanvasSpec) -> Unit,
) {
    val copy = remember(language) { PhotoNewCanvasCopy(language) }
    val defaultPreset = photoNewCanvasPresets.first()
    var titleInput by rememberSaveable { mutableStateOf("") }
    var widthText by rememberSaveable { mutableStateOf(defaultPreset.width.toString()) }
    var heightText by rememberSaveable { mutableStateOf(defaultPreset.height.toString()) }
    var backgroundName by rememberSaveable { mutableStateOf(PhotoCanvasBackground.TRANSPARENT.name) }

    val selectedBackground =
        PhotoCanvasBackground.entries.firstOrNull { it.name == backgroundName }
            ?: PhotoCanvasBackground.TRANSPARENT
    val parsedWidth = widthText.toIntOrNull()
    val parsedHeight = heightText.toIntOrNull()
    val widthInBounds =
        parsedWidth != null && parsedWidth in PHOTO_NEW_CANVAS_MIN_SIDE..PHOTO_NEW_CANVAS_MAX_SIDE
    val heightInBounds =
        parsedHeight != null && parsedHeight in PHOTO_NEW_CANVAS_MIN_SIDE..PHOTO_NEW_CANVAS_MAX_SIDE
    val isValid = validatePhotoNewCanvasSize(parsedWidth, parsedHeight)
    val exceedsPixelBudget = widthInBounds && heightInBounds && !isValid
    val widthError = if (!widthInBounds) copy.sideRangeError else null
    val heightError = if (!heightInBounds) copy.sideRangeError else null
    val resolvedTitle = titleInput.trim().ifEmpty { PHOTO_NEW_CANVAS_DEFAULT_TITLE }
    val focusManager = LocalFocusManager.current
    val largeText = LocalDensity.current.fontScale >= 1.5f

    HearthSheet(
        title = copy.sheetTitle,
        onDismissRequest = onDismiss,
        closeLabel = copy.close,
        modifier = Modifier.hearthTag("home.new_canvas.sheet"),
        height = HearthSheetHeight.Full,
        footer = {
            HearthButton(
                label = copy.createCta(parsedWidth, parsedHeight, isValid),
                onClick = {
                    val w = parsedWidth
                    val h = parsedHeight
                    if (w != null && h != null && validatePhotoNewCanvasSize(w, h)) {
                        onCreate(
                            PhotoNewCanvasSpec(
                                title = resolvedTitle,
                                width = w,
                                height = h,
                                background = selectedBackground,
                            )
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth().hearthTag("home.new_canvas.create"),
                icon = HearthIconName.Add,
                variant = HearthButtonVariant.Primary,
                enabled = isValid,
            )
        },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            CanvasLivePreviewCard(
                title = resolvedTitle,
                width = parsedWidth,
                height = parsedHeight,
                isValid = isValid,
                exceedsPixelBudget = exceedsPixelBudget,
                background = selectedBackground,
                copy = copy,
            )

            HearthTextField(
                value = titleInput,
                onValueChange = { if (it.length <= PHOTO_NEW_CANVAS_MAX_TITLE_LENGTH) titleInput = it },
                label = copy.titleLabel,
                supportingText = copy.titleSupporting,
                modifier = Modifier.fillMaxWidth().hearthTag("home.new_canvas.title"),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    copy.presetsHeading,
                    style = HearthType.label,
                    color = HearthColors.textSecondary,
                    modifier = Modifier.semantics { heading() },
                )
                HearthChoiceRow(Modifier.fillMaxWidth().hearthTag("home.new_canvas.presets")) {
                    photoNewCanvasPresets.forEach { preset ->
                        val selected = parsedWidth == preset.width && parsedHeight == preset.height
                        HearthChoiceChip(
                            label = preset.label(language),
                            selected = selected,
                            onClick = {
                                widthText = preset.width.toString()
                                heightText = preset.height.toString()
                            },
                            modifier = Modifier.hearthTag("home.new_canvas.preset.${preset.id}"),
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        copy.dimensionsHeading,
                        style = HearthType.label,
                        color = HearthColors.textSecondary,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                    if (isValid && parsedWidth != null && parsedHeight != null) {
                        val metrics =
                            "${formatCanvasAspectRatio(parsedWidth, parsedHeight)} · ${formatCanvasMegapixels(parsedWidth, parsedHeight)}"
                        Text(
                            hearthLtrIsolate(metrics),
                            style = HearthType.numeric,
                            color = HearthColors.photo,
                            modifier = Modifier.hearthTag("home.new_canvas.metrics"),
                        )
                    }
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val swapDimensions = {
                        val prevWidth = widthText
                        widthText = heightText
                        heightText = prevWidth
                    }
                    if (maxWidth < 280.dp || largeText) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            HearthTextField(
                                value = widthText,
                                onValueChange = { widthText = sanitizeDimensionInput(it) },
                                label = copy.widthLabel,
                                modifier = Modifier.fillMaxWidth().hearthTag("home.new_canvas.width"),
                                error = widthError,
                                numeric = true,
                                keyboardOptions =
                                    KeyboardOptions(
                                        keyboardType = KeyboardType.Number,
                                        imeAction = ImeAction.Next,
                                    ),
                            )
                            HearthTextField(
                                value = heightText,
                                onValueChange = { heightText = sanitizeDimensionInput(it) },
                                label = copy.heightLabel,
                                modifier = Modifier.fillMaxWidth().hearthTag("home.new_canvas.height"),
                                error = heightError,
                                numeric = true,
                                keyboardOptions =
                                    KeyboardOptions(
                                        keyboardType = KeyboardType.Number,
                                        imeAction = ImeAction.Done,
                                    ),
                                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                            )
                            HearthButton(
                                label = copy.swapShort,
                                onClick = swapDimensions,
                                modifier = Modifier.fillMaxWidth().hearthTag("home.new_canvas.swap"),
                                icon = HearthIconName.Rotate,
                                variant = HearthButtonVariant.Secondary,
                                enabled = widthText.isNotEmpty() || heightText.isNotEmpty(),
                                compact = true,
                            )
                        }
                    } else {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            HearthTextField(
                                value = widthText,
                                onValueChange = { widthText = sanitizeDimensionInput(it) },
                                label = copy.widthLabel,
                                modifier = Modifier.weight(1f).hearthTag("home.new_canvas.width"),
                                error = widthError,
                                numeric = true,
                                keyboardOptions =
                                    KeyboardOptions(
                                        keyboardType = KeyboardType.Number,
                                        imeAction = ImeAction.Next,
                                    ),
                            )
                            HearthIconButton(
                                icon = HearthIconName.Rotate,
                                label = copy.swapDimensions,
                                onClick = swapDimensions,
                                modifier = Modifier.padding(top = 10.dp).hearthTag("home.new_canvas.swap"),
                                enabled = widthText.isNotEmpty() || heightText.isNotEmpty(),
                            )
                            HearthTextField(
                                value = heightText,
                                onValueChange = { heightText = sanitizeDimensionInput(it) },
                                label = copy.heightLabel,
                                modifier = Modifier.weight(1f).hearthTag("home.new_canvas.height"),
                                error = heightError,
                                numeric = true,
                                keyboardOptions =
                                    KeyboardOptions(
                                        keyboardType = KeyboardType.Number,
                                        imeAction = ImeAction.Done,
                                    ),
                                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                            )
                        }
                    }
                }
                if (exceedsPixelBudget) {
                    Text(
                        copy.pixelBudgetError,
                        style = HearthType.caption,
                        color = HearthColors.danger,
                        modifier = Modifier.hearthTag("home.new_canvas.budget_error"),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    copy.backgroundHeading,
                    style = HearthType.label,
                    color = HearthColors.textSecondary,
                    modifier = Modifier.semantics { heading() },
                )
                HearthChoiceRow(Modifier.fillMaxWidth().hearthTag("home.new_canvas.backgrounds")) {
                    PhotoCanvasBackground.entries.forEach { bg ->
                        CanvasBackgroundChoiceChip(
                            background = bg,
                            label = copy.backgroundLabel(bg),
                            selected = selectedBackground == bg,
                            onClick = { backgroundName = bg.name },
                            modifier = Modifier.hearthTag("home.new_canvas.bg.${bg.id}"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CanvasLivePreviewCard(
    title: String,
    width: Int?,
    height: Int?,
    isValid: Boolean,
    exceedsPixelBudget: Boolean,
    background: PhotoCanvasBackground,
    copy: PhotoNewCanvasCopy,
) {
    val ratio =
        if (width != null && height != null && width > 0 && height > 0) {
            (width.toFloat() / height.toFloat()).coerceIn(0.35f, 2.85f)
        } else {
            1f
        }
    val targetW = if (ratio >= 1f) 48.dp else (48f * ratio).dp.coerceAtLeast(16.dp)
    val targetH = if (ratio >= 1f) (48f / ratio).dp.coerceAtLeast(16.dp) else 48.dp
    val previewW by animateDpAsState(
        targetValue = targetW,
        animationSpec = hearthSnappySpring(),
        label = "canvas preview width",
    )
    val previewH by animateDpAsState(
        targetValue = targetH,
        animationSpec = hearthSnappySpring(),
        label = "canvas preview height",
    )
    val frameBorder =
        if (isValid) HearthColors.ember.copy(alpha = 0.65f) else HearthColors.danger.copy(alpha = 0.8f)

    Surface(
        Modifier.fillMaxWidth(),
        shape = HearthShapes.card,
        color = HearthColors.surface1,
        border = BorderStroke(1.dp, HearthColors.line),
    ) {
        Row(
            Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(56.dp)
                    .clip(HearthShapes.image)
                    .background(HearthColors.background)
                    .border(1.dp, HearthColors.line.copy(alpha = 0.6f), HearthShapes.image),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(previewW, previewH)
                        .clip(RoundedCornerShape(4.dp))
                        .border(1.dp, frameBorder, RoundedCornerShape(4.dp))
                ) {
                    CanvasBackgroundFill(
                        background = background,
                        modifier = Modifier.fillMaxSize(),
                        cellDp = 5f,
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    title,
                    style = HearthType.headline,
                    color = HearthColors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isValid && width != null && height != null) {
                    val summary =
                        "$width × $height px · ${formatCanvasAspectRatio(width, height)} · ${formatCanvasMegapixels(width, height)}"
                    Text(
                        hearthLtrIsolate(summary),
                        style = HearthType.numeric,
                        color = HearthColors.textSecondary,
                    )
                } else {
                    Text(
                        if (exceedsPixelBudget) copy.pixelBudgetError else copy.invalidSummary,
                        style = HearthType.caption,
                        color = HearthColors.danger,
                    )
                }
                Text(
                    copy.colorSpaceNote(copy.backgroundLabel(background)),
                    style = HearthType.caption,
                    color = HearthColors.textTertiary,
                )
            }
        }
    }
}

@Composable
private fun CanvasBackgroundChoiceChip(
    background: PhotoCanvasBackground,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    var focused by remember { mutableStateOf(false) }
    val scale by hearthPressScale(pressed, pressedScale = 0.955f)
    val bgColor by animateColorAsState(
        when {
            selected -> HearthColors.ember.copy(alpha = if (pressed) 0.24f else 0.16f)
            pressed -> HearthColors.surface3
            else -> HearthColors.surface2
        },
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "bg chip fill",
    )
    val borderColor by animateColorAsState(
        when {
            focused -> HearthColors.selection
            selected -> HearthColors.ember
            else -> HearthColors.line.copy(alpha = 0.7f)
        },
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "bg chip border",
    )
    val textColor by animateColorAsState(
        if (selected) HearthColors.textPrimary else HearthColors.textSecondary,
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "bg chip text",
    )
    Surface(
        onClick = {
            haptic.hearthTick()
            onClick()
        },
        interactionSource = interaction,
        shape = HearthShapes.pill,
        color = bgColor,
        border = BorderStroke(if (focused) 2.dp else 1.dp, borderColor),
        modifier =
            modifier
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .heightIn(min = 40.dp)
                .semantics {
                    this.selected = selected
                    this.role = Role.RadioButton
                }
                .onFocusChanged { focused = it.isFocused },
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(16.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .border(
                        1.dp,
                        if (selected) HearthColors.ember else HearthColors.line,
                        RoundedCornerShape(4.dp),
                    )
            ) {
                CanvasBackgroundFill(
                    background = background,
                    modifier = Modifier.fillMaxSize(),
                    cellDp = 4f,
                )
            }
            Text(label, color = textColor, style = HearthType.label)
            AnimatedVisibility(
                visible = selected,
                enter =
                    fadeIn(hearthMotionSpec(HearthMotion.quickMillis)) +
                        scaleIn(hearthSnappySpring(), initialScale = 0.6f) +
                        expandHorizontally(hearthMotionSpec(HearthMotion.standardMillis)),
                exit =
                    fadeOut(hearthMotionSpec(HearthMotion.quickMillis)) +
                        scaleOut(hearthMotionSpec(HearthMotion.quickMillis), targetScale = 0.6f) +
                        shrinkHorizontally(hearthMotionSpec(HearthMotion.standardMillis)),
            ) {
                HearthIcon(HearthIconName.Check, null, Modifier.size(14.dp), HearthColors.ember)
            }
        }
    }
}

@Composable
private fun CanvasBackgroundFill(
    background: PhotoCanvasBackground,
    modifier: Modifier = Modifier,
    cellDp: Float = 5f,
) {
    if (background == PhotoCanvasBackground.TRANSPARENT) {
        Canvas(modifier) {
            val cell = (cellDp * density).coerceAtLeast(2f)
            val light = Color(0xFF9C948C)
            val dark = Color(0xFF5C544D)
            val cols = ceil(size.width / cell).toInt()
            val rows = ceil(size.height / cell).toInt()
            for (r in 0 until rows) {
                for (c in 0 until cols) {
                    val left = c * cell
                    val top = r * cell
                    drawRect(
                        color = if ((r + c) % 2 == 0) light else dark,
                        topLeft = Offset(left, top),
                        size =
                            Size(
                                width = (size.width - left).coerceAtMost(cell),
                                height = (size.height - top).coerceAtMost(cell),
                            ),
                    )
                }
            }
        }
    } else {
        val fillColor =
            when (background) {
                PhotoCanvasBackground.WHITE -> Color(0xFFFFFFFF)
                PhotoCanvasBackground.BLACK -> Color(0xFF0A0A0A)
                PhotoCanvasBackground.DARK_STUDIO -> Color(0xFF1A1613)
                PhotoCanvasBackground.TRANSPARENT -> Color.Transparent
            }
        Box(modifier.background(fillColor))
    }
}

private class PhotoNewCanvasCopy(private val language: AppLanguage) {
    private fun text(en: String, ar: String, zh: String): String =
        when (language) {
            AppLanguage.EN -> en
            AppLanguage.AR -> ar
            AppLanguage.ZH -> zh
        }

    val sheetTitle
        get() = text("New Blank Canvas", "لوحة فارغة جديدة", "新建空白画布")

    val close
        get() = text("Close", "إغلاق", "关闭")

    val titleLabel
        get() = text("Canvas name (optional)", "اسم اللوحة (اختياري)", "画布名称（可选）")

    val titleSupporting
        get() =
            text(
                "Defaults to \"$PHOTO_NEW_CANVAS_DEFAULT_TITLE\" if left blank",
                "يُستخدم \"$PHOTO_NEW_CANVAS_DEFAULT_TITLE\" تلقائيًا إذا تُرك فارغًا",
                "留空时默认使用 \"$PHOTO_NEW_CANVAS_DEFAULT_TITLE\"",
            )

    val presetsHeading
        get() = text("Presets", "القوالب الجاهزة", "预设尺寸")

    val dimensionsHeading
        get() = text("Dimensions (px)", "الأبعاد (بكسل)", "尺寸（像素）")

    val widthLabel
        get() = text("Width", "العرض", "宽度")

    val heightLabel
        get() = text("Height", "الارتفاع", "高度")

    val swapDimensions
        get() = text("Swap width and height", "تبديل العرض والارتفاع", "互换宽高")

    val swapShort
        get() = text("Swap W↔H", "تبديل العرض ↔ الارتفاع", "互换 宽↔高")

    val backgroundHeading
        get() = text("Background", "الخلفية", "背景")

    val sideRangeError
        get() = text("16–8192 px", "16–8192 بكسل", "16–8192 像素")

    val pixelBudgetError
        get() =
            text(
                "Exceeds 36 MP mobile canvas limit",
                "يتجاوز حد اللوحة 36 ميغابكسل على الهاتف",
                "超出移动端 3600 万像素画布上限",
            )

    val invalidSummary
        get() =
            text(
                "Enter 16–8192 px (max 36 MP)",
                "أدخل بين 16 و8192 بكسل (بحد أقصى 36 ميغابكسل)",
                "请输入 16–8192 像素（上限 3600 万像素）",
            )

    fun backgroundLabel(bg: PhotoCanvasBackground): String =
        when (bg) {
            PhotoCanvasBackground.TRANSPARENT -> text("Transparent", "شفاف", "透明")
            PhotoCanvasBackground.WHITE -> text("White", "أبيض", "白色")
            PhotoCanvasBackground.BLACK -> text("Black", "أسود", "黑色")
            PhotoCanvasBackground.DARK_STUDIO -> text("Studio Dark", "داكن الاستوديو", "暗色工作室")
        }

    fun colorSpaceNote(backgroundName: String): String =
        when (language) {
            AppLanguage.EN -> "$backgroundName · RGB 8-bit · 72 PPI"
            AppLanguage.AR -> "$backgroundName · ${hearthLtrIsolate("RGB 8-bit · 72 PPI")}"
            AppLanguage.ZH -> "$backgroundName · RGB 8位 · 72 PPI"
        }

    fun createCta(width: Int?, height: Int?, valid: Boolean): String {
        if (!valid || width == null || height == null) {
            return text("Enter Valid Canvas Size", "أدخل أبعاد لوحة صالحة", "请输入有效画布尺寸")
        }
        return when (language) {
            AppLanguage.EN -> "Create $width × $height Canvas"
            AppLanguage.AR -> "إنشاء لوحة ${hearthLtrIsolate("$width × $height")}"
            AppLanguage.ZH -> "创建 $width × $height 画布"
        }
    }
}

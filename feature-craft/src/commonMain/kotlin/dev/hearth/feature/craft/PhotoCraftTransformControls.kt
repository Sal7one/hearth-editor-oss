package dev.hearth.feature.craft

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

/*
 * Dedicated visual controls for PhotoCraft's `edit.transform.warp` and `image.perspectiveCrop`
 * so users never have to type raw JSON coordinates or warp objects by hand.
 */

const val PHOTO_TRANSFORM_WARP = "edit.transform.warp"
const val PHOTO_PERSPECTIVE_CROP = "image.perspectiveCrop"

data class PhotoPerspectiveCorner(val x: Float, val y: Float)

data class PhotoPerspectiveQuad(
    val tl: PhotoPerspectiveCorner,
    val tr: PhotoPerspectiveCorner,
    val br: PhotoPerspectiveCorner,
    val bl: PhotoPerspectiveCorner,
) {
    val corners: List<PhotoPerspectiveCorner> get() = listOf(tl, tr, br, bl)

    fun withCorner(index: Int, pt: PhotoPerspectiveCorner): PhotoPerspectiveQuad = when (index) {
        0 -> copy(tl = pt)
        1 -> copy(tr = pt)
        2 -> copy(br = pt)
        else -> copy(bl = pt)
    }
}

fun photoPerspectiveDefaultQuad(width: Int, height: Int): PhotoPerspectiveQuad {
    val w = width.coerceAtLeast(1).toFloat()
    val h = height.coerceAtLeast(1).toFloat()
    return PhotoPerspectiveQuad(
        tl = PhotoPerspectiveCorner(0f, 0f),
        tr = PhotoPerspectiveCorner(w, 0f),
        br = PhotoPerspectiveCorner(w, h),
        bl = PhotoPerspectiveCorner(0f, h),
    )
}

fun photoPerspectiveQuadFromParams(params: JsonObject?, width: Int, height: Int): PhotoPerspectiveQuad {
    val fallback = photoPerspectiveDefaultQuad(width, height)
    val list = params?.get("corners") as? JsonArray ?: return fallback
    if (list.size != 4) return fallback
    val pts = list.mapNotNull { entry ->
        val pair = entry as? JsonArray ?: return@mapNotNull null
        val x = (pair.getOrNull(0) as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }?.toFloat()
        val y = (pair.getOrNull(1) as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }?.toFloat()
        if (x != null && y != null) PhotoPerspectiveCorner(x, y) else null
    }
    if (pts.size != 4) return fallback
    val quad = PhotoPerspectiveQuad(pts[0], pts[1], pts[2], pts[3])
    return if (photoPerspectiveQuadIsConvex(quad)) quad else fallback
}

fun photoPerspectiveQuadIsConvex(quad: PhotoPerspectiveQuad): Boolean {
    val pts = quad.corners
    var positive = 0
    var negative = 0
    for (i in 0 until 4) {
        val a = pts[i]
        val b = pts[(i + 1) % 4]
        val c = pts[(i + 2) % 4]
        val cross = (b.x - a.x).toDouble() * (c.y - b.y).toDouble() - (b.y - a.y).toDouble() * (c.x - b.x).toDouble()
        if (!cross.isFinite() || abs(cross) < 1.0) return false
        if (cross > 0.0) positive++ else negative++
    }
    if (positive != 4 && negative != 4) return false
    var area2 = 0.0
    for (i in 0 until 4) {
        val a = pts[i]
        val b = pts[(i + 1) % 4]
        area2 += a.x.toDouble() * b.y.toDouble() - b.x.toDouble() * a.y.toDouble()
    }
    return abs(area2) * 0.5 >= 4.0
}

fun photoPerspectiveQuadIsNeutral(quad: PhotoPerspectiveQuad, width: Int, height: Int): Boolean {
    val def = photoPerspectiveDefaultQuad(width, height)
    return quad.corners.zip(def.corners).all { (a, b) -> abs(a.x - b.x) < 0.5f && abs(a.y - b.y) < 0.5f }
}

fun photoPerspectiveQuadFromTilt(vTilt: Float, hTilt: Float, width: Int, height: Int): PhotoPerspectiveQuad {
    val w = width.coerceAtLeast(1).toDouble()
    val h = height.coerceAtLeast(1).toDouble()
    val vt = vTilt.coerceIn(-35f, 35f)
    val ht = hTilt.coerceIn(-35f, 35f)
    val topInset = (vt.coerceAtLeast(0f) / 100.0) * w * 0.45
    val bottomInset = ((-vt).coerceAtLeast(0f) / 100.0) * w * 0.45
    val leftInset = (ht.coerceAtLeast(0f) / 100.0) * h * 0.45
    val rightInset = ((-ht).coerceAtLeast(0f) / 100.0) * h * 0.45
    return PhotoPerspectiveQuad(
        tl = PhotoPerspectiveCorner(topInset.toFloat(), leftInset.toFloat()),
        tr = PhotoPerspectiveCorner((w - topInset).toFloat(), rightInset.toFloat()),
        br = PhotoPerspectiveCorner((w - bottomInset).toFloat(), (h - rightInset).toFloat()),
        bl = PhotoPerspectiveCorner(bottomInset.toFloat(), (h - leftInset).toFloat()),
    )
}

/** Apply the slider in the frame defined by the user's four pins. The native crop owns resampling. */
internal fun photoPerspectiveTiltWithinPins(
    pins: PhotoPerspectiveQuad,
    vertical: Float,
    horizontal: Float,
): PhotoPerspectiveQuad {
    if (!vertical.isFinite() || !horizontal.isFinite() || (vertical == 0f && horizontal == 0f)) return pins
    val inset = photoPerspectiveQuadFromTilt(vertical, horizontal, 1, 1)
    fun edge(a: PhotoPerspectiveCorner, b: PhotoPerspectiveCorner, t: Float) =
        PhotoPerspectiveCorner(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
    fun pin(p: PhotoPerspectiveCorner) =
        edge(edge(pins.tl, pins.tr, p.x), edge(pins.bl, pins.br, p.x), p.y)
    return PhotoPerspectiveQuad(pin(inset.tl), pin(inset.tr), pin(inset.br), pin(inset.bl))
}

fun photoPerspectiveQuadToParams(quad: PhotoPerspectiveQuad, width: Int, height: Int): JsonObject {
    val w = width.coerceAtLeast(1).toFloat()
    val h = height.coerceAtLeast(1).toFloat()
    fun round1(v: Float) = round(v * 10.0) / 10.0 + 0.0
    return buildJsonObject {
        putJsonArray("corners") {
            quad.corners.forEach { c ->
                addJsonArray {
                    add(round1(c.x.coerceIn(0f, w)))
                    add(round1(c.y.coerceIn(0f, h)))
                }
            }
        }
        put("interpolation", "bicubic")
    }
}

private val transformWarpStyles = listOf(
    Triple("arc", "Arc", "قوس"),
    Triple("arch", "Arch", "قنطرة"),
    Triple("arcUpper", "Arc Up", "قوس علوي"),
    Triple("arcLower", "Arc Down", "قوس سفلي"),
    Triple("wave", "Wave", "موجة"),
    Triple("flag", "Flag", "علم"),
    Triple("rise", "Rise", "صعود"),
    Triple("bulge", "Bulge", "انتفاخ"),
    Triple("fisheye", "Fisheye", "عين السمكة"),
    Triple("inflate", "Inflate", "تمدد"),
    Triple("squeeze", "Squeeze", "انضغاط"),
    Triple("twist", "Twist", "التفاف"),
    Triple("shellUpper", "Shell Up", "صدفة عليا"),
    Triple("shellLower", "Shell Down", "صدفة سفلى"),
)

@Composable
internal fun PhotoCraftWarpControl(
    state: CraftWorkspaceState,
    params: JsonObject,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val style = (params["style"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "arc"
    val bend = ((params["bend"] as? JsonPrimitive)?.doubleOrNull ?: 35.0).toFloat().coerceIn(-100f, 100f)
    val hDistort = ((params["hDistort"] as? JsonPrimitive)?.doubleOrNull ?: 0.0).toFloat().coerceIn(-100f, 100f)
    val vDistort = ((params["vDistort"] as? JsonPrimitive)?.doubleOrNull ?: 0.0).toFloat().coerceIn(-100f, 100f)
    val vertical = (params["vertical"] as? JsonPrimitive)?.booleanOrNull ?: false

    fun emit(
        nextStyle: String = style,
        nextBend: Int = bend.roundToInt(),
        nextH: Int = hDistort.roundToInt(),
        nextV: Int = vDistort.roundToInt(),
        nextVertical: Boolean = vertical,
    ) {
        val obj = buildJsonObject {
            put("style", nextStyle)
            put("bend", nextBend)
            if (nextH != 0) put("hDistort", nextH)
            if (nextV != 0) put("vDistort", nextV)
            if (nextVertical) put("vertical", true)
            put("interpolation", "bicubic")
        }
        onAction(CraftAction.Parameters(PHOTO_TRANSFORM_WARP, obj.toString()))
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            transformWarpStyles.forEach { (id, en, ar) ->
                HearthChoiceChip(
                    state.text(en, ar, en),
                    style == id,
                    { emit(nextStyle = id, nextBend = bend.roundToInt().takeIf { it != 0 } ?: 35) },
                    Modifier.hearthTag(hearthSafeTag("craft.warp.style", id)),
                    enabled = enabled,
                )
            }
        }
        HearthRulerSlider(
            bend,
            { emit(nextBend = it.roundToInt()) },
            state.text("Bend", "الانحناء", "弯曲"),
            "${bend.roundToInt()}%",
            range = -100f..100f,
            step = 1f,
            enabled = enabled,
        )
        HearthRulerSlider(
            hDistort,
            { emit(nextH = it.roundToInt()) },
            state.text("Horizontal perspective", "تشويه أفقي", "水平扭曲"),
            "${hDistort.roundToInt()}%",
            range = -100f..100f,
            step = 1f,
            enabled = enabled,
        )
        HearthRulerSlider(
            vDistort,
            { emit(nextV = it.roundToInt()) },
            state.text("Vertical perspective", "تشويه رأسي", "垂直扭曲"),
            "${vDistort.roundToInt()}%",
            range = -100f..100f,
            step = 1f,
            enabled = enabled,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthChoiceChip(
                state.text("Horizontal", "أفقي", "水平"),
                !vertical,
                { emit(nextVertical = false) },
                enabled = enabled,
            )
            HearthChoiceChip(
                state.text("Vertical", "عمودي", "垂直"),
                vertical,
                { emit(nextVertical = true) },
                enabled = enabled,
            )
        }
    }
}

@Composable
internal fun PhotoCraftPerspectiveCropControl(
    state: CraftWorkspaceState,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val canUnlockBg = state.tools.any { it.id == "layer.new.layerFromBackground" && it.enabled }
    val hasLockedBg = canUnlockBg || state.layers.any { it.isBackground }
    val hasCustomQuad = PHOTO_PERSPECTIVE_CROP in state.stagedTools
    val raw = state.parameters[PHOTO_PERSPECTIVE_CROP].takeIf { hasCustomQuad }
    var pinSource by rememberSaveable(state.projectId, state.revision) { mutableStateOf(raw) }
    var lastEmitted by rememberSaveable(state.projectId, state.revision) { mutableStateOf<String?>(null) }
    var verticalTilt by rememberSaveable(state.projectId, state.revision) { mutableFloatStateOf(0f) }
    var horizontalTilt by rememberSaveable(state.projectId, state.revision) { mutableFloatStateOf(0f) }
    val pins = remember(pinSource, state.width, state.height) {
        photoPerspectiveQuadFromParams(pinSource?.let(::parseCraftParameters), state.width, state.height)
    }

    // A new pin drag, undo or cancellation establishes a fresh baseline. Never compound slider
    // deltas or replace a hand-aligned crop with the document rectangle on the next adjustment.
    LaunchedEffect(raw, hasCustomQuad) {
        if (!hasCustomQuad || raw != lastEmitted) {
            pinSource = raw
            lastEmitted = null
            verticalTilt = 0f
            horizontalTilt = 0f
        }
    }

    fun applyCorners(vTilt: Float, hTilt: Float) {
        val quad = photoPerspectiveTiltWithinPins(pins, vTilt, hTilt)
        val params = photoPerspectiveQuadToParams(quad, state.width, state.height)
        // Reject a degenerate shape after the same subpixel rounding the native command receives.
        val rounded = photoPerspectiveQuadFromParams(params, state.width, state.height)
        if (!photoPerspectiveQuadIsConvex(rounded) ||
            photoPerspectiveQuadToParams(rounded, state.width, state.height) != params
        ) return
        verticalTilt = vTilt.coerceIn(-35f, 35f)
        horizontalTilt = hTilt.coerceIn(-35f, 35f)
        val encoded = params.toString()
        lastEmitted = encoded
        onAction(CraftAction.Parameters(PHOTO_PERSPECTIVE_CROP, encoded))
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (hasLockedBg) {
            Row(
                Modifier.fillMaxWidth()
                    .clip(HearthShapes.field)
                    .background(HearthColors.ember.copy(alpha = 0.12f))
                    .border(1.dp, HearthColors.ember.copy(alpha = 0.45f), HearthShapes.field)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    state.text(
                        "Locked Background fills any uncovered border with solid white. Unlock BG first for transparent edges.",
                        "تعبّئ الخلفية المقفلة الحواف الفارغة بالأبيض. فكّ قفل الخلفية أولاً لحواف شفافة.",
                        "锁定的背景会用纯白填充空白边缘。先解锁背景即可保留透明边缘。",
                    ),
                    style = HearthType.caption,
                    color = HearthColors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (canUnlockBg && state.draftCount == 0) {
                    HearthButton(
                        state.text("Unlock BG", "فك الخلفية", "解锁背景"),
                        { onAction(CraftAction.LayerCommand("layer.new.layerFromBackground", "{}")) },
                        variant = HearthButtonVariant.Secondary,
                        compact = true,
                        enabled = !state.busy,
                    )
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HearthChoiceChip(
                state.text("Fix building tilt", "تصحيح ميل المباني", "校正仰拍"),
                verticalTilt > 5f && horizontalTilt == 0f,
                { applyCorners(16f, 0f) },
                enabled = enabled,
            )
            HearthChoiceChip(
                state.text("Keystone bottom", "منظور سفلي", "校正俯拍"),
                verticalTilt < -5f && horizontalTilt == 0f,
                { applyCorners(-16f, 0f) },
                enabled = enabled,
            )
            HearthChoiceChip(
                state.text("Skew left", "ميل يسار", "向左透视"),
                horizontalTilt > 5f,
                { applyCorners(0f, 14f) },
                enabled = enabled,
            )
            HearthChoiceChip(
                state.text("Skew right", "ميل يمين", "向右透视"),
                horizontalTilt < -5f,
                { applyCorners(0f, -14f) },
                enabled = enabled,
            )
            if (verticalTilt != 0f || horizontalTilt != 0f || hasCustomQuad) {
                HearthChoiceChip(
                    state.text("Reset", "إعادة", "重置"),
                    false,
                    {
                        pinSource = null
                        lastEmitted = null
                        verticalTilt = 0f
                        horizontalTilt = 0f
                        onAction(CraftAction.RemoveDraft(PHOTO_PERSPECTIVE_CROP))
                    },
                    enabled = enabled,
                )
            }
        }
        HearthRulerSlider(
            verticalTilt,
            { applyCorners(it, horizontalTilt) },
            state.text("Vertical keystone", "الميل الرأسي", "垂直透视"),
            "${verticalTilt.roundToInt()}%",
            range = -35f..35f,
            step = 1f,
            enabled = enabled,
            onEditValue = if (verticalTilt != 0f && enabled) ({ applyCorners(0f, horizontalTilt) }) else null,
        )
        HearthRulerSlider(
            horizontalTilt,
            { applyCorners(verticalTilt, it) },
            state.text("Horizontal keystone", "الميل الأفقي", "水平透视"),
            "${horizontalTilt.roundToInt()}%",
            range = -35f..35f,
            step = 1f,
            enabled = enabled,
            onEditValue = if (horizontalTilt != 0f && enabled) ({ applyCorners(verticalTilt, 0f) }) else null,
        )
        Text(
            state.text(
                "Set the four corners on the photo. The sliders fine-tune that frame. Reset clears all four pins.",
                "حدّد الزوايا الأربع على الصورة ثم اضبط الإطار بالمؤشرات. إعادة الضبط تزيل جميع الدبابيس.",
                "在照片上设置四个角点，再用滑块微调此范围。重置会清除所有角点。",
            ),
            style = HearthType.caption,
            color = HearthColors.textSecondary,
        )
    }
}

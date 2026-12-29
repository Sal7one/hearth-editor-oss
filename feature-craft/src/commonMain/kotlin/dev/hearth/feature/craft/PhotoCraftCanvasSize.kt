package dev.hearth.feature.craft

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthShapes
import dev.hearth.core.ui.HearthType
import kotlin.math.max
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

private val canvasAnchors = listOf(
    listOf("topLeft", "top", "topRight"),
    listOf("left", "center", "right"),
    listOf("bottomLeft", "bottom", "bottomRight"),
)
private val canvasColors = listOf("transparent", "white", "black", "background", "foreground")
internal data class PhotoCanvasSettings(val width: Int, val height: Int, val anchor: String, val extensionColor: String)

internal data class PhotoCanvasPreset(val label: String, val width: Int, val height: Int)

internal fun photoCanvasPresetsFor(width: Int, height: Int): List<PhotoCanvasPreset> {
    val safeW = width.coerceIn(1, 300_000)
    val safeH = height.coerceIn(1, 300_000)
    val squareSide = max(safeW, safeH)
    val raw = buildList {
        val doubledW = (safeW.toLong() * 2L).coerceAtMost(300_000L).toInt()
        val doubledH = (safeH.toLong() * 2L).coerceAtMost(300_000L).toInt()
        if (doubledW != safeW || doubledH != safeH) add(PhotoCanvasPreset("2× (${doubledW}×${doubledH})", doubledW, doubledH))
        if (safeW != safeH) add(PhotoCanvasPreset("Square (${squareSide}²)", squareSide, squareSide))
        add(PhotoCanvasPreset("512²", 512, 512))
        add(PhotoCanvasPreset("1024²", 1024, 1024))
        add(PhotoCanvasPreset("1080²", 1080, 1080))
        add(PhotoCanvasPreset("2048²", 2048, 2048))
        add(PhotoCanvasPreset("16:9 · 1920×1080", 1920, 1080))
        add(PhotoCanvasPreset("9:16 · 1080×1920", 1080, 1920))
    }
    return raw.distinctBy { it.width to it.height }
}

/** The safe absolute-integer subset; leave relative values and custom native settings to Exact. */
internal fun photoCanvasSettings(params: JsonObject, width: Int, height: Int): PhotoCanvasSettings? {
    if (width !in 1..300_000 || height !in 1..300_000 ||
        params.keys.any { it !in setOf("width", "height", "relative", "anchor", "extensionColor") }) return null
    if (params.containsKey("relative") && (params["relative"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull != false) return null
    fun dimension(key: String, fallback: Int): Int? {
        val element = params[key] ?: return fallback
        val value = (element as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: return null
        return value.takeIf { it.isFinite() && it in 1.0..300_000.0 && it % 1.0 == 0.0 }?.toInt()
    }
    fun string(key: String, fallback: String): String? {
        val element = params[key] ?: return fallback
        return (element as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
    val anchor = string("anchor", "center") ?: return null
    val color = string("extensionColor", "background") ?: return null
    if (anchor !in canvasAnchors.flatten() || color !in canvasColors) return null
    return PhotoCanvasSettings(dimension("width", width) ?: return null, dimension("height", height) ?: return null, anchor, color)
}

/** A same-sized simple canvas has zero translation and does not extend the background. */
fun photoCanvasIsNeutral(params: JsonObject, width: Int, height: Int): Boolean =
    photoCanvasSettings(params, width, height)?.let { it.width == width && it.height == height } == true

internal fun photoCanvasUpdate(params: JsonObject, width: Int, height: Int, next: PhotoCanvasSettings): JsonObject? {
    if (photoCanvasSettings(params, width, height) == null || next.width !in 1..300_000 || next.height !in 1..300_000 ||
        next.anchor !in canvasAnchors.flatten() || next.extensionColor !in canvasColors) return null
    return buildJsonObject {
        params.forEach { (key, value) -> put(key, value) }
        put("width", next.width)
        put("height", next.height)
        put("anchor", next.anchor)
        put("extensionColor", next.extensionColor)
    }
}

internal fun photoCanvasCanReplace(staged: Set<String>): Boolean = staged.none { id ->
    val key = id.lowercase()
    key == "hearth.place" || key == "type.create" || key == "layer.setprops" ||
        (key != "image.canvassize" && (key.startsWith("image.crop") || key.startsWith("image.imagesize") ||
            key.startsWith("image.canvassize") || key.startsWith("image.imagerotation.") ||
            key.contains("rotatecanvas") || key.contains("perspectivecrop") || key.startsWith("edit.transform")))
}

/** Canvas resize adjusts the boundary, not image pixels; edits remain pending until Apply. */
@Composable
internal fun PhotoCraftCanvasSize(state: CraftWorkspaceState, tool: CraftTool, onAction: (CraftAction) -> Unit) {
    if (!state.photo || tool.id != "image.canvasSize") return
    val rawSaved = state.parameters[tool.id]
    val params = parseCraftParameters(rawSaved ?: craftDefaultParameters(tool.parameters))
    val current = params?.let { photoCanvasSettings(it, state.width, state.height) }
    val compatible = photoCanvasCanReplace(state.stagedTools)
    val enabled = !state.busy && tool.enabled && tool.previewable && compatible && current != null
    val hasExplicitColor = params?.containsKey("extensionColor") == true
    val effectiveColor = if (!hasExplicitColor) "transparent" else current?.extensionColor ?: "transparent"
    val hasLockedBg = state.layers.any { it.isBackground } ||
        state.tools.any { it.id == "layer.new.layerFromBackground" && it.enabled }
    var stepSize by rememberSaveable(state.projectId) { mutableIntStateOf(10) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (params == null || current == null || !compatible) {
            Text(
                state.text(
                    "Apply other geometry changes first, or use Exact parameters for relative or custom values.",
                    "طبّق تغييرات الأبعاد الأخرى أولاً، أو استخدم المعاملات الدقيقة للقيم النسبية والمخصصة.",
                    "请先应用其他几何更改，或使用精确参数设置相对值和自定义值。",
                ),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
            return@Column
        }
        var liveW by remember(state.projectId, state.revision) { mutableIntStateOf(current.width) }
        var liveH by remember(state.projectId, state.revision) { mutableIntStateOf(current.height) }
        LaunchedEffect(current.width, current.height) {
            liveW = current.width
            liveH = current.height
        }

        fun update(next: PhotoCanvasSettings) {
            liveW = next.width
            liveH = next.height
            photoCanvasUpdate(params, state.width, state.height, next)?.let {
                onAction(CraftAction.Parameters(tool.id, it.toString()))
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                state.text(
                    "Canvas: $liveW × $liveH px",
                    "مساحة العمل: $liveW × $liveH بكسل",
                    "画布：$liveW × $liveH 像素",
                ),
                style = HearthType.label,
                color = HearthColors.textPrimary,
            )
            if (liveW != state.width || liveH != state.height) {
                HearthChoiceChip(
                    state.text("Reset (${state.width}×${state.height})", "إعادة", "重置"),
                    false,
                    { update(current.copy(width = state.width, height = state.height, extensionColor = effectiveColor)) },
                    enabled = enabled,
                )
            }
        }

        // Studio canvas size presets (Photoshop-style quick W x H setup)
        val presets = remember(state.width, state.height) { photoCanvasPresetsFor(state.width, state.height) }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            presets.forEach { preset ->
                HearthChoiceChip(
                    preset.label,
                    liveW == preset.width && liveH == preset.height,
                    {
                        update(current.copy(width = preset.width, height = preset.height, extensionColor = effectiveColor))
                    },
                    enabled = enabled,
                )
            }
        }

        // Step size selector + auto-select numeric fields with hold-to-repeat steppers
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                state.text("Step", "الخطوة", "步长"),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            listOf(1, 10, 50, 100).forEach { inc ->
                HearthChoiceChip(
                    "±$inc px",
                    stepSize == inc,
                    { stepSize = inc },
                    enabled = enabled,
                )
            }
        }

        PhotoNumericStepperRow(
            label = state.text("Width", "العرض", "宽度"),
            value = liveW,
            minValue = 1,
            maxValue = 300_000,
            step = stepSize,
            unit = "px",
            enabled = enabled,
            onValueCommit = { nw -> update(current.copy(width = nw, height = liveH, extensionColor = effectiveColor)) },
            allowNegative = false,
            resetValue = state.width,
        )
        PhotoNumericStepperRow(
            label = state.text("Height", "الارتفاع", "高度"),
            value = liveH,
            minValue = 1,
            maxValue = 300_000,
            step = stepSize,
            unit = "px",
            enabled = enabled,
            onValueCommit = { nh -> update(current.copy(width = liveW, height = nh, extensionColor = effectiveColor)) },
            allowNegative = false,
            resetValue = state.height,
        )

        Text(state.text("Anchor", "نقطة التثبيت", "锚点"), style = HearthType.label, color = HearthColors.textPrimary)
        canvasAnchors.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { anchor ->
                    val label = when (anchor) {
                        "topLeft" -> "↖"
                        "top" -> "↑"
                        "topRight" -> "↗"
                        "left" -> "←"
                        "center" -> "•"
                        "right" -> "→"
                        "bottomLeft" -> "↙"
                        "bottom" -> "↓"
                        else -> "↘"
                    }
                    HearthChoiceChip(
                        label,
                        current.anchor == anchor,
                        { update(current.copy(width = liveW, height = liveH, anchor = anchor, extensionColor = effectiveColor)) },
                        enabled = enabled,
                    )
                }
            }
        }

        Text(state.text("Added Canvas Fill", "لون الامتداد", "扩展填充"), style = HearthType.label, color = HearthColors.textPrimary)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            canvasColors.forEach { color ->
                val label = when (color) {
                    "transparent" -> state.text("Transparent", "شفاف", "透明")
                    "white" -> state.text("White", "أبيض", "白色")
                    "black" -> state.text("Black", "أسود", "黑色")
                    "background" -> state.text("BG Color", "لون الخلفية", "背景色")
                    else -> state.text("FG Color", "لون المقدمة", "前景色")
                }
                HearthChoiceChip(
                    label,
                    effectiveColor == color,
                    { update(current.copy(width = liveW, height = liveH, extensionColor = color)) },
                    enabled = enabled,
                )
            }
        }

        val expanding = liveW > state.width || liveH > state.height
        val infoMsg = when {
            hasLockedBg && effectiveColor == "transparent" && expanding ->
                state.text(
                    "Transparent extension automatically unlocks Background so you can move and transform freely. Tap Apply when ready.",
                    "الامتداد الشفاف يفك قفل الخلفية تلقائياً لتتمكن من تحريك الطبقة وتحويلها بحرية. اضغط تطبيق عند الانتهاء.",
                    "透明扩展将自动解锁背景，方便您自由移动和变换图层。完成后点击应用。",
                )
            hasLockedBg && effectiveColor != "transparent" ->
                state.text(
                    "Solid fill keeps Background locked and paints new margins opaque. Choose Transparent for clear alpha.",
                    "التعبئة المصمتة تُبقي الخلفية مقفلة وتملأ الحواف بلون صلب. اختر «شفاف» للحصول على خلفية شفافة.",
                    "纯色填充将保持背景锁定并填充不透明边距。选择「透明」可保留透明区域。",
                )
            else ->
                state.text(
                    "Changes canvas boundaries without scaling your artwork. Tap Apply to commit, then position layers freely.",
                    "يغيّر حدود اللوحة دون تكبير أو تصغير التصميم. اضغط تطبيق للحفظ ثم تحكّم بموضع الطبقات بحرية.",
                    "仅调整画布边界，不缩放图像内容。点击应用提交后即可自由定位图层。",
                )
        }
        Text(
            infoMsg,
            Modifier.fillMaxWidth()
                .clip(HearthShapes.field)
                .background(if (hasLockedBg && effectiveColor == "transparent" && expanding) HearthColors.ember.copy(alpha = 0.10f) else HearthColors.surface2)
                .border(
                    1.dp,
                    if (hasLockedBg && effectiveColor == "transparent" && expanding) HearthColors.ember.copy(alpha = 0.35f) else HearthColors.line.copy(alpha = 0.5f),
                    HearthShapes.field,
                )
                .padding(horizontal = 10.dp, vertical = 7.dp),
            style = HearthType.caption,
            color = if (hasLockedBg && effectiveColor == "transparent" && expanding) HearthColors.textPrimary else HearthColors.textSecondary,
        )
    }
}

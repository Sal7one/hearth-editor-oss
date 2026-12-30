package dev.hearth.feature.craft

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthIcon
import dev.hearth.core.ui.HearthIconButton
import dev.hearth.core.ui.HearthIconName
import dev.hearth.core.ui.HearthShapes
import dev.hearth.core.ui.HearthType
import dev.hearth.core.ui.hearthSafeTag
import dev.hearth.core.ui.hearthTag
import kotlin.math.abs
import kotlin.math.roundToLong

internal data class PhotoDocumentSummary(
    val width: Int,
    val height: Int,
    val megapixels: String,
    val aspectRatioLabel: String,
    val layerCount: Int,
    val visibleLayers: Int,
    val hiddenLayers: Int,
    val hasTransparencyRisk: Boolean,
    val layerTypeCounts: Map<String, Int>,
    val activeLayerName: String?,
    val activeLayerType: String?,
    val hasSelection: Boolean,
)

private val friendlyAspectRatios: List<Pair<Int, Int>> = listOf(
    16 to 9,
    9 to 16,
    4 to 5,
    5 to 4,
    1 to 1,
    3 to 1,
    1 to 3,
    3 to 2,
    2 to 3,
    4 to 3,
    3 to 4,
    16 to 10,
    10 to 16,
    21 to 9,
    9 to 21,
    2 to 1,
    1 to 2,
    5 to 7,
    7 to 5,
)

private val canonicalLayerTypeOrder: List<String> = listOf(
    "Pixel",
    "Shape",
    "Type",
    "Smart Object",
    "Adjustment",
    "Group",
)

private fun photoGcd(a: Int, b: Int): Int {
    var x = abs(a)
    var y = abs(b)
    while (y != 0) {
        val t = x % y
        x = y
        y = t
    }
    return if (x == 0) 1 else x
}

internal fun formatPhotoMegapixels(width: Int, height: Int): String {
    if (width <= 0 || height <= 0) return "0.00 MP"
    val pixels = width.toLong() * height.toLong()
    val hundredths = (pixels.toDouble() / 1_000_000.0 * 100.0).roundToLong()
    if (hundredths == 0L) return "<0.01 MP"
    val whole = hundredths / 100L
    val frac = (hundredths % 100L).toInt()
    val fracText = if (frac < 10) "0$frac" else "$frac"
    return "$whole.$fracText MP"
}

internal fun formatPhotoAspectRatio(width: Int, height: Int): String {
    if (width <= 0 || height <= 0) return "—"
    val divisor = photoGcd(width, height)
    val rw = width / divisor
    val rh = height / divisor
    if (rw <= 32 && rh <= 32) return "$rw:$rh"
    val actual = width.toDouble() / height.toDouble()
    var bestLabel: String? = null
    var bestError = 0.01
    for ((sw, sh) in friendlyAspectRatios) {
        val target = sw.toDouble() / sh.toDouble()
        val relError = abs(actual - target) / target
        if (relError <= bestError) {
            bestError = relError
            bestLabel = "$sw:$sh"
        }
    }
    return bestLabel ?: "$rw:$rh"
}

private fun normalizePhotoLayerType(raw: String): String {
    val trimmed = raw.trim()
    return when (trimmed.lowercase()) {
        "", "pixel", "raster", "bitmap" -> "Pixel"
        "shape", "vector" -> "Shape"
        "type", "text" -> "Type"
        "smart object", "smartobject", "smart_object" -> "Smart Object"
        "adjustment" -> "Adjustment"
        "group" -> "Group"
        else -> trimmed
    }
}

internal fun summarizePhotoDocument(state: CraftWorkspaceState): PhotoDocumentSummary {
    val width = state.width.coerceAtLeast(0)
    val height = state.height.coerceAtLeast(0)
    val rawCounts = HashMap<String, Int>()
    var visible = 0
    var hidden = 0
    for (layer in state.layers) {
        if (layer.visible) visible++ else hidden++
        val canonical = normalizePhotoLayerType(layer.type)
        rawCounts[canonical] = (rawCounts[canonical] ?: 0) + 1
    }
    val orderedCounts = LinkedHashMap<String, Int>()
    for (kind in canonicalLayerTypeOrder) {
        val count = rawCounts.remove(kind) ?: 0
        if (count > 0) orderedCounts[kind] = count
    }
    for ((kind, count) in rawCounts.entries.sortedBy { it.key.lowercase() }) {
        if (count > 0) orderedCounts[kind] = count
    }
    val active = state.layers.firstOrNull { it.selected }
    val hasTransparencyRisk = state.layers.any { it.isBackground } ||
        state.tools.any { it.id == "layer.new.layerFromBackground" && it.enabled }
    val hasSelection = "select.deselect" !in state.stagedTools &&
        (state.photoSelectionBounds != null ||
            state.photoSelectionContext?.hasSelection == true ||
            state.stagedTools.any { it.startsWith("select.") && it != "select.deselect" })

    return PhotoDocumentSummary(
        width = width,
        height = height,
        megapixels = formatPhotoMegapixels(width, height),
        aspectRatioLabel = formatPhotoAspectRatio(width, height),
        layerCount = state.layers.size,
        visibleLayers = visible,
        hiddenLayers = hidden,
        hasTransparencyRisk = hasTransparencyRisk,
        layerTypeCounts = orderedCounts,
        activeLayerName = active?.name,
        activeLayerType = active?.type?.let(::normalizePhotoLayerType),
        hasSelection = hasSelection,
    )
}

private fun docInfoLayerTypeAccent(type: String): Color = when {
    type.equals("Type", ignoreCase = true) -> Color(0xFFF5B041)
    type.equals("Shape", ignoreCase = true) -> Color(0xFF4E8CFF)
    type.equals("Adjustment", ignoreCase = true) -> Color(0xFFA855F7)
    type.equals("Filter", ignoreCase = true) -> Color(0xFF38BDF8)
    type.equals("Group", ignoreCase = true) -> Color(0xFF4FD1C5)
    type.equals("Smart Object", ignoreCase = true) -> Color(0xFF34C759)
    else -> HearthColors.ember
}

private fun CraftWorkspaceState.localizedLayerType(type: String): String = when {
    type.equals("Pixel", ignoreCase = true) -> text("Pixel", "بكسل", "像素")
    type.equals("Shape", ignoreCase = true) -> text("Shape", "شكل", "形状")
    type.equals("Type", ignoreCase = true) -> text("Type", "نص", "文字")
    type.equals("Smart Object", ignoreCase = true) -> text("Smart Object", "كائن ذكي", "智能对象")
    type.equals("Adjustment", ignoreCase = true) -> text("Adjustment", "تعديل", "调整层")
    type.equals("Filter", ignoreCase = true) -> text("Filter", "مرشح", "滤镜图层")
    type.equals("Group", ignoreCase = true) -> text("Group", "مجموعة", "图层组")
    else -> type
}

private data class DocInfoCommandSpec(
    val id: String,
    val en: String,
    val ar: String,
    val zh: String,
    val warningEn: String? = null,
    val warningAr: String? = null,
    val warningZh: String? = null,
)

private val photoColorSpaceSpecs = listOf(
    DocInfoCommandSpec("image.mode.rgb", "RGB", "RGB", "RGB"),
    DocInfoCommandSpec(
        "image.mode.grayscale",
        "Grayscale",
        "تدرج رمادي",
        "灰度",
        warningEn = "Grayscale discards color channels (undoable).",
        warningAr = "يحذف التدرج الرمادي قنوات الألوان (قابل للتراجع).",
        warningZh = "灰度模式会移除色彩通道（可撤销）。",
    ),
    DocInfoCommandSpec(
        "image.mode.cmyk",
        "CMYK",
        "CMYK",
        "CMYK",
        warningEn = "CMYK remaps colors into print ink gamut.",
        warningAr = "يعيد CMYK ضبط الألوان لنطاق الطباعة.",
        warningZh = "CMYK 会按印刷色域重新映射色彩。",
    ),
    DocInfoCommandSpec("image.mode.lab", "Lab", "Lab", "Lab"),
)

private val photoBitDepthSpecs = listOf(
    DocInfoCommandSpec("image.mode.bits8", "8-bit", "8 بت", "8 位"),
    DocInfoCommandSpec(
        "image.mode.bits16",
        "16-bit",
        "16 بت",
        "16 位",
        warningEn = "16-bit boosts tonal precision with higher memory use.",
        warningAr = "يرفع 16 بت دقة التدرجات مع استهلاك ذاكرة أعلى.",
        warningZh = "16 位可提升色阶精度，但会增加内存占用。",
    ),
)

private val photoAutoEnhanceSpecs = listOf(
    DocInfoCommandSpec("image.autoTone", "Auto Tone", "نغمة تلقائية", "自动色调"),
    DocInfoCommandSpec("image.autoContrast", "Auto Contrast", "تباين تلقائي", "自动对比度"),
    DocInfoCommandSpec("image.autoColor", "Auto Color", "لون تلقائي", "自动颜色"),
    DocInfoCommandSpec("image.adjustments.equalize", "Equalize", "معادلة", "色调均化"),
)

@Composable
internal fun PhotoDocumentInfoSheet(
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
    onOpenCanvasSize: () -> Unit,
    onOpenResize: () -> Unit,
    onClose: () -> Unit,
    guideMode: PhotoCanvasGuideMode? = null,
    onGuideModeChange: ((PhotoCanvasGuideMode) -> Unit)? = null,
    onOpenHistory: (() -> Unit)? = null,
) {
    val summary = remember(
        state.width,
        state.height,
        state.layers,
        state.tools,
        state.stagedTools,
        state.photoSelectionBounds,
        state.photoSelectionContext,
    ) {
        summarizePhotoDocument(state)
    }
    val enabledCmds = remember(state.tools) {
        state.tools.asSequence().filter { it.enabled }.map { it.id }.toSet()
    }
    val instantAllowed = !state.busy && state.draftCount == 0
    val enabledColorSpaces = remember(enabledCmds) {
        photoColorSpaceSpecs.filter { it.id in enabledCmds }
    }
    val enabledBitDepths = remember(enabledCmds) {
        photoBitDepthSpecs.filter { it.id in enabledCmds }
    }
    val enabledAutoCommands = remember(enabledCmds) {
        photoAutoEnhanceSpecs.filter { it.id in enabledCmds }
    }

    Dialog(onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .widthIn(max = 500.dp)
                .fillMaxWidth(0.94f)
                .heightIn(max = 720.dp)
                .clip(HearthShapes.card)
                .background(HearthColors.surface1)
                .border(1.dp, HearthColors.line.copy(alpha = 0.65f), HearthShapes.card)
                .padding(14.dp)
                .hearthTag("craft.photo.doc_info"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(HearthColors.photoFill),
                    contentAlignment = Alignment.Center,
                ) {
                    HearthIcon(HearthIconName.Info, null, Modifier.size(18.dp), HearthColors.photo)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        state.text("Document Info", "معلومات المستند", "文档信息"),
                        style = HearthType.title,
                        color = HearthColors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        state.title.ifBlank { state.text("Photo document", "مستند صورة", "照片文档") },
                        style = HearthType.caption,
                        color = HearthColors.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                HearthIconButton(
                    HearthIconName.Close,
                    state.text("Close document info", "إغلاق معلومات المستند", "关闭文档信息"),
                    onClose,
                    Modifier.hearthTag("craft.photo.doc_info.close"),
                )
            }

            Column(
                Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (state.draftCount > 0) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(HearthShapes.image)
                            .background(HearthColors.photoFill.copy(alpha = 0.65f))
                            .border(1.dp, HearthColors.photo.copy(alpha = 0.45f), HearthShapes.image)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HearthIcon(HearthIconName.Warning, null, Modifier.size(16.dp), HearthColors.photo)
                        Text(
                            state.text(
                                "Apply or cancel pending edits before running color mode or instant passes.",
                                "طبّق أو ألغِ التعديلات المعلّقة قبل تغيير وضع الألوان أو تشغيل المعالجات الفورية.",
                                "执行色彩模式转换或即时处理前，请先应用或取消待处理编辑。",
                            ),
                            style = HearthType.caption,
                            color = HearthColors.textPrimary,
                        )
                    }
                }

                // 1. Canvas Dimensions Card
                DocInfoCard {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HearthIcon(HearthIconName.Reframe, null, Modifier.size(16.dp), HearthColors.photo)
                        Text(
                            state.text("Canvas Dimensions", "أبعاد اللوحة", "画布尺寸"),
                            Modifier.weight(1f),
                            style = HearthType.label,
                            color = HearthColors.textPrimary,
                        )
                        if (summary.hasSelection) {
                            Text(
                                state.text("Selection", "تحديد نشط", "有选区"),
                                Modifier
                                    .clip(HearthShapes.pill)
                                    .background(HearthColors.ember.copy(alpha = 0.18f))
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                                style = HearthType.clipLabel,
                                color = HearthColors.ember,
                            )
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DocInfoStatTile(
                            value = if (summary.width > 0 && summary.height > 0) {
                                "${summary.width} × ${summary.height} px"
                            } else {
                                "—"
                            },
                            label = state.text("Pixels", "الأبعاد", "像素"),
                            valueColor = HearthColors.textPrimary,
                            modifier = Modifier.weight(1.35f),
                        )
                        DocInfoStatTile(
                            value = summary.megapixels,
                            label = state.text("Resolution", "الدقة", "像素量"),
                            valueColor = HearthColors.ember,
                            modifier = Modifier.weight(1f),
                        )
                        DocInfoStatTile(
                            value = summary.aspectRatioLabel,
                            label = state.text("Aspect", "النسبة", "宽高比"),
                            valueColor = HearthColors.photo,
                            modifier = Modifier.weight(0.85f),
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        HearthButton(
                            state.text("Canvas W×H", "أبعاد اللوحة", "画布尺寸"),
                            {
                                onClose()
                                onOpenCanvasSize()
                            },
                            Modifier
                                .weight(1f)
                                .hearthTag("craft.photo.doc_info.canvas_size"),
                            icon = HearthIconName.Reframe,
                            variant = HearthButtonVariant.Secondary,
                            enabled = !state.busy,
                            compact = true,
                        )
                        HearthButton(
                            state.text("Resize", "تغيير الحجم", "调整大小"),
                            {
                                onClose()
                                onOpenResize()
                            },
                            Modifier
                                .weight(1f)
                                .hearthTag("craft.photo.doc_info.resize"),
                            icon = HearthIconName.Resize,
                            variant = HearthButtonVariant.Secondary,
                            enabled = !state.busy,
                            compact = true,
                        )
                    }
                }

                // 2. Layer Stack Breakdown Card
                DocInfoCard {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HearthIcon(HearthIconName.Layers, null, Modifier.size(16.dp), HearthColors.ember)
                        Text(
                            state.text("Layer Stack", "توزيع الطبقات", "图层结构"),
                            Modifier.weight(1f),
                            style = HearthType.label,
                            color = HearthColors.textPrimary,
                        )
                        summary.activeLayerName?.let { activeName ->
                            val typeSuffix = summary.activeLayerType?.let { " · ${state.localizedLayerType(it)}" }.orEmpty()
                            Row(
                                Modifier
                                    .widthIn(max = 200.dp)
                                    .clip(HearthShapes.pill)
                                    .background(HearthColors.ember.copy(alpha = 0.16f))
                                    .border(1.dp, HearthColors.ember.copy(alpha = 0.45f), HearthShapes.pill)
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(docInfoLayerTypeAccent(summary.activeLayerType ?: "Pixel")),
                                )
                                Text(
                                    "$activeName$typeSuffix",
                                    style = HearthType.clipLabel,
                                    color = HearthColors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DocInfoStatTile(
                            value = "${summary.layerCount}",
                            label = state.text("Total", "الإجمالي", "总计"),
                            valueColor = HearthColors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        DocInfoStatTile(
                            value = "${summary.visibleLayers}",
                            label = state.text("Visible", "مرئية", "可见"),
                            valueColor = HearthColors.success,
                            modifier = Modifier.weight(1f),
                        )
                        DocInfoStatTile(
                            value = "${summary.hiddenLayers}",
                            label = state.text("Hidden", "مخفية", "隐藏"),
                            valueColor = if (summary.hiddenLayers > 0) HearthColors.textSecondary else HearthColors.textTertiary,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    if (summary.layerTypeCounts.isNotEmpty()) {
                        FlowRow(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            summary.layerTypeCounts.forEach { (type, count) ->
                                Row(
                                    Modifier
                                        .clip(HearthShapes.pill)
                                        .background(HearthColors.surface3)
                                        .border(1.dp, HearthColors.line.copy(alpha = 0.55f), HearthShapes.pill)
                                        .padding(horizontal = 9.dp, vertical = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(docInfoLayerTypeAccent(type)),
                                    )
                                    Text(
                                        state.localizedLayerType(type),
                                        style = HearthType.caption,
                                        color = HearthColors.textSecondary,
                                    )
                                    Text(
                                        "$count",
                                        style = HearthType.numeric,
                                        color = HearthColors.textPrimary,
                                    )
                                }
                            }
                        }
                    } else {
                        Text(
                            state.text("No layers in document.", "لا توجد طبقات في المستند.", "文档中暂无图层。"),
                            style = HearthType.caption,
                            color = HearthColors.textTertiary,
                        )
                    }

                    if (summary.hasTransparencyRisk) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(HearthShapes.image)
                                .background(HearthColors.photoFill.copy(alpha = 0.52f))
                                .border(1.dp, HearthColors.photo.copy(alpha = 0.4f), HearthShapes.image)
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            HearthIcon(HearthIconName.Lock, null, Modifier.size(15.dp), HearthColors.photo)
                            Text(
                                state.text(
                                    "Locked Background layer prevents transparent canvas or erase.",
                                    "طبقة الخلفية المقفلة تمنع الشفافية عند المسح أو توسيع اللوحة.",
                                    "锁定的背景图层不支持透明画布或透明擦除。",
                                ),
                                Modifier.weight(1f),
                                style = HearthType.caption,
                                color = HearthColors.textPrimary,
                            )
                            if ("layer.new.layerFromBackground" in enabledCmds) {
                                HearthChoiceChip(
                                    state.text("Unlock", "فك القفل", "解锁"),
                                    selected = false,
                                    onClick = {
                                        onAction(CraftAction.LayerCommand("layer.new.layerFromBackground", "{}"))
                                    },
                                    modifier = Modifier.hearthTag("craft.photo.doc_info.unlock_bg"),
                                    enabled = instantAllowed,
                                )
                            }
                        }
                    }
                }

                // 3. Native Color Mode & Bit Depth
                if (enabledColorSpaces.isNotEmpty() || enabledBitDepths.isNotEmpty()) {
                    DocInfoCard {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            HearthIcon(HearthIconName.Contrast, null, Modifier.size(16.dp), HearthColors.photo)
                            Text(
                                state.text("Color Mode & Bit Depth", "وضع الألوان وعمق البت", "色彩模式与位深度"),
                                style = HearthType.label,
                                color = HearthColors.textPrimary,
                            )
                        }
                        val modeWarnings = (enabledColorSpaces + enabledBitDepths).mapNotNull { spec ->
                            val en = spec.warningEn ?: return@mapNotNull null
                            state.text(en, spec.warningAr ?: en, spec.warningZh ?: en)
                        }
                        if (modeWarnings.isNotEmpty()) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(HearthShapes.image)
                                    .background(HearthColors.surface3.copy(alpha = 0.72f))
                                    .border(1.dp, HearthColors.line.copy(alpha = 0.45f), HearthShapes.image)
                                    .padding(horizontal = 9.dp, vertical = 7.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                modeWarnings.forEach { note ->
                                    Text(
                                        "• $note",
                                        style = HearthType.caption,
                                        color = HearthColors.textTertiary,
                                    )
                                }
                            }
                        } else {
                            Text(
                                state.text(
                                    "Conversions execute natively in PhotoCraft and can be undone.",
                                    "تُنفَّذ التحويلات أصلياً في PhotoCraft ويمكن التراجع عنها.",
                                    "转换在 PhotoCraft 原生引擎中执行，可随时撤销。",
                                ),
                                style = HearthType.caption,
                                color = HearthColors.textTertiary,
                            )
                        }

                        if (enabledColorSpaces.isNotEmpty()) {
                            Text(
                                state.text("Color space", "فضاء الألوان", "色彩空间"),
                                style = HearthType.clipLabel,
                                color = HearthColors.textSecondary,
                            )
                            FlowRow(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                enabledColorSpaces.forEach { spec ->
                                    HearthChoiceChip(
                                        label = state.text(spec.en, spec.ar, spec.zh),
                                        selected = false,
                                        onClick = {
                                            onAction(CraftAction.LayerCommand(spec.id, "{}"))
                                        },
                                        modifier = Modifier.hearthTag(hearthSafeTag("craft.photo.doc_info.mode", spec.id)),
                                        enabled = instantAllowed,
                                    )
                                }
                            }
                        }

                        if (enabledBitDepths.isNotEmpty()) {
                            Text(
                                state.text("Bit depth", "عمق البت", "位深度"),
                                style = HearthType.clipLabel,
                                color = HearthColors.textSecondary,
                            )
                            FlowRow(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                enabledBitDepths.forEach { spec ->
                                    HearthChoiceChip(
                                        label = state.text(spec.en, spec.ar, spec.zh),
                                        selected = false,
                                        onClick = {
                                            onAction(CraftAction.LayerCommand(spec.id, "{}"))
                                        },
                                        modifier = Modifier.hearthTag(hearthSafeTag("craft.photo.doc_info.depth", spec.id)),
                                        enabled = instantAllowed,
                                    )
                                }
                            }
                        }
                    }
                }

                // 4. Native Auto Enhance Quick Bar
                if (enabledAutoCommands.isNotEmpty()) {
                    DocInfoCard {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            HearthIcon(HearthIconName.Sparkles, null, Modifier.size(16.dp), HearthColors.ember)
                            Text(
                                state.text("Auto Enhance", "تحسين تلقائي", "自动增强"),
                                style = HearthType.label,
                                color = HearthColors.textPrimary,
                            )
                        }
                        Text(
                            state.text(
                                "One-tap native PhotoCraft tone and color passes (undoable).",
                                "معالجات نغمة ولون فورية أصلية من PhotoCraft (قابلة للتراجع).",
                                "一键原生 PhotoCraft 色调与色彩优化（可撤销）。",
                            ),
                            style = HearthType.caption,
                            color = HearthColors.textTertiary,
                        )
                        FlowRow(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            enabledAutoCommands.forEach { spec ->
                                HearthChoiceChip(
                                    label = state.text(spec.en, spec.ar, spec.zh),
                                    selected = false,
                                    onClick = {
                                        onAction(CraftAction.LayerCommand(spec.id, "{}"))
                                    },
                                    modifier = Modifier.hearthTag(hearthSafeTag("craft.photo.doc_info.auto", spec.id)),
                                    enabled = instantAllowed,
                                )
                            }
                        }
                    }
                }

                // 5. Optional Canvas Composition Guides selector
                if (guideMode != null && onGuideModeChange != null) {
                    DocInfoCard {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            HearthIcon(HearthIconName.Grid, null, Modifier.size(16.dp), HearthColors.ember)
                            Text(
                                state.text("Canvas Guides", "خطوط التكوين", "构图参考线"),
                                style = HearthType.label,
                                color = HearthColors.textPrimary,
                            )
                        }
                        FlowRow(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            PhotoCanvasGuideMode.entries.forEach { mode ->
                                HearthChoiceChip(
                                    label = state.guideModeLabel(mode),
                                    selected = mode == guideMode,
                                    onClick = { onGuideModeChange(mode) },
                                    modifier = Modifier.hearthTag("craft.photo.doc_info.guide.${mode.name.lowercase()}"),
                                )
                            }
                        }
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onOpenHistory != null) {
                    HearthButton(
                        state.text("History", "السجل", "历史"),
                        {
                            onClose()
                            onOpenHistory()
                        },
                        Modifier.hearthTag("craft.photo.doc_info.history"),
                        icon = HearthIconName.History,
                        variant = HearthButtonVariant.Secondary,
                        compact = true,
                    )
                }
                HearthButton(
                    state.text("Close", "إغلاق", "关闭"),
                    onClose,
                    Modifier.hearthTag("craft.photo.doc_info.done"),
                    variant = HearthButtonVariant.Secondary,
                    compact = true,
                )
            }
        }
    }
}

@Composable
private fun DocInfoCard(
    content: @Composable () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(HearthShapes.field)
            .background(HearthColors.surface2)
            .border(1.dp, HearthColors.line.copy(alpha = 0.55f), HearthShapes.field)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        content()
    }
}

@Composable
private fun DocInfoStatTile(
    value: String,
    label: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .clip(HearthShapes.image)
            .background(HearthColors.surface3)
            .border(1.dp, HearthColors.line.copy(alpha = 0.45f), HearthShapes.image)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            value,
            style = HearthType.numeric,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            label,
            style = HearthType.clipLabel,
            color = HearthColors.textTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

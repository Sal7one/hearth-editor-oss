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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthIconName
import dev.hearth.core.ui.HearthProgress
import dev.hearth.core.ui.HearthShapes
import dev.hearth.core.ui.HearthTextField
import dev.hearth.core.ui.HearthType
import dev.hearth.core.ui.hearthTag

/**
 * AI Split into Layers powered by `cocktailpeanut/layergen` (Ming-Image 0.2 Design-Layer).
 * Sends the active canvas to the user's LayerGen server (ComfyUI NVIDIA / Apple Silicon MLX)
 * and imports every generated transparent RGBA PNG directly into PhotoCraft's layer stack.
 */
@Composable
internal fun PhotoLayerGenPanel(
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
    onOpenPosition: () -> Unit = {},
) {
    val lg = state.layerGen
    val canEdit = !state.busy && !lg.running
    val noDrafts = canEdit && state.draftCount == 0

    LaunchedEffect(lg.configured, lg.serverLabel) {
        if (lg.configured && lg.deviceLabel.isBlank() && !lg.running) {
            onAction(CraftAction.ProbeLayerGenServer)
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Server connection status banner
        Row(
            Modifier.fillMaxWidth()
                .clip(HearthShapes.field)
                .background(if (lg.configured) HearthColors.surface2 else HearthColors.ember.copy(alpha = 0.12f))
                .border(
                    1.dp,
                    if (lg.configured) HearthColors.line.copy(alpha = 0.65f) else HearthColors.ember.copy(alpha = 0.48f),
                    HearthShapes.field,
                )
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    if (lg.configured) {
                        state.text(
                            "LayerGen · ${lg.serverLabel}",
                            "LayerGen · ${lg.serverLabel}",
                            "LayerGen · ${lg.serverLabel}",
                        )
                    } else {
                        state.text(
                            "Connect LayerGen Server",
                            "توصيل خادم LayerGen",
                            "连接 LayerGen 服务器",
                        )
                    },
                    style = HearthType.label,
                    color = if (lg.configured) HearthColors.textPrimary else HearthColors.ember,
                )
                Text(
                    when {
                        !lg.configured ->
                            state.text(
                                "Runs cocktailpeanut/layergen (Ming-Image 0.2) on your PC/Mac to split flat images into editable transparent PNG layers.",
                                "يشغّل cocktailpeanut/layergen على حاسوبك لفصل أي صورة مسطّحة إلى طبقات PNG شفافة.",
                                "在电脑端运行 cocktailpeanut/layergen，将平面图拆分为可编辑透明 PNG 图层。",
                            )
                        lg.deviceLabel.isNotBlank() -> lg.deviceLabel
                        else ->
                            state.text(
                                "Ming-Image 0.2 Design-Layer ready",
                                "Ming-Image 0.2 Design-Layer جاهز",
                                "Ming-Image 0.2 Design-Layer 就绪",
                            )
                    },
                    style = HearthType.clipLabel,
                    color = HearthColors.textSecondary,
                )
            }
            HearthButton(
                if (lg.configured) state.text("Server", "الخادم", "服务器")
                else state.text("Setup", "إعداد", "设置"),
                { onAction(CraftAction.OpenLayerGenSettings) },
                variant = if (lg.configured) HearthButtonVariant.Secondary else HearthButtonVariant.Primary,
                compact = true,
                enabled = !lg.running,
            )
        }

        if (state.draftCount > 0) {
            Text(
                state.text(
                    "Apply or cancel staged edits before splitting layers.",
                    "طبّق التعديلات المعلّقة أو ألغِها قبل فصل الطبقات.",
                    "分层前请先应用或取消暂存更改。",
                ),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
        }

        // Running progress card
        if (lg.running) {
            val mins = lg.elapsedSeconds / 60
            val secs = (lg.elapsedSeconds % 60).toString().padStart(2, '0')
            Column(
                Modifier.fillMaxWidth()
                    .clip(HearthShapes.field)
                    .background(HearthColors.ember.copy(alpha = 0.10f))
                    .border(1.dp, HearthColors.ember.copy(alpha = 0.45f), HearthShapes.field)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HearthProgress(
                    "${lg.stageText ?: state.text("Splitting layers…", "جارٍ فصل الطبقات…", "正在分层…")} · $mins:$secs",
                    null,
                    "LayerGen",
                )
                HearthButton(
                    if (lg.cancelling) state.text("Cancelling…", "جارٍ الإلغاء…", "正在取消…")
                    else state.text("Cancel split", "إلغاء الفصل", "取消分层"),
                    { onAction(CraftAction.CancelLayerGenSplit) },
                    variant = HearthButtonVariant.Quiet,
                    compact = true,
                    enabled = !lg.cancelling,
                )
            }
            return@Column
        }

        // 1-tap Smart Split Presets
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                state.text("Quick split presets", "قوالب فصل سريعة", "快捷分层预设"),
                style = HearthType.clipLabel,
                color = HearthColors.textSecondary,
            )
            Row(
                Modifier.fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .hearthTag("layergen.presets"),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LayerGenQuickSplitPresets.forEach { preset ->
                    val isSelected =
                        if (preset.usePlanMode) {
                            lg.usePlanMode &&
                                lg.planText.trim() == preset.planText?.trim() &&
                                lg.resolution == preset.resolution
                        } else {
                            !lg.usePlanMode &&
                                lg.layers == preset.layers &&
                                lg.prompt.trim() == preset.prompt?.trim() &&
                                lg.resolution == preset.resolution
                        }
                    HearthChoiceChip(
                        label = state.text(preset.en, preset.ar, preset.zh),
                        selected = isSelected,
                        onClick = {
                            onAction(
                                CraftAction.ConfigureLayerGen(
                                    usePlanMode = preset.usePlanMode,
                                    layers = preset.layers,
                                    prompt = preset.prompt,
                                    planText = preset.planText,
                                    resolution = preset.resolution,
                                )
                            )
                        },
                        modifier = Modifier.hearthTag("layergen.preset.${preset.id}"),
                        enabled = canEdit,
                    )
                }
            }
        }

        // Prompt Mode: Auto/Free Prompt vs Per-Layer Plan
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HearthChoiceChip(
                state.text("Auto / Prompt", "تلقائي / وصف", "自动 / 提示词"),
                !lg.usePlanMode,
                { onAction(CraftAction.ConfigureLayerGen(usePlanMode = false)) },
                enabled = canEdit,
            )
            HearthChoiceChip(
                state.text("Per-Layer Plan", "خطة لكل طبقة", "逐层计划"),
                lg.usePlanMode,
                { onAction(CraftAction.ConfigureLayerGen(usePlanMode = true)) },
                enabled = canEdit,
            )
            HearthChoiceChip(
                if (lg.hideOriginalAfterSplit) state.text("Hide original: ON", "إخفاء الأصل: مفعل", "隐藏原图：开")
                else state.text("Hide original: OFF", "إخفاء الأصل: متوقف", "隐藏原图：关"),
                lg.hideOriginalAfterSplit,
                { onAction(CraftAction.ConfigureLayerGen(hideOriginalAfterSplit = !lg.hideOriginalAfterSplit)) },
                enabled = canEdit,
            )
        }

        if (!lg.usePlanMode) {
            // Quick layer count presets + precision stepper (1..32)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(2, 4, 6, 8, 12).forEach { count ->
                    HearthChoiceChip(
                        "$count ${state.text("layers", "طبقات", "层")}",
                        lg.layers == count,
                        { onAction(CraftAction.ConfigureLayerGen(layers = count)) },
                        enabled = canEdit,
                    )
                }
            }
            PhotoNumericStepperRow(
                label = state.text("Layers", "الطبقات", "层数"),
                value = lg.layers,
                minValue = 1,
                maxValue = 32,
                step = 1,
                unit = "",
                enabled = canEdit,
                onValueCommit = { n -> onAction(CraftAction.ConfigureLayerGen(layers = n)) },
                allowNegative = false,
                resetValue = 6,
            )
            HearthTextField(
                lg.prompt,
                { onAction(CraftAction.ConfigureLayerGen(prompt = it)) },
                state.text(
                    "Split prompt · optional (blank = auto split)",
                    "وصف الفصل · اختياري (فارغ = فصل تلقائي)",
                    "分层提示词 · 可选（留空则自动分层）",
                ),
                Modifier.fillMaxWidth(),
                enabled = canEdit,
                singleLine = false,
            )
        } else {
            val lineCount = lg.planText.lines().count { it.trim().isNotEmpty() }
            HearthTextField(
                lg.planText,
                { onAction(CraftAction.ConfigureLayerGen(planText = it)) },
                state.text(
                    "One layer per line ($lineCount layers)",
                    "طبقة واحدة في كل سطر ($lineCount طبقات)",
                    "每行一层（共 $lineCount 层）",
                ),
                Modifier.fillMaxWidth(),
                enabled = canEdit,
                singleLine = false,
                supportingText = state.text(
                    "Example: line 1 = Logo icon, line 2 = Brand text, line 3 = Background",
                    "مثال: السطر 1 = الشعار، السطر 2 = النص، السطر 3 = الخلفية",
                    "示例：第1行=图标，第2行=文字，第3行=背景",
                ),
            )
        }

        // Resolution (512 / 1024) + Speed (Exact / Fast EasyCache)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HearthChoiceChip(
                state.text("512 px · Fast", "512 بكسل · سريع", "512 px · 快速"),
                lg.resolution == 512,
                { onAction(CraftAction.ConfigureLayerGen(resolution = 512)) },
                enabled = canEdit,
            )
            HearthChoiceChip(
                state.text("1024 px · HD", "1024 بكسل · عالي", "1024 px · 高清"),
                lg.resolution == 1024,
                { onAction(CraftAction.ConfigureLayerGen(resolution = 1024)) },
                enabled = canEdit,
            )
            HearthChoiceChip(
                state.text("Exact (12 steps)", "دقيق (12 خطوة)", "精确 (12步)"),
                lg.speed == "exact",
                { onAction(CraftAction.ConfigureLayerGen(speed = "exact")) },
                enabled = canEdit,
            )
            if (lg.supportsFast) {
                HearthChoiceChip(
                    state.text("Fast (EasyCache)", "سريع (EasyCache)", "快速 (EasyCache)"),
                    lg.speed == "fast",
                    { onAction(CraftAction.ConfigureLayerGen(speed = "fast")) },
                    enabled = canEdit,
                )
            }
        }

        // Optional seed field
        HearthTextField(
            lg.seedText,
            { raw -> onAction(CraftAction.ConfigureLayerGen(seedText = raw.filter(Char::isDigit).take(16))) },
            state.text("Seed · optional (blank = random)", "البذرة · اختياري (فارغ = عشوائي)", "随机种子 · 可选（留空随机）"),
            Modifier.fillMaxWidth(),
            enabled = canEdit,
            numeric = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )

        lg.lastError?.let { err ->
            Text(err, style = HearthType.caption, color = HearthColors.warning)
        }

        val effectiveCount =
            if (lg.usePlanMode) lg.planText.lines().count { it.trim().isNotEmpty() }.coerceAtLeast(1)
            else lg.layers
        HearthButton(
            state.text(
                "Split into $effectiveCount Transparent Layers",
                "فصل إلى $effectiveCount طبقات شفافة",
                "拆分为 $effectiveCount 个透明图层",
            ),
            { onAction(CraftAction.StartLayerGenSplit) },
            Modifier.fillMaxWidth(),
            variant = HearthButtonVariant.Primary,
            enabled = noDrafts && lg.configured && (!lg.usePlanMode || lg.planText.lines().any { it.trim().isNotEmpty() }),
        )

        if (lg.lastSplitCount > 0) {
            Column(
                Modifier.fillMaxWidth()
                    .clip(HearthShapes.field)
                    .background(HearthColors.ember.copy(alpha = 0.10f))
                    .border(1.dp, HearthColors.ember.copy(alpha = 0.35f), HearthShapes.field)
                    .padding(horizontal = 10.dp, vertical = 8.dp)
                    .hearthTag("layergen.post_split"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    state.text(
                        "Last split added ${lg.lastSplitCount} layers. Select any layer above to arrange, vectorize, or export.",
                        "أضاف الفصل الأخير ${lg.lastSplitCount} طبقات. اختر أي طبقة أعلاه للتحريك أو التحويل لمتجه أو التصدير.",
                        "上次已添加 ${lg.lastSplitCount} 个图层，点选上方任意图层即可调整位置、矢量化或导出。",
                    ),
                    style = HearthType.caption,
                    color = HearthColors.textPrimary,
                )
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HearthButton(
                        label = state.text("Position", "الموضع", "位置"),
                        onClick = onOpenPosition,
                        modifier = Modifier.hearthTag("layergen.post.position"),
                        icon = HearthIconName.Move,
                        variant = HearthButtonVariant.Secondary,
                        compact = true,
                    )
                    HearthButton(
                        label = state.text("Vectorize Layer", "تحويل الطبقة لـ SVG", "矢量化图层"),
                        onClick = {
                            onAction(
                                CraftAction.OpenVectorizeStudio(
                                    scope = CraftVectorizeScope.LAYER,
                                    mode = CraftVectorizeMode.LOGO,
                                    autoStart = false,
                                )
                            )
                        },
                        modifier = Modifier.hearthTag("layergen.post.vectorize"),
                        icon = HearthIconName.Vectorize,
                        variant = HearthButtonVariant.Secondary,
                        enabled = !state.busy,
                        compact = true,
                    )
                    HearthButton(
                        label = state.text("Export PSD / ZIP", "تصدير PSD / ZIP", "导出 PSD / ZIP"),
                        onClick = { onAction(CraftAction.Panel(CraftPanel.EXPORT)) },
                        modifier = Modifier.hearthTag("layergen.post.export"),
                        icon = HearthIconName.Export,
                        variant = HearthButtonVariant.Secondary,
                        enabled = !state.busy,
                        compact = true,
                    )
                }
            }
        }
    }
}

private data class LayerGenSplitPreset(
    val id: String,
    val en: String,
    val ar: String,
    val zh: String,
    val usePlanMode: Boolean,
    val resolution: Int,
    val layers: Int? = null,
    val prompt: String? = null,
    val planText: String? = null,
)

private val LayerGenQuickSplitPresets =
    listOf(
        LayerGenSplitPreset(
            id = "logo_text",
            en = "Logo & Text",
            ar = "شعار ونص",
            zh = "徽标与文字",
            usePlanMode = true,
            planText = "Logo mark icon\nBrand text and typography\nSolid or photo background",
            resolution = 1024,
        ),
        LayerGenSplitPreset(
            id = "subject_bg",
            en = "Subject / BG",
            ar = "العنصر / الخلفية",
            zh = "主体 / 背景",
            usePlanMode = true,
            planText = "Main foreground subject\nSoft shadow and foreground accents\nClean reconstructed background",
            resolution = 512,
        ),
        LayerGenSplitPreset(
            id = "poster_elements",
            en = "Poster Elements",
            ar = "عناصر البوستر",
            zh = "海报元素",
            usePlanMode = false,
            layers = 6,
            prompt = "Separate headline text, main visual subject, badges, decorative shapes, and clean background",
            resolution = 1024,
        ),
        LayerGenSplitPreset(
            id = "product_shot",
            en = "Product Shot",
            ar = "تصوير منتج",
            zh = "产品静物",
            usePlanMode = true,
            planText = "Hero product\nProduct shadow and reflection\nProps and accents\nStudio backdrop",
            resolution = 1024,
        ),
        LayerGenSplitPreset(
            id = "sticker_pack",
            en = "Sticker Pack",
            ar = "حزمة ملصقات",
            zh = "贴纸合集",
            usePlanMode = false,
            layers = 8,
            prompt = "Separate each individual character, sticker, and icon onto its own transparent layer",
            resolution = 512,
        ),
    )

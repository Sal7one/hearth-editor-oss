package dev.hearth.feature.craft

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlin.math.roundToInt

/**
 * Photo Vectorize Studio backed by `baidu/Unlimited-SVG` (streaming SSE) + PhotoCraft's native
 * Rust SVG engine (unpadding, backdrop removal, dust pruning, overlay/transparency-grid preview,
 * editability & rasterization report, palette extraction & live recolor, Smart Object / Editable
 * Shapes / Vector Paths import, 1-tap Layer FX, `.svg` & transparent PNG export, and Video Overlay
 * sharing). Zero Kotlin pixel processing.
 */
@Composable
internal fun PhotoVectorizePanel(
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val svg = state.svgStudio
    val hasSelection =
        "select.deselect" !in state.stagedTools &&
            (state.photoSelectionBounds != null ||
                state.photoSelectionContext?.hasSelection == true ||
                state.stagedTools.any { it.startsWith("select.") && it != "select.deselect" })

    var outputTarget by rememberSaveable(state.projectId) {
        mutableStateOf(CraftVectorizeTarget.SMART_OBJECT)
    }
    var showFineTemp by rememberSaveable(state.projectId) { mutableStateOf(false) }

    val enabled = !state.busy && !svg.running

    // 0. Server setup banner if Unlimited-SVG is not yet configured
    if (!svg.running && svg.processedSvg.isNullOrBlank()) {
        HearthButton(
            state.text("Compare an SVG file", "مقارنة ملف SVG", "对比 SVG 文件"),
            { onAction(CraftAction.ImportSvgForReview) },
            Modifier.fillMaxWidth().hearthTag("craft.vectorize.import"),
            icon = HearthIconName.Compare,
            variant = HearthButtonVariant.Secondary,
            enabled = enabled && state.committedImage != null,
            compact = true,
        )
    }
    if (!svg.configured && svg.processedSvg.isNullOrBlank() && !svg.activeLayerIsSvg) {
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(HearthColors.surface2)
                .border(1.dp, HearthColors.ember.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                .padding(12.dp)
                .hearthTag("craft.vectorize.setup_banner"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                state.text(
                    "Install Unlimited-SVG (On-Device JNI)",
                    "تثبيت Unlimited-SVG (محلي عبر JNI)",
                    "安装 Unlimited-SVG（端侧 JNI）",
                ),
                style = HearthType.title,
                color = HearthColors.textPrimary,
            )
            Text(
                state.text(
                    "Download or import baidu/Unlimited-SVG GGUF in Settings → AI models to trace photos, Arabic calligraphy, logos, and stickers offline on-device via llama.cpp JNI (or optionally connect a remote vLLM server).",
                    "نزّل أو استورد نموذج baidu/Unlimited-SVG بصيغة GGUF من الإعدادات ← نماذج الذكاء الاصطناعي لتحويل الصور والخط العربي والشعارات والملصقات محليًا على الجهاز عبر llama.cpp JNI (أو اربط خادم vLLM اختياريًا).",
                    "在设置 → AI 模型中下载或导入 baidu/Unlimited-SVG GGUF，通过 llama.cpp JNI 在设备端离线将照片、书法、徽标和贴纸转为可编辑 SVG 图层（也支持可选远程 vLLM 服务器）。",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            HearthButton(
                state.text(
                    "Open Unlimited-SVG Setup",
                    "فتح إعدادات Unlimited-SVG",
                    "打开 Unlimited-SVG 设置",
                ),
                { onAction(CraftAction.OpenSvgServerSettings) },
                Modifier.fillMaxWidth(),
                icon = HearthIconName.Settings,
                compact = true,
            )
        }
    }

    // 0b. Compact tip when user is still on legacy 825 MB F16 Vision projector
    if (svg.configured && svg.hasLegacyF16Vision && !svg.running) {
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(HearthColors.surface2)
                .border(1.dp, HearthColors.ember.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                .clickable(enabled = enabled, role = Role.Button) {
                    onAction(CraftAction.OpenSvgServerSettings)
                }
                .padding(horizontal = 10.dp, vertical = 8.dp)
                .hearthTag("craft.vectorize.vision_q8_tip"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                state.text(
                    "Faster 460 MB Vision Q8_0 ready (saves 365 MB RAM)",
                    "محرّك رؤية Q8_0 أسرع (460 م.ب · يوفّر 365 م.ب RAM)",
                    "更快的 460 MB Q8_0 视觉模型已就绪（节省 365 MB 内存）",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                state.text("Switch →", "تبديل ←", "切换 →"),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
        }
    }

    // 1. Live streaming progress card (Progress Bar + Live tok/s + Pause & Inspect + Cancel)
    AnimatedVisibility(
        visible = svg.running,
        enter = expandVertically(hearthGentleSpring()) + fadeIn(hearthMotionSpec(HearthMotion.standardMillis)),
        exit = shrinkVertically(hearthMotionSpec(HearthMotion.quickMillis)) + fadeOut(hearthMotionSpec(HearthMotion.quickMillis)),
    ) {
        val pulseTransition = rememberInfiniteTransition(label = "svg stream pulse")
        val pulse by pulseTransition.animateFloat(
            initialValue = 0.45f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(780), RepeatMode.Reverse),
            label = "svg dot alpha",
        )
        val targetTokens = svg.passTargetTokens.coerceAtLeast(1)
        val progressFraction = (svg.streamedTokens.toFloat() / targetTokens.toFloat()).coerceIn(0f, 1f)
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(HearthColors.ember.copy(alpha = 0.11f))
                .border(1.dp, HearthColors.ember.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                .padding(12.dp)
                .hearthTag("craft.vectorize.streaming"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier.size(9.dp)
                        .alpha(pulse)
                        .clip(CircleShape)
                        .background(HearthColors.ember),
                )
                Text(
                    svg.statusText
                        ?: state.text(
                            if (svg.continuing) "Continuing vector trace…" else "Tracing vector paths…",
                            if (svg.continuing) "جارٍ استكمال التتبع المتجه…" else "جارٍ تتبع المسارات المتجهة…",
                            if (svg.continuing) "正在继续矢量化…" else "正在生成矢量路径…",
                        ),
                    style = HearthType.label,
                    color = HearthColors.textPrimary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${svg.elementCount} ${state.text("paths", "مسار", "路径")}",
                    style = HearthType.caption,
                    color = HearthColors.ember,
                )
            }
            // Determinate pass token progress bar
            Box(
                Modifier.fillMaxWidth()
                    .height(5.dp)
                    .clip(HearthShapes.pill)
                    .background(HearthColors.surface1),
            ) {
                if (progressFraction > 0f) {
                    Box(
                        Modifier.fillMaxHeight()
                            .fillMaxWidth(progressFraction)
                            .clip(HearthShapes.pill)
                            .background(HearthColors.ember),
                    )
                }
            }
            val kb = ((svg.byteCount / 1024f) * 10f).roundToInt() / 10f
            val speedPart =
                if (svg.liveTokPerSec > 0.5) {
                    val tps = ((svg.liveTokPerSec * 10.0).roundToInt() / 10.0)
                    " · $tps tok/s"
                } else ""
            Text(
                "${svg.streamedTokens} / $targetTokens ${state.text("tok", "رمز", "令牌")} · ${kb} KB$speedPart · ${svg.serverLabel}",
                style = HearthType.caption,
                color = HearthColors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HearthButton(
                    state.text("Pause & Inspect", "إيقاف ومعاينة", "暂停并预览"),
                    {
                        haptic.hearthConfirm()
                        onAction(CraftAction.StopVectorizeKeep)
                    },
                    Modifier.weight(1f),
                    enabled = svg.elementCount > 0 && !svg.earlyStopping,
                    compact = true,
                )
                HearthButton(
                    state.text("Cancel", "إلغاء", "取消"),
                    {
                        haptic.hearthTick()
                        onAction(CraftAction.CancelVectorize)
                    },
                    variant = HearthButtonVariant.Quiet,
                    compact = true,
                )
            }
        }
    }

    // 2. Post-Trace Review, Continue Tracing & Live Palette Recolor Studio
    val hasResult = !svg.running && !svg.processedSvg.isNullOrBlank()
    AnimatedVisibility(
        visible = hasResult,
        enter = expandVertically(hearthGentleSpring()) + fadeIn(hearthMotionSpec(HearthMotion.standardMillis)),
        exit = shrinkVertically(hearthMotionSpec(HearthMotion.quickMillis)) + fadeOut(hearthMotionSpec(HearthMotion.quickMillis)),
    ) {
        val kb = ((svg.byteCount / 1024f) * 10f).roundToInt() / 10f
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(HearthColors.surface2)
                .border(
                    1.dp,
                    if (svg.canContinue) HearthColors.ember.copy(alpha = 0.55f)
                    else HearthColors.line.copy(alpha = 0.65f),
                    RoundedCornerShape(12.dp),
                )
                .padding(12.dp)
                .hearthTag("craft.vectorize.result"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        when {
                            svg.stopReason == "import" ->
                                state.text("SVG preview", "معاينة SVG", "SVG 预览")
                            svg.complete ->
                                state.text("Vector Complete", "اكتمل المتجه", "矢量化已完成")
                            svg.recoveredFromDraft ->
                                state.text("Recovered Trace · Paused", "تم استرداد التتبع · متوقف", "已恢复追踪 · 已暂停")
                            svg.canContinue ->
                                state.text("Paused · More Details Left", "متوقف مؤقتًا · تفاصيل متبقية", "已暂停 · 还有更多细节")
                            else ->
                                state.text("Vector Preview Ready", "معاينة المتجه جاهزة", "矢量预览已就绪")
                        },
                        style = HearthType.label,
                        color = if (svg.canContinue) HearthColors.ember else HearthColors.textPrimary,
                    )
                    if (svg.linkedLayerId != null) {
                        Text(
                            state.text(
                                "Auto-saved as layer “${svg.linkedLayerName.orEmpty().ifBlank { "Vectorized SVG" }}”",
                                "تم الحفظ تلقائيًا كطبقة «${svg.linkedLayerName.orEmpty().ifBlank { "Vectorized SVG" }}»",
                                "已自动保存为图层「${svg.linkedLayerName.orEmpty().ifBlank { "Vectorized SVG" }}」",
                            ),
                            style = HearthType.caption,
                            color = HearthColors.success,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    "${svg.elementCount} ${state.text("elements", "عنصر", "元素")} · ${kb} KB",
                    style = HearthType.caption,
                    color = HearthColors.ember,
                )
                HearthButton(
                    when {
                        svg.linkedLayerPreexisting ->
                            state.text("Close", "إغلاق", "关闭")
                        svg.linkedLayerId != null ->
                            state.text("Delete", "حذف", "删除")
                        else ->
                            state.text("Discard", "تجاهل", "丢弃")
                    },
                    {
                        if (svg.linkedLayerPreexisting) {
                            onAction(CraftAction.FinishVectorizeReview)
                        } else {
                            onAction(CraftAction.CancelVectorize)
                        }
                    },
                    variant = HearthButtonVariant.Quiet,
                    enabled = !state.busy,
                    compact = true,
                )
            }

            // Live KV-Cache Continue Banner & Primary Action (when trace stopped before </svg>)
            if (svg.canContinue) {
                val remainingCtx =
                    if (svg.contextMax > 0 && svg.contextUsed > 0) {
                        (svg.contextMax - svg.contextUsed - 64).coerceAtLeast(1_024)
                    } else {
                        6_144
                    }
                val nextChunk = minOf(6_144, remainingCtx)
                val nextChunkK = ((nextChunk / 1024f).roundToInt()).coerceAtLeast(1)
                val stopNote =
                    when (svg.stopReason) {
                        "token_limit" ->
                            state.text(
                                "Reached the ${svg.streamedTokens}-token pass budget (${svg.contextUsed}/${svg.contextMax} ctx). Resume instantly to trace the remaining details.",
                                "وصلت لميزانية المرحلة (${svg.streamedTokens} رمز · ${svg.contextUsed}/${svg.contextMax}). استكمل فورًا لرسم بقية التفاصيل.",
                                "已达本轮 ${svg.streamedTokens} 令牌预算（上下文 ${svg.contextUsed}/${svg.contextMax}），点击继续即时追踪剩余细节。",
                            )
                        "user_paused" ->
                            state.text(
                                "Paused at ${svg.elementCount} paths (${svg.streamedTokens} tokens). Inspect with Split-Screen Wipe, Continue Tracing, or Place now.",
                                "تم الإيقاف عند ${svg.elementCount} مسار (${svg.streamedTokens} رمز). عاين بالمقارنة المنقسمة أو استكمل أو أدرج الآن.",
                                "已暂停于 ${svg.elementCount} 条路径（${svg.streamedTokens} 令牌），可分屏对比、继续追踪或直接放置。",
                            )
                        "repetition_guard" ->
                            state.text(
                                "Paused after catching a repeated-path loop. Continue resumes cleanly with fresher sampling.",
                                "تم الإيقاف لتفادي تكرار المسارات. الاستكمال يتابع بعينات أكثر تنوعًا.",
                                "检测到重复路径循环并已暂停，点击继续将以更高多样性恢复生成。",
                            )
                        "eog" ->
                            state.text(
                                "Model paused before closing </svg>. Tap Continue Tracing to draw remaining details, or Place as-is.",
                                "توقف النموذج قبل إغلاق </svg>. اضغط استكمال التتبع لإضافة التفاصيل أو أدرج النتيجة الحالية.",
                                "模型在闭合 </svg> 前提前停止，点击继续追踪以补全细节，或直接放置。",
                            )
                        else ->
                            state.text(
                                "Trace is still in progress (${svg.streamedTokens} tokens). Continue right where it stopped.",
                                "التتبع لم يكتمل بعد (${svg.streamedTokens} رمز). يمكنك الاستكمال من نفس النقطة.",
                                "追踪尚未完成（${svg.streamedTokens} 令牌），可从中断处无缝继续。",
                            )
                    }
                Column(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(HearthColors.ember.copy(alpha = 0.11f))
                        .border(1.dp, HearthColors.ember.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                        .padding(10.dp)
                        .hearthTag("craft.vectorize.continue_card"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        stopNote,
                        style = HearthType.caption,
                        color = HearthColors.textPrimary,
                    )
                    HearthButton(
                        state.text(
                            "Continue Tracing (+${nextChunkK}K tokens)",
                            "استكمال التتبع (+${nextChunkK}K رمز)",
                            "继续追踪（+${nextChunkK}K 令牌）",
                        ),
                        {
                            haptic.hearthConfirm()
                            onAction(CraftAction.ContinueVectorize(additionalTokens = nextChunk))
                        },
                        Modifier.fillMaxWidth().hearthTag("craft.vectorize.continue"),
                        icon = HearthIconName.Vectorize,
                        enabled = enabled,
                        compact = true,
                    )
                }
            } else if (!svg.complete && svg.stopReason == "context_full") {
                Text(
                    state.text(
                        "Reached full ${svg.contextMax}-token context capacity · ready to place or export.",
                        "وصلت للسعة الكاملة للسياق (${svg.contextMax} رمز) · جاهز للإدراج أو التصدير.",
                        "已达最大上下文容量（${svg.contextMax} 令牌）· 可直接放置或导出。",
                    ),
                    style = HearthType.caption,
                    color = HearthColors.textSecondary,
                )
            }

            // Preview mode toggle: Overlaid on original photo vs. isolated on transparency grid
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                HearthChoiceChip(
                    state.text("On Photo", "على الصورة", "叠加原图"),
                    !svg.isolatedGridPreview,
                    {
                        haptic.hearthTick()
                        onAction(CraftAction.SetSvgPreviewMode(isolatedGrid = false))
                    },
                    Modifier.hearthTag("craft.vectorize.preview_on_photo"),
                    enabled = enabled,
                )
                HearthChoiceChip(
                    state.text("Transparency Grid", "شبكة شفافية", "透明网格"),
                    svg.isolatedGridPreview,
                    {
                        haptic.hearthTick()
                        onAction(CraftAction.SetSvgPreviewMode(isolatedGrid = true))
                    },
                    Modifier.hearthTag("craft.vectorize.preview_grid"),
                    enabled = enabled,
                )
            }

            // Cleanup toggles: Strip Backdrop & Simplify / Prune dust
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                HearthChoiceChip(
                    state.text("Strip backdrop", "إزالة الخلفية", "移除背景"),
                    svg.stripBackground,
                    {
                        haptic.hearthTick()
                        onAction(
                            CraftAction.UpdateSvgCleanup(
                                stripBackground = !svg.stripBackground,
                                simplifyPaths = svg.simplifyPaths,
                            )
                        )
                    },
                    enabled = enabled,
                )
                HearthChoiceChip(
                    state.text("Simplify & clean", "تبسيط وتنظيف", "简化清理"),
                    svg.simplifyPaths,
                    {
                        haptic.hearthTick()
                        onAction(
                            CraftAction.UpdateSvgCleanup(
                                stripBackground = svg.stripBackground,
                                simplifyPaths = !svg.simplifyPaths,
                            )
                        )
                    },
                    enabled = enabled,
                )
            }

            Text(
                state.text(
                    "Tap Compare to switch between both images, the divider and full views.",
                    "اضغط مقارنة للتبديل بين العرض المتجاور والفاصل والصورة الكاملة.",
                    "点按“对比”可在并排、分割和全图视图之间切换。",
                ),
                style = HearthType.caption,
                color = HearthColors.textTertiary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            // Live Palette Recolor Studio
            if (svg.palette.isNotEmpty()) {
                SvgPaletteRecolorSection(
                    state = state,
                    palette = svg.palette,
                    selectedHex = svg.selectedSwatchHex,
                    enabled = enabled,
                    onSelectSwatch = { onAction(CraftAction.SelectSvgSwatch(it)) },
                    onRecolor = { from, to ->
                        onAction(CraftAction.RecolorSvgSwatch(from, to, applyToActiveLayer = false))
                    },
                )
            }

            // PhotoCraft SVG Editability & Rasterization Report
            if (
                svg.editabilityEditableShapes > 0 ||
                    svg.editabilityRasterizedLayers > 0 ||
                    svg.editabilityWarnings.isNotEmpty()
            ) {
                SvgEditabilityReportCallout(state = state, svg = svg)
            }

            // Output mode selector: Smart Object / Editable Shapes / Vector Paths
            Text(
                state.text("Place into canvas as", "إدراج في اللوحة كـ", "添加到画布为"),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                HearthChoiceChip(
                    state.text("SVG Smart Layer", "طبقة SVG ذكية", "SVG 智能图层"),
                    outputTarget == CraftVectorizeTarget.SMART_OBJECT,
                    { outputTarget = CraftVectorizeTarget.SMART_OBJECT },
                    enabled = enabled,
                )
                HearthChoiceChip(
                    state.text("Editable Shapes", "أشكال قابلة للتعديل", "可编辑形状"),
                    outputTarget == CraftVectorizeTarget.SHAPES,
                    { outputTarget = CraftVectorizeTarget.SHAPES },
                    enabled = enabled,
                )
                HearthChoiceChip(
                    state.text("Vector Paths", "مسارات متجهة", "矢量路径"),
                    outputTarget == CraftVectorizeTarget.PATHS,
                    { outputTarget = CraftVectorizeTarget.PATHS },
                    enabled = enabled,
                )
            }

            // Commit / Done (Saved Layer) / Save .svg / PNG (Alpha) / Send to Video Overlays
            HearthButton(
                when {
                    outputTarget == CraftVectorizeTarget.SMART_OBJECT && svg.linkedLayerId != null ->
                        state.text("Done (Saved as Layer)", "تم (محفوظ كطبقة)", "完成（已存为图层）")
                    outputTarget == CraftVectorizeTarget.SHAPES ->
                        state.text("Place as Editable Shapes", "إدراج كأشكال قابلة للتعديل", "放置为可编辑形状")
                    outputTarget == CraftVectorizeTarget.PATHS ->
                        state.text("Extract Vector Paths", "استخراج المسارات المتجهة", "提取矢量路径")
                    else ->
                        state.text("Save as SVG Layer", "حفظ كطبقة SVG", "保存为 SVG 图层")
                },
                {
                    haptic.hearthConfirm()
                    if (outputTarget == CraftVectorizeTarget.SMART_OBJECT && svg.linkedLayerId != null) {
                        onAction(CraftAction.FinishVectorizeReview)
                    } else {
                        val defaultName =
                            when (svg.mode) {
                                CraftVectorizeMode.LOGO -> "Vector Logo"
                                CraftVectorizeMode.DIAGRAM -> "Vector Diagram"
                                CraftVectorizeMode.SKETCH -> "Vector Sketch"
                                CraftVectorizeMode.POSTER -> "Vector Poster"
                            }
                        onAction(CraftAction.ApplyVectorize(outputTarget, defaultName))
                    }
                },
                Modifier.fillMaxWidth(),
                enabled = enabled,
                compact = true,
            )
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HearthButton(
                    state.text("Save .svg", "حفظ .svg", "保存 .svg"),
                    {
                        haptic.hearthTick()
                        onAction(CraftAction.ExportCurrentSvg)
                    },
                    variant = HearthButtonVariant.Secondary,
                    enabled = enabled,
                    compact = true,
                )
                HearthButton(
                    state.text("PNG (Alpha)", "PNG شفاف", "透明 PNG"),
                    {
                        haptic.hearthTick()
                        onAction(CraftAction.ExportCurrentSvgPng)
                    },
                    Modifier.hearthTag("craft.vectorize.export_png"),
                    variant = HearthButtonVariant.Secondary,
                    enabled = enabled,
                    compact = true,
                )
                HearthButton(
                    state.text("To Video", "للفيديو", "用于视频"),
                    {
                        haptic.hearthTick()
                        onAction(CraftAction.SaveSvgToVideoOverlays(state.title.ifBlank { "Vector Overlay" }))
                    },
                    variant = HearthButtonVariant.Secondary,
                    enabled = enabled,
                    compact = true,
                )
            }
        }
    }

    // 2b. Quick Resume Card when this project already has a paused/resumable SVG Smart Layer
    if (!hasResult && !svg.running && !svg.activeLayerIsSvg && !svg.resumableLayerId.isNullOrBlank()) {
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(HearthColors.ember.copy(alpha = 0.11f))
                .border(1.dp, HearthColors.ember.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                .padding(12.dp)
                .hearthTag("craft.vectorize.resumable_layer"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                state.text(
                    "Saved SVG layer “${svg.resumableLayerName.orEmpty().ifBlank { "Vectorized SVG" }}” paused at ${svg.resumableLayerElements} paths",
                    "طبقة SVG المحفوظة «${svg.resumableLayerName.orEmpty().ifBlank { "Vectorized SVG" }}» متوقفة عند ${svg.resumableLayerElements} مسار",
                    "已保存的 SVG 图层「${svg.resumableLayerName.orEmpty().ifBlank { "Vectorized SVG" }}」暂停于 ${svg.resumableLayerElements} 条路径",
                ),
                style = HearthType.caption,
                color = HearthColors.textPrimary,
            )
            HearthButton(
                state.text(
                    "Resume Saved SVG Layer",
                    "استكمال طبقة SVG المحفوظة",
                    "继续追踪已保存的 SVG 图层",
                ),
                {
                    haptic.hearthConfirm()
                    onAction(CraftAction.ContinueSavedSvgLayer(layerId = svg.resumableLayerId))
                },
                Modifier.fillMaxWidth(),
                icon = HearthIconName.Vectorize,
                enabled = enabled && svg.configured,
                compact = true,
            )
        }
    }

    // 3. Active SVG Smart Object Live Inspector (Continue Tracing in-place, cleanup, recolor, FX, export!)
    if (!hasResult && !svg.running && svg.activeLayerIsSvg) {
        val kb = ((svg.activeLayerBytes / 1024f) * 10f).roundToInt() / 10f
        val activeCanContinue =
            svg.activeLayerCanContinue ||
                (svg.activeLayerHasCheckpoint && !svg.activeLayerTraceComplete) ||
                (!svg.activeLayerHasCheckpoint && svg.configured)
        val activeRemainingCtx =
            if (svg.activeLayerContextMax > 0 && svg.activeLayerContextUsed > 0) {
                (svg.activeLayerContextMax - svg.activeLayerContextUsed - 64).coerceAtLeast(1_024)
            } else {
                6_144
            }
        val activeNextChunk = minOf(6_144, activeRemainingCtx)
        val activeNextChunkK = ((activeNextChunk / 1024f).roundToInt()).coerceAtLeast(1)
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(HearthColors.surface2)
                .border(1.dp, HearthColors.ember.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                .padding(12.dp)
                .hearthTag("craft.vectorize.active_layer"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "SVG · ${svg.activeLayerName.orEmpty().ifBlank { state.text("Smart Vector", "متجه ذكي", "智能矢量") }}",
                        style = HearthType.label,
                        color = HearthColors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (svg.activeLayerHasCheckpoint) {
                        Text(
                            if (svg.activeLayerTraceComplete && svg.activeLayerTokens == 0) {
                                state.text("Saved SVG layer", "طبقة SVG محفوظة", "已保存 SVG 图层")
                            } else if (svg.activeLayerTraceComplete) {
                                state.text(
                                    "Saved layer · Complete (${svg.activeLayerTokens} tok)",
                                    "طبقة محفوظة · مكتملة (${svg.activeLayerTokens} رمز)",
                                    "已保存图层 · 已完成（${svg.activeLayerTokens} 令牌）",
                                )
                            } else {
                                state.text(
                                    "Saved layer · Paused at ${svg.activeLayerTokens} tok (${svg.activeLayerContextUsed}/${svg.activeLayerContextMax} ctx)",
                                    "طبقة محفوظة · متوقفة عند ${svg.activeLayerTokens} رمز (${svg.activeLayerContextUsed}/${svg.activeLayerContextMax})",
                                    "已保存图层 · 暂停于 ${svg.activeLayerTokens} 令牌（上下文 ${svg.activeLayerContextUsed}/${svg.activeLayerContextMax}）",
                                )
                            },
                            style = HearthType.caption,
                            color = if (svg.activeLayerTraceComplete) HearthColors.success else HearthColors.ember,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    "${svg.activeLayerElements} ${state.text("elements", "عنصر", "元素")} · ${kb} KB",
                    style = HearthType.caption,
                    color = HearthColors.ember,
                )
            }

            if (activeCanContinue && svg.configured) {
                HearthButton(
                    state.text(
                        "Continue Tracing Layer (+${activeNextChunkK}K tokens)",
                        "استكمال تتبع الطبقة (+${activeNextChunkK}K رمز)",
                        "继续追踪此图层（+${activeNextChunkK}K 令牌）",
                    ),
                    {
                        haptic.hearthConfirm()
                        onAction(
                            CraftAction.ContinueSavedSvgLayer(
                                layerId = svg.activeLayerId,
                                additionalTokens = activeNextChunk,
                            )
                        )
                    },
                    Modifier.fillMaxWidth().hearthTag("craft.vectorize.continue_active_layer"),
                    icon = HearthIconName.Vectorize,
                    enabled = enabled,
                    compact = true,
                )
            }

            if (svg.activeLayerHasCheckpoint) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    HearthChoiceChip(
                        state.text("Strip backdrop", "إزالة الخلفية", "移除背景"),
                        svg.activeLayerStripBackground,
                        {
                            haptic.hearthTick()
                            onAction(
                                CraftAction.UpdateActiveLayerSvgCleanup(
                                    stripBackground = !svg.activeLayerStripBackground,
                                    simplifyPaths = svg.activeLayerSimplifyPaths,
                                )
                            )
                        },
                        enabled = enabled,
                    )
                    HearthChoiceChip(
                        state.text("Simplify & clean", "تبسيط وتنظيف", "简化清理"),
                        svg.activeLayerSimplifyPaths,
                        {
                            haptic.hearthTick()
                            onAction(
                                CraftAction.UpdateActiveLayerSvgCleanup(
                                    stripBackground = svg.activeLayerStripBackground,
                                    simplifyPaths = !svg.activeLayerSimplifyPaths,
                                )
                            )
                        },
                        enabled = enabled,
                    )
                }
            }

            if (svg.activeLayerPalette.isNotEmpty()) {
                SvgPaletteRecolorSection(
                    state = state,
                    palette = svg.activeLayerPalette,
                    selectedHex = svg.selectedSwatchHex,
                    enabled = enabled,
                    onSelectSwatch = { onAction(CraftAction.SelectSvgSwatch(it)) },
                    onRecolor = { from, to ->
                        onAction(CraftAction.RecolorSvgSwatch(from, to, applyToActiveLayer = true))
                    },
                )
            }

            // 1-tap Calligraphy / Sticker Layer FX presets
            Text(
                state.text("1-Tap Vector Styles", "تأثيرات المتجه السريعة", "一键矢量样式"),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                HearthChoiceChip(
                    state.text("Gold Foil", "تذهيب", "烫金"),
                    false,
                    { onAction(CraftAction.ApplySvgPresetFx(CraftSvgFxPreset.GOLD_FOIL)) },
                    enabled = enabled,
                )
                HearthChoiceChip(
                    state.text("Sticker Outline", "حدود ملصق", "贴纸描边"),
                    false,
                    { onAction(CraftAction.ApplySvgPresetFx(CraftSvgFxPreset.STICKER_OUTLINE)) },
                    enabled = enabled,
                )
                HearthChoiceChip(
                    state.text("Drop Shadow", "ظل", "投影"),
                    false,
                    { onAction(CraftAction.ApplySvgPresetFx(CraftSvgFxPreset.DROP_SHADOW)) },
                    enabled = enabled,
                )
                HearthChoiceChip(
                    state.text("Glow", "توهج", "外发光"),
                    false,
                    { onAction(CraftAction.ApplySvgPresetFx(CraftSvgFxPreset.OUTER_GLOW)) },
                    enabled = enabled,
                )
            }

            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HearthButton(
                    state.text("Export .svg", "تصدير .svg", "导出 .svg"),
                    {
                        haptic.hearthTick()
                        onAction(CraftAction.ExportCurrentSvg)
                    },
                    variant = HearthButtonVariant.Secondary,
                    enabled = enabled,
                    compact = true,
                )
                HearthButton(
                    state.text("PNG (Alpha)", "PNG شفاف", "透明 PNG"),
                    {
                        haptic.hearthTick()
                        onAction(CraftAction.ExportCurrentSvgPng)
                    },
                    Modifier.hearthTag("craft.vectorize.active_export_png"),
                    variant = HearthButtonVariant.Secondary,
                    enabled = enabled,
                    compact = true,
                )
                HearthButton(
                    state.text("Save for Video", "حفظ للفيديو", "存为视频贴图"),
                    {
                        haptic.hearthTick()
                        onAction(
                            CraftAction.SaveSvgToVideoOverlays(
                                svg.activeLayerName.orEmpty().ifBlank { "Vector Overlay" }
                            )
                        )
                    },
                    variant = HearthButtonVariant.Secondary,
                    enabled = enabled,
                    compact = true,
                )
            }
        }
    }

    // 4. Mode Presets (Logo/Calligraphy, Diagram/UI, Sketch/Ink, Photo Poster)
    if (!svg.running) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                state.text("Trace Mode", "وضع التحويل", "矢量化模式"),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            if (svg.configured) {
                Text(
                    svg.serverLabel,
                    style = HearthType.caption,
                    color = HearthColors.textTertiary,
                    modifier = Modifier.clickable { onAction(CraftAction.OpenSvgServerSettings) },
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CraftVectorizeMode.entries.forEach { mode ->
                val label =
                    when (mode) {
                        CraftVectorizeMode.LOGO ->
                            state.text("Logo · Calligraphy", "شعار · خط عربي", "徽标 · 书法")
                        CraftVectorizeMode.DIAGRAM ->
                            state.text("Diagram · UI", "مخطط · واجهة", "图表 · 界面")
                        CraftVectorizeMode.SKETCH ->
                            state.text("Sketch · Ink", "رسم · حبر", "草图 · 线稿")
                        CraftVectorizeMode.POSTER ->
                            state.text("Photo Poster", "بوستر صورة", "照片海报")
                    }
                HearthChoiceChip(
                    label,
                    svg.mode == mode,
                    {
                        haptic.hearthTick()
                        onAction(
                            CraftAction.ConfigureVectorize(
                                mode = mode,
                                temperature = mode.defaultTemp,
                            )
                        )
                    },
                    enabled = enabled,
                )
            }
        }

        // Detail Budget chips (Quick 4K / Standard 8K / Max Detail 14K; always resumable with Continue!)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CraftVectorizeBudget.entries.forEach { budget ->
                val label =
                    when (budget) {
                        CraftVectorizeBudget.FAST ->
                            state.text("Quick · 4K", "سريع · 4K", "快速 · 4K")
                        CraftVectorizeBudget.STANDARD ->
                            state.text("Standard · 8K", "قياسي · 8K", "标准 · 8K")
                        CraftVectorizeBudget.DETAILED ->
                            state.text("Full Detail · 14K", "تفصيل كامل · 14K", "精细 · 14K")
                    }
                HearthChoiceChip(
                    label,
                    svg.budget == budget,
                    {
                        haptic.hearthTick()
                        onAction(CraftAction.ConfigureVectorize(budget = budget))
                    },
                    enabled = enabled,
                )
            }
        }

        // Source Scope selector (Full Canvas / Active Layer / Selection / Cutout Sticker)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HearthChoiceChip(
                state.text("Full Canvas", "اللوحة كاملة", "整个画布"),
                svg.scope == CraftVectorizeScope.CANVAS,
                { onAction(CraftAction.ConfigureVectorize(scope = CraftVectorizeScope.CANVAS)) },
                enabled = enabled,
            )
            if (state.layers.size > 1) {
                HearthChoiceChip(
                    state.text("Active Layer", "الطبقة النشطة", "当前图层"),
                    svg.scope == CraftVectorizeScope.LAYER,
                    { onAction(CraftAction.ConfigureVectorize(scope = CraftVectorizeScope.LAYER)) },
                    enabled = enabled,
                )
            }
            if (hasSelection) {
                HearthChoiceChip(
                    state.text("Selection", "التحديد", "选区"),
                    svg.scope == CraftVectorizeScope.SELECTION,
                    { onAction(CraftAction.ConfigureVectorize(scope = CraftVectorizeScope.SELECTION)) },
                    enabled = enabled,
                )
            }
            HearthChoiceChip(
                state.text("Sticker Cutout", "ملصق مفرغ", "抠图贴纸"),
                svg.scope == CraftVectorizeScope.CUTOUT,
                { onAction(CraftAction.ConfigureVectorize(scope = CraftVectorizeScope.CUTOUT)) },
                enabled = enabled,
            )
            HearthChoiceChip(
                state.text("Temp ${formatTemp(svg.temperature)}", "حرارة ${formatTemp(svg.temperature)}", "温度 ${formatTemp(svg.temperature)}"),
                showFineTemp,
                { showFineTemp = !showFineTemp },
                enabled = enabled,
            )
        }

        AnimatedVisibility(
            visible = showFineTemp,
            enter = expandVertically(hearthGentleSpring()) + fadeIn(hearthMotionSpec(HearthMotion.standardMillis)),
            exit = shrinkVertically(hearthMotionSpec(HearthMotion.quickMillis)) + fadeOut(hearthMotionSpec(HearthMotion.quickMillis)),
        ) {
            HearthRulerSlider(
                value = svg.temperature,
                onValueChange = { onAction(CraftAction.ConfigureVectorize(temperature = it)) },
                label =
                    state.text(
                        "Sampling temperature (0 exact · 0.7 expressive)",
                        "حرارة العيّنة (0 دقيق · 0.7 إبداعي)",
                        "采样温度（0 精确 · 0.7 富有表现力）",
                    ),
                valueText = formatTemp(svg.temperature),
                range = 0f..0.8f,
                step = 0.05f,
                enabled = enabled,
            )
        }

        // Primary Vectorize CTA
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthButton(
                if (hasResult)
                    state.text("Re-Vectorize", "إعادة التحويل لـ SVG", "重新矢量化")
                else
                    state.text("Vectorize to SVG", "تحويل إلى SVG", "矢量化为 SVG"),
                {
                    haptic.hearthConfirm()
                    if (!svg.configured) {
                        onAction(CraftAction.OpenSvgServerSettings)
                    } else {
                        onAction(
                            CraftAction.StartVectorize(
                                mode = svg.mode,
                                scope = svg.scope,
                                temperature = svg.temperature,
                                stripBackground =
                                    if (svg.scope == CraftVectorizeScope.CUTOUT) true
                                    else svg.mode.autoStripBg || svg.stripBackground,
                                simplifyPaths = svg.simplifyPaths,
                                maxTokens = svg.budget.tokens,
                            )
                        )
                    }
                },
                Modifier.weight(1f).hearthTag("craft.vectorize.start"),
                icon = HearthIconName.Vectorize,
                enabled = enabled,
            )
            if (svg.configured) {
                HearthButton(
                    state.text("Model", "النموذج", "模型"),
                    { onAction(CraftAction.OpenSvgServerSettings) },
                    variant = HearthButtonVariant.Quiet,
                    enabled = enabled,
                    compact = true,
                )
            }
        }
    }
}

@Composable
private fun SvgEditabilityReportCallout(
    state: CraftWorkspaceState,
    svg: CraftSvgStudioState,
) {
    val hasRasterizedOrWarnings =
        svg.editabilityRasterizedLayers > 0 || svg.editabilityWarnings.isNotEmpty()
    if (!hasRasterizedOrWarnings) {
        Row(
            Modifier.fillMaxWidth()
                .clip(HearthShapes.pill)
                .background(HearthColors.surface1)
                .border(1.dp, HearthColors.line.copy(alpha = 0.7f), HearthShapes.pill)
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .hearthTag("craft.vectorize.editability"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(
                Modifier.size(7.dp)
                    .clip(CircleShape)
                    .background(HearthColors.success),
            )
            Text(
                state.text(
                    "${svg.editabilityEditableShapes} editable shapes · 0 rasterized",
                    "${svg.editabilityEditableShapes} شكل قابل للتعديل · 0 نقطي",
                    "${svg.editabilityEditableShapes} 个可编辑形状 · 0 个栅格化",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    } else {
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(HearthColors.warning.copy(alpha = 0.11f))
                .border(1.dp, HearthColors.warning.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp)
                .hearthTag("craft.vectorize.editability"),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Box(
                    Modifier.size(7.dp)
                        .clip(CircleShape)
                        .background(HearthColors.warning),
                )
                Text(
                    state.text(
                        "${svg.editabilityEditableShapes} editable shapes · ${svg.editabilityRasterizedLayers} rasterized in Shapes mode",
                        "${svg.editabilityEditableShapes} شكل قابل للتعديل · ${svg.editabilityRasterizedLayers} نقطي في وضع الأشكال",
                        "${svg.editabilityEditableShapes} 个可编辑形状 · 形状模式下 ${svg.editabilityRasterizedLayers} 个栅格化",
                    ),
                    style = HearthType.caption,
                    color = HearthColors.warning,
                    modifier = Modifier.weight(1f),
                )
            }
            svg.editabilityWarnings
                .asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .take(2)
                .forEach { warning ->
                    Text(
                        "• $warning",
                        style = HearthType.caption,
                        color = HearthColors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            Text(
                state.text(
                    "Use SVG Smart Layer to keep infinite vector sharpness",
                    "استخدم طبقة SVG الذكية للحفاظ على حدة المتجه اللانهائية",
                    "使用 SVG 智能图层以保持无限矢量清晰度",
                ),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
        }
    }
}

@Composable
private fun SvgPaletteRecolorSection(
    state: CraftWorkspaceState,
    palette: List<CraftSvgSwatch>,
    selectedHex: String?,
    enabled: Boolean,
    onSelectSwatch: (String?) -> Unit,
    onRecolor: (fromHex: String, toHex: String) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            if (selectedHex == null)
                state.text(
                    "Palette (${palette.size}) · tap a color to recolor",
                    "الألوان (${palette.size}) · اضغط على لون لتغييره",
                    "调色板（${palette.size}）· 点击颜色进行换色",
                )
            else
                state.text(
                    "Recoloring $selectedHex · pick a replacement below",
                    "تغيير اللون $selectedHex · اختر البديل أدناه",
                    "正在替换 $selectedHex · 在下方选择新颜色",
                ),
            style = HearthType.caption,
            color = HearthColors.textSecondary,
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            palette.forEach { swatch ->
                val color = parseHexColorOrNull(swatch.hex) ?: return@forEach
                val isSelected = swatch.hex.equals(selectedHex, ignoreCase = true)
                Box(
                    Modifier.size(30.dp)
                        .clip(CircleShape)
                        .border(
                            if (isSelected) 2.5.dp else 1.dp,
                            if (isSelected) HearthColors.ember else HearthColors.line.copy(alpha = 0.85f),
                            CircleShape,
                        )
                        .padding(if (isSelected) 3.dp else 2.dp)
                        .clip(CircleShape)
                        .background(color)
                        .clickable(enabled = enabled, role = Role.Button) {
                            haptic.hearthTick()
                            onSelectSwatch(if (isSelected) null else swatch.hex)
                        },
                )
            }
        }
        AnimatedVisibility(
            visible = selectedHex != null,
            enter = expandVertically(hearthGentleSpring()) + fadeIn(hearthMotionSpec(HearthMotion.standardMillis)),
            exit = shrinkVertically(hearthMotionSpec(HearthMotion.quickMillis)) + fadeOut(hearthMotionSpec(HearthMotion.quickMillis)),
        ) {
            val sourceHex = selectedHex ?: return@AnimatedVisibility
            PhotoColorSwatchRow(
                selectedHex = sourceHex,
                enabled = enabled,
                onSelect = { newHex ->
                    if (!newHex.equals(sourceHex, ignoreCase = true)) {
                        onRecolor(sourceHex, newHex)
                    }
                },
            )
        }
    }
}

private fun formatTemp(temp: Float): String {
    val hundredths = (temp * 100f).roundToInt()
    val whole = hundredths / 100
    val frac = (hundredths % 100).toString().padStart(2, '0')
    return "$whole.$frac"
}

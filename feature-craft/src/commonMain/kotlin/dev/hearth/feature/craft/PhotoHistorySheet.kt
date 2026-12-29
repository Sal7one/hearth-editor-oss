package dev.hearth.feature.craft

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthIcon
import dev.hearth.core.ui.HearthIconButton
import dev.hearth.core.ui.HearthIconName
import dev.hearth.core.ui.HearthMotion
import dev.hearth.core.ui.HearthShapes
import dev.hearth.core.ui.HearthSheet
import dev.hearth.core.ui.HearthSheetHeight
import dev.hearth.core.ui.HearthType
import dev.hearth.core.ui.hearthMotionSpec
import dev.hearth.core.ui.hearthPressScale
import dev.hearth.core.ui.hearthSafeTag
import dev.hearth.core.ui.hearthTag
import dev.hearth.core.ui.hearthTick

internal data class PhotoHistoryStepItem(
    val commandId: String,
    val displayName: String,
    val removable: Boolean,
)

internal data class PhotoHistorySummary(
    val revisionNumber: Long,
    val canUndo: Boolean,
    val canRedo: Boolean,
    val canUndoDraft: Boolean,
    val canRedoDraft: Boolean,
    val stagedSteps: List<PhotoHistoryStepItem>,
    val layerCount: Int,
    val hasLockedBackground: Boolean,
)

private val photoHistoryRevisionDigits = Regex("\\d+")
private val photoHistoryTokenSeparators = Regex("[_\\-\\s]+")
private val photoHistoryAcronyms: Set<String> = setOf(
    "rgb",
    "cmyk",
    "lab",
    "svg",
    "hsl",
    "hsv",
    "hdr",
    "ai",
    "bg",
    "cw",
    "ccw",
    "png",
    "jpg",
    "webp",
    "psd",
    "fx",
)

internal fun parsePhotoHistoryRevision(raw: String): Long {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return 0L
    trimmed.toLongOrNull()?.let { return it.coerceAtLeast(0L) }
    return photoHistoryRevisionDigits.find(trimmed)?.value?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
}

internal fun formatPhotoHistoryCommandFallback(commandId: String): String {
    val base = commandId.substringBefore(':').trim()
    if (base.isEmpty()) return ""
    val segment = base.substringAfterLast('.').ifBlank { base }
    val spaced = buildString(segment.length + 8) {
        for (i in segment.indices) {
            val ch = segment[i]
            if (ch == '_' || ch == '-' || ch == '/' || ch == '.') {
                append(' ')
                continue
            }
            if (i > 0) {
                val prev = segment[i - 1]
                val next = segment.getOrNull(i + 1)
                val boundary =
                    (prev.isLowerCase() && ch.isUpperCase()) ||
                        (prev.isUpperCase() && ch.isUpperCase() && next != null && next.isLowerCase()) ||
                        (prev.isLetter() && ch.isDigit()) ||
                        (prev.isDigit() && ch.isLetter())
                if (boundary) append(' ')
            }
            append(ch)
        }
    }
    return spaced
        .split(photoHistoryTokenSeparators)
        .filter { it.isNotEmpty() }
        .joinToString(" ") { word ->
            val lower = word.lowercase()
            if (lower in photoHistoryAcronyms) lower.uppercase()
            else lower.replaceFirstChar { it.uppercaseChar() }
        }
}

internal fun resolvePhotoHistoryStepLabel(
    commandId: String,
    state: CraftWorkspaceState,
): String {
    val baseId = commandId.substringBefore(':').trim()
    val fromCatalog = state.tools
        .firstOrNull { it.id == commandId || it.id == baseId }
        ?.title
        ?.trim()
        ?.removeSuffix("…")
        ?.removeSuffix("...")
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
    if (fromCatalog != null) return fromCatalog

    val known = when (baseId) {
        "hearth.place" -> state.text("Place Image", "وضع صورة", "置入图像")
        "edit.transform" -> state.text("Free Transform", "تحويل حر", "自由变换")
        "edit.transform.warp" -> state.text("Warp Transform", "تحويل بالتشويه", "变形")
        "layer.translate" -> state.text("Move Layer", "تحريك الطبقة", "移动图层")
        "layer.setProps" -> state.text("Layer Properties", "خصائص الطبقة", "图层属性")
        "layer.renameLayer" -> state.text("Rename Layer", "إعادة تسمية الطبقة", "重命名图层")
        "layer.duplicate" -> state.text("Duplicate Layer", "تكرار الطبقة", "复制图层")
        "layer.delete" -> state.text("Delete Layer", "حذف الطبقة", "删除图层")
        "type.create" -> state.text("Add Text", "إضافة نص", "添加文字")
        "shape.create" -> state.text("Add Shape", "إضافة شكل", "添加形状")
        "paint.stroke" -> state.text("Brush Stroke", "ضربة فرشاة", "画笔描边")
        "paint.gradient" -> state.text("Gradient Fill", "تعبئة متدرجة", "渐变填充")
        "edit.fill" -> state.text("Fill", "تعبئة", "填充")
        "image.crop" -> state.text("Crop", "قص", "裁剪")
        "image.canvasSize" -> state.text("Canvas Size", "حجم اللوحة", "画布大小")
        "image.imageSize" -> state.text("Resize Image", "تغيير حجم الصورة", "调整图像大小")
        "image.imageRotation.90cw" -> state.text("Rotate 90° CW", "تدوير 90° يميناً", "顺时针旋转 90°")
        "image.imageRotation.90ccw" -> state.text("Rotate 90° CCW", "تدوير 90° يساراً", "逆时针旋转 90°")
        "image.imageRotation.180" -> state.text("Rotate 180°", "تدوير 180°", "旋转 180°")
        "image.imageRotation.flipCanvasHorizontal" -> state.text("Flip Horizontal", "قلب أفقي", "水平翻转")
        "image.imageRotation.flipCanvasVertical" -> state.text("Flip Vertical", "قلب رأسي", "垂直翻转")
        "filter.liquify" -> state.text("Liquify", "تسييل", "液化")
        "select.rect" -> state.text("Rectangular Select", "تحديد مستطيل", "矩形选区")
        "select.magicWand" -> state.text("Magic Wand", "العصا السحرية", "魔棒选区")
        "select.lasso" -> state.text("Lasso Select", "تحديد حر", "套索选区")
        "select.deselect" -> state.text("Deselect", "إلغاء التحديد", "取消选择")
        else -> null
    }
    if (known != null) return known

    return formatPhotoHistoryCommandFallback(baseId).ifBlank { commandId }
}

internal fun summarizePhotoHistory(state: CraftWorkspaceState): PhotoHistorySummary {
    val stagedSteps = state.stagedTools
        .filter { it.isNotBlank() }
        .map { commandId ->
            PhotoHistoryStepItem(
                commandId = commandId,
                displayName = resolvePhotoHistoryStepLabel(commandId, state),
                removable = !(commandId == "effects.setParam" && state.videoParameterDrafts.isNotEmpty()),
            )
        }
    val hasLockedBackground = state.layers.any { it.isBackground } ||
        state.tools.any { it.id == "layer.new.layerFromBackground" && it.enabled }

    return PhotoHistorySummary(
        revisionNumber = parsePhotoHistoryRevision(state.revision),
        canUndo = state.canUndo,
        canRedo = state.canRedo,
        canUndoDraft = state.canUndoDraft,
        canRedoDraft = state.canRedoDraft,
        stagedSteps = stagedSteps,
        layerCount = state.layers.size,
        hasLockedBackground = hasLockedBackground,
    )
}

private data class PhotoHistoryQuickActionSpec(
    val tag: String,
    val title: String,
    val subtitle: String,
    val icon: HearthIconName,
    val accentColor: Color,
    val accentFill: Color,
    val onClick: () -> Unit,
)

@Composable
internal fun PhotoHistorySheet(
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
    onDuplicateProject: (() -> Unit)? = null,
    onClose: () -> Unit,
) {
    val summary = remember(
        state.revision,
        state.canUndo,
        state.canRedo,
        state.canUndoDraft,
        state.canRedoDraft,
        state.stagedTools,
        state.tools,
        state.layers,
        state.language,
        state.videoParameterDrafts,
    ) {
        summarizePhotoHistory(state)
    }
    val enabledCmds = remember(state.tools) {
        state.tools.asSequence().filter { it.enabled }.map { it.id }.toSet()
    }
    val instantAllowed = state.draftCount == 0 && !state.busy
    val undoEnabled = !state.busy && (summary.canUndoDraft || (state.draftCount == 0 && summary.canUndo))
    val redoEnabled = !state.busy && (summary.canRedoDraft || (state.draftCount == 0 && summary.canRedo))
    val pendingCount = maxOf(summary.stagedSteps.size, state.draftCount)

    val quickActions = buildList {
        if (summary.hasLockedBackground && "layer.new.layerFromBackground" in enabledCmds) {
            add(
                PhotoHistoryQuickActionSpec(
                    tag = "craft.photo.history.action.unlock_bg",
                    title = state.text("Unlock Background", "فك قفل الخلفية", "解锁背景"),
                    subtitle = state.text(
                        "Convert locked Background into an editable layer",
                        "تحويل الخلفية المقفلة إلى طبقة قابلة للتعديل",
                        "将锁定背景转换为可编辑图层",
                    ),
                    icon = HearthIconName.Unlock,
                    accentColor = HearthColors.photo,
                    accentFill = HearthColors.photoFill,
                    onClick = { onAction(CraftAction.LayerCommand("layer.new.layerFromBackground", "{}")) },
                )
            )
        }
        if (summary.layerCount > 1 && "layer.stampVisible" in enabledCmds) {
            add(
                PhotoHistoryQuickActionSpec(
                    tag = "craft.photo.history.action.stamp_visible",
                    title = state.text("Stamp Visible", "طبع المرئي", "盖印可见图层"),
                    subtitle = state.text(
                        "Merge visible layers into a new top layer",
                        "دمج الطبقات المرئية في طبقة عليا جديدة",
                        "将可见图层合并为新的顶层图层",
                    ),
                    icon = HearthIconName.Layers,
                    accentColor = HearthColors.ember,
                    accentFill = HearthColors.ember.copy(alpha = 0.16f),
                    onClick = { onAction(CraftAction.LayerCommand("layer.stampVisible", "{}")) },
                )
            )
        }
        if (summary.layerCount > 1 && "layer.flattenImage" in enabledCmds) {
            add(
                PhotoHistoryQuickActionSpec(
                    tag = "craft.photo.history.action.flatten_image",
                    title = state.text("Flatten Image", "تسطيح الصورة", "拼合图像"),
                    subtitle = state.text(
                        "Combine all layers onto a single background",
                        "دمج جميع الطبقات في خلفية واحدة",
                        "将所有图层合并为单一背景",
                    ),
                    icon = HearthIconName.Photo,
                    accentColor = HearthColors.photo,
                    accentFill = HearthColors.photoFill,
                    onClick = { onAction(CraftAction.Run("layer.flattenImage")) },
                )
            )
        }
        if ("image.revealAll" in enabledCmds) {
            add(
                PhotoHistoryQuickActionSpec(
                    tag = "craft.photo.history.action.reveal_all",
                    title = state.text("Reveal All", "إظهار الكل", "显示全部"),
                    subtitle = state.text(
                        "Expand canvas to fit out-of-bounds layers",
                        "توسيع اللوحة لإظهار أجزاء الطبقات خارج الحدود",
                        "扩展画布以显示超出边界的图层内容",
                    ),
                    icon = HearthIconName.Reframe,
                    accentColor = HearthColors.video,
                    accentFill = HearthColors.videoFill,
                    onClick = { onAction(CraftAction.LayerCommand("image.revealAll", "{}")) },
                )
            )
        }
        if ("image.trim" in enabledCmds) {
            add(
                PhotoHistoryQuickActionSpec(
                    tag = "craft.photo.history.action.trim_alpha",
                    title = state.text("Trim Alpha", "قص الفراغ الشفاف", "修剪透明区"),
                    subtitle = state.text(
                        "Crop transparent edges around artwork",
                        "قص الحواف الشفافة حول التصميم",
                        "自动裁切画面四周透明边缘",
                    ),
                    icon = HearthIconName.Crop,
                    accentColor = HearthColors.audio,
                    accentFill = HearthColors.audioFill,
                    onClick = {
                        onAction(
                            CraftAction.LayerCommand(
                                "image.trim",
                                """{"basedOn":"transparent","top":true,"bottom":true,"left":true,"right":true}""",
                            )
                        )
                    },
                )
            )
        }
        if (onDuplicateProject != null) {
            add(
                PhotoHistoryQuickActionSpec(
                    tag = "craft.photo.history.action.duplicate_project",
                    title = state.text("Duplicate Photo Project", "نسخ مشروع الصورة", "复制照片项目"),
                    subtitle = state.text(
                        "Save a separate copy in your studio library",
                        "حفظ نسخة مستقلة في مكتبة الاستوديو",
                        "在工作室库中保存独立副本",
                    ),
                    icon = HearthIconName.Copy,
                    accentColor = HearthColors.ember,
                    accentFill = HearthColors.ember.copy(alpha = 0.16f),
                    onClick = {
                        onClose()
                        onDuplicateProject()
                    },
                )
            )
        }
    }

    HearthSheet(
        title = state.text("Session History", "سجل الجلسة", "会话历史"),
        onDismissRequest = onClose,
        closeLabel = state.text("Close history", "إغلاق السجل", "关闭历史"),
        modifier = Modifier.hearthTag("craft.photo.history"),
        height = HearthSheetHeight.Full,
        header = {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    state.title.ifBlank { state.text("Photo document", "مستند صورة", "照片文档") },
                    Modifier.weight(1f),
                    style = HearthType.caption,
                    color = HearthColors.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val layerPillText = if (summary.layerCount == 1) {
                    state.text("1 layer", "طبقة واحدة", "1 个图层")
                } else {
                    state.text("${summary.layerCount} layers", "${summary.layerCount} طبقات", "${summary.layerCount} 个图层")
                }
                Text(
                    layerPillText,
                    Modifier
                        .clip(HearthShapes.pill)
                        .background(HearthColors.surface3)
                        .border(1.dp, HearthColors.line.copy(alpha = 0.55f), HearthShapes.pill)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    style = HearthType.clipLabel,
                    color = HearthColors.textSecondary,
                )
            }
        },
        footer = {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HearthButton(
                    state.text("Close", "إغلاق", "关闭"),
                    onClose,
                    Modifier.hearthTag("craft.photo.history.done"),
                    variant = HearthButtonVariant.Secondary,
                    compact = true,
                )
            }
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. Revision & Undo/Redo Card
            HistorySectionCard(Modifier.hearthTag("craft.photo.history.revision_card")) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(HearthColors.photoFill),
                        contentAlignment = Alignment.Center,
                    ) {
                        HearthIcon(HearthIconName.History, null, Modifier.size(18.dp), HearthColors.photo)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            state.text(
                                "Revision #${summary.revisionNumber}",
                                "المراجعة #${summary.revisionNumber}",
                                "修订 #${summary.revisionNumber}",
                            ),
                            Modifier.hearthTag("craft.photo.history.revision"),
                            style = HearthType.headline,
                            color = HearthColors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val subtitle = when {
                            pendingCount > 0 -> state.text(
                                "Undo steps back staged edits first",
                                "يتراجع التراجع عن التعديلات المعلّقة أولاً",
                                "撤销将优先回退暂存编辑",
                            )
                            summary.canUndo || summary.canRedo -> state.text(
                                "Step through committed revisions",
                                "تنقّل بين المراجعات المحفوظة",
                                "在已提交的修订之间切换",
                            )
                            else -> state.text(
                                "At initial session revision",
                                "عند المراجعة الأولى للجلسة",
                                "当前处于初始会话修订",
                            )
                        }
                        Text(
                            subtitle,
                            style = HearthType.caption,
                            color = HearthColors.textTertiary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    HistoryStatusBadge(
                        state = state,
                        pendingCount = pendingCount,
                        modifier = Modifier.hearthTag("craft.photo.history.status"),
                    )
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HearthButton(
                        state.text("Undo", "تراجع", "撤销"),
                        { onAction(CraftAction.Undo) },
                        Modifier
                            .weight(1f)
                            .hearthTag("craft.photo.history.undo"),
                        icon = HearthIconName.Undo,
                        variant = HearthButtonVariant.Secondary,
                        enabled = undoEnabled,
                        compact = true,
                    )
                    HearthButton(
                        state.text("Redo", "إعادة", "重做"),
                        { onAction(CraftAction.Redo) },
                        Modifier
                            .weight(1f)
                            .hearthTag("craft.photo.history.redo"),
                        icon = HearthIconName.Redo,
                        variant = HearthButtonVariant.Secondary,
                        enabled = redoEnabled,
                        compact = true,
                    )
                }
            }

            // 2. Staged Draft Stack Card (shown when there are staged edits)
            if (summary.stagedSteps.isNotEmpty()) {
                HistorySectionCard(Modifier.hearthTag("craft.photo.history.staged")) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HearthIcon(HearthIconName.Pipeline, null, Modifier.size(16.dp), HearthColors.ember)
                        Text(
                            state.text("Staged Draft Stack", "مكدس التعديلات المعلّقة", "暂存编辑队列"),
                            Modifier
                                .weight(1f)
                                .semantics { heading() },
                            style = HearthType.label,
                            color = HearthColors.textPrimary,
                        )
                        Text(
                            "${summary.stagedSteps.size}",
                            Modifier
                                .clip(HearthShapes.pill)
                                .background(HearthColors.ember.copy(alpha = 0.18f))
                                .padding(horizontal = 9.dp, vertical = 2.dp),
                            style = HearthType.numeric,
                            color = HearthColors.ember,
                        )
                    }

                    Column(
                        Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        summary.stagedSteps.forEachIndexed { index, step ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(HearthShapes.image)
                                    .background(HearthColors.surface2)
                                    .border(1.dp, HearthColors.line.copy(alpha = 0.5f), HearthShapes.image)
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                                    .hearthTag(hearthSafeTag("craft.photo.history.step", step.commandId)),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(HearthColors.ember.copy(alpha = 0.18f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        "${index + 1}",
                                        style = HearthType.numeric,
                                        color = HearthColors.ember,
                                    )
                                }
                                Text(
                                    step.displayName,
                                    Modifier.weight(1f),
                                    style = HearthType.label,
                                    color = HearthColors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                HearthIconButton(
                                    HearthIconName.Close,
                                    state.text(
                                        "Remove ${step.displayName}",
                                        "إزالة ${step.displayName}",
                                        "移除 ${step.displayName}",
                                    ),
                                    { onAction(CraftAction.RemoveDraft(step.commandId)) },
                                    Modifier
                                        .size(36.dp)
                                        .hearthTag(hearthSafeTag("craft.photo.history.remove", step.commandId)),
                                    enabled = step.removable && !state.busy,
                                )
                            }
                        }
                    }

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        HearthButton(
                            state.text("Discard All", "تجاهل الكل", "全部放弃"),
                            { onAction(CraftAction.Cancel) },
                            Modifier
                                .weight(1f)
                                .hearthTag("craft.photo.history.discard_all"),
                            icon = HearthIconName.Delete,
                            variant = HearthButtonVariant.Danger,
                            enabled = !state.busy,
                            compact = true,
                        )
                        HearthButton(
                            state.text("Apply All", "تطبيق الكل", "全部应用"),
                            { onAction(CraftAction.Apply) },
                            Modifier
                                .weight(1f)
                                .hearthTag("craft.photo.history.apply_all"),
                            icon = HearthIconName.Check,
                            variant = HearthButtonVariant.Primary,
                            enabled = craftCanApply(state),
                            compact = true,
                        )
                    }
                }
            }

            // 3. Quick Canvas & Layer Actions Card
            if (quickActions.isNotEmpty()) {
                HistorySectionCard(Modifier.hearthTag("craft.photo.history.quick_actions")) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HearthIcon(HearthIconName.Sparkles, null, Modifier.size(16.dp), HearthColors.photo)
                        Text(
                            state.text(
                                "Quick Canvas & Layer Actions",
                                "إجراءات سريعة للوحة والطبقات",
                                "画布与图层快捷操作",
                            ),
                            Modifier
                                .weight(1f)
                                .semantics { heading() },
                            style = HearthType.label,
                            color = HearthColors.textPrimary,
                        )
                    }

                    if (state.draftCount > 0) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(HearthShapes.image)
                                .background(HearthColors.photoFill.copy(alpha = 0.6f))
                                .border(1.dp, HearthColors.photo.copy(alpha = 0.45f), HearthShapes.image)
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            HearthIcon(HearthIconName.Warning, null, Modifier.size(15.dp), HearthColors.photo)
                            Text(
                                state.text(
                                    "Apply or discard staged edits before running quick studio actions.",
                                    "طبّق أو تجاهل التعديلات المعلّقة قبل تشغيل الإجراءات السريعة.",
                                    "执行快捷操作前，请先应用或放弃暂存编辑。",
                                ),
                                style = HearthType.caption,
                                color = HearthColors.textPrimary,
                            )
                        }
                    }

                    Column(
                        Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        quickActions.forEach { spec ->
                            HistoryQuickActionRow(
                                spec = spec,
                                enabled = instantAllowed,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistorySectionCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(HearthShapes.field)
            .background(HearthColors.surface1)
            .border(1.dp, HearthColors.line.copy(alpha = 0.65f), HearthShapes.field)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        content()
    }
}

@Composable
private fun HistoryStatusBadge(
    state: CraftWorkspaceState,
    pendingCount: Int,
    modifier: Modifier = Modifier,
) {
    val label = when {
        state.busy -> state.text("Working…", "جارٍ العمل…", "处理中…")
        pendingCount == 1 -> state.text("1 staged edit", "تعديل واحد معلّق", "1 项暂存编辑")
        pendingCount > 1 -> state.text(
            "$pendingCount staged edits",
            "$pendingCount تعديلات معلّقة",
            "$pendingCount 项暂存编辑",
        )
        else -> state.text("Saved", "محفوظ", "已保存")
    }
    val hasPending = pendingCount > 0 || state.busy
    val bgColor by animateColorAsState(
        if (hasPending) HearthColors.ember.copy(alpha = 0.18f) else HearthColors.audioFill,
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "history status bg",
    )
    val borderColor by animateColorAsState(
        if (hasPending) HearthColors.ember.copy(alpha = 0.45f) else HearthColors.success.copy(alpha = 0.45f),
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "history status border",
    )
    val textColor by animateColorAsState(
        if (hasPending) HearthColors.ember else HearthColors.success,
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "history status text",
    )

    Row(
        modifier
            .clip(HearthShapes.pill)
            .background(bgColor)
            .border(1.dp, borderColor, HearthShapes.pill)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(textColor),
        )
        Text(
            label,
            style = HearthType.clipLabel,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HistoryQuickActionRow(
    spec: PhotoHistoryQuickActionSpec,
    enabled: Boolean,
) {
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by hearthPressScale(pressed && enabled, pressedScale = 0.985f)
    val containerColor by animateColorAsState(
        when {
            !enabled -> HearthColors.surface2.copy(alpha = 0.65f)
            pressed -> HearthColors.surface3
            else -> HearthColors.surface2
        },
        animationSpec = hearthMotionSpec(HearthMotion.quickMillis),
        label = "history action bg",
    )
    val contentAlpha = if (enabled) 1f else 0.45f

    Surface(
        onClick = {
            haptic.hearthTick()
            spec.onClick()
        },
        enabled = enabled,
        interactionSource = interaction,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .hearthTag(spec.tag),
        shape = HearthShapes.image,
        color = containerColor,
        border = BorderStroke(1.dp, HearthColors.line.copy(alpha = if (enabled) 0.55f else 0.3f)),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(spec.accentFill.copy(alpha = spec.accentFill.alpha * contentAlpha)),
                contentAlignment = Alignment.Center,
            ) {
                HearthIcon(
                    spec.icon,
                    null,
                    Modifier.size(17.dp),
                    spec.accentColor.copy(alpha = contentAlpha),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    spec.title,
                    style = HearthType.label,
                    color = HearthColors.textPrimary.copy(alpha = contentAlpha),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    spec.subtitle,
                    style = HearthType.caption,
                    color = HearthColors.textTertiary.copy(alpha = contentAlpha),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            HearthIcon(
                HearthIconName.Forward,
                null,
                Modifier.size(15.dp),
                HearthColors.textTertiary.copy(alpha = contentAlpha),
            )
        }
    }
}

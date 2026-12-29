package dev.hearth.feature.compare

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*

@Composable
fun ComparisonScreen(
    session: ComparisonSession,
    imageA: ImageBitmap?,
    imageB: ImageBitmap?,
    language: AppLanguage,
    onChange: ((ComparisonSession) -> ComparisonSession) -> Unit,
    onPick: (CompareSlot) -> Unit,
    onRefreshPhoto: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    deviceLogicalDpi: Int? = null,
    busy: Boolean = false,
    saving: Boolean = false,
    error: String? = null,
    onRetrySave: () -> Unit,
    onLeaveWithoutSaving: () -> Unit = onBack,
    onCancelPreparation: (() -> Unit)? = null,
    gestureActive: Boolean = false,
    onGestureChange: ((ComparisonSession) -> ComparisonSession) -> Unit = onChange,
    onGestureFinished: (Boolean) -> Unit = {},
) {
    fun t(en: String, ar: String, zh: String) = language.compareText(en, ar, zh)
    var tab by rememberSaveable(session.projectId) { mutableIntStateOf(0) }
    var expanded by rememberSaveable(session.projectId) { mutableStateOf(false) }
    var calibrationPreview by rememberSaveable(session.projectId) { mutableStateOf(true) }
    val hideCalibrationPreview = tab == 2 && !calibrationPreview && !expanded
    val large = LocalDensity.current.fontScale >= 1.5f
    val controlsBusy = busy || gestureActive
    @Composable
    fun Controls(modifier: Modifier, scroll: Boolean = true) {
        Column(
            (if (scroll) modifier.verticalScroll(rememberScrollState()) else modifier)
                .padding(12.dp)
                .hearthTag("compare.controls"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (error != null)
                HearthCard(Modifier.fillMaxWidth()) {
                    Text(error, style = HearthType.body, color = HearthColors.danger)
                    HearthButton(
                        t("Retry saving", "إعادة محاولة الحفظ", "重试保存"),
                        onRetrySave,
                        Modifier.fillMaxWidth(),
                        variant = HearthButtonVariant.Secondary,
                        enabled = !busy,
                    )
                    HearthButton(
                        t(
                            "Back without the latest comparison changes",
                            "رجوع دون آخر تغييرات المقارنة",
                            "返回并放弃最新对比更改",
                        ),
                        onLeaveWithoutSaving,
                        Modifier.fillMaxWidth(),
                        variant = HearthButtonVariant.Quiet,
                        enabled = !busy,
                    )
                }
            when (tab) {
                0 ->
                    CompareImageControls(
                        session,
                        language,
                        onChange,
                        onPick,
                        onRefreshPhoto,
                        controlsBusy,
                    )
                1 ->
                    CompareMeasurementControls(
                        session,
                        language,
                        onChange,
                        { tab = 2 },
                        controlsBusy,
                    )
                else ->
                    CompareCalibrationControls(
                        session,
                        language,
                        onChange,
                        deviceLogicalDpi,
                        controlsBusy,
                    )
            }
        }
    }
    BoxWithConstraints(
        modifier.fillMaxSize().background(HearthColors.background).safeDrawingPadding().imePadding()
    ) {
        val wide = maxWidth >= 760.dp && !large
        val short = maxHeight < 600.dp
        Column {
            Row(
                Modifier.fillMaxWidth().padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HearthIconButton(
                    HearthIconName.Back,
                    t("Back to photo", "العودة للصورة", "返回照片"),
                    onBack,
                    enabled = !busy,
                )
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text(
                        t("Compare images", "مقارنة الصور", "图片对比"),
                        style = HearthType.title,
                        color = HearthColors.textPrimary,
                    )
                    Text(
                        if (busy) t("Preparing image…", "تجهيز الصورة…", "正在准备图片…")
                        else if (error != null)
                            t("Changes not saved", "التغييرات غير محفوظة", "更改未保存")
                        else if (gestureActive)
                            t("Moving · release to save", "تحريك · ارفع إصبعك للحفظ", "正在移动 · 松手保存")
                        else if (saving) t("Saving comparison…", "حفظ المقارنة…", "正在保存对比…")
                        else
                            t(
                                "Comparison saved · photos unchanged",
                                "المقارنة محفوظة · الصور دون تغيير",
                                "对比已保存 · 照片未改变",
                            ),
                        style = HearthType.caption,
                        color =
                            if (error != null) HearthColors.danger else HearthColors.textSecondary,
                    )
                }
            }
            if (busy && onCancelPreparation != null)
                HearthButton(
                    t("Cancel image preparation", "إلغاء تجهيز الصورة", "取消图片准备"),
                    onCancelPreparation,
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    variant = HearthButtonVariant.Secondary,
                )
            if (!hideCalibrationPreview) {
                HearthSegmentedControl(
                    listOf(
                        t("Side by side", "جنبًا إلى جنب", "左右对比"),
                        t("Top / bottom", "أعلى / أسفل", "上下对比"),
                        t("Overlay", "تراكب", "叠加"),
                    ),
                    session.layout.ordinal,
                    { i -> onChange { it.copy(layout = CompareLayout.entries[i]) } },
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp).hearthTag("compare.layout"),
                    enabled = !busy,
                )
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HearthIconButton(
                        HearthIconName.Remove,
                        t("Zoom out", "تصغير", "缩小"),
                        { onChange { it.copy(zoom = (it.zoom / 1.25).coerceAtLeast(1.0)) } },
                        enabled = !busy && session.zoom > 1.0,
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Fit × ${compareNumber(session.zoom)}",
                            style = HearthType.numeric,
                            color = HearthColors.textSecondary,
                        )
                        if (!large)
                            Text(
                                "Δ ${session.measuredDistance()?.let(::compareNumber) ?: "—"} ${session.unit.symbol} · ${session.measurementSource.name}",
                                style = HearthType.caption,
                                color = HearthColors.photo,
                                modifier = Modifier.hearthTag("compare.span"),
                            )
                    }
                    HearthIconButton(
                        HearthIconName.Add,
                        t("Zoom in", "تكبير", "放大"),
                        { onChange { it.copy(zoom = (it.zoom * 1.25).coerceAtMost(16.0)) } },
                        enabled = !busy && session.zoom < 16.0,
                    )
                    HearthButton(
                        t("Fit", "ملاءمة", "适应"),
                        { onChange { it.copy(zoom = 1.0, panX = 0.0, panY = 0.0) } },
                        variant = HearthButtonVariant.Quiet,
                        compact = true,
                        enabled = !busy,
                    )
                    HearthIconButton(
                        HearthIconName.Reframe,
                        if (expanded) t("Show controls", "إظهار الأدوات", "显示控件")
                        else t("Expand canvas", "توسيع اللوحة", "展开画布"),
                        { expanded = !expanded },
                        selected = expanded,
                    )
                }
                if (large)
                    Text(
                        "Δ ${session.measuredDistance()?.let(::compareNumber) ?: "—"} ${session.unit.symbol} · ${session.measurementSource.name}",
                        style = HearthType.numeric,
                        color = HearthColors.photo,
                        modifier = Modifier.padding(horizontal = 12.dp).hearthTag("compare.span"),
                    )
            }
            if (!expanded)
                HearthSegmentedControl(
                    listOf(
                        t("Images", "الصور", "图片"),
                        t("Measure", "القياس", "测量"),
                        t("Calibration", "ضبط القياس", "校准"),
                    ),
                    tab,
                    { tab = it },
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp).hearthTag("compare.tabs"),
                )
            if (tab == 2 && !expanded)
                HearthToggle(
                    t(
                        "Show preview during calibration",
                        "إظهار المعاينة أثناء ضبط القياس",
                        "校准时显示预览",
                    ),
                    calibrationPreview,
                    { calibrationPreview = it },
                    Modifier.fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .hearthTag("compare.calibration.preview"),
                    enabled = !controlsBusy,
                )
            if (hideCalibrationPreview) Controls(Modifier.weight(1f).fillMaxWidth())
            else if (expanded)
                ComparisonCanvas(
                    session,
                    imageA,
                    imageB,
                    language,
                    onChange,
                    Modifier.weight(1f).fillMaxWidth().padding(12.dp),
                    enabled = !busy,
                    onGestureChange = onGestureChange,
                    onGestureFinished = onGestureFinished,
                )
            else if (wide)
                Row(Modifier.weight(1f)) {
                    ComparisonCanvas(
                        session,
                        imageA,
                        imageB,
                        language,
                        onChange,
                        Modifier.weight(1f).fillMaxHeight().padding(12.dp),
                        enabled = !busy,
                        onGestureChange = onGestureChange,
                        onGestureFinished = onGestureFinished,
                    )
                    Controls(Modifier.width(340.dp).fillMaxHeight())
                }
            else
                Column(Modifier.weight(1f)) {
                    // Large text scrolls the canvas and controls together; no unreachable tiny
                    // inspector.
                    if (large || short)
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                            ComparisonCanvas(
                                session,
                                imageA,
                                imageB,
                                language,
                                onChange,
                                Modifier.fillMaxWidth()
                                    .height(
                                        if (session.layout == CompareLayout.TOP_BOTTOM) 420.dp
                                        else 300.dp
                                    )
                                    .padding(12.dp),
                                enabled = !busy,
                                onGestureChange = onGestureChange,
                                onGestureFinished = onGestureFinished,
                            )
                            Controls(Modifier.fillMaxWidth(), scroll = false)
                        }
                    else {
                        ComparisonCanvas(
                            session,
                            imageA,
                            imageB,
                            language,
                            onChange,
                            Modifier.fillMaxWidth()
                                .height(
                                    if (session.layout == CompareLayout.TOP_BOTTOM) 340.dp
                                    else 290.dp
                                )
                                .padding(12.dp),
                            enabled = !busy,
                            onGestureChange = onGestureChange,
                            onGestureFinished = onGestureFinished,
                        )
                        Controls(Modifier.weight(1f).fillMaxWidth())
                    }
                }
        }
    }
}

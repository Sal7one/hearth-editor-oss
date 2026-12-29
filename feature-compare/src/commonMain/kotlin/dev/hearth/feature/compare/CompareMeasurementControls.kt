package dev.hearth.feature.compare

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*

@Composable
internal fun CompareMeasurementControls(
    session: ComparisonSession,
    language: AppLanguage,
    onChange: CompareChange,
    onCalibration: () -> Unit,
    busy: Boolean,
) {
    fun t(en: String, ar: String, zh: String) = language.compareText(en, ar, zh)
    HearthSegmentedControl(
        listOf(
            t("Vertical lines", "خطوط عمودية", "垂直线"),
            t("Horizontal lines", "خطوط أفقية", "水平线"),
        ),
        session.axis.ordinal,
        { i -> onChange { s -> s.withAxis(GuideAxis.entries[i]) } },
        Modifier.fillMaxWidth(),
        enabled = !busy,
        revealSelection = false,
    )
    Text(
        t("Measure using", "القياس باستخدام", "测量基准"),
        style = HearthType.label,
        color = HearthColors.textSecondary,
    )
    HearthSegmentedControl(
        listOf("A", "B"),
        session.measurementSource.ordinal,
        { i -> onChange { it.copy(measurementSource = CompareSlot.entries[i]) } },
        Modifier.fillMaxWidth(),
        enabled = !busy,
        revealSelection = false,
    )
    HearthSegmentedControl(
        MeasureUnit.entries.map { it.symbol },
        session.unit.ordinal,
        { i -> onChange { it.copy(unit = MeasureUnit.entries[i]) } },
        Modifier.fillMaxWidth().hearthTag("compare.units"),
        enabled = !busy,
        revealSelection = false,
    )
    val distance = session.measuredDistance()
    HearthCard(Modifier.fillMaxWidth()) {
        Text(
            t("Distance · line 1 → line 2", "المسافة · الخط 1 ← الخط 2", "距离 · 线 1 → 线 2"),
            style = HearthType.label,
            color = HearthColors.textSecondary,
        )
        Text(
            distance?.let { "${compareNumber(it)} ${session.unit.symbol}" }
                ?: t("Calibration needed", "يلزم ضبط القياس", "需要校准"),
            style = HearthType.title,
            color = HearthColors.photo,
            modifier = Modifier.hearthTag("compare.distance"),
        )
        session.copy(unit = MeasureUnit.PX).measuredDistance()?.let { pixels ->
            val source = session.measurementSource
            val image = checkNotNull(session.image(source))
            Text(
                t(
                    "${source.name}: ${compareNumber(pixels)} source-image px · ${image.width} × ${image.height} image",
                    "${source.name}: ${compareNumber(pixels)} بكسل من المصدر · صورة ${image.width} × ${image.height}",
                    "${source.name}：${compareNumber(pixels)} 源图片像素 · ${image.width} × ${image.height} 图片",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
                modifier = Modifier.hearthTag("compare.source.span"),
            )
        }
        val other = if (session.measurementSource == CompareSlot.A) CompareSlot.B else CompareSlot.A
        session.measuredDistance(other)?.let {
            Text(
                t(
                    "Same span on ${other.name}: ${compareNumber(it)} ${session.unit.symbol}",
                    "نفس المدى على ${other.name}: ${compareNumber(it)} ${session.unit.symbol}",
                    "${other.name} 上相同范围：${compareNumber(it)} ${session.unit.symbol}",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
        }
        Text(
            t(
                "Source coordinates · view zoom does not affect the distance.",
                "إحداثيات المصدر · تكبير العرض لا يغيّر المسافة.",
                "源坐标 · 视图缩放不影响距离。",
            ),
            style = HearthType.caption,
            color = HearthColors.textSecondary,
        )
    }
    if (distance == null) {
        Text(
            if (session.image(session.measurementSource) == null)
                t(
                    "Choose image ${session.measurementSource.name} first.",
                    "اختر الصورة ${session.measurementSource.name} أولًا.",
                    "请先选择图片 ${session.measurementSource.name}。",
                )
            else if (session.unit == MeasureUnit.DP)
                t(
                    "Enter this screenshot's logical DPI and resize factor. The viewer's density cannot supply them.",
                    "أدخل الكثافة المنطقية ومعامل تغيير حجم لقطة الشاشة. كثافة جهاز العرض لا تكفي.",
                    "请输入此截图的逻辑 DPI 和缩放比例。查看设备的密度不能代替它们。",
                )
            else
                t(
                    "Enter physical PPI or calibrate a known length. Logical DPI is not physical size.",
                    "أدخل PPI الفعلي أو اضبط طولًا معلومًا. الكثافة المنطقية ليست حجمًا فعليًا.",
                    "输入物理 PPI 或用已知长度校准。逻辑 DPI 不是物理尺寸。",
                ),
            style = HearthType.body,
            color = HearthColors.warning,
        )
        HearthButton(
            t("Set calibration", "ضبط القياس", "设置校准"),
            onCalibration,
            Modifier.fillMaxWidth(),
            icon = HearthIconName.Adjust,
            variant = HearthButtonVariant.Secondary,
        )
    }
    key(session.axis, session.unit, session.measurementSource) {
        for (index in 1..2) {
            CompareNumberField(
                session.worldToUnit(if (index == 1) session.line1 else session.line2),
                t(
                    "Line $index · ${session.unit.symbol}",
                    "الخط $index · ${session.unit.symbol}",
                    "线 $index · ${session.unit.symbol}",
                ),
                language,
                { value ->
                    onChange { s ->
                        val world = checkNotNull(s.unitToWorld(checkNotNull(value)))
                        if (index == 1) s.copy(line1 = world) else s.copy(line2 = world)
                    }
                },
                Modifier.fillMaxWidth().hearthTag("compare.line.$index"),
                range = (session.worldToUnit(-1e6) ?: -1e6)..(session.worldToUnit(1e6) ?: 1e6),
                enabled = distance != null && !busy,
            )
        }
    }
    HearthButton(
        t(
            "Reset guides to quarter / three-quarter",
            "إعادة الخطوط إلى الربع وثلاثة أرباع",
            "将参考线重置到四分之一与四分之三",
        ),
        {
            onChange {
                val extent =
                    if (it.axis == GuideAxis.VERTICAL) it.imageA.width else it.imageA.height
                it.copy(line1 = extent * .25, line2 = extent * .75)
            }
        },
        Modifier.fillMaxWidth(),
        variant = HearthButtonVariant.Quiet,
        enabled = !busy,
    )
    Text(
        t(
            "Drag either line on the canvas, or type its position. The two lines can cross.",
            "اسحب أحد الخطين على اللوحة أو اكتب موضعه. يمكن للخطين التقاطع.",
            "拖动画布上的参考线或输入位置。两条线可以交叉。",
        ),
        style = HearthType.caption,
        color = HearthColors.textSecondary,
    )
}

package dev.hearth.feature.compare

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*

@Composable
internal fun CompareCalibrationControls(
    session: ComparisonSession,
    language: AppLanguage,
    onChange: CompareChange,
    deviceLogicalDpi: Int?,
    busy: Boolean,
) {
    fun t(en: String, ar: String, zh: String) = language.compareText(en, ar, zh)
    Text(
        t("Calibration belongs to each source", "ضبط القياس يخص كل مصدر", "每个源图片分别校准"),
        style = HearthType.headline,
        color = HearthColors.textPrimary,
    )
    Text(
        t(
            "dp uses capture density; cm/in use physical PPI. Never infer either from an image's print DPI.",
            "dp يستخدم كثافة الالتقاط؛ سم/بوصة يستخدم PPI الفعلي. لا تستنتجها من DPI الطباعة.",
            "dp 使用截图密度；cm/in 使用物理 PPI。不要从图片打印 DPI 推断。",
        ),
        style = HearthType.body,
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
    val slot = session.measurementSource
    val image = session.image(slot)
    if (image == null) {
        Text(
            t("Choose image $slot first.", "اختر صورة $slot أولًا.", "请先选择图片 $slot。"),
            style = HearthType.body,
            color = HearthColors.warning,
        )
        return
    }
    val c = image.calibration
    key(slot, image.fileName) {
        CompareDevicePresetControls(
            image,
            slot,
            language,
            { value -> onChange { it.calibrate(slot, value) } },
            busy,
        )
        CompareNumberField(
            c.logicalDpi,
            t(
                "Logical DPI · screenshot's device",
                "DPI المنطقي · جهاز لقطة الشاشة",
                "逻辑 DPI · 截图设备",
            ),
            language,
            { v ->
                onChange { s ->
                    s.calibrate(slot, checkNotNull(s.image(slot)).calibration.copy(logicalDpi = v))
                }
            },
            Modifier.fillMaxWidth().hearthTag("compare.dpi"),
            range = 40.0..3200.0,
            optional = true,
            enabled = !busy,
        )
        Text(
            t(
                "Developer options → Minimum width is measured in dp, not DPI. Don't enter that number here.",
                "خيارات المطور ← الحد الأدنى للعرض بوحدة dp وليس DPI. لا تدخل ذلك الرقم هنا.",
                "开发者选项中的最小宽度单位是 dp，不是 DPI。不要在此输入该数值。",
            ),
            style = HearthType.caption,
            color = HearthColors.warning,
            modifier = Modifier.hearthTag("compare.dpi.help"),
        )
        c.pixelsPerUnit(MeasureUnit.DP, session.axis)?.let { pixels ->
            Text(
                t(
                    "${slot.name}: 1 dp = ${compareNumber(pixels)} image px · 4 dp ≈ ${compareNumber(4 * pixels)} image px. Includes the resize factor below.",
                    "${slot.name}: ‏1 dp = ${compareNumber(pixels)} بكسل بالصورة · ‏4 dp ≈ ${compareNumber(4 * pixels)} بكسل. يشمل معامل الحجم أدناه.",
                    "${slot.name}：1 dp = ${compareNumber(pixels)} 图片像素 · 4 dp ≈ ${compareNumber(4 * pixels)} 图片像素。已计入下面的缩放比例。",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
                modifier = Modifier.hearthTag("compare.dpi.example"),
            )
        }
        if (deviceLogicalDpi != null) {
            HearthButton(
                t(
                    "Use this device's $deviceLogicalDpi DPI",
                    "استخدم DPI هذا الجهاز: $deviceLogicalDpi",
                    "使用此设备的 $deviceLogicalDpi DPI",
                ),
                {
                    onChange { s ->
                        s.calibrate(
                            slot,
                            checkNotNull(s.image(slot))
                                .calibration
                                .copy(logicalDpi = deviceLogicalDpi.toDouble()),
                        )
                    }
                },
                Modifier.fillMaxWidth(),
                variant = HearthButtonVariant.Secondary,
                enabled = !busy,
                // This is the current display's resource density, not the panel's physical PPI.
            )
            Text(
                t(
                    "Use only for screenshots captured at this device's current logical density.",
                    "للقطات الملتقطة بكثافة هذا الجهاز المنطقية الحالية فقط.",
                    "仅用于以此设备当前逻辑密度截取的截图。",
                ),
                style = HearthType.caption,
                color = HearthColors.warning,
            )
        }
        CompareNumberField(
            c.captureScale,
            t(
                "Uniform resize factor · 1 = unchanged",
                "معامل الحجم المتناسب · 1 = دون تغيير",
                "等比缩放比例 · 1 = 未缩放",
            ),
            language,
            { v ->
                onChange { s ->
                    s.calibrate(
                        slot,
                        checkNotNull(s.image(slot))
                            .calibration
                            .copy(captureScale = checkNotNull(v)),
                    )
                }
            },
            Modifier.fillMaxWidth(),
            range = .01..100.0,
            enabled = !busy,
        )
        Text(
            t(
                "Half-size uses 0.5. Stretched screenshots need an undistorted original for dp comparison.",
                "نصف الحجم يستخدم 0.5. اللقطات المشوهة تحتاج الأصل لمقارنة dp.",
                "缩小一半使用 0.5。非等比拉伸截图的 dp 对比需要未变形的原图。",
            ),
            style = HearthType.caption,
            color = HearthColors.textSecondary,
        )
        CompareNumberField(
            c.ppiX,
            t("Physical PPI · horizontal", "PPI الفعلي · أفقي", "物理 PPI · 水平"),
            language,
            { v ->
                onChange { s ->
                    s.calibrate(
                        slot,
                        checkNotNull(s.image(slot)).calibration.asManual().copy(ppiX = v),
                    )
                }
            },
            Modifier.fillMaxWidth(),
            range = 1.0..10000.0,
            optional = true,
            enabled = !busy,
        )
        CompareNumberField(
            c.ppiY,
            t("Physical PPI · vertical", "PPI الفعلي · عمودي", "物理 PPI · 垂直"),
            language,
            { v ->
                onChange { s ->
                    s.calibrate(
                        slot,
                        checkNotNull(s.image(slot)).calibration.asManual().copy(ppiY = v),
                    )
                }
            },
            Modifier.fillMaxWidth(),
            range = 1.0..10000.0,
            optional = true,
            enabled = !busy,
        )
        CompareNumberField(
            c.physicalPixelScale,
            t(
                "Physical pixel factor",
                "معامل البكسل الفعلي",
                "物理像素比例",
            ),
            language,
            { v ->
                onChange { s ->
                    s.calibrate(
                        slot,
                        checkNotNull(s.image(slot))
                            .calibration
                            .asManual()
                            .copy(physicalPixelScale = v),
                    )
                }
            },
            Modifier.fillMaxWidth().hearthTag("compare.physical.factor"),
            range = .01..100.0,
            optional = true,
            enabled = !busy,
        )
        Text(
            t(
                "Leave blank to use the resize factor for physical units. A device preset sets this independently of dp.",
                "اتركه فارغًا لاستخدام معامل الحجم للوحدات الفعلية. إعداد الجهاز يضبطه مستقلًا عن dp.",
                "留空以使用缩放比例计算物理单位。设备预设会独立于 dp 设置此值。",
            ),
            style = HearthType.caption,
            color = HearthColors.textSecondary,
        )
        var known by remember { mutableStateOf<Double?>(null) }
        var knownValid by remember { mutableStateOf(true) }
        var lengthUnit by remember { mutableStateOf(MeasureUnit.CM) }
        var calibrationError by remember { mutableStateOf<String?>(null) }
        HearthCard(Modifier.fillMaxWidth()) {
            Text(
                t("Calibrate from the guide span", "ضبط القياس من المسافة بين الخطين", "使用参考线跨度校准"),
                style = HearthType.headline,
                color = HearthColors.textPrimary,
            )
            Text(
                t(
                    "Place the lines across a known real length. This sets PPI for that axis only.",
                    "ضع الخطين على طول فعلي معلوم. يضبط PPI لهذا المحور فقط.",
                    "将参考线放在已知真实长度的两端，仅设置该轴的 PPI。",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            HearthSegmentedControl(
                listOf("cm", "in"),
                if (lengthUnit == MeasureUnit.CM) 0 else 1,
                { lengthUnit = if (it == 0) MeasureUnit.CM else MeasureUnit.INCH },
                revealSelection = false,
            )
            CompareNumberField(
                known,
                t(
                    "Known length · ${lengthUnit.symbol}",
                    "طول معلوم · ${lengthUnit.symbol}",
                    "已知长度 · ${lengthUnit.symbol}",
                ),
                language,
                { known = it },
                Modifier.fillMaxWidth(),
                range = .01..10000.0,
                optional = true,
                onValidityChanged = { knownValid = it },
            )
            HearthButton(
                t(
                    "Calibrate ${if (session.axis == GuideAxis.VERTICAL) "X" else "Y"} axis",
                    "ضبط محور ${if (session.axis == GuideAxis.VERTICAL) "X" else "Y"}",
                    "校准 ${if (session.axis == GuideAxis.VERTICAL) "X" else "Y"} 轴",
                ),
                {
                    val result = runCatching {
                        session.calibratedLength(checkNotNull(known), lengthUnit)
                    }
                    if (result.isSuccess) {
                        onChange { it.calibratedLength(checkNotNull(known), lengthUnit) }
                        calibrationError = null
                    } else
                        calibrationError =
                            t(
                                "The resulting PPI must be 1–10000. Check the lines and length.",
                                "يجب أن يكون PPI الناتج 1–10000. تحقق من الخطين والطول.",
                                "结果 PPI 必须为 1–10000，请检查参考线和长度。",
                            )
                },
                Modifier.fillMaxWidth(),
                enabled = !busy && known != null && knownValid && session.line1 != session.line2,
            )
            calibrationError?.let {
                Text(it, style = HearthType.caption, color = HearthColors.danger)
            }
        }
    }
    val normalization = runCatching { session.normalizedB() }
    HearthButton(
        t("Normalize B to A's dp size", "وحّد حجم B مع A بوحدة dp", "按 A 的 dp 尺寸归一化 B"),
        { onChange { it.normalizedB() } },
        Modifier.fillMaxWidth().hearthTag("compare.normalize"),
        variant = HearthButtonVariant.Secondary,
        enabled = !busy && normalization.isSuccess,
    )
    Text(
        if (normalization.isSuccess)
            t(
                "B scale becomes ${compareNumber(normalization.getOrThrow().placementB.scale * 100)}%. One dp then has the same visual size.",
                "يصبح مقياس B ${compareNumber(normalization.getOrThrow().placementB.scale * 100)}%. يظهر dp بالحجم نفسه.",
                "B 缩放变为 ${compareNumber(normalization.getOrThrow().placementB.scale * 100)}%，使一个 dp 的显示尺寸相同。",
            )
        else
            t(
                "Set both logical DPI values first; normalization is limited to 10–1000%.",
                "اضبط DPI المنطقي للصورتين أولًا؛ التوحيد محدود بـ 10–1000%.",
                "先设置两张图片的逻辑 DPI；归一化限于 10–1000%。",
            ),
        style = HearthType.caption,
        color = HearthColors.textSecondary,
    )
    HearthButton(
        t("Clear ${slot.name} calibration", "مسح ضبط ${slot.name}", "清除 ${slot.name} 校准"),
        { onChange { it.calibrate(slot, ImageCalibration()) } },
        Modifier.fillMaxWidth(),
        variant = HearthButtonVariant.Quiet,
        enabled = !busy,
    )
}

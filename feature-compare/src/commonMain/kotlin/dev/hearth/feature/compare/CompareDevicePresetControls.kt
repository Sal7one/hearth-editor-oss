package dev.hearth.feature.compare

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*

@Composable
internal fun CompareDevicePresetControls(
    image: ComparedImage,
    slot: CompareSlot,
    language: AppLanguage,
    onCalibration: (ImageCalibration) -> Unit,
    busy: Boolean,
) {
    fun t(en: String, ar: String, zh: String) = language.compareText(en, ar, zh)
    var chosen by
        rememberSaveable(slot, image.fileName, image.calibration.devicePresetId) {
            mutableStateOf(
                ComparisonDevicePresets.find(image.calibration.devicePresetId)?.id ?: "custom"
            )
        }
    var nativeCrop by
        rememberSaveable(slot, image.fileName) {
            mutableStateOf(
                image.calibration.devicePresetId != null &&
                    ComparisonDevicePresets.find(image.calibration.devicePresetId)
                        ?.fullScreenPixelScale(image) == null
            )
        }
    fun displayName(p: ComparisonDevicePreset): String =
        p.name +
            when (p.display) {
                DeviceDisplay.INNER -> t(" · Inner screen", " · الشاشة الداخلية", " · 内屏")
                DeviceDisplay.COVER -> t(" · Cover screen", " · الشاشة الخارجية", " · 外屏")
                DeviceDisplay.MAIN ->
                    if (p.name.contains("Flip")) t(" · Main screen", " · الشاشة الرئيسية", " · 主屏")
                    else ""
            }
    HearthDropdown(
        t("Physical device preset", "إعداد جاهز للجهاز الفعلي", "实体设备预设"),
        listOf(HearthDropdownOption("custom", t("Custom calibration", "ضبط يدوي", "自定义校准"))) +
            ComparisonDevicePresets.all.map { p ->
                HearthDropdownOption(
                    p.id,
                    displayName(p),
                    "${p.width} × ${p.height} px · ${p.diagonalInches} in · ≈ ${compareNumber(p.ppi)} PPI",
                )
            },
        chosen,
        { id ->
            chosen = id
            if (id == "custom") onCalibration(image.calibration.asManual())
        },
        Modifier.fillMaxWidth().hearthTag("compare.device.preset"),
        enabled = !busy,
    )
    val preset = ComparisonDevicePresets.find(chosen)
    if (preset != null) {
        HearthSegmentedControl(
            listOf(
                t("Full screenshot", "لقطة كاملة", "完整截图"),
                t("Native-pixel crop", "قص ببكسل أصلي", "原生像素裁剪"),
            ),
            if (nativeCrop) 1 else 0,
            { nativeCrop = it == 1 },
            Modifier.fillMaxWidth().hearthTag("compare.device.capture"),
            enabled = !busy,
            revealSelection = false,
        )
        Text(
            if (nativeCrop)
                t(
                    "Choose only if 1 image pixel is 1 native panel pixel. Resized crops need manual calibration.",
                    "اختر فقط إذا كان بكسل الصورة يساوي بكسل الشاشة الأصلي. القص المصغر يحتاج ضبطًا يدويًا.",
                    "仅当一个图片像素对应一个面板原生像素时选择。缩放的裁剪图需手动校准。",
                )
            else
                t(
                    "Choose only for a complete screen capture. Matching reduced resolutions and rotation are accounted for.",
                    "للقطة الشاشة الكاملة فقط. يؤخذ تغير الدقة المتناسب والدوران في الحسبان.",
                    "仅用于完整屏幕截图。支持匹配的降低分辨率和旋转。",
                ),
            style = HearthType.caption,
            color = HearthColors.textSecondary,
        )
        val candidate = preset.calibrate(image, nativeCrop)
        Text(
            if (candidate == null)
                t(
                    "Image aspect ratio doesn't match this display. Check the screen choice, or use native-pixel crop only when appropriate.",
                    "نسبة الصورة لا تطابق الشاشة. تحقق من الشاشة المختارة أو استخدم قص البكسل الأصلي عند انطباقه فقط.",
                    "图片比例与屏幕不匹配。请检查屏幕选择，或确认后使用原生像素裁剪。",
                )
            else
                t(
                    "≈ ${compareNumber(preset.ppi)} panel PPI · physical pixel factor ${compareNumber(candidate.physicalPixelScale!!)}. ${if (preset.estimated) "PPI estimated from resolution and diagonal." else "Manufacturer's rounded PPI."}",
                    "≈ ${compareNumber(preset.ppi)} PPI للشاشة · معامل البكسل الفعلي ${compareNumber(candidate.physicalPixelScale!!)}. ${if (preset.estimated) "PPI مقدّر من الدقة والقطر." else "PPI مقرب من الشركة."}",
                    "≈ ${compareNumber(preset.ppi)} 面板 PPI · 物理像素比例 ${compareNumber(candidate.physicalPixelScale!!)}。${if (preset.estimated) "PPI 由分辨率和对角线估算。" else "厂商给出的近似 PPI。"}",
                ),
            style = HearthType.caption,
            color = if (candidate == null) HearthColors.warning else HearthColors.textSecondary,
        )
        val applied = candidate != null && candidate == image.calibration
        HearthButton(
            if (applied) t("Preset applied to $slot", "الإعداد مطبق على $slot", "预设已应用到 $slot")
            else t("Use this screen calibration", "استخدم ضبط هذه الشاشة", "使用此屏幕校准"),
            { candidate?.let(onCalibration) },
            Modifier.fillMaxWidth().hearthTag("compare.device.apply"),
            variant = HearthButtonVariant.Secondary,
            enabled = !busy && candidate != null && !applied,
        )
    }
    Text(
        t(
            "Device presets set cm/in only. Enter the screenshot's actual logical DPI below for dp; display-size settings can change it.",
            "الإعدادات تضبط سم/بوصة فقط. أدخل DPI المنطقي الفعلي للقطة من أجل dp؛ إعداد حجم العرض قد يغيره.",
            "设备预设仅设置 cm/in。dp 需要下面填写截图的实际逻辑 DPI；显示大小设置可能改变它。",
        ),
        style = HearthType.caption,
        color = HearthColors.textSecondary,
    )
}

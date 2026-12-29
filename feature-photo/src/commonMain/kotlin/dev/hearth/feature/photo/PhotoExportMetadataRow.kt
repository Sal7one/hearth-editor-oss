package dev.hearth.feature.photo

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/**
 * JPEG and WebP receive a fixed allow-list of camera EXIF from the original, with GPS only when the
 * user turns location removal off. Hearth's PNG has no metadata, so it offers no toggle.
 */
@Composable
internal fun PhotoExportMetadataRow(
    state: PhotoState,
    settings: PhotoExportSettings,
    onSettings: (PhotoExportSettings) -> Unit,
) {
    if (settings.format.carriesCameraMetadata) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            HearthToggle(
                state.text("Remove location data", "إزالة بيانات الموقع", "移除位置信息"),
                settings.removeLocation,
                { onSettings(settings.copy(removeLocation = it)) },
                Modifier.fillMaxWidth().hearthTag("photo.export.remove-location"),
                enabled = !state.busy,
            )
            Text(
                if (settings.removeLocation)
                    state.text(
                        "Camera details stay; GPS is removed",
                        "تبقى تفاصيل الكاميرا وتُزال بيانات GPS",
                        "保留相机信息；移除 GPS 位置",
                    )
                else
                    state.text(
                        "Camera details and GPS location from the original are copied",
                        "تُنسخ تفاصيل الكاميرا وموقع GPS من الصورة الأصلية",
                        "将复制原图的相机信息和 GPS 位置",
                    ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
        }
        return
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HearthIcon(HearthIconName.Check, null, tint = HearthColors.ember)
        Column(Modifier.weight(1f)) {
            Text(
                state.text("Metadata", "البيانات الوصفية", "元数据"),
                style = HearthType.label,
                color = HearthColors.textPrimary,
            )
            Text(
                state.text(
                    "PNG carries no camera or GPS metadata; only the rendered pixels are saved.",
                    "لا يحمل PNG بيانات الكاميرا أو الموقع؛ تُحفظ بكسلات الصورة فقط.",
                    "PNG 不包含相机或 GPS 元数据，只保存渲染后的像素。",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
        }
    }
}

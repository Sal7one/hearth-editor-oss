package dev.hearth.feature.compare

import kotlin.math.abs
import kotlin.math.hypot

enum class DeviceDisplay {
    MAIN,
    INNER,
    COVER,
}

/** Manufacturer panel specifications, verified 2026-10-02. These never describe Android dp. */
data class ComparisonDevicePreset(
    val id: String,
    val name: String,
    val display: DeviceDisplay,
    val width: Int,
    val height: Int,
    val diagonalInches: Double,
    val publishedPpi: Double? = null,
) {
    val ppi: Double
        get() = publishedPpi ?: hypot(width.toDouble(), height.toDouble()) / diagonalInches

    val estimated: Boolean
        get() = publishedPpi == null

    /** Only the caller can confirm an image is the full display, rather than a crop/photo. */
    fun fullScreenPixelScale(image: ComparedImage): Double? {
        val portrait = image.width <= image.height
        val panelX = if (portrait) minOf(width, height) else maxOf(width, height)
        val panelY = if (portrait) maxOf(width, height) else minOf(width, height)
        val x = image.width.toDouble() / panelX
        val y = image.height.toDouble() / panelY
        val rounding = maxOf(1.0 / panelX, 1.0 / panelY)
        return ((x + y) / 2).takeIf { abs(x - y) <= rounding && it in .01..100.0 }
    }

    fun calibrate(image: ComparedImage, nativePixelCrop: Boolean = false): ImageCalibration? {
        val factor = if (nativePixelCrop) 1.0 else fullScreenPixelScale(image) ?: return null
        return image.calibration.copy(
            ppiX = ppi,
            ppiY = ppi,
            devicePresetId = id,
            physicalPixelScale = factor,
        )
    }
}

/**
 * Physical panel data, not assumed screenshot logical densities. Provenance lives in the source
 * gate.
 */
object ComparisonDevicePresets {
    val all: List<ComparisonDevicePreset> =
        listOf(
            ComparisonDevicePreset(
                "pixel-8-pro",
                "Pixel 8 Pro",
                DeviceDisplay.MAIN,
                1344,
                2992,
                6.7,
                489.0,
            ),
            ComparisonDevicePreset(
                "galaxy-s24",
                "Galaxy S24",
                DeviceDisplay.MAIN,
                1080,
                2340,
                6.2,
                418.0,
            ),
            ComparisonDevicePreset(
                "galaxy-s24-plus",
                "Galaxy S24+",
                DeviceDisplay.MAIN,
                1440,
                3120,
                6.7,
                516.0,
            ),
            ComparisonDevicePreset(
                "galaxy-s24-ultra",
                "Galaxy S24 Ultra",
                DeviceDisplay.MAIN,
                1440,
                3120,
                6.8,
                505.0,
            ),
            ComparisonDevicePreset("galaxy-s25", "Galaxy S25", DeviceDisplay.MAIN, 1080, 2340, 6.2),
            ComparisonDevicePreset(
                "galaxy-s25-plus",
                "Galaxy S25+",
                DeviceDisplay.MAIN,
                1440,
                3120,
                6.7,
            ),
            ComparisonDevicePreset(
                "galaxy-s25-ultra",
                "Galaxy S25 Ultra",
                DeviceDisplay.MAIN,
                1440,
                3120,
                6.9,
            ),
            ComparisonDevicePreset("galaxy-s26", "Galaxy S26", DeviceDisplay.MAIN, 1080, 2340, 6.3),
            ComparisonDevicePreset(
                "galaxy-s26-plus",
                "Galaxy S26+",
                DeviceDisplay.MAIN,
                1440,
                3120,
                6.7,
            ),
            ComparisonDevicePreset(
                "galaxy-s26-ultra",
                "Galaxy S26 Ultra",
                DeviceDisplay.MAIN,
                1440,
                3120,
                6.9,
            ),
            ComparisonDevicePreset(
                "galaxy-z-fold6-inner",
                "Galaxy Z Fold6",
                DeviceDisplay.INNER,
                1856,
                2160,
                7.6,
                374.0,
            ),
            ComparisonDevicePreset(
                "galaxy-z-fold6-cover",
                "Galaxy Z Fold6",
                DeviceDisplay.COVER,
                968,
                2376,
                6.3,
                410.0,
            ),
            ComparisonDevicePreset(
                "galaxy-z-fold7-inner",
                "Galaxy Z Fold7",
                DeviceDisplay.INNER,
                1968,
                2184,
                8.0,
                368.0,
            ),
            ComparisonDevicePreset(
                "galaxy-z-fold7-cover",
                "Galaxy Z Fold7",
                DeviceDisplay.COVER,
                1080,
                2520,
                6.5,
                422.0,
            ),
            ComparisonDevicePreset(
                "galaxy-z-flip6-main",
                "Galaxy Z Flip6",
                DeviceDisplay.MAIN,
                1080,
                2640,
                6.7,
            ),
            ComparisonDevicePreset(
                "galaxy-z-flip6-cover",
                "Galaxy Z Flip6",
                DeviceDisplay.COVER,
                720,
                748,
                3.4,
                306.0,
            ),
            ComparisonDevicePreset(
                "galaxy-z-flip7-main",
                "Galaxy Z Flip7",
                DeviceDisplay.MAIN,
                1080,
                2520,
                6.9,
            ),
            ComparisonDevicePreset(
                "galaxy-z-flip7-cover",
                "Galaxy Z Flip7",
                DeviceDisplay.COVER,
                948,
                1048,
                4.1,
            ),
        )

    fun find(id: String?) = all.firstOrNull { it.id == id }
}

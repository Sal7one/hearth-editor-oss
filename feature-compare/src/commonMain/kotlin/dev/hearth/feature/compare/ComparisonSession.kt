package dev.hearth.feature.compare

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class CompareSlot {
    A,
    B,
}

@Serializable
enum class CompareLayout {
    SIDE_BY_SIDE,
    TOP_BOTTOM,
    OVERLAY,
}

@Serializable
enum class MeasureUnit(val symbol: String) {
    PX("px"),
    DP("dp"),
    CM("cm"),
    INCH("in"),
}

@Serializable
enum class GuideAxis {
    VERTICAL,
    HORIZONTAL,
}

/** Density belongs to the captured source. [captureScale] is image px / original capture px. */
@Serializable
data class ImageCalibration(
    val logicalDpi: Double? = null,
    val captureScale: Double = 1.0,
    val ppiX: Double? = null,
    val ppiY: Double? = null,
    val devicePresetId: String? = null,
    val physicalPixelScale: Double? = null,
) {
    init {
        require(captureScale.isFinite() && captureScale in 0.01..100.0)
        require(logicalDpi == null || logicalDpi.isFinite() && logicalDpi in 40.0..3200.0)
        require(listOf(ppiX, ppiY).all { it == null || it.isFinite() && it in 1.0..10000.0 })
        require(devicePresetId == null || Regex("[a-z0-9-]{1,64}").matches(devicePresetId))
        require(
            physicalPixelScale == null ||
                physicalPixelScale.isFinite() && physicalPixelScale in 0.01..100.0
        )
    }

    fun pixelsPerUnit(unit: MeasureUnit, axis: GuideAxis): Double? =
        when (unit) {
            MeasureUnit.PX -> 1.0
            MeasureUnit.DP -> logicalDpi?.let { it / 160.0 * captureScale }
            MeasureUnit.INCH ->
                (if (axis == GuideAxis.VERTICAL) ppiX else ppiY)?.times(
                    physicalPixelScale ?: captureScale
                )
            MeasureUnit.CM -> pixelsPerUnit(MeasureUnit.INCH, axis)?.div(2.54)
        }

    /** Retain physical measurements when a user leaves the panel preset for manual calibration. */
    fun asManual(): ImageCalibration {
        return copy(devicePresetId = null)
    }
}

@Serializable
data class ComparedImage(
    val fileName: String,
    val title: String,
    val width: Int,
    val height: Int,
    val provenance: String,
    val calibration: ImageCalibration = ImageCalibration(),
) {
    init {
        require(Regex("[a-zA-Z0-9-]{1,80}\\.(png|image)").matches(fileName))
        require(title.length in 1..256 && title.none(Char::isISOControl))
        require(width in 1..100000 && height in 1..100000 && width.toLong() * height <= 100_000_000)
        require(provenance.length <= 256 && provenance.none(Char::isISOControl))
    }
}

@Serializable
data class ImagePlacement(
    val x: Double = 0.0,
    val y: Double = 0.0,
    val scale: Double = 1.0,
    val opacity: Double = 1.0,
) {
    init {
        require(x.isFinite() && y.isFinite() && x in -1e6..1e6 && y in -1e6..1e6)
        require(scale.isFinite() && scale in 0.1..10.0)
        require(opacity.isFinite() && opacity in 0.0..1.0)
    }
}

@Serializable
data class ComparisonSession(
    val projectId: String,
    val imageA: ComparedImage,
    val imageB: ComparedImage? = null,
    val placementA: ImagePlacement = ImagePlacement(),
    val placementB: ImagePlacement = ImagePlacement(opacity = 0.5),
    val layout: CompareLayout = CompareLayout.SIDE_BY_SIDE,
    val selected: CompareSlot = CompareSlot.B,
    val front: CompareSlot = CompareSlot.B,
    val freeMove: Boolean = false,
    val axis: GuideAxis = GuideAxis.VERTICAL,
    val line1: Double = imageA.width * 0.25,
    val line2: Double = imageA.width * 0.75,
    val otherAxisLine1: Double = imageA.height * 0.25,
    val otherAxisLine2: Double = imageA.height * 0.75,
    val unit: MeasureUnit = MeasureUnit.PX,
    val measurementSource: CompareSlot = CompareSlot.A,
    val zoom: Double = 1.0,
    val panX: Double = 0.0,
    val panY: Double = 0.0,
    val schemaVersion: Int = 1,
) {
    init {
        require(schemaVersion == 1)
        require(Regex("[0-9a-f-]{36}").matches(projectId))
        require(
            listOf(line1, line2, otherAxisLine1, otherAxisLine2, panX, panY).all {
                it.isFinite() && it in -1e6..1e6
            }
        )
        require(zoom.isFinite() && zoom in 1.0..16.0)
        require(imageB == null || imageA.fileName != imageB.fileName)
    }

    fun image(slot: CompareSlot) = if (slot == CompareSlot.A) imageA else imageB

    fun placement(slot: CompareSlot) = if (slot == CompareSlot.A) placementA else placementB

    fun place(slot: CompareSlot, value: ImagePlacement) =
        if (slot == CompareSlot.A) copy(placementA = value) else copy(placementB = value)

    fun calibrate(slot: CompareSlot, value: ImageCalibration) =
        if (slot == CompareSlot.A) copy(imageA = imageA.copy(calibration = value))
        else copy(imageB = imageB?.copy(calibration = value))

    fun withAxis(value: GuideAxis) =
        if (value == axis) this
        else
            copy(
                axis = value,
                line1 = otherAxisLine1,
                line2 = otherAxisLine2,
                otherAxisLine1 = line1,
                otherAxisLine2 = line2,
            )

    fun replace(slot: CompareSlot, image: ComparedImage): ComparisonSession =
        if (slot == CompareSlot.A)
            copy(
                imageA = image,
                placementA = ImagePlacement(),
                line1 = (if (axis == GuideAxis.VERTICAL) image.width else image.height) * .25,
                line2 = (if (axis == GuideAxis.VERTICAL) image.width else image.height) * .75,
                panX = 0.0,
                panY = 0.0,
                zoom = 1.0,
                otherAxisLine1 =
                    (if (axis == GuideAxis.VERTICAL) image.height else image.width) * .25,
                otherAxisLine2 =
                    (if (axis == GuideAxis.VERTICAL) image.height else image.width) * .75,
            )
        else copy(imageB = image, placementB = ImagePlacement(opacity = .5))
}

object ComparisonSessionCodec {
    private val json = Json { encodeDefaults = true }

    fun encode(session: ComparisonSession): String =
        json.encodeToString(ComparisonSession.serializer(), session)

    fun decode(value: String): ComparisonSession {
        require(value.length <= 16_384) { "Comparison session is too large" }
        return json.decodeFromString(ComparisonSession.serializer(), value)
    }
}

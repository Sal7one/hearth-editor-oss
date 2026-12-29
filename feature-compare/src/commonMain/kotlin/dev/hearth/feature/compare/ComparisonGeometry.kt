package dev.hearth.feature.compare

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round

/** A ruler value is local to its image, including placement and scale, never preview resolution. */
fun ComparisonSession.worldToUnit(world: Double, slot: CompareSlot = measurementSource): Double? {
    val placement = placement(slot)
    val factor = image(slot)?.calibration?.pixelsPerUnit(unit, axis) ?: return null
    val origin = if (axis == GuideAxis.VERTICAL) placement.x else placement.y
    return (world - origin) / placement.scale / factor
}

fun ComparisonSession.unitToWorld(value: Double, slot: CompareSlot = measurementSource): Double? {
    val placement = placement(slot)
    val factor = image(slot)?.calibration?.pixelsPerUnit(unit, axis) ?: return null
    val origin = if (axis == GuideAxis.VERTICAL) placement.x else placement.y
    return origin + value * factor * placement.scale
}

fun ComparisonSession.measuredDistance(slot: CompareSlot = measurementSource): Double? {
    val factor = image(slot)?.calibration?.pixelsPerUnit(unit, axis) ?: return null
    return abs(line2 - line1) / placement(slot).scale / factor
}

fun ComparisonSession.normalizedB(): ComparisonSession {
    val a =
        imageA.calibration.pixelsPerUnit(MeasureUnit.DP, GuideAxis.VERTICAL)
            ?: error("Set image A's logical DPI first")
    val b =
        imageB?.calibration?.pixelsPerUnit(MeasureUnit.DP, GuideAxis.VERTICAL)
            ?: error("Set image B's logical DPI first")
    val scale = a / b
    require(scale in 0.1..10.0) { "Density normalization exceeds the 10–1000% scale limit" }
    return copy(placementB = placementB.copy(scale = scale))
}

/** Derive physical PPI on the measured axis from a known length; logical DPI is unaffected. */
fun ComparisonSession.calibratedLength(
    length: Double,
    physicalUnit: MeasureUnit,
): ComparisonSession {
    require(physicalUnit == MeasureUnit.CM || physicalUnit == MeasureUnit.INCH)
    require(length.isFinite() && length > 0.0)
    val image = image(measurementSource) ?: error("Choose an image first")
    val inches = if (physicalUnit == MeasureUnit.CM) length / 2.54 else length
    val sourcePixels = abs(line2 - line1) / placement(measurementSource).scale
    val ppi =
        sourcePixels /
            (image.calibration.physicalPixelScale ?: image.calibration.captureScale) /
            inches
    val calibration =
        if (axis == GuideAxis.VERTICAL) image.calibration.asManual().copy(ppiX = ppi)
        else image.calibration.asManual().copy(ppiY = ppi)
    return calibrate(measurementSource, calibration)
}

/** Finite, bounded tick production avoids looping over a huge, zoomed or off-canvas image. */
fun rulerTicks(start: Double, end: Double, preferredCount: Int = 5): List<Double> {
    if (!start.isFinite() || !end.isFinite() || end <= start) return emptyList()
    val raw = (end - start) / preferredCount.coerceIn(2, 20)
    val base = 10.0.pow(floor(log10(raw)))
    val step = listOf(1.0, 2.0, 5.0, 10.0).first { it * base >= raw } * base
    val first = kotlin.math.ceil(start / step) * step
    return (0..20).map { first + it * step }.takeWhile { it <= end }
}

fun compareNumber(value: Double): String {
    if (!value.isFinite()) return "—"
    if (abs(value) > 0.0 && abs(value) < 0.0001) return value.toString().replace('-', '−')
    val digits = if (abs(value) in 0.000001..<1.0) 4 else 2
    val factor = if (digits == 4) 10000 else 100
    val scaled = round(value * factor).toLong()
    if (scaled == 0L) return "0"
    val magnitude = abs(scaled)
    val decimal = (magnitude % factor).toString().padStart(digits, '0').trimEnd('0')
    return (if (scaled < 0) "−" else "") +
        (magnitude / factor).toString() +
        (if (decimal.isEmpty()) "" else ".$decimal")
}

/** Positive screen scale in display pixels per world pixel. Pan is in world pixels. */
data class ComparisonViewport(
    val width: Double,
    val height: Double,
    val canvasWidth: Int,
    val canvasHeight: Int,
    val zoom: Double,
    val panX: Double,
    val panY: Double,
) {
    val scale = minOf(width / canvasWidth, height / canvasHeight).coerceAtLeast(0.000001) * zoom
    val originX = (width - canvasWidth * scale) / 2.0 + panX * scale
    val originY = (height - canvasHeight * scale) / 2.0 + panY * scale

    fun worldX(screen: Double) = (screen - originX) / scale

    fun worldY(screen: Double) = (screen - originY) / scale

    fun screenX(world: Double) = originX + world * scale

    fun screenY(world: Double) = originY + world * scale
}

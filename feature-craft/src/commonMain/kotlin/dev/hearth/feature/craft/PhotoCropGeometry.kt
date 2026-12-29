package dev.hearth.feature.craft

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/*
 * Photo lane A: the Crop panel's geometry as PhotoCraft commands.
 *
 * Kotlin only works out command parameters here (rectangles, angles, which turn or flip). Every
 * pixel is turned, flipped and cropped by PhotoCraft: image.imageRotation.* for quarter turns and
 * flips, image.crop (with its own `angle` for straightening) for the frame, and, for the crop view
 * only, image.rotation.arbitrary so the frame can be drawn over the straightened picture.
 */

const val PHOTO_CROP_COMMAND = "image.crop"
const val PHOTO_TURN_CW_COMMAND = "image.imageRotation.90cw"
const val PHOTO_TURN_180_COMMAND = "image.imageRotation.180"
const val PHOTO_TURN_CCW_COMMAND = "image.imageRotation.90ccw"
const val PHOTO_FLIP_HORIZONTAL_COMMAND = "image.imageRotation.flipCanvasHorizontal"
const val PHOTO_FLIP_VERTICAL_COMMAND = "image.imageRotation.flipCanvasVertical"

/** Straightening is limited to small corrections, as in phone photo editors. */
const val PHOTO_STRAIGHTEN_LIMIT = 45.0

/** The drafts the Crop panel owns, in the order they run: turn, flip, then the frame. */
val photoGeometryCommandIds: Set<String> =
    linkedSetOf(
        PHOTO_TURN_CW_COMMAND,
        PHOTO_TURN_180_COMMAND,
        PHOTO_TURN_CCW_COMMAND,
        PHOTO_FLIP_HORIZONTAL_COMMAND,
        PHOTO_FLIP_VERTICAL_COMMAND,
        PHOTO_CROP_COMMAND,
    )

/** Size changes staged by other tools; the frame's coordinates would no longer match them. */
fun photoIsForeignGeometry(id: String): Boolean =
    id in setOf("image.imageSize", "image.canvasSize", PHOTO_ROTATE_CANVAS, "image.perspectiveCrop", "image.trim", "image.revealAll") ||
        id.startsWith("edit.transform")

enum class PhotoCropAspect(val ratioWidth: Int, val ratioHeight: Int) {
    FREE(0, 0),
    ORIGINAL(0, 0),
    SQUARE(1, 1),
    PORTRAIT(4, 5),
    STORY(9, 16),
    WIDE(16, 9),
    CLASSIC_3_2(3, 2),
    FOUR_THREE(4, 3),
    HEADER_3_1(3, 1),
}

/** A crop frame in crop-view pixels: the turned, flipped and straightened picture's bounding box. */
data class PhotoCropFrame(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    val width: Double get() = right - left
    val height: Double get() = bottom - top

    fun shifted(dx: Double, dy: Double): PhotoCropFrame = PhotoCropFrame(left + dx, top + dy, right + dx, bottom + dy)
}

/** What the crop view shows before the frame: quarter turns, flips and straightening. */
data class PhotoCropView(
    val quarterTurns: Int = 0,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val straighten: Double = 0.0,
)

/**
 * The Crop panel's draft. [quarterTurns] turn clockwise first; then at most one flip (both flips
 * are a half turn); then [straighten] degrees clockwise; then [frame], null for the aspect's default.
 */
data class PhotoGeometry(
    val revision: String = "",
    val quarterTurns: Int = 0,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val straighten: Double = 0.0,
    val aspect: PhotoCropAspect = PhotoCropAspect.FREE,
    val frame: PhotoCropFrame? = null,
    // A slider sweep must always refit the same crop, even after an angle forced it to shrink.
    private val straightenOrigin: Pair<Double, PhotoCropFrame>? = null,
) {
    val view: PhotoCropView
        get() = PhotoCropView(quarterTurns.mod(4), flipHorizontal, flipVertical, straighten)

    val turned: Boolean
        get() = abs(straighten) >= 0.05

    /** A quarter turn. A flip made before it becomes the other flip after it. */
    fun turnedQuarter(clockwise: Boolean, width: Int, height: Int): PhotoGeometry {
        val space = photoCropSpace(this, width, height)
        val keep =
            if (aspect == PhotoCropAspect.FREE && space != null)
                frame?.takeIf { photoCropFrameFits(it, space) }?.let { photoCropTurnFrame(it, space, clockwise) }
            else null
        return copy(
            quarterTurns = (quarterTurns + if (clockwise) 1 else 3).mod(4),
            flipHorizontal = flipVertical,
            flipVertical = flipHorizontal,
            frame = keep,
            straightenOrigin = null,
        )
    }

    /** A mirror. Mirroring a straightened picture straightens it the other way. */
    fun mirrored(horizontal: Boolean, width: Int, height: Int): PhotoGeometry {
        val space = photoCropSpace(this, width, height)
        val keep =
            if (space == null) null
            else
                frame?.takeIf { photoCropFrameFits(it, space) }?.let {
                    if (horizontal) PhotoCropFrame(space.width - it.right, it.top, space.width - it.left, it.bottom)
                    else PhotoCropFrame(it.left, space.height - it.bottom, it.right, space.height - it.top)
                }
        var h = flipHorizontal
        var v = flipVertical
        var turns = quarterTurns
        if (horizontal) h = !h else v = !v
        if (h && v) {
            h = false
            v = false
            turns += 2
        }
        return copy(
            quarterTurns = turns.mod(4),
            flipHorizontal = h,
            flipVertical = v,
            straighten = photoStraightenValue(-straighten),
            frame = keep,
            straightenOrigin = null,
        )
    }

    /** Keep the subject and size of a hand-drawn crop unless the rotated edges force a refit. */
    fun leveled(degrees: Double, width: Int, height: Int): PhotoGeometry {
        val value = photoStraightenValue(degrees)
        if (value == straighten) return this
        val next = copy(straighten = value, frame = null, straightenOrigin = null)
        val space = photoCropSpace(next, width, height) ?: return this
        val origin = straightenOrigin ?: (straighten to (frame ?: return next))
        val (angle, custom) = origin
        val before = photoCropSpace(copy(straighten = angle), width, height) ?: return this
        if (!photoCropFrameFits(custom, before)) return next
        if (value == angle) return next.copy(frame = custom)

        val (x, y) = before.toImage(custom.left + custom.width / 2, custom.top + custom.height / 2)
        val largest = photoDefaultCropFrame(space, custom.width / custom.height)
        val w = min(custom.width, largest.width)
        val h = min(custom.height, largest.height)
        // Constrain the centre in image coordinates, keeping the same rounding inset as the default.
        val c = space.cosine
        val s = space.sine
        val inset = if (next.turned) 1.0 else 0.0
        val roomX = max(0.0, (space.imageWidth - abs(c) * w - abs(s) * h) / 2 - inset)
        val roomY = max(0.0, (space.imageHeight - abs(s) * w - abs(c) * h) / 2 - inset)
        val dx = (x - space.imageWidth / 2.0).coerceIn(-roomX, roomX)
        val dy = (y - space.imageHeight / 2.0).coerceIn(-roomY, roomY)
        val left = (space.width - w) / 2 + c * dx - s * dy
        val top = (space.height - h) / 2 + s * dx + c * dy
        val fitted = PhotoCropFrame(left, top, left + w, top + h)
        return next.copy(frame = fitted, straightenOrigin = origin)
    }

    /** A fixed ratio starts from its largest centred frame; Free keeps the frame where it is. */
    fun withAspect(choice: PhotoCropAspect, width: Int, height: Int): PhotoGeometry {
        if (choice != PhotoCropAspect.FREE) return copy(aspect = choice, frame = null, straightenOrigin = null)
        if (aspect == PhotoCropAspect.FREE) return this
        val space = photoCropSpace(this, width, height) ?: return copy(aspect = choice, frame = null, straightenOrigin = null)
        return copy(aspect = choice, frame = photoCropFrame(this, space), straightenOrigin = null)
    }

    /** A frame the person dragged; refused when it leaves the picture. */
    fun withFrame(next: PhotoCropFrame, width: Int, height: Int): PhotoGeometry {
        val space = photoCropSpace(this, width, height) ?: return this
        return if (photoCropFrameFits(next, space)) copy(frame = next, straightenOrigin = null) else this
    }
}

/** Round to a tenth of a degree within the limit; never -0.0, so neutral compares equal. */
fun photoStraightenValue(degrees: Double): Double {
    if (!degrees.isFinite()) return 0.0
    return round(degrees.coerceIn(-PHOTO_STRAIGHTEN_LIMIT, PHOTO_STRAIGHTEN_LIMIT) * 10.0) / 10.0 + 0.0
}

/** The crop view: [width] × [height] bounding box around the turned picture [imageWidth] × [imageHeight]. */
class PhotoCropSpace(
    val width: Double,
    val height: Double,
    val imageWidth: Int,
    val imageHeight: Int,
    val cosine: Double,
    val sine: Double,
) {
    /** A crop-view point in the turned and flipped picture, before straightening. */
    fun toImage(x: Double, y: Double): Pair<Double, Double> {
        val dx = x - width / 2.0
        val dy = y - height / 2.0
        return (imageWidth / 2.0 + cosine * dx + sine * dy) to (imageHeight / 2.0 - sine * dx + cosine * dy)
    }
}

/** Matches PhotoCraft's Image Rotation › Arbitrary: clockwise, about the centre, canvas grown to fit. */
fun photoCropSpace(geometry: PhotoGeometry, width: Int, height: Int): PhotoCropSpace? {
    if (width <= 0 || height <= 0) return null
    val sideways = geometry.quarterTurns.mod(2) == 1
    val w = if (sideways) height else width
    val h = if (sideways) width else height
    val radians = geometry.straighten * PI / 180.0
    val c = cos(radians)
    val s = sin(radians)
    return PhotoCropSpace(w * abs(c) + h * abs(s), w * abs(s) + h * abs(c), w, h, c, s)
}

/** True when every corner lies on the picture (half a pixel of slack) and both sides reach [minimum]. */
fun photoCropFrameFits(frame: PhotoCropFrame, space: PhotoCropSpace, minimum: Double = 1.0): Boolean {
    if (!(frame.width >= minimum) || !(frame.height >= minimum)) return false
    val slack = 0.5
    for (x in doubleArrayOf(frame.left, frame.right)) {
        for (y in doubleArrayOf(frame.top, frame.bottom)) {
            val (ix, iy) = space.toImage(x, y)
            if (!(ix >= -slack && iy >= -slack && ix <= space.imageWidth + slack && iy <= space.imageHeight + slack))
                return false
        }
    }
    return true
}

/** Width ÷ height for a ratio choice; null for Free. Original follows the turned picture. */
fun photoCropRatio(aspect: PhotoCropAspect, space: PhotoCropSpace): Double? =
    when (aspect) {
        PhotoCropAspect.FREE -> null
        PhotoCropAspect.ORIGINAL -> space.imageWidth.toDouble() / space.imageHeight
        else -> aspect.ratioWidth.toDouble() / aspect.ratioHeight
    }

/**
 * The largest frame of [ratio] centred on the straightened picture. Free with no straightening is
 * the whole picture. A straightened frame keeps a pixel clear of the edge, so rounding never shows
 * the background the turn uncovers.
 */
fun photoDefaultCropFrame(space: PhotoCropSpace, ratio: Double?): PhotoCropFrame {
    val c = abs(space.cosine)
    val s = abs(space.sine)
    val turned = s > 1e-9
    if (ratio == null && !turned) return PhotoCropFrame(0.0, 0.0, space.width, space.height)
    val r = ratio?.takeIf { it.isFinite() && it > 0.0 } ?: (space.imageWidth.toDouble() / space.imageHeight)
    val inset = if (turned) 2.0 else 0.0
    val w0 = max(1.0, space.imageWidth - inset)
    val h0 = max(1.0, space.imageHeight - inset)
    val h = max(1.0, min(w0 / (r * c + s), h0 / (r * s + c)))
    val w = max(1.0, r * h)
    val cx = space.width / 2.0
    val cy = space.height / 2.0
    return PhotoCropFrame(cx - w / 2.0, cy - h / 2.0, cx + w / 2.0, cy + h / 2.0)
}

/** The frame in use: the one the person set if it still fits, else the aspect's default. */
fun photoCropFrame(geometry: PhotoGeometry, space: PhotoCropSpace): PhotoCropFrame =
    geometry.frame?.takeIf { photoCropFrameFits(it, space) }
        ?: photoDefaultCropFrame(space, photoCropRatio(geometry.aspect, space))

private fun photoCropTurnFrame(frame: PhotoCropFrame, space: PhotoCropSpace, clockwise: Boolean): PhotoCropFrame =
    if (clockwise) PhotoCropFrame(space.height - frame.bottom, frame.left, space.height - frame.top, frame.right)
    else PhotoCropFrame(frame.top, space.width - frame.right, frame.bottom, space.width - frame.left)

private data class PhotoCropRect(val x: Int, val y: Int, val width: Int, val height: Int, val angle: Double?)

/** The image.crop rectangle in the turned picture's pixels, or null when nothing is cut away. */
private fun photoCropRect(geometry: PhotoGeometry, space: PhotoCropSpace): PhotoCropRect? {
    val frame = photoCropFrame(geometry, space)
    if (!frame.left.isFinite() || !frame.top.isFinite() || !frame.right.isFinite() || !frame.bottom.isFinite()) return null
    if (!geometry.turned) {
        val x0 = frame.left.roundToInt().coerceIn(0, space.imageWidth)
        val y0 = frame.top.roundToInt().coerceIn(0, space.imageHeight)
        val x1 = frame.right.roundToInt().coerceIn(0, space.imageWidth)
        val y1 = frame.bottom.roundToInt().coerceIn(0, space.imageHeight)
        if (x1 - x0 < 1 || y1 - y0 < 1) return null
        if (x0 == 0 && y0 == 0 && x1 == space.imageWidth && y1 == space.imageHeight) return null
        return PhotoCropRect(x0, y0, x1 - x0, y1 - y0, null)
    }
    // PhotoCraft's turned crop: the rectangle is turned about its centre by `angle`, clockwise on
    // screen, and the picture counter-clockwise by the same angle. Straightening the picture
    // clockwise is therefore a frame turned the other way.
    // Subtracting rotated endpoints can turn a 100 px span into 99.99999999999997.
    val w = floor(frame.width + 1e-8).toInt().coerceAtLeast(1)
    val h = floor(frame.height + 1e-8).toInt().coerceAtLeast(1)
    val (cx, cy) = space.toImage((frame.left + frame.right) / 2.0, (frame.top + frame.bottom) / 2.0)
    if (!cx.isFinite() || !cy.isFinite()) return null
    return PhotoCropRect((cx - w / 2.0).roundToInt(), (cy - h / 2.0).roundToInt(), w, h, -geometry.straighten)
}

private val photoNoParameters = JsonObject(emptyMap())

private fun photoOrientationCommands(geometry: PhotoGeometry): List<Pair<String, JsonObject>> {
    val out = mutableListOf<Pair<String, JsonObject>>()
    val turn = when (geometry.quarterTurns.mod(4)) {
        1 -> PHOTO_TURN_CW_COMMAND
        2 -> PHOTO_TURN_180_COMMAND
        3 -> PHOTO_TURN_CCW_COMMAND
        else -> null
    }
    if (turn != null) out.add(turn to photoNoParameters)
    if (geometry.flipHorizontal) out.add(PHOTO_FLIP_HORIZONTAL_COMMAND to photoNoParameters)
    if (geometry.flipVertical) out.add(PHOTO_FLIP_VERTICAL_COMMAND to photoNoParameters)
    return out
}

/** The drafts for [geometry], in order. Empty when the picture is left as it is. */
fun photoGeometryCommands(geometry: PhotoGeometry, width: Int, height: Int): List<Pair<String, JsonObject>> {
    val space = photoCropSpace(geometry, width, height) ?: return emptyList()
    val rect = photoCropRect(geometry, space)
    val out = photoOrientationCommands(geometry).toMutableList()
    if (rect != null) {
        val crop = buildJsonObject {
            put("x", rect.x)
            put("y", rect.y)
            put("width", rect.width)
            put("height", rect.height)
            if (rect.angle != null) put("angle", rect.angle)
        }
        out.add(PHOTO_CROP_COMMAND to crop)
    }
    return out
}

/** The engine commands for the crop view: everything but the frame, straightening included. */
fun photoGeometryViewCommands(geometry: PhotoGeometry): List<Pair<String, JsonObject>> {
    val out = photoOrientationCommands(geometry).toMutableList()
    if (geometry.turned) {
        val turn = buildJsonObject {
            put("angle", geometry.straighten)
            put("direction", "cw")
            put("interpolation", "bilinear")
        }
        out.add(PHOTO_ROTATE_CANVAS to turn)
    }
    return out
}

/** The photo's size after the geometry draft, in pixels. */
fun photoGeometryOutputSize(geometry: PhotoGeometry, width: Int, height: Int): Pair<Int, Int>? {
    val space = photoCropSpace(geometry, width, height) ?: return null
    val rect = photoCropRect(geometry, space) ?: return space.imageWidth to space.imageHeight
    return rect.width to rect.height
}

/** The geometry the person sees in the panels: dropped after Apply, Cancel or a change elsewhere. */
fun CraftWorkspaceState.photoGeometryDraftIsCurrent(): Boolean {
    val staged = stagedTools.filter { it in photoGeometryCommandIds }.toSet()
    val geometry = photoLaneA?.geometry?.takeIf { it.revision == revision } ?: return staged.isEmpty()
    val expected = photoGeometryCommands(geometry, width, height).toMap()
    return staged == expected.keys &&
        expected.all { (command, params) -> parameters[command]?.let(::parseCraftParameters) == params }
}

fun CraftWorkspaceState.photoLiveGeometry(): PhotoGeometry {
    val geometry = photoLaneA?.geometry?.takeIf { it.revision == revision && photoGeometryDraftIsCurrent() }
    return geometry ?: PhotoGeometry(revision = revision)
}

// ---- Dragging the frame on the picture (UI arithmetic only) ----

internal enum class PhotoCropHandle { MOVE, LEFT, TOP, RIGHT, BOTTOM, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

/** Where the picture sits in the stage: its scale and top-left corner, letterbox excluded. */
internal class PhotoCropFit(val scale: Double, val left: Double, val top: Double)

internal fun photoCropFit(viewportWidth: Int, viewportHeight: Int, space: PhotoCropSpace): PhotoCropFit? {
    if (viewportWidth <= 0 || viewportHeight <= 0 || !(space.width > 0.0) || !(space.height > 0.0)) return null
    val scale = min(viewportWidth / space.width, viewportHeight / space.height)
    if (!(scale > 0.0)) return null
    return PhotoCropFit(scale, (viewportWidth - space.width * scale) / 2.0, (viewportHeight - space.height * scale) / 2.0)
}

/** The nearest corner within [reach], then an edge (free ratio only), then the inside to move it. */
internal fun photoCropHandleAt(frame: PhotoCropFrame, x: Double, y: Double, reach: Double, edges: Boolean): PhotoCropHandle? {
    val corners =
        listOf(
            PhotoCropHandle.TOP_LEFT to (frame.left to frame.top),
            PhotoCropHandle.TOP_RIGHT to (frame.right to frame.top),
            PhotoCropHandle.BOTTOM_LEFT to (frame.left to frame.bottom),
            PhotoCropHandle.BOTTOM_RIGHT to (frame.right to frame.bottom),
        )
    val corner =
        corners
            .map { (handle, point) -> handle to max(abs(x - point.first), abs(y - point.second)) }
            .filter { it.second <= reach }
            .minByOrNull { it.second }
    if (corner != null) return corner.first
    val insideX = x >= frame.left && x <= frame.right
    val insideY = y >= frame.top && y <= frame.bottom
    if (edges) {
        if (insideY && abs(x - frame.left) <= reach) return PhotoCropHandle.LEFT
        if (insideY && abs(x - frame.right) <= reach) return PhotoCropHandle.RIGHT
        if (insideX && abs(y - frame.top) <= reach) return PhotoCropHandle.TOP
        if (insideX && abs(y - frame.bottom) <= reach) return PhotoCropHandle.BOTTOM
    }
    return if (insideX && insideY) PhotoCropHandle.MOVE else null
}

/** The frame moved by ([dx], [dy]) crop-view pixels from [start]; a locked [ratio] keeps its shape. */
internal fun photoCropDrag(start: PhotoCropFrame, handle: PhotoCropHandle, dx: Double, dy: Double, ratio: Double?): PhotoCropFrame {
    if (handle == PhotoCropHandle.MOVE) return start.shifted(dx, dy)
    var l = start.left
    var t = start.top
    var r = start.right
    var b = start.bottom
    when (handle) {
        PhotoCropHandle.LEFT -> l += dx
        PhotoCropHandle.RIGHT -> r += dx
        PhotoCropHandle.TOP -> t += dy
        PhotoCropHandle.BOTTOM -> b += dy
        PhotoCropHandle.TOP_LEFT -> {
            l += dx
            t += dy
        }
        PhotoCropHandle.TOP_RIGHT -> {
            r += dx
            t += dy
        }
        PhotoCropHandle.BOTTOM_LEFT -> {
            l += dx
            b += dy
        }
        PhotoCropHandle.BOTTOM_RIGHT -> {
            r += dx
            b += dy
        }
        PhotoCropHandle.MOVE -> Unit
    }
    if (ratio == null || !(ratio > 0.0)) return PhotoCropFrame(l, t, r, b)
    // A locked ratio follows the larger of the two changes, from the fixed opposite corner.
    val tall = max(b - t, (r - l) / ratio)
    val wide = tall * ratio
    return when (handle) {
        PhotoCropHandle.TOP_LEFT -> PhotoCropFrame(start.right - wide, start.bottom - tall, start.right, start.bottom)
        PhotoCropHandle.TOP_RIGHT -> PhotoCropFrame(start.left, start.bottom - tall, start.left + wide, start.bottom)
        PhotoCropHandle.BOTTOM_LEFT -> PhotoCropFrame(start.right - wide, start.top, start.right, start.top + tall)
        PhotoCropHandle.BOTTOM_RIGHT -> PhotoCropFrame(start.left, start.top, start.left + wide, start.top + tall)
        else -> PhotoCropFrame(l, t, r, b)
    }
}

private fun photoCropLerp(a: PhotoCropFrame, b: PhotoCropFrame, t: Double): PhotoCropFrame =
    PhotoCropFrame(
        a.left + (b.left - a.left) * t,
        a.top + (b.top - a.top) * t,
        a.right + (b.right - a.right) * t,
        a.bottom + (b.bottom - a.bottom) * t,
    )

/** The furthest frame from [from] towards [to] that stays on the picture (frames that fit form a convex set). */
internal fun photoCropClamp(from: PhotoCropFrame, to: PhotoCropFrame, space: PhotoCropSpace, minimum: Double): PhotoCropFrame {
    if (photoCropFrameFits(to, space, minimum)) return to
    if (!photoCropFrameFits(from, space, minimum)) return from
    var low = 0.0
    var high = 1.0
    repeat(20) {
        val middle = (low + high) / 2.0
        if (photoCropFrameFits(photoCropLerp(from, to, middle), space, minimum)) low = middle else high = middle
    }
    return photoCropLerp(from, to, low)
}

/** One drag step: across, then down, so a frame slides along the picture's edge instead of sticking. */
internal fun photoCropDragged(
    start: PhotoCropFrame,
    handle: PhotoCropHandle,
    dx: Double,
    dy: Double,
    ratio: Double?,
    space: PhotoCropSpace,
    minimum: Double,
): PhotoCropFrame {
    if (handle == PhotoCropHandle.MOVE) {
        val across = photoCropClamp(start, start.shifted(dx, 0.0), space, minimum)
        return photoCropClamp(across, across.shifted(0.0, dy), space, minimum)
    }
    if (ratio != null) return photoCropClamp(start, photoCropDrag(start, handle, dx, dy, ratio), space, minimum)
    val across = photoCropClamp(start, photoCropDrag(start, handle, dx, 0.0, null), space, minimum)
    return photoCropClamp(across, photoCropDrag(across, handle, 0.0, dy, null), space, minimum)
}

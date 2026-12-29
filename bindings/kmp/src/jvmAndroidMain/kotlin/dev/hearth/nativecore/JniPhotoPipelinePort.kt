package dev.hearth.nativecore

/**
 * JNI entry points in `bindings/native/photo_pipeline_jni.cpp`, compiled into the same
 * `hearth_photo_binding` library (and honouring the same `hearth.native.photo.binding.path`
 * override) that [PhotoNativeBridge] loads; loading it twice is a no-op.
 *
 * A program is 7 ints per step (kind, p0..p5). A stroke list is, per stroke, the header ints
 * (abiVersion, mode, radiusPx16, hardnessPercent, opacityPercent, rgba, pointInts) followed by
 * pointInts point ints.
 */
internal object PhotoPipelineNativeBridge {
    init {
        val explicit = System.getProperty("hearth.native.photo.binding.path")
        if (explicit.isNullOrBlank()) System.loadLibrary("hearth_photo_binding")
        else System.load(explicit)
    }

    external fun plan(width: Int, height: Int, abiVersion: Int, steps: IntArray): PhotoNativeReply

    external fun run(
        input: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int,
        abiVersion: Int,
        steps: IntArray,
        progress: PhotoProgress?,
    ): PhotoNativeReply

    external fun renderLayer(
        destination: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int,
        layer: ByteArray?,
        layerWidth: Int,
        layerHeight: Int,
        layerRowStride: Int,
        canvasWidth: Int,
        canvasHeight: Int,
        abiVersion: Int,
        steps: IntArray,
        paintStrokes: IntArray,
        maskStrokes: IntArray,
        blendMode: Int,
        opacityPercent: Int,
        x: Int,
        y: Int,
        progress: PhotoProgress?,
    ): PhotoLayerNativeReply

    external fun convertToArgb(
        rgba: ByteArray,
        width: Int,
        height: Int,
        abiVersion: Int,
        flags: Int,
        argb: IntArray,
    ): PhotoLayerNativeReply

    external fun convertToRgba(
        argb: IntArray,
        width: Int,
        height: Int,
        abiVersion: Int,
        flags: Int,
        rgba: ByteArray,
    ): PhotoLayerNativeReply
}

class JniPhotoPipelinePort : PhotoPipelinePort {
    override fun plan(width: Int, height: Int, steps: List<PhotoStep>): NativeResult<PhotoSize> {
        val reply =
            PhotoPipelineNativeBridge.plan(width, height, PhotoPipelineAbi.VERSION, steps.encodeSteps())
        return NativeResult(
            reply.status,
            if (reply.status == 0) PhotoSize(reply.width, reply.height) else null,
            reply.error.message(),
        )
    }

    override fun run(
        source: PhotoPixels,
        steps: List<PhotoStep>,
        progress: PhotoProgress,
    ): NativeResult<PhotoPixels> {
        val reply =
            PhotoPipelineNativeBridge.run(
                source.rgba,
                source.width,
                source.height,
                source.rowStride,
                PhotoPipelineAbi.VERSION,
                steps.encodeSteps(),
                progress,
            )
        return NativeResult(
            reply.status,
            if (reply.status == 0) PhotoPixels(reply.width, reply.height, reply.pixels) else null,
            reply.error.message(),
        )
    }

    override fun renderLayer(
        destination: PhotoPixels,
        layer: PhotoLayerRender,
        progress: PhotoProgress,
    ): NativeResult<Unit> {
        val content = layer.content
        return PhotoPipelineNativeBridge.renderLayer(
                destination.rgba,
                destination.width,
                destination.height,
                destination.rowStride,
                content?.rgba,
                content?.width ?: 0,
                content?.height ?: 0,
                content?.rowStride ?: 0,
                layer.canvasWidth,
                layer.canvasHeight,
                PhotoPipelineAbi.VERSION,
                layer.steps.encodeSteps(),
                layer.paintStrokes.encodeStrokes(),
                layer.maskStrokes.encodeStrokes(),
                layer.blendMode,
                layer.opacityPercent,
                layer.x,
                layer.y,
                progress,
            )
            .toResult()
    }

    override fun rgbaToArgb(source: PhotoPixels, flattenOnWhite: Boolean): NativeResult<IntArray> {
        val count = pixelCount(source.width, source.height) ?: return sizeRefusal()
        val target = IntArray(count)
        val reply =
            PhotoPipelineNativeBridge.convertToArgb(
                source.rgba,
                source.width,
                source.height,
                PhotoPipelineAbi.VERSION,
                flags(flattenOnWhite),
                target,
            )
        return NativeResult(
            reply.status,
            if (reply.status == 0) target else null,
            reply.error.message(),
        )
    }

    override fun argbToRgba(
        argb: IntArray,
        width: Int,
        height: Int,
        flattenOnWhite: Boolean,
    ): NativeResult<PhotoPixels> {
        val count = pixelCount(width, height) ?: return sizeRefusal()
        val target = ByteArray(count * 4)
        val reply =
            PhotoPipelineNativeBridge.convertToRgba(
                argb,
                width,
                height,
                PhotoPipelineAbi.VERSION,
                flags(flattenOnWhite),
                target,
            )
        return NativeResult(
            reply.status,
            if (reply.status == 0) PhotoPixels(width, height, target) else null,
            reply.error.message(),
        )
    }

    private fun PhotoLayerNativeReply.toResult() =
        NativeResult(status, if (status == 0) Unit else null, error.message())

    private fun ByteArray.message() = takeIf { it.isNotEmpty() }?.toString(Charsets.UTF_8)

    private fun flags(flattenOnWhite: Boolean) = if (flattenOnWhite) FLATTEN_WHITE else 0

    // Sizes the native library would refuse are refused here too, before allocating a target for
    // them.
    private fun pixelCount(width: Int, height: Int): Int? =
        if (
            width in 1..PhotoPipelineAbi.MAX_SIDE &&
                height in 1..PhotoPipelineAbi.MAX_SIDE &&
                width.toLong() * height <= PhotoPipelineAbi.MAX_PIXELS
        ) {
            width * height
        } else {
            null
        }

    private fun <T> sizeRefusal(): NativeResult<T> =
        NativeResult(
            INVALID_ARGUMENT,
            null,
            "Image is outside 12,000,000 pixels or 16,384 pixels per side",
        )

    private fun List<PhotoStep>.encodeSteps(): IntArray {
        val ints = IntArray(size * STEP_INTS)
        forEachIndexed { index, step ->
            val at = index * STEP_INTS
            ints[at] = step.kind
            ints[at + 1] = step.p0
            ints[at + 2] = step.p1
            ints[at + 3] = step.p2
            ints[at + 4] = step.p3
            ints[at + 5] = step.p4
            ints[at + 6] = step.p5
        }
        return ints
    }

    private fun List<PhotoStroke>.encodeStrokes(): IntArray {
        val ints = IntArray(sumOf { STROKE_HEADER_INTS + it.points.size })
        var at = 0
        for (stroke in this) {
            ints[at++] = stroke.abiVersion
            ints[at++] = stroke.mode
            ints[at++] = stroke.radiusPx16
            ints[at++] = stroke.hardnessPercent
            ints[at++] = stroke.opacityPercent
            ints[at++] = stroke.rgba
            ints[at++] = stroke.points.size
            stroke.points.copyInto(ints, at)
            at += stroke.points.size
        }
        return ints
    }

    private companion object {
        const val STEP_INTS = 7
        const val STROKE_HEADER_INTS = 7
        const val FLATTEN_WHITE = 1
        const val INVALID_ARGUMENT = 1
    }
}

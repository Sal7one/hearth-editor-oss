package dev.hearth.nativecore

internal class PhotoLayerNativeReply(val status: Int, val error: ByteArray)

/**
 * JNI entry points in `bindings/native/photo_layers_jni.cpp`, compiled into the same
 * `hearth_photo_binding` library (and honouring the same `hearth.native.photo.binding.path`
 * override) that [PhotoNativeBridge] loads; loading it twice is a no-op.
 */
internal object PhotoLayerNativeBridge {
    init {
        val explicit = System.getProperty("hearth.native.photo.binding.path")
        if (explicit.isNullOrBlank()) System.loadLibrary("hearth_photo_binding")
        else System.load(explicit)
    }

    external fun blend(
        destination: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int,
        layer: ByteArray,
        layerWidth: Int,
        layerHeight: Int,
        layerRowStride: Int,
        mask: ByteArray?,
        maskWidth: Int,
        maskHeight: Int,
        maskRowStride: Int,
        abiVersion: Int,
        mode: Int,
        opacityPercent: Int,
        x: Int,
        y: Int,
    ): PhotoLayerNativeReply

    external fun strokeRgba(
        pixels: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int,
        abiVersion: Int,
        mode: Int,
        points: IntArray,
        radiusPx16: Int,
        hardnessPercent: Int,
        opacityPercent: Int,
        rgba: Int,
    ): PhotoLayerNativeReply

    external fun strokeMask(
        values: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int,
        abiVersion: Int,
        mode: Int,
        points: IntArray,
        radiusPx16: Int,
        hardnessPercent: Int,
        opacityPercent: Int,
    ): PhotoLayerNativeReply
}

class JniPhotoLayerPort : PhotoLayerPort {
    override fun blendInto(
        destination: PhotoPixels,
        layer: PhotoPixels,
        request: PhotoBlend,
        mask: PhotoMask?,
    ): NativeResult<Unit> =
        PhotoLayerNativeBridge.blend(
                destination.rgba,
                destination.width,
                destination.height,
                destination.rowStride,
                layer.rgba,
                layer.width,
                layer.height,
                layer.rowStride,
                mask?.values,
                mask?.width ?: 0,
                mask?.height ?: 0,
                mask?.width ?: 0,
                request.abiVersion,
                request.mode,
                request.opacityPercent,
                request.x,
                request.y,
            )
            .toResult()

    override fun strokeInto(target: PhotoPixels, stroke: PhotoStroke): NativeResult<Unit> =
        PhotoLayerNativeBridge.strokeRgba(
                target.rgba,
                target.width,
                target.height,
                target.rowStride,
                stroke.abiVersion,
                stroke.mode,
                stroke.points,
                stroke.radiusPx16,
                stroke.hardnessPercent,
                stroke.opacityPercent,
                stroke.rgba,
            )
            .toResult()

    override fun strokeInto(target: PhotoMask, stroke: PhotoStroke): NativeResult<Unit> =
        PhotoLayerNativeBridge.strokeMask(
                target.values,
                target.width,
                target.height,
                target.width,
                stroke.abiVersion,
                stroke.mode,
                stroke.points,
                stroke.radiusPx16,
                stroke.hardnessPercent,
                stroke.opacityPercent,
            )
            .toResult()

    private fun PhotoLayerNativeReply.toResult() =
        NativeResult(
            status,
            if (status == 0) Unit else null,
            error.takeIf { it.isNotEmpty() }?.toString(Charsets.UTF_8),
        )
}

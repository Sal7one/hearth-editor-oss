package dev.hearth.nativecore

internal data class PhotoNativeReply(
    val status: Int,
    val width: Int,
    val height: Int,
    val pixels: ByteArray,
    val error: ByteArray,
)

internal object PhotoNativeBridge {
    init {
        val explicit = System.getProperty("hearth.native.photo.binding.path")
        if (explicit.isNullOrBlank()) System.loadLibrary("hearth_photo_binding")
        else System.load(explicit)
    }

    external fun apply(
        input: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int,
        kind: Int,
        x: Int,
        y: Int,
        cropWidth: Int,
        cropHeight: Int,
    ): PhotoNativeReply

    external fun resize(
        input: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int,
        targetWidth: Int,
        targetHeight: Int,
        policyVersion: Int,
        pixelFormat: Int,
        filter: Int,
        edge: Int,
        alpha: Int,
        progress: PhotoResizeProgress,
    ): PhotoNativeReply

    external fun composite(
        destination: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int,
        layer: ByteArray,
        layerWidth: Int,
        layerHeight: Int,
        layerRowStride: Int,
        x: Int,
        y: Int,
        opacityPercent: Int,
        abiVersion: Int,
        pixelFormat: Int,
        mode: Int,
        alpha: Int,
    ): PhotoNativeReply

    external fun adjust(
        image: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int,
        abiVersion: Int,
        kind: Int,
        amount: Int,
    ): PhotoNativeReply

    external fun straighten(
        input: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int,
        abiVersion: Int,
        pixelFormat: Int,
        angleCentidegrees: Int,
        targetWidth: Int,
        targetHeight: Int,
    ): PhotoNativeReply
}

class JniPhotoPort :
    PhotoPort, PhotoResizePort, PhotoCompositePort, PhotoAdjustPort, PhotoStraightenPort {
    override fun adjustInPlace(image: PhotoPixels, request: PhotoAdjust): NativeResult<Unit> {
        val reply =
            PhotoNativeBridge.adjust(
                image.rgba,
                image.width,
                image.height,
                image.rowStride,
                request.abiVersion,
                request.kind,
                request.amount,
            )
        return NativeResult(
            reply.status,
            if (reply.status == 0) Unit else null,
            reply.error.takeIf { it.isNotEmpty() }?.toString(Charsets.UTF_8),
        )
    }

    override fun straighten(
        source: PhotoPixels,
        request: PhotoStraighten,
    ): NativeResult<PhotoPixels> {
        val reply =
            PhotoNativeBridge.straighten(
                source.rgba,
                source.width,
                source.height,
                source.rowStride,
                request.abiVersion,
                request.pixelFormat,
                request.angleCentidegrees,
                request.targetWidth,
                request.targetHeight,
            )
        return NativeResult(
            reply.status,
            if (reply.status == 0) PhotoPixels(reply.width, reply.height, reply.pixels) else null,
            reply.error.takeIf { it.isNotEmpty() }?.toString(Charsets.UTF_8),
        )
    }

    override fun compositeInto(
        destination: PhotoPixels,
        layer: PhotoPixels,
        request: PhotoLayerComposite,
    ): NativeResult<Unit> {
        val reply =
            PhotoNativeBridge.composite(
                destination.rgba,
                destination.width,
                destination.height,
                destination.rowStride,
                layer.rgba,
                layer.width,
                layer.height,
                layer.rowStride,
                request.x,
                request.y,
                request.opacityPercent,
                request.abiVersion,
                request.pixelFormat,
                request.mode,
                request.alpha,
            )
        return NativeResult(
            reply.status,
            if (reply.status == 0) Unit else null,
            reply.error.takeIf { it.isNotEmpty() }?.toString(Charsets.UTF_8),
        )
    }

    override fun apply(source: PhotoPixels, operation: PixelOperation): NativeResult<PhotoPixels> {
        val reply =
            PhotoNativeBridge.apply(
                source.rgba,
                source.width,
                source.height,
                source.rowStride,
                operation.kind,
                operation.x,
                operation.y,
                operation.width,
                operation.height,
            )
        return NativeResult(
            reply.status,
            if (reply.status == 0) PhotoPixels(reply.width, reply.height, reply.pixels) else null,
            reply.error.takeIf { it.isNotEmpty() }?.toString(Charsets.UTF_8),
        )
    }

    override fun resize(
        source: PhotoPixels,
        operation: PhotoResize,
        progress: PhotoResizeProgress,
    ): NativeResult<PhotoPixels> {
        val reply =
            PhotoNativeBridge.resize(
                source.rgba,
                source.width,
                source.height,
                source.rowStride,
                operation.width,
                operation.height,
                operation.policyVersion,
                operation.pixelFormat,
                operation.filter,
                operation.edge,
                operation.alpha,
                progress,
            )
        return NativeResult(
            reply.status,
            if (reply.status == 0) PhotoPixels(reply.width, reply.height, reply.pixels) else null,
            reply.error.takeIf { it.isNotEmpty() }?.toString(Charsets.UTF_8),
        )
    }
}

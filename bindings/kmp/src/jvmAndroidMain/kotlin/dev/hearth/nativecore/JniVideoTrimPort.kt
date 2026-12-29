package dev.hearth.nativecore

internal data class VideoTrimNativeReply(val status: Int, val error: ByteArray)

internal object VideoTrimNativeBridge {
    init {
        val explicit = System.getProperty("hearth.native.video.binding.path")
        if (explicit.isNullOrBlank()) System.loadLibrary("hearth_video_binding") else System.load(explicit)
    }
    external fun trim(input: ByteArray, output: ByteArray, inUs: Long, outUs: Long,
                      progress: MediaProgress): VideoTrimNativeReply
    external fun trimWithAudio(input: ByteArray, output: ByteArray, inUs: Long, outUs: Long,
                               audio: ByteArray, audioInUs: Long, audioOutUs: Long, audioStartUs: Long,
                               progress: MediaProgress): VideoTrimNativeReply
    external fun renderSequence(kinds: IntArray, paths: Array<ByteArray>, ins: LongArray, outs: LongArray,
                                widths: IntArray, heights: IntArray, output: ByteArray, canvas: IntArray,
                                audio: ByteArray?, audioInUs: Long, audioOutUs: Long, audioStartUs: Long,
                                progress: MediaProgress): VideoTrimNativeReply
}

internal fun VideoTrimNativeReply.toResult(): NativeResult<Unit> =
    NativeResult(status, if (status == 0) Unit else null, error.takeIf { it.isNotEmpty() }?.decodeToString())

/** Loads only the independent media binding; no speech/model runtime required. */
class JniVideoTrimPort : VideoTrimPort {
    override fun trim(input: String, output: String, inUs: Long, outUs: Long,
                      progress: MediaProgress): NativeResult<Unit> =
        VideoTrimNativeBridge.trim(input.encodeToByteArray(), output.encodeToByteArray(),
            inUs, outUs, progress).toResult()

    override fun trim(input: String, output: String, inUs: Long, outUs: Long, audio: AudioClipInput?,
                      progress: MediaProgress): NativeResult<Unit> =
        if (audio == null) trim(input, output, inUs, outUs, progress)
        else VideoTrimNativeBridge.trimWithAudio(input.encodeToByteArray(), output.encodeToByteArray(),
            inUs, outUs, audio.path.encodeToByteArray(), audio.inUs, audio.outUs, audio.startUs,
            progress).toResult()
}

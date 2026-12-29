package dev.hearth.nativecore

/** Loads only the independent media binding; see [VideoSequencePort]. */
class JniVideoSequencePort : VideoSequencePort {
    override fun render(segments: List<SequenceSegment>, canvas: SequenceCanvas, output: String,
                        audio: AudioClipInput?, progress: MediaProgress): NativeResult<Unit> =
        VideoTrimNativeBridge.renderSequence(
            IntArray(segments.size) { segments[it].kind.native },
            Array(segments.size) { segments[it].path.encodeToByteArray() },
            LongArray(segments.size) { segments[it].inUs },
            LongArray(segments.size) { segments[it].outUs },
            IntArray(segments.size) { segments[it].width },
            IntArray(segments.size) { segments[it].height },
            output.encodeToByteArray(),
            intArrayOf(canvas.width, canvas.height, canvas.fpsNum, canvas.fpsDen, canvas.sampleRate),
            audio?.path?.encodeToByteArray(), audio?.inUs ?: 0, audio?.outUs ?: 0, audio?.startUs ?: 0,
            progress,
        ).toResult()
}

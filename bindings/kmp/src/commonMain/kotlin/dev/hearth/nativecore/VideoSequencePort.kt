package dev.hearth.nativecore

/** Sequence v1 segment kinds; see HearthSequenceSegmentKind in image-media/include/hearth/media.h. */
enum class SequenceSegmentKind(val native: Int) {
    VIDEO(1),
    /** Raw straight-alpha RGBA8888, row-major, exactly width*height*4 bytes. */
    STILL_RGBA(2),
}

/** One back-to-back segment. VIDEO: source range [inUs, outUs). STILL_RGBA: inUs = 0, outUs = hold. */
data class SequenceSegment(val kind: SequenceSegmentKind, val path: String, val inUs: Long, val outUs: Long,
                           val width: Int = 0, val height: Int = 0)

/** Output geometry, frame rate (fpsNum/fpsDen) and audio rate. */
data class SequenceCanvas(val width: Int, val height: Int, val fpsNum: Int, val fpsDen: Int, val sampleRate: Int)

/** Optional sequence renderer. Synchronous: call on an application worker. Segments play back to
 * back from time 0; each picture fits the canvas centred on black; VIDEO audio is kept, stills
 * are silent, and the optional A1 clip is summed at unity gain at its sequence start. Frame and
 * sample counts follow the ceil grid in media.h, so nothing drifts. Progress callbacks run on the
 * caller's thread, stay below 1 and return false to cancel; an existing output survives failure.
 * Ports without FFmpeg report status 2 (unavailable). */
interface VideoSequencePort {
    fun render(segments: List<SequenceSegment>, canvas: SequenceCanvas, output: String,
               audio: AudioClipInput?, progress: MediaProgress): NativeResult<Unit>
}

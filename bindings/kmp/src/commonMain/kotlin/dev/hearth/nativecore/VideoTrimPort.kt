package dev.hearth.nativecore

/** A1: one local audio clip placed on the trimmed video's output timeline.
 * Integer microseconds, like the editor document: source range [inUs, outUs)
 * measured from the clip's first decoded sample, placed at timeline [startUs]
 * where 0 is the video in point. Only native code converts to samples. */
data class AudioClipInput(val path: String, val inUs: Long, val outUs: Long, val startUs: Long)

/** Optional software trim capability. Synchronous: call on an application worker.
 * v1 accepts local MP4/MOV, one zero-origin CFR 1..60fps SDR YUV420P video,
 * even dimensions <=1920x1080, square pixels, no rotation or extra tracks;
 * optional zero-origin mono/stereo 44.1/48kHz audio; maximum source 600s / 512 MiB.
 * Selects video PTS in [inUs,outUs), audio samples on the ceil time grid, then
 * rebases each stream's first selected frame/sample to zero. Encodes MP4 with
 * H264 CRF18 ultrafast and stereo AAC128k. Unsupported inputs return an error.
 * Existing output survives failure/cancel. Progress callbacks run on this
 * caller's thread, stay below 1, and return false to cancel cooperatively;
 * the returned NativeResult is the authoritative completion signal. */
interface VideoTrimPort {
    fun trim(input: String, output: String, inUs: Long, outUs: Long,
             progress: MediaProgress): NativeResult<Unit>

    /** The same trim plus an optional A1 clip; `audio == null` is exactly [trim].
     * Requires 0 <= audio.startUs < outUs - inUs and a range inside the clip. The
     * clip is truncated at the output end and summed at unity gain with the
     * video's audio (silence if it has none). Output audio is stereo AAC at the
     * video's audio rate, or 48 kHz, with ceil(outUs*R)-ceil(inUs*R) samples.
     * Ports without A1 support report status 2 (unavailable). */
    fun trim(input: String, output: String, inUs: Long, outUs: Long, audio: AudioClipInput?,
             progress: MediaProgress): NativeResult<Unit> =
        if (audio == null) trim(input, output, inUs, outUs, progress)
        else NativeResult(2, null, "This video trim port does not support an A1 audio clip")
}

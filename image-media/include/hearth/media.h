#ifndef HEARTH_MEDIA_API_H
#define HEARTH_MEDIA_API_H
#include "hearth/foundation.h"

#ifdef __cplusplus
extern "C" {
#endif

#define HEARTH_MEDIA_ABI 1u

/* All functions are synchronous. Results and errors are owned by this module.
 * JSON payloads preserve the legacy engine's complete output and message. */
HearthStatus hearth_media_probe(const char* path, HearthBytes* result_json,
                               HearthBytes* error);
HearthStatus hearth_media_run(const char* request_json, HearthBytes* result_json,
                             HearthBytes* error);

/* Copies compatible audio packets; otherwise the existing engine transcodes.
 * On failure or cancellation, no partial destination is published. A callback
 * returning zero cancels the job. Existing destinations are atomically replaced
 * after a successful completion. */
HearthStatus hearth_media_extract_audio(const char* input, const char* output,
                                       const char* format, int sample_rate,
                                       int bitrate_kbps,
                                       HearthProgressCallback progress,
                                       void* progress_context,
                                       HearthBytes* error);
/* Version 1 is a bounded software decoded trim, not stream-copy editing.
 * Input: local MP4/MOV, one zero-origin CFR video (1..60 fps), <=1920x1080,
 * even dimensions, square pixels, SDR 8-bit YUV420P, no rotation/extra streams;
 * optional zero-origin mono/stereo audio at 44100/48000 Hz; <=600 seconds and <=512 MiB.
 * Frames with source PTS in [in_us,out_us) and samples on the ceil time grid
 * are selected. Each stream rebases its first selected frame/sample to zero.
 * Output: MP4 / libx264 CRF18 ultrafast / stereo AAC 128k; unsupported inputs fail.
 * Paths are borrowed UTF-8, <=4096 bytes, for this synchronous call only.
 * Output must not alias input. Random sibling stages are verified then renamed;
 * errors/cancel preserve the existing destination and remove owned stages.
 * Callback runs on the caller thread, reports [0,0.99], returns zero to cancel.
 * HEARTH_OK is the completion signal; cancellation is cooperative. Error bytes
 * belong to this library. No C++ exception crosses this boundary.
 *
 * Optional A1 audio clip (fields appended after out_us; same ABI version 1).
 * They are read only when struct_size >= HEARTH_MEDIA_TRIM_REQUEST_A1_SIZE and
 * audio_path != NULL; a v1-size struct (HEARTH_MEDIA_TRIM_REQUEST_V1_SIZE) or a
 * NULL audio_path runs the unchanged trim above and ignores the A1 times. Sizes
 * between the two layouts are rejected with HEARTH_ABI_MISMATCH.
 * Output timeline = trimmed video [in_us,out_us), D = out_us - in_us, and time 0
 * is the video in point. A1 source range [audio_in_us,audio_out_us), measured
 * from its first decoded sample, is placed at timeline audio_start_us
 * (0 <= start < D), truncated at D; silence follows a shorter clip. Output audio
 * is stereo AAC at R = the video's audio rate, or 48000 Hz if the video has no
 * audio, with exactly ceil(out_us*R) - ceil(in_us*R) samples (microseconds are
 * converted with ceil: A1 bounds at the clip's rate, placement at R). The clip
 * is summed at unity gain with the video's audio (no normalization); mono is
 * upmixed like the trim path. A1: local regular file <=512 MiB, one decodable
 * mono/stereo stream at 8000..192000 Hz with continuous timestamps, range within
 * its duration, path not aliasing input or output. */
#define HEARTH_MEDIA_TRIM_ABI 1u
typedef struct HearthMediaTrimRequest {
    uint32_t struct_size;
    uint32_t abi_version;
    const char* input_path;
    const char* output_path;
    int64_t in_us;
    int64_t out_us;
    /* Appended A1 fields; see the size gate above. */
    const char* audio_path;
    int64_t audio_in_us;
    int64_t audio_out_us;
    int64_t audio_start_us;
} HearthMediaTrimRequest;
#define HEARTH_MEDIA_TRIM_REQUEST_V1_SIZE offsetof(HearthMediaTrimRequest, audio_path)
#define HEARTH_MEDIA_TRIM_REQUEST_A1_SIZE \
    (offsetof(HearthMediaTrimRequest, audio_start_us) + sizeof(int64_t))
HearthStatus hearth_media_trim(const HearthMediaTrimRequest* request,
                               HearthProgressCallback progress,
                               void* progress_context, HearthBytes* error);

/* Sequence v1: back-to-back segments (video source ranges and held stills) plus
 * the optional A1 clip, rendered once for preview and export. Integer
 * microseconds, half-open. Segment i lasts D_i = out_us - in_us and occupies
 * output [T_i, T_i + D_i) with T_0 = 0 and T_{i+1} = T_i + D_i; sum D_i <= 600 s.
 * Video: output frame n is at n*fps_den/fps_num seconds; segment i contributes
 * ceil((T_i+D_i)*fps) - ceil(T_i*fps) frames (so nothing drifts). A VIDEO
 * segment selects source frames with PTS in [in_us,out_us) exactly like
 * hearth_media_trim and rebases the first to T_i: output frame n shows selected
 * frame floor((t_n - T_i) * source_fps), holding the last one if the segment
 * outlasts them. A STILL_RGBA segment shows its image on every frame. Each
 * picture is scaled to fit the canvas preserving aspect ratio, centred on
 * black; straight alpha is composited over black. Output yuv420p, SAR 1:1,
 * H264 CRF18 ultrafast, stereo AAC 128k at sample_rate R.
 * Audio: segment i contributes ceil((T_i+D_i)*R) - ceil(T_i*R) samples. A
 * VIDEO segment with audio contributes its source samples from ceil(in_us*Rs)
 * resampled to R stereo, then silence if they run out; other segments are
 * silent. The optional A1 clip has the trim A1 meaning on the sequence
 * timeline (0 <= audio_start_us < D), is truncated at D and summed at unity
 * gain. Each VIDEO input must meet the trim v1 input profile; a still file is
 * exactly width*height*4 bytes. Progress, cancellation, staging, decoded
 * verification and publication are as for hearth_media_trim. */
#define HEARTH_MEDIA_SEQUENCE_ABI 1u
typedef enum HearthSequenceSegmentKind {
    HEARTH_SEGMENT_VIDEO = 1,
    HEARTH_SEGMENT_STILL_RGBA = 2
} HearthSequenceSegmentKind;
typedef struct HearthSequenceSegment {
    uint32_t kind;
    const char* path;
    int64_t in_us;  /* VIDEO: source in point; STILL: 0 */
    int64_t out_us; /* VIDEO: source out point; STILL: hold duration */
    int32_t width;  /* STILL: 1..4096; VIDEO: 0 */
    int32_t height; /* STILL: 1..4096; VIDEO: 0 */
} HearthSequenceSegment;
typedef struct HearthMediaSequenceRequest {
    uint32_t struct_size;
    uint32_t abi_version;
    const HearthSequenceSegment* segments;
    uint32_t segment_count; /* 1..64 */
    const char* output_path;
    int32_t canvas_width;   /* even, 16..1920 */
    int32_t canvas_height;  /* even, 16..1080 */
    int32_t fps_num;        /* fps_num/fps_den in 1..60 */
    int32_t fps_den;
    int32_t sample_rate;    /* 44100 or 48000 */
    const char* audio_path; /* optional A1; NULL = none */
    int64_t audio_in_us;
    int64_t audio_out_us;
    int64_t audio_start_us;
} HearthMediaSequenceRequest;
HearthStatus hearth_media_render_sequence(const HearthMediaSequenceRequest* request,
                                          HearthProgressCallback progress,
                                          void* progress_context, HearthBytes* error);

#ifdef __cplusplus
}
#endif
#endif

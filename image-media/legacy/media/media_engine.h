#ifndef HEARTH_MEDIA_ENGINE_H
#define HEARTH_MEDIA_ENGINE_H

#include <string>

// Hearth media editing engine — a mini-ffmpeg over the bundled libav*
// libraries (avformat/avcodec/avfilter/swscale/swresample). One request =
// a list of ordered operations applied to input files, mirroring GoodBot's
// MediaEditOp surface (see goodbot/ infra/media/FfmpegMediaEditAdapter.kt
// in the homelab for reference semantics).
//
// ── Request JSON schema (the ONE contract every layer speaks) ─────────────
// {
//   "inputs": ["/path/in.mp4"],                 // 1 for most ops; 2+ for concat/overlay/merge
//   "ops": [                                    // applied in order
//     {"op": "trim",  "options": {"start": "5", "end": "10"}},
//     {"op": "speed", "options": {"factor": "1.5"}},
//     ...
//   ],
//   "output": "/path/out.mp4",                  // destination (extension drives muxer)
//   "format": "mp4",                            // optional explicit container
//   "preview": false,                           // true = low-res fast render
//   "progress_file": "/path/progress.json"      // written continuously
// }
//
// Operation list and options (all values are strings):
//   trim{s,e}            seconds; e omitted = open-ended
//   speed{factor}        >0
//   volume{factor}       >0 (1.0 = unity)
//   resize{w,h}          w/h may be omitted (-1 keeps aspect)
//   crop{x,y,w,h}
//   fps{v}
//   rotate{degrees}      90|180|270
//   flip{axis}           h|v
//   reverse
//   grayscale
//   pixelate{blocks}
//   effect{name}         blur|bw|sepia|vintage
//   watermark{text,fontsize,x,y}
//   fade{in,out}         seconds
//   gif{start,duration,fps,width}
//   thumbnail{time}
//   compress{crf,preset}
//   convert{format}      container swap (stream copy where possible)
//   replace_audio{audio,mode}   mode=loop (pad/loop audio to video length)
//                               | cut (audio ends early, video audio silent after)
//   merge_audio{audio}          overlay audio over existing track
//   extract_audio
//   normalize_audio
//   loudnorm{I,TP,LRA}   single-pass EBU R128 loudness normalize; all values
//                        strings; defaults I=-16, TP=-1.5, LRA=11
//   strip_audio
//   concat{files,transition,transition_duration}  files = JSON array of paths;
//                               transition = "none"|"fade"|... (xfade names)
//   split{start,end}            write the two parts as output + output+".part2"
//
// ── Probe (no output file) ─────────────────────────────────────────────────
// probeJson(path) → {"ok":true,"duration_ms":…,"width":…,"height":…,
//                    "has_video":…,"has_audio":…,"format":…,
//                    "video_codec":…,"audio_codec":…,"bitrate":…,"size_bytes":…}
//                or {"ok":false,"error":"…"}
//
// ── Progress file format ───────────────────────────────────────────────────
// {"progress": 0.42, "status": "PROCESSING"}   (rewritten every ~200ms)
// {"status": "DONE", "output": "/path/out.mp4"}
// {"status": "ERROR", "message": "…"}
//
// runJson is SYNCHRONOUS (Kotlin calls it on Dispatchers.IO); returns a
// result JSON matching the DONE/ERROR shape.
namespace hearth {
namespace media {

std::string probeJson(const std::string& path);
std::string runJson(const std::string& requestJson);

// ── runJsonV2 (ADDITIVE; same schema as runJson plus optional fields) ──────
// {
//   ... every runJson field unchanged (inputs/ops/output/format/preview/
//       progress_file) ...
//   "progress_fd": 42,    // OPTIONAL int: pipe WRITE-end fd; the engine
//                         //   writes pipe_progress JSON lines to it (see
//                         //   common/pipe_progress.h). When present,
//                         //   progress_file is NOT written.
//   "cancel_fd":   43,    // OPTIONAL int: pipe READ-end fd; the engine
//                         //   polls it non-blocking; one byte = cancel.
//   "hw_encode":   true   // OPTIONAL bool: accepted + stored on the
//                         //   session; codec selection itself is Phase 4.
// }
// fd ownership: the engine NEVER closes an fd it did not open — the Kotlin
// caller owns both ends and closes them. Result JSON equals runJson's,
// except a cancelled job returns {"status":"CANCELLED"}. With none of the
// three fields present the call is byte-identical to runJson.
std::string runJsonV2(const std::string& requestJson);

}  // namespace media
}  // namespace hearth

#endif  // HEARTH_MEDIA_ENGINE_H

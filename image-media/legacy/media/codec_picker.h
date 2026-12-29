#ifndef HEARTH_CODEC_PICKER_H
#define HEARTH_CODEC_PICKER_H

// Video-encoder selection with a verified hardware fast path.
//
// DECISION TREE (pickVideo):
//   1. webm output (VP9 containers) → always software libvpx-vp9; MediaCodec
//      here is H.264-only, so hw never applies.
//   2. wantHw == false → software exactly as the engine resolves today:
//      libx264 → mpeg4 fallback → error. Software stays the DEFAULT.
//   3. wantHw == true (V2 session with hw_encode) →
//      a. avcodec_find_encoder_by_name("h264_mediacodec") missing → (2).
//      b. USABILITY PROBE: open a throwaway encoder context against the
//         pipeline's real pixel format / dimensions / time base / frame
//         rate, then close and free it. ANY failure (alloc, unsupported
//         pix fmt, open) → (2). Never half-configured, never a crash.
//      c. probe passes → h264_mediacodec, hardware = true.
//
// DEVICE-ONLY SPLIT, stated honestly: h264_mediacodec exists only in the
// Android NDK build. On the host (and on any device whose FFmpeg lacks
// the encoder), branch 3a collapses to the software fallback — the host
// tests therefore exercise the full tree with the encoder lookup/probe
// STUBBED via the injectable findEncoder/probeUsable hooks; the real
// mediacodec path (and its actual speed) can only be measured on-device
// by the parent.

#include <functional>
#include <string>

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavutil/pixfmt.h>
}

namespace hearth {
namespace media {

struct EncoderChoice {
    const AVCodec* codec = nullptr;
    bool hardware = false;
    std::string name;   // diagnostics
    bool picked() const { return codec != nullptr; }
};

class CodecPicker {
public:
    // Injectable for host tests of the decision tree.
    std::function<const AVCodec*(const std::string&)> findEncoder =
        [](const std::string& name) { return avcodec_find_encoder_by_name(name.c_str()); };
    std::function<bool(const AVCodec*, AVPixelFormat, int, int, AVRational, AVRational)> probeUsable =
        [](const AVCodec* codec, AVPixelFormat fmt, int w, int h, AVRational tb, AVRational fr) {
            return probeOpen(codec, fmt, w, h, tb, fr);
        };

    /**
     * Resolve the video encoder. Software default is byte-compatible with
     * the engine's pickVideoEncoder(): "libvpx-vp9" for webm, "libx264"
     * (mpeg4 fallback, else empty + err set). [err] is only written on
     * total failure, with the engine's existing wording.
     */
    EncoderChoice pickVideo(bool wantHw, const std::string& ext,
                            AVPixelFormat pixFmt, int width, int height,
                            AVRational timeBase, AVRational frameRate,
                            std::string& err) const {
        if (ext == "webm") {
            const AVCodec* vp9 = findEncoder("libvpx-vp9");
            if (vp9) return {vp9, false, "libvpx-vp9"};
            err = "no VP9 encoder available for webm output";
            return {};
        }
        if (wantHw) {
            if (const AVCodec* mc = findEncoder("h264_mediacodec")) {
                if (probeUsable(mc, pixFmt, width, height, timeBase, frameRate)) {
                    return {mc, true, "h264_mediacodec"};
                }
                // probe failure → silent software fallback (probe owns cleanup)
            }
        }
        if (const AVCodec* x264 = findEncoder("libx264")) return {x264, false, "libx264"};
        if (const AVCodec* mpeg4 = findEncoder("mpeg4")) return {mpeg4, false, "mpeg4"};
        err = "no H.264 (libx264) encoder available in bundled FFmpeg";
        return {};
    }

    /**
     * Bitrate heuristic for encoders without CRF (mediacodec). w*h*fps
     * bits-per-pixel model, clamped to a sane phone range. Deliberately
     * conservative; the parent can tune after on-device measurement.
     */
    static int64_t hwBitrateFor(int width, int height, AVRational frameRate) {
        const double fps = (frameRate.num > 0 && frameRate.den > 0)
            ? static_cast<double>(frameRate.num) / frameRate.den
            : 25.0;
        double bits = static_cast<double>(width) * height * fps * 0.1;  // 0.1 bpp
        if (bits < 1'000'000.0) bits = 1'000'000.0;
        if (bits > 40'000'000.0) bits = 40'000'000.0;
        return static_cast<int64_t>(bits);
    }

private:
    /** Real probe: open a throwaway context mirroring the pipeline's sink. */
    static bool probeOpen(const AVCodec* codec, AVPixelFormat fmt, int width, int height,
                          AVRational timeBase, AVRational frameRate) {
        AVCodecContext* probe = avcodec_alloc_context3(codec);
        if (!probe) return false;
        probe->width = width;
        probe->height = height;
        probe->pix_fmt = fmt;
        probe->time_base = (timeBase.num > 0 && timeBase.den > 0) ? timeBase : AVRational{1, 25};
        probe->framerate = (frameRate.num > 0 && frameRate.den > 0) ? frameRate : AVRational{25, 1};
        probe->bit_rate = hwBitrateFor(width, height, frameRate);
        probe->thread_count = 1;  // probe only: cheapest possible open
        const bool ok = avcodec_open2(probe, codec, nullptr) >= 0;
        avcodec_free_context(&probe);  // full cleanup either way — never half-configured
        return ok;
    }
};

}  // namespace media
}  // namespace hearth

#endif  // HEARTH_CODEC_PICKER_H

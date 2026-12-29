// golden_filters_test.cpp — asserts the op_specs builders reproduce the
// EXACT filter strings media_engine.cpp emits today. Goldens are the
// verbatim literals captured from the engine source; any divergence is a
// byte-compatibility break for runJson outputs.
#include <cmath>
#include <iostream>
#include <map>
#include <string>

#include "ffmpeg_raii.h"
#include "filter_graph_builder.h"
#include "op_specs.h"
#include "codec_picker.h"

using namespace stt::media;
using hearth::media::CodecPicker;
using hearth::media::EncoderChoice;
using N = std::map<std::string, double>;
using T = std::map<std::string, std::string>;

static int failures = 0;
static int checks = 0;
#define EXPECT(expr, expected)                                        \
    do {                                                              \
        ++checks;                                                     \
        const std::string actual_ = (expr);                           \
        if (actual_ != (expected)) {                                  \
            ++failures;                                               \
            std::cerr << "FAIL " << __LINE__ << ": got \"" << actual_ \
                      << "\" want \"" << (expected) << "\"\n";        \
        }                                                             \
    } while (0)

static std::string buildOne(const OpSpec& spec, const N& nums, const T& texts,
                            bool hasVideo = true, bool hasAudio = true,
                            bool wantVideo = true, double duration = 0.0) {
    FilterChainPair out;
    if (spec.name == "fade") {
        opbuilders::fade(nums, texts, hasVideo, hasAudio, out, duration);
    } else {
        const std::string error = spec.build(nums, texts, hasVideo, hasAudio, out);
        if (!error.empty()) return "ERR:" + error;
    }
    (void)wantVideo;
    return out.video + "|" + out.audio;
}

int main() {
    // fmtNum + atempoChain goldens (verbatim engine semantics)
    EXPECT(fmtNum(0.5), "0.5");
    EXPECT(fmtNum(2.0), "2");
    EXPECT(fmtNum(1.25), "1.25");
    EXPECT(atempoChain(1.5), "atempo=1.5");
    EXPECT(atempoChain(2.5), "atempo=2,atempo=1.25");
    EXPECT(atempoChain(0.25), "atempo=0.5,atempo=0.5");

    // Registry: all 34 ops present, unique
    ++checks;
    if (opSpecs().size() != 34) { ++failures; std::cerr << "FAIL registry size " << opSpecs().size() << "\n"; }
    for (const auto& spec : opSpecs()) {
        ++checks;
        if (findOpSpec(spec.name) == nullptr) { ++failures; std::cerr << "FAIL lookup " << spec.name << "\n"; }
    }

    // Video/audio filter goldens — every filter-emitting op
    EXPECT(buildOne(*findOpSpec("trim"), {{"start", 1.5}, {"end", 4.0}}, {}),
           "trim=start=1.5:end=4,setpts=PTS-STARTPTS|atrim=start=1.5:end=4,asetpts=PTS-STARTPTS");
    EXPECT(buildOne(*findOpSpec("trim"), {{"start", 2.0}}, {}),
           "trim=start=2,setpts=PTS-STARTPTS|atrim=start=2,asetpts=PTS-STARTPTS");
    EXPECT(buildOne(*findOpSpec("speed"), {{"factor", 2.0}}, {}),
           "setpts=PTS/2|atempo=2");
    EXPECT(buildOne(*findOpSpec("volume"), {{"factor", 1.5}}, {}), "|volume=1.5");
    EXPECT(buildOne(*findOpSpec("resize"), {{"w", 1280.0}, {"h", 720.0}}, {}), "scale=1280:720|");
    EXPECT(buildOne(*findOpSpec("resize"), {{"w", 640.0}}, {}), "scale=640:-2|");
    EXPECT(buildOne(*findOpSpec("resize"), {{"h", 1080.0}}, {}), "scale=-2:1080|");
    EXPECT(buildOne(*findOpSpec("crop"), {{"x", 8.0}, {"y", 6.0}, {"w", 640.0}, {"h", 360.0}}, {}),
           "crop=640:360:8:6|");
    EXPECT(buildOne(*findOpSpec("fps"), {}, {{"v", "60"}}), "fps=60|");
    EXPECT(buildOne(*findOpSpec("rotate"), {}, {{"degrees", "90"}}), "transpose=clock|");
    EXPECT(buildOne(*findOpSpec("rotate"), {}, {{"degrees", "180"}}), "transpose=clock,transpose=clock|");
    EXPECT(buildOne(*findOpSpec("rotate"), {}, {{"degrees", "270"}}), "transpose=cclock|");
    EXPECT(buildOne(*findOpSpec("flip"), {}, {{"axis", "v"}}), "vflip|");
    EXPECT(buildOne(*findOpSpec("reverse"), {}, {}), "reverse|areverse");
    EXPECT(buildOne(*findOpSpec("grayscale"), {}, {}),
           std::string("colorchannelmixer=.3:.4:.3:0:.3:.4:.3:0:.3:.4:.3") + "|");
    EXPECT(buildOne(*findOpSpec("pixelate"), {{"blocks", 8.0}}, {}),
           "scale=iw/8:ih/8,scale=iw*8:ih*8:flags=neighbor|");
    EXPECT(buildOne(*findOpSpec("effect"), {}, {{"name", "blur"}}), "boxblur=5:1|");
    EXPECT(buildOne(*findOpSpec("effect"), {}, {{"name", "sepia"}}),
           std::string("colorchannelmixer=.393:.769:.189:0:.349:.686:.168:0:.272:.534:.131") + "|");
    EXPECT(buildOne(*findOpSpec("effect"), {}, {{"name", "vintage"}}), "curves=vintage|");
    EXPECT(buildOne(*findOpSpec("effect"), {}, {{"name", "neon"}}),
           "ERR:effect: unknown name 'neon' (expected blur|bw|sepia|vintage)");
    EXPECT(buildOne(*findOpSpec("rotate"), {}, {{"degrees", "45"}}),
           "ERR:rotate: degrees must be 90|180|270");
    EXPECT(buildOne(*findOpSpec("flip"), {}, {{"axis", "x"}}), "ERR:flip: axis must be h|v");
    // speed factor 1 emits the engine's atempo=1 (no skip guard)
    EXPECT(buildOne(*findOpSpec("speed"), {{"factor", 1.0}}, {}), "setpts=PTS/1|atempo=1");
    {
        FilterChainPair out;
        opbuilders::fade({{"in", 1.0}, {"out", 2.0}}, {}, true, true, out, 10.0);
        EXPECT(out.video, "fade=t=in:st=0:d=1,fade=t=out:st=8:d=2");
        EXPECT(out.audio, "afade=t=in:st=0:d=1,afade=t=out:st=8:d=2");
    }
    EXPECT(buildOne(*findOpSpec("normalize_audio"), {}, {}), "|loudnorm=I=-16:TP=-1.5:LRA=11");
    EXPECT(buildOne(*findOpSpec("loudnorm"), {{"i", -14.0}, {"tp", -1.0}, {"lra", 9.0}}, {}),
           "|loudnorm=I=-14:TP=-1:LRA=9");
    EXPECT(buildOne(*findOpSpec("mute_segment"), {{"start", 1.0}, {"end", 3.0}}, {}),
           "|volume=volume=0:enable='between(t,1,3)'");
    EXPECT(buildOne(*findOpSpec("mute_segment"), {{"start", 5.0}}, {}),
           "|volume=volume=0:enable='between(t,5,3605)'");
    EXPECT(buildOne(*findOpSpec("eq"), {{"brightness", 0.2}, {"contrast", 0.1}, {"saturation", 0.5}}, {}),
           "eq=brightness=0.2:contrast=1.1:saturation=1.5|");
    EXPECT(buildOne(*findOpSpec("denoise"), {}, {{"strength", "strong"}}), "hqdn3d=6:4:6:4.5|");
    EXPECT(buildOne(*findOpSpec("deshake"), {}, {{"strength", "strong"}}), "deshake=rx=32:ry=32|");
    EXPECT(buildOne(*findOpSpec("compressor"), {{"threshold", 0.08}}, {}),
           "|acompressor=threshold=0.08");
    // canvas: scale to FIT INSIDE WxH preserving aspect, pad centered.
    // Landscape-fit frame, default color (black):
    EXPECT(buildOne(*findOpSpec("canvas"), {{"w", 1280.0}, {"h", 720.0}}, {}),
           "scale=w=1280:h=720:force_original_aspect_ratio=decrease,"
           "pad=1280:720:(ow-iw)/2:(oh-ih)/2:color=black|");
    // Portrait-fit frame:
    EXPECT(buildOne(*findOpSpec("canvas"), {{"w", 720.0}, {"h", 1280.0}}, {}),
           "scale=w=720:h=1280:force_original_aspect_ratio=decrease,"
           "pad=720:1280:(ow-iw)/2:(oh-ih)/2:color=black|");
    // Custom color + odd requested sizes floor to even via toEven (639->638):
    EXPECT(buildOne(*findOpSpec("canvas"), {{"w", 639.0}, {"h", 479.0}}, {{"color", "0x000000"}}),
           "scale=w=638:h=478:force_original_aspect_ratio=decrease,"
           "pad=638:478:(ow-iw)/2:(oh-ih)/2:color=0x000000|");

    // Validation errors keep the engine's exact wording
    EXPECT(buildOne(*findOpSpec("trim"), {{"start", 2.0}, {"end", 1.0}}, {}), "ERR:trim: end must be > start");
    EXPECT(buildOne(*findOpSpec("mute_segment"), {{"start", 3.0}, {"end", 1.0}}, {}),
           "ERR:mute_segment: end must be > start");
    EXPECT(buildOne(*findOpSpec("canvas"), {{"w", 320.0}}, {}), "ERR:canvas: w and h required");
    EXPECT(buildOne(*findOpSpec("canvas"), {{"w", 0.0}, {"h", 240.0}}, {}), "ERR:canvas: w must be > 0");

    // freeze: end-freeze default (no t) holds the LAST frame for d seconds;
    // t >= 0 cuts to [0, t) first, then holds frame t. Missing/bad d and
    // t == 0 keep the engine's exact wording.
    EXPECT(buildOne(*findOpSpec("freeze"), {{"d", 2.0}}, {}),
           "tpad=stop_mode=clone:stop_duration=2|");
    EXPECT(buildOne(*findOpSpec("freeze"), {{"d", 1.5}, {"t", -1.0}}, {}),
           "tpad=stop_mode=clone:stop_duration=1.5|");
    EXPECT(buildOne(*findOpSpec("freeze"), {{"d", 1.5}, {"t", 2.0}}, {}),
           "trim=start=0:end=2,setpts=PTS-STARTPTS,tpad=stop_mode=clone:stop_duration=1.5|");
    EXPECT(buildOne(*findOpSpec("freeze"), {}, {}), "ERR:freeze: d must be > 0");
    EXPECT(buildOne(*findOpSpec("freeze"), {{"d", 0.0}}, {}), "ERR:freeze: d must be > 0");
    EXPECT(buildOne(*findOpSpec("freeze"), {{"d", 1.0}, {"t", 0.0}}, {}),
           "ERR:freeze: t must be > 0 or negative (= clip end)");

    // RAII smoke: alloc/free round-trips are leak-proof by construction
    {
        auto frame = allocFrame();
        auto packet = allocPacket();
        auto graph = allocFilterGraph();
        ++checks;
        if (!frame || !packet || !graph) { ++failures; std::cerr << "FAIL raii alloc\n"; }
    }

    // ── codec_picker decision tree (mediacodec stubbed — device-only) ──────
    // The real h264_mediacodec exists only in the Android build; here the
    // encoder LOOKUP and the usability PROBE are injected so every branch
    // of the tree runs deterministically on the host.
    {
        using Choice = EncoderChoice;
        const AVRational tb{1, 90000};
        const AVRational fr{30, 1};
        std::string err;

        // (2) software default: libx264 with the engine's exact names
        {
            CodecPicker picker;
            Choice c = picker.pickVideo(false, "mp4", AV_PIX_FMT_YUV420P, 1280, 720, tb, fr, err);
            ++checks;
            if (!c.picked() || c.hardware || c.name != "libx264") {
                ++failures; std::cerr << "FAIL sw default picks libx264\n";
            }
        }
        // (1) webm always VP9, even when hw was requested
        {
            CodecPicker picker;
            Choice c = picker.pickVideo(true, "webm", AV_PIX_FMT_YUV420P, 1280, 720, tb, fr, err);
            ++checks;
            if (!c.picked() || c.hardware || c.name != "libvpx-vp9") {
                ++failures; std::cerr << "FAIL webm forces vp9 regardless of hw\n";
            }
        }
        // (3a) hw requested but mediacodec absent → silent sw fallback, no probe
        {
            CodecPicker picker;
            picker.findEncoder = [](const std::string& name) -> const AVCodec* {
                return name == "h264_mediacodec" ? nullptr : avcodec_find_encoder_by_name(name.c_str());
            };
            int probes = 0;
            picker.probeUsable = [&](const AVCodec*, AVPixelFormat, int, int, AVRational, AVRational) {
                ++probes; return true;
            };
            Choice c = picker.pickVideo(true, "mp4", AV_PIX_FMT_YUV420P, 1280, 720, tb, fr, err);
            ++checks;
            if (!c.picked() || c.hardware || c.name != "libx264" || probes != 0) {
                ++failures; std::cerr << "FAIL absent mediacodec falls back to sw without probing\n";
            }
        }
        // (3b) mediacodec present but probe fails → sw fallback
        {
            CodecPicker picker;
            const AVCodec* fakeHw = avcodec_find_encoder_by_name("libx264");  // stand-in handle
            picker.findEncoder = [fakeHw](const std::string& name) -> const AVCodec* {
                if (name == "h264_mediacodec") return fakeHw;
                return avcodec_find_encoder_by_name(name.c_str());
            };
            picker.probeUsable = [](const AVCodec*, AVPixelFormat, int, int, AVRational, AVRational) {
                return false;  // a device would fail the throwaway open here
            };
            Choice c = picker.pickVideo(true, "mp4", AV_PIX_FMT_YUV420P, 1280, 720, tb, fr, err);
            ++checks;
            if (!c.picked() || c.hardware || c.name != "libx264") {
                ++failures; std::cerr << "FAIL probe failure falls back to sw\n";
            }
        }
        // (3c) mediacodec present + probe passes → hardware picked
        {
            CodecPicker picker;
            const AVCodec* fakeHw = avcodec_find_encoder_by_name("libx264");
            picker.findEncoder = [fakeHw](const std::string& name) -> const AVCodec* {
                if (name == "h264_mediacodec") return fakeHw;
                return avcodec_find_encoder_by_name(name.c_str());
            };
            picker.probeUsable = [](const AVCodec*, AVPixelFormat, int, int, AVRational, AVRational) {
                return true;
            };
            Choice c = picker.pickVideo(true, "mp4", AV_PIX_FMT_YUV420P, 1280, 720, tb, fr, err);
            ++checks;
            if (!c.picked() || !c.hardware || c.name != "h264_mediacodec") {
                ++failures; std::cerr << "FAIL usable mediacodec is picked\n";
            }
        }
        // hw bitrate heuristic is bounded and monotonic
        {
            ++checks;
            const int64_t small = CodecPicker::hwBitrateFor(360, 640, fr);
            const int64_t large = CodecPicker::hwBitrateFor(3840, 2160, AVRational{60, 1});
            if (small < 1000000 || large > 40000000 || large <= small) {
                ++failures; std::cerr << "FAIL hw bitrate heuristic bounds\n";
            }
        }
        // REAL (unstubbed) picker on the host: mediacodec is absent, so a hw
        // request must land on software — the exact device-absence behavior.
        {
            CodecPicker picker;
            Choice c = picker.pickVideo(true, "mp4", AV_PIX_FMT_YUV420P, 1280, 720, tb, fr, err);
            ++checks;
            if (!c.picked() || c.hardware) {
                ++failures; std::cerr << "FAIL real host picker falls back to sw for hw request\n";
            }
        }
    }

    if (failures == 0) {
        std::cout << "golden_filters_test: ALL PASS (" << checks << " checks)\n";
        return 0;
    }
    std::cout << "golden_filters_test: " << failures << " FAILURES of " << checks << " checks\n";
    return 1;
}

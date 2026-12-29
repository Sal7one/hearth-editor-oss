#ifndef STT_OP_SPECS_H
#define STT_OP_SPECS_H

// THE op table: every engine op with typed options and, for filter-
// emitting ops, a builder function producing the exact filter fragments
// the engine emits today (goldens in tests/golden_filters_test.cpp).
// Option fields are json_options-compatible so ParseRequest can validate
// through common/json_options.h with specific error messages.

#include <map>
#include <optional>
#include <string>
#include <vector>

#include "../common/json_options.h"
#include "filter_graph_builder.h"

namespace stt::media {

struct OpSpec {
    enum class Kind { Filter, Flag };  // Flag ops drive mux/leg behavior, not filters
    enum class FieldType { Number, Text };

    struct Field {
        std::string name;
        FieldType type = FieldType::Number;
        double defaultValue = 0.0;
        std::string textDefault;
        bool bounded = false;
        double minValue = 0.0;
        double maxValue = 0.0;

        Field() = default;
        Field(std::string n, FieldType t, double d = 0.0)
            : name(std::move(n)), type(t), defaultValue(d) {}
        Field(std::string n, FieldType t, double d, bool b, double mn, double mx)
            : name(std::move(n)), type(t), defaultValue(d), bounded(b), minValue(mn), maxValue(mx) {}
        Field(std::string n, FieldType t, double d, const char* textDef)
            : name(std::move(n)), type(t), defaultValue(d), textDefault(textDef) {}
    };

    std::string name;
    Kind kind = Kind::Flag;
    std::vector<Field> fields;
    // Filter builders append fragments for this op; return an error string
    // on invalid combinations (same wording the engine uses today).
    std::string (*build)(const std::map<std::string, double>& nums,
                         const std::map<std::string, std::string>& texts,
                         bool hasVideo, bool hasAudio, FilterChainPair& out) = nullptr;
};

// Shared effect/filter constants (verbatim from media_engine.cpp).
inline const char* kGrayscaleFilter =
    "colorchannelmixer=.3:.4:.3:0:.3:.4:.3:0:.3:.4:.3";
inline const char* kSepiaFilter =
    "colorchannelmixer=.393:.769:.189:0:.349:.686:.168:0:.272:.534:.131";

namespace opbuilders {

inline std::string trim(const std::map<std::string, double>& n, const std::map<std::string, std::string>&,
                        bool hasVideo, bool hasAudio, FilterChainPair& out) {
    const double start = n.count("start") ? n.at("start") : 0.0;
    const bool hasEnd = n.count("end") && n.at("end") >= 0;
    const double end = hasEnd ? n.at("end") : -1.0;
    if (start < 0) return "trim: start must be >= 0";
    if (hasEnd && end <= start) return "trim: end must be > start";
    if (hasVideo) {
        std::string vf = "trim=start=" + fmtNum(start);
        if (hasEnd) vf += ":end=" + fmtNum(end);
        out.addVideo(vf + ",setpts=PTS-STARTPTS");
    }
    if (hasAudio) {
        std::string af = "atrim=start=" + fmtNum(start);
        if (hasEnd) af += ":end=" + fmtNum(end);
        out.addAudio(af + ",asetpts=PTS-STARTPTS");
    }
    return {};
}

inline std::string speed(const std::map<std::string, double>& n, const std::map<std::string, std::string>&,
                         bool hasVideo, bool hasAudio, FilterChainPair& out) {
    const double factor = n.count("factor") ? n.at("factor") : 1.0;
    if (factor <= 0) return "speed: factor must be > 0";
    if (hasVideo) out.addVideo("setpts=PTS/" + fmtNum(factor));
    if (hasAudio) out.addAudio(atempoChain(factor));
    return {};
}

inline std::string volume(const std::map<std::string, double>& n, const std::map<std::string, std::string>&,
                          bool, bool hasAudio, FilterChainPair& out) {
    if (hasAudio) out.addAudio("volume=" + fmtNum(n.count("factor") ? n.at("factor") : 1.0));
    return {};
}
// (engine validation: factor >= 0 — see media_engine.cpp volume branch)

inline std::string resize(const std::map<std::string, double>& n, const std::map<std::string, std::string>&,
                          bool hasVideo, bool, FilterChainPair& out) {
    if (!hasVideo) return {};
    const double wd = n.count("w") ? n.at("w") : -1.0;
    const double hd = n.count("h") ? n.at("h") : -1.0;
    if (wd < 0 && hd < 0) return "resize: w or h required";
    std::string scale;
    if (wd >= 0 && hd >= 0) {
        scale = fmtNum(toEven(static_cast<int>(wd))) + ":" + fmtNum(toEven(static_cast<int>(hd)));
    } else if (wd >= 0) {
        // -2 lets ffmpeg pick an even height preserving aspect.
        scale = fmtNum(toEven(static_cast<int>(wd))) + ":-2";
    } else {
        scale = "-2:" + fmtNum(toEven(static_cast<int>(hd)));
    }
    out.addVideo("scale=" + scale);
    return {};
}


inline std::string crop(const std::map<std::string, double>& n, const std::map<std::string, std::string>&,
                        bool hasVideo, bool, FilterChainPair& out) {
    if (!hasVideo) return {};
    const int x = static_cast<int>(n.count("x") ? n.at("x") : 0.0);
    const int y = static_cast<int>(n.count("y") ? n.at("y") : 0.0);
    const double wd = n.count("w") ? n.at("w") : -1.0;
    const double hd = n.count("h") ? n.at("h") : -1.0;
    if (wd < 0 || hd < 0) return "crop: w and h required";
    out.addVideo("crop=" + fmtNum(toEven(static_cast<int>(wd))) +
        ":" + fmtNum(toEven(static_cast<int>(hd))) +
        ":" + std::to_string(x) + ":" + std::to_string(y));
    return {};
}

inline std::string fps(const std::map<std::string, double>&, const std::map<std::string, std::string>& t,
                       bool hasVideo, bool, FilterChainPair& out) {
    if (!hasVideo) return {};
    const std::string v = t.count("v") ? t.at("v") : "";
    if (v.empty()) return "fps: v required";
    out.addVideo("fps=" + v);
    return {};
}

inline std::string rotate(const std::map<std::string, double>&, const std::map<std::string, std::string>& t,
                          bool hasVideo, bool, FilterChainPair& out) {
    if (!hasVideo) return {};
    const std::string degrees = t.count("degrees") ? t.at("degrees") : "90";
    std::string vf;
    if (degrees == "90") vf = "transpose=clock";
    else if (degrees == "180") vf = "transpose=clock,transpose=clock";
    else if (degrees == "270") vf = "transpose=cclock";
    else return "rotate: degrees must be 90|180|270";
    out.addVideo(vf);
    return {};
}

inline std::string flip(const std::map<std::string, double>&, const std::map<std::string, std::string>& t,
                        bool hasVideo, bool, FilterChainPair& out) {
    if (!hasVideo) return {};
    std::string axis = t.count("axis") ? t.at("axis") : "h";
    for (char& c : axis) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    std::string vf;
    if (axis == "h") vf = "hflip";
    else if (axis == "v") vf = "vflip";
    else return "flip: axis must be h|v";
    out.addVideo(vf);
    return {};
}

inline std::string reverse(const std::map<std::string, double>&, const std::map<std::string, std::string>&,
                           bool hasVideo, bool hasAudio, FilterChainPair& out) {
    if (hasVideo) out.addVideo("reverse");
    if (hasAudio) out.addAudio("areverse");
    return {};
}

inline std::string grayscale(const std::map<std::string, double>&, const std::map<std::string, std::string>&,
                             bool hasVideo, bool, FilterChainPair& out) {
    if (hasVideo) out.addVideo(kGrayscaleFilter);
    return {};
}

inline std::string pixelate(const std::map<std::string, double>& n, const std::map<std::string, std::string>&,
                            bool hasVideo, bool, FilterChainPair& out) {
    if (!hasVideo) return {};
    int blocks = static_cast<int>(n.count("blocks") ? n.at("blocks") : 10.0);
    if (blocks < 2) blocks = 10;
    const std::string b = std::to_string(blocks);
    out.addVideo("scale=iw/" + b + ":ih/" + b + ",scale=iw*" + b + ":ih*" + b + ":flags=neighbor");
    return {};
}

inline std::string effect(const std::map<std::string, double>&, const std::map<std::string, std::string>& t,
                          bool hasVideo, bool, FilterChainPair& out) {
    if (!hasVideo) return {};
    std::string name = t.count("name") ? t.at("name") : "";
    for (char& c : name) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    std::string vf;
    if (name == "blur") vf = "boxblur=5:1";
    else if (name == "bw" || name == "grayscale" || name == "blackwhite") vf = kGrayscaleFilter;
    else if (name == "sepia") vf = kSepiaFilter;
    else if (name == "vintage") vf = "curves=vintage";
    else return "effect: unknown name '" + name + "' (expected blur|bw|sepia|vintage)";
    out.addVideo(vf);
    return {};
}

inline std::string fade(const std::map<std::string, double>& n, const std::map<std::string, std::string>&,
                        bool hasVideo, bool hasAudio, FilterChainPair& out, double durationSec) {
    const double fin = n.count("in") ? n.at("in") : 0.0;
    const double fout = n.count("out") ? n.at("out") : 0.0;
    if (fin > 0 && hasVideo) out.addVideo("fade=t=in:st=0:d=" + fmtNum(fin));
    if (fout > 0 && hasVideo && durationSec >= 0) {
        const double st = std::max(0.0, durationSec - fout);
        out.addVideo("fade=t=out:st=" + fmtNum(st) + ":d=" + fmtNum(fout));
    }
    if (fin > 0 && hasAudio) out.addAudio("afade=t=in:st=0:d=" + fmtNum(fin));
    if (fout > 0 && hasAudio && durationSec >= 0) {
        const double st = std::max(0.0, durationSec - fout);
        out.addAudio("afade=t=out:st=" + fmtNum(st) + ":d=" + fmtNum(fout));
    }
    return {};
}

inline std::string normalizeAudio(const std::map<std::string, double>&, const std::map<std::string, std::string>&,
                                  bool, bool hasAudio, FilterChainPair& out) {
    if (hasAudio) out.addAudio("loudnorm=I=-16:TP=-1.5:LRA=11");
    return {};
}

inline std::string loudnorm(const std::map<std::string, double>& n, const std::map<std::string, std::string>&,
                            bool, bool hasAudio, FilterChainPair& out) {
    if (!hasAudio) return {};
    const double i = n.count("i") ? n.at("i") : -16.0;
    const double tp = n.count("tp") ? n.at("tp") : -1.5;
    const double lra = n.count("lra") ? n.at("lra") : 11.0;
    out.addAudio("loudnorm=I=" + fmtNum(i) + ":TP=" + fmtNum(tp) + ":LRA=" + fmtNum(lra));
    return {};
}

inline std::string muteSegment(const std::map<std::string, double>& n, const std::map<std::string, std::string>&,
                               bool, bool hasAudio, FilterChainPair& out) {
    const double start = n.count("start") ? n.at("start") : 0.0;
    const bool hasEnd = n.count("end") && n.at("end") >= 0;
    const double end = hasEnd ? n.at("end") : -1.0;
    if (start < 0) return "mute_segment: start must be >= 0";
    if (hasEnd && end <= start) return "mute_segment: end must be > start";
    if (hasAudio) {
        out.addAudio("volume=volume=0:enable='between(t," + fmtNum(start) + "," +
                     fmtNum(hasEnd ? end : start + 3600.0) + ")'");
    }
    return {};
}

inline std::string canvas(const std::map<std::string, double>& n, const std::map<std::string, std::string>& t,
                          bool hasVideo, bool, FilterChainPair& out) {
    if (!hasVideo) return {};
    const double wd = n.count("w") ? n.at("w") : -1.0;
    const double hd = n.count("h") ? n.at("h") : -1.0;
    if (wd < 0 || hd < 0) return "canvas: w and h required";
    if (!(wd > 0)) return "canvas: w must be > 0";
    if (!(hd > 0)) return "canvas: h must be > 0";
    const std::string color = t.count("color") ? t.at("color") : "black";
    // Letterbox/pillarbox: FIT INSIDE the WxH frame preserving aspect,
    // then pad the remainder centered with a solid color.
    const int w = toEven(static_cast<int>(wd));
    const int h = toEven(static_cast<int>(hd));
    out.addVideo("scale=w=" + fmtNum(w) + ":h=" + fmtNum(h) +
                 ":force_original_aspect_ratio=decrease,"
                 "pad=" + fmtNum(w) + ":" + fmtNum(h) +
                 ":(ow-iw)/2:(oh-ih)/2:color=" + color);
    return {};
}

inline std::string eq(const std::map<std::string, double>& n, const std::map<std::string, std::string>&,
                      bool hasVideo, bool, FilterChainPair& out) {
    if (!hasVideo) return {};
    const double b = std::clamp(n.count("brightness") ? n.at("brightness") : 0.0, -1.0, 1.0);
    const double c = std::clamp(1.0 + (n.count("contrast") ? n.at("contrast") : 0.0), 0.1, 4.0);
    const double s = std::clamp(1.0 + (n.count("saturation") ? n.at("saturation") : 0.0), 0.0, 4.0);
    out.addVideo("eq=brightness=" + fmtNum(b) + ":contrast=" + fmtNum(c) + ":saturation=" + fmtNum(s));
    return {};
}

inline std::string denoise(const std::map<std::string, double>&, const std::map<std::string, std::string>& t,
                           bool hasVideo, bool, FilterChainPair& out) {
    if (!hasVideo) return {};
    const std::string strength = t.count("strength") ? t.at("strength") : "light";
    std::string vf;
    if (strength == "light") vf = "hqdn3d=1.5:1.2";
    else if (strength == "medium") vf = "hqdn3d=3:2";
    else if (strength == "strong") vf = "hqdn3d=6:4:6:4.5";
    if (!vf.empty()) out.addVideo(vf);
    return {};
}

inline std::string deshake(const std::map<std::string, double>&, const std::map<std::string, std::string>& t,
                           bool hasVideo, bool, FilterChainPair& out) {
    if (!hasVideo) return {};
    const std::string strength = t.count("strength") ? t.at("strength") : "light";
    std::string vf;
    if (strength == "light") vf = "deshake=rx=16:ry=16";
    else if (strength == "strong") vf = "deshake=rx=32:ry=32";
    if (!vf.empty()) out.addVideo(vf);
    return {};
}

// Freeze-frame: hold the CURRENT frame for d seconds. TRUE mid-video freeze
// needs trim | tpad | concat (a multi-segment graph), which breaks the
// single-chain Filter convention shared by every builder here (concat/split
// are Flag ops with dedicated complex-graph machinery). So t is honestly
// "where the clip ENDS before the freeze tail": t < 0 (default) freezes the
// LAST frame at end-of-clip; t >= 0 trims to [0, t) first, then holds that
// frame. Video-only; audio neither trims nor extends.
inline std::string freeze(const std::map<std::string, double>& n, const std::map<std::string, std::string>&,
                          bool hasVideo, bool, FilterChainPair& out) {
    const double d = n.count("d") ? n.at("d") : -1.0;
    if (!(d > 0)) return "freeze: d must be > 0";
    if (!hasVideo) return {};
    const double t = n.count("t") ? n.at("t") : -1.0;
    if (t == 0) return "freeze: t must be > 0 or negative (= clip end)";
    if (t < 0) {
        out.addVideo("tpad=stop_mode=clone:stop_duration=" + fmtNum(d));
    } else {
        out.addVideo("trim=start=0:end=" + fmtNum(t) +
                     ",setpts=PTS-STARTPTS,tpad=stop_mode=clone:stop_duration=" + fmtNum(d));
    }
    return {};
}

inline std::string compressor(const std::map<std::string, double>& n, const std::map<std::string, std::string>&,
                              bool, bool hasAudio, FilterChainPair& out) {
    if (!hasAudio) return {};
    const double threshold = n.count("threshold") ? n.at("threshold") : 0.125;
    out.addAudio("acompressor=threshold=" + fmtNum(threshold));
    return {};
}

} // namespace opbuilders

/** The registry: all 34 ops, typed fields, builders where filters emit. */
inline const std::vector<OpSpec>& opSpecs() {
    using F = OpSpec::Field;
    using FT = OpSpec::FieldType;
    static const std::vector<OpSpec> specs = {
        {"trim", OpSpec::Kind::Filter, {{"start", FT::Number, 0.0}, {"end", FT::Number, -1.0}}, opbuilders::trim},
        {"speed", OpSpec::Kind::Filter, {{"factor", FT::Number, 1.0, true, 0.1, 10.0}}, opbuilders::speed},
        {"volume", OpSpec::Kind::Filter, {{"factor", FT::Number, 1.0, true, 0.0, 8.0}}, opbuilders::volume},
        {"resize", OpSpec::Kind::Filter, {{"w", FT::Number, -1.0}, {"h", FT::Number, -1.0}}, opbuilders::resize},
        {"crop", OpSpec::Kind::Filter, {{"x", FT::Number, 0.0}, {"y", FT::Number, 0.0}, {"w", FT::Number, -1.0}, {"h", FT::Number, -1.0}}, opbuilders::crop},
        {"fps", OpSpec::Kind::Filter, {{"v", FT::Text}}, opbuilders::fps},
        {"rotate", OpSpec::Kind::Filter, {{"degrees", FT::Text, 0.0, "90"}}, opbuilders::rotate},
        {"flip", OpSpec::Kind::Filter, {{"axis", FT::Text, 0.0, "h"}}, opbuilders::flip},
        {"reverse", OpSpec::Kind::Filter, {}, opbuilders::reverse},
        {"grayscale", OpSpec::Kind::Filter, {}, opbuilders::grayscale},
        {"pixelate", OpSpec::Kind::Filter, {{"blocks", FT::Number, 10.0, true, 2.0, 100.0}}, opbuilders::pixelate},
        {"effect", OpSpec::Kind::Filter, {{"name", FT::Text}}, opbuilders::effect},
        {"fade", OpSpec::Kind::Filter, {{"in", FT::Number, 0.0, true, 0.0, 30.0}, {"out", FT::Number, 0.0, true, 0.0, 30.0}}, nullptr},
        {"watermark", OpSpec::Kind::Flag, {{"text", FT::Text}}, nullptr},  // drawtext unavailable (no libfreetype)
        {"gif", OpSpec::Kind::Flag, {{"fps", FT::Number, 12.0}, {"width", FT::Number, 480.0}}, nullptr},
        {"thumbnail", OpSpec::Kind::Flag, {{"time", FT::Number, 0.0}}, nullptr},
        {"compress", OpSpec::Kind::Flag, {{"crf", FT::Number, 28.0, true, 18.0, 51.0}}, nullptr},
        {"convert", OpSpec::Kind::Flag, {{"format", FT::Text, 0.0, "mp4"}}, nullptr},
        {"replace_audio", OpSpec::Kind::Flag, {{"audio", FT::Text}, {"mode", FT::Text, 0.0, "cut"}}, nullptr},
        {"merge_audio", OpSpec::Kind::Flag, {{"audio", FT::Text}}, nullptr},
        {"extract_audio", OpSpec::Kind::Flag, {}, nullptr},
        {"normalize_audio", OpSpec::Kind::Filter, {}, opbuilders::normalizeAudio},
        {"loudnorm", OpSpec::Kind::Filter, {{"i", FT::Number, -16.0}, {"tp", FT::Number, -1.5}, {"lra", FT::Number, 11.0}}, opbuilders::loudnorm},
        {"strip_audio", OpSpec::Kind::Flag, {}, nullptr},
        {"concat", OpSpec::Kind::Flag, {{"files", FT::Text}, {"transition", FT::Text, 0.0, "none"}}, nullptr},
        {"split", OpSpec::Kind::Flag, {{"start", FT::Number, -1.0}, {"end", FT::Number, -1.0}}, nullptr},
        {"mute_segment", OpSpec::Kind::Filter, {{"start", FT::Number, 0.0}, {"end", FT::Number, -1.0}}, opbuilders::muteSegment},
        {"beep", OpSpec::Kind::Flag, {{"start", FT::Number, 0.0}, {"end", FT::Number, -1.0}, {"freq", FT::Number, 1000.0}, {"duration", FT::Number, 0.25}}, nullptr},
        {"canvas", OpSpec::Kind::Filter, {{"w", FT::Number, -1.0}, {"h", FT::Number, -1.0}, {"color", FT::Text, 0.0, "black"}}, opbuilders::canvas},
        {"eq", OpSpec::Kind::Filter, {{"brightness", FT::Number, 0.0, true, -1.0, 1.0}, {"contrast", FT::Number, 0.0, true, -0.9, 3.0}, {"saturation", FT::Number, 0.0, true, -1.0, 3.0}}, opbuilders::eq},
        {"denoise", OpSpec::Kind::Filter, {{"strength", FT::Text, 0.0, "light"}}, opbuilders::denoise},
        {"deshake", OpSpec::Kind::Filter, {{"strength", FT::Text, 0.0, "light"}}, opbuilders::deshake},
        {"compressor", OpSpec::Kind::Filter, {{"threshold", FT::Number, 0.125}}, opbuilders::compressor},
        {"freeze", OpSpec::Kind::Filter, {{"d", FT::Number, -1.0}, {"t", FT::Number, -1.0}}, opbuilders::freeze},
    };
    return specs;
}

inline const OpSpec* findOpSpec(const std::string& name) {
    for (const auto& spec : opSpecs()) {
        if (spec.name == name) return &spec;
    }
    return nullptr;
}

} // namespace stt::media

#endif // STT_OP_SPECS_H

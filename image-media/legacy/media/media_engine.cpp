// =============================================================================
// media_engine.cpp — Hearth native media editing engine ("mini-ffmpeg").
//
// Implements the ONE media contract (see media_engine.h): probeJson + runJson.
// A request is a list of ordered operations applied to local file paths
// (app cache dir, absolute paths, no URIs). Semantics mirror GoodBot's
// FfmpegMediaEditAdapter (homelab) but run in-process over the bundled
// libavformat/libavcodec/libavfilter/libswscale/libswresample libraries
// instead of shelling out to a ffmpeg binary.
//
// Design notes:
//  - Stateless, no globals: safe for concurrent calls from Kotlin coroutines
//    on Dispatchers.IO.
//  - No exceptions escape runJson/probeJson (JSON contract returns errors).
//  - Progress: input timestamps for trim/speed/reverse, processed-packet
//    counts otherwise, output timestamps for multi-input graphs; byte position
//    when stream-copying. Always clamped <= 1.0 and monotonic.
//  - "Smart stream copy" (same pattern as ffmpeg_pipeline): solo trim /
//    strip_audio / convert / split run as remux without re-encoding.
//  - Preview mode appends "scale=360:-2,fps=12" to the video chain and forces
//    ultrafast preset + CRF 30 so the pass is fast and cheap (see
//    applyPreview()). It is intended as a low-quality quick render, not a
//    deliverable encode.
// =============================================================================

#include "media_engine.h"
#include "progress_reporter.h"
#include "media_session.h"
#include "probe_util.h"
#include "codec_picker.h"
#include "op_specs.h"
#include "logging.h"

#include <algorithm>
#include <cctype>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <exception>
#include <fstream>
#include <functional>
#include <string>
#include <thread>
#include <set>
#include <vector>

#if defined(__has_include)
#if __has_include(<sys/stat.h>)
#include <sys/stat.h>
#define MEDIA_HAVE_STAT 1
#endif
#elif !defined(_WIN32)
#include <sys/stat.h>
#define MEDIA_HAVE_STAT 1
#endif

#if FFMPEG_AVAILABLE
extern "C" {
#include <libavcodec/avcodec.h>
#include <libavfilter/avfilter.h>
#include <libavfilter/buffersink.h>
#include <libavfilter/buffersrc.h>
#include <libavformat/avformat.h>
#include <libavutil/avutil.h>
#include <libavutil/channel_layout.h>
#include <libavutil/mathematics.h>
#include <libavutil/opt.h>
#include <libavutil/pixdesc.h>
#include <libavutil/samplefmt.h>
#include <libavutil/timestamp.h>
#include <libswresample/swresample.h>
#include <libswscale/swscale.h>
}
#endif

namespace hearth {
namespace media {

namespace {

static const char* kTag = "Media";

// =============================================================================
// Tiny JSON value model + parser (dependency-free, exception-free).
// We only own .cpp files in media/, so no external JSON library is used.
// =============================================================================
namespace json {

struct Value {
    enum class Type { kNull, kBool, kNumber, kString, kArray, kObject } type = Type::kNull;
    bool boolean = false;
    double number = 0.0;
    std::string string;
    std::vector<Value> array;
    std::vector<std::pair<std::string, Value>> object;

    bool isNull() const { return type == Type::kNull; }
    bool isObject() const { return type == Type::kObject; }
    bool isArray() const { return type == Type::kArray; }

    const Value* find(const std::string& key) const {
        if (type != Type::kObject) return nullptr;
        for (const auto& kv : object) {
            if (kv.first == key) return &kv.second;
        }
        return nullptr;
    }

    std::string getString(const std::string& key, const std::string& def = "") const {
        const Value* v = find(key);
        return (v && v->type == Type::kString) ? v->string : def;
    }

    double getNumber(const std::string& key, double def = 0.0) const {
        const Value* v = find(key);
        if (v && v->type == Type::kNumber) return v->number;
        if (v && v->type == Type::kString && !v->string.empty()) {
            char* end = nullptr;
            const double d = std::strtod(v->string.c_str(), &end);
            if (end && *end == '\0') return d;
        }
        return def;
    }

    bool getBool(const std::string& key, bool def = false) const {
        const Value* v = find(key);
        if (v && v->type == Type::kBool) return v->boolean;
        return def;
    }
};

class Parser {
public:
    static bool parse(const std::string& text, Value& out, std::string& err) {
        Parser p(text);
        p.skipWs();
        if (!p.parseValue(out)) {
            err = p.err_.empty() ? "invalid JSON" : p.err_;
            return false;
        }
        p.skipWs();
        if (p.pos_ != p.text_.size()) {
            err = "trailing data after JSON at offset " + std::to_string(p.pos_);
            return false;
        }
        return true;
    }

private:
    explicit Parser(const std::string& text) : text_(text) {}

    void fail(const std::string& msg) {
        if (err_.empty()) {
            err_ = msg + " at offset " + std::to_string(pos_);
        }
    }

    void skipWs() {
        while (pos_ < text_.size()) {
            const char c = text_[pos_];
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos_++;
            else break;
        }
    }

    bool parseValue(Value& out) {
        if (pos_ >= text_.size()) { fail("unexpected end of JSON"); return false; }
        const char c = text_[pos_];
        switch (c) {
            case '{': return parseObject(out);
            case '[': return parseArray(out);
            case '"': return parseString(out.string, &out);
            case 't': return parseLiteral("true", true, out);
            case 'f': return parseLiteral("false", false, out);
            case 'n': return parseLiteral("null", false, out) ? (out.type = Value::Type::kNull, true) : false;
            default:
                if (c == '-' || (c >= '0' && c <= '9')) return parseNumber(out);
                fail("unexpected character");
                return false;
        }
    }

    bool parseLiteral(const char* lit, bool val, Value& out) {
        const size_t len = std::strlen(lit);
        if (text_.compare(pos_, len, lit) != 0) { fail("invalid literal"); return false; }
        pos_ += len;
        out.type = Value::Type::kBool;
        out.boolean = val;
        return true;
    }

    bool parseNumber(Value& out) {
        const size_t start = pos_;
        if (pos_ < text_.size() && text_[pos_] == '-') pos_++;
        while (pos_ < text_.size() && (std::isdigit(static_cast<unsigned char>(text_[pos_])))) pos_++;
        if (pos_ < text_.size() && text_[pos_] == '.') {
            pos_++;
            while (pos_ < text_.size() && std::isdigit(static_cast<unsigned char>(text_[pos_]))) pos_++;
        }
        if (pos_ < text_.size() && (text_[pos_] == 'e' || text_[pos_] == 'E')) {
            pos_++;
            if (pos_ < text_.size() && (text_[pos_] == '+' || text_[pos_] == '-')) pos_++;
            while (pos_ < text_.size() && std::isdigit(static_cast<unsigned char>(text_[pos_]))) pos_++;
        }
        if (pos_ == start) { fail("invalid number"); return false; }
        const std::string token = text_.substr(start, pos_ - start);
        char* end = nullptr;
        out.number = std::strtod(token.c_str(), &end);
        out.type = Value::Type::kNumber;
        return true;
    }

    bool parseString(std::string& out, Value* into) {
        if (pos_ >= text_.size() || text_[pos_] != '"') { fail("expected string"); return false; }
        pos_++;
        std::string s;
        while (pos_ < text_.size()) {
            const char c = text_[pos_];
            if (c == '"') {
                pos_++;
                out = s;
                if (into) into->type = Value::Type::kString;
                return true;
            }
            if (static_cast<unsigned char>(c) < 0x20) { fail("control char in string"); return false; }
            if (c == '\\') {
                pos_++;
                if (pos_ >= text_.size()) { fail("bad escape"); return false; }
                const char e = text_[pos_++];
                switch (e) {
                    case '"': s += '"'; break;
                    case '\\': s += '\\'; break;
                    case '/': s += '/'; break;
                    case 'b': s += '\b'; break;
                    case 'f': s += '\f'; break;
                    case 'n': s += '\n'; break;
                    case 'r': s += '\r'; break;
                    case 't': s += '\t'; break;
                    case 'u': {
                        if (pos_ + 4 > text_.size()) { fail("bad unicode escape"); return false; }
                        const unsigned hi = hex4(text_.substr(pos_, 4));
                        if (hi == 0xFFFFu) { fail("bad unicode escape"); return false; }
                        pos_ += 4;
                        unsigned cp = hi;
                        if (hi >= 0xD800u && hi <= 0xDBFFu) {
                            if (pos_ + 6 <= text_.size() && text_.compare(pos_, 2, "\\u") == 0) {
                                const unsigned lo = hex4(text_.substr(pos_ + 2, 4));
                                if (lo >= 0xDC00u && lo <= 0xDFFFu) {
                                    cp = 0x10000u + ((hi - 0xD800u) << 10) + (lo - 0xDC00u);
                                    pos_ += 6;
                                }
                            }
                        }
                        appendUtf8(s, cp);
                        break;
                    }
                    default: fail("bad escape"); return false;
                }
            } else {
                s += c;
                pos_++;
            }
        }
        fail("unterminated string");
        return false;
    }

    static unsigned hex4(const std::string& s) {
        unsigned v = 0;
        for (char c : s) {
            v <<= 4;
            if (c >= '0' && c <= '9') v |= static_cast<unsigned>(c - '0');
            else if (c >= 'a' && c <= 'f') v |= static_cast<unsigned>(c - 'a' + 10);
            else if (c >= 'A' && c <= 'F') v |= static_cast<unsigned>(c - 'A' + 10);
            else return 0xFFFFu;
        }
        return v;
    }

    static void appendUtf8(std::string& s, unsigned cp) {
        if (cp < 0x80) {
            s += static_cast<char>(cp);
        } else if (cp < 0x800) {
            s += static_cast<char>(0xC0 | (cp >> 6));
            s += static_cast<char>(0x80 | (cp & 0x3F));
        } else if (cp < 0x10000) {
            s += static_cast<char>(0xE0 | (cp >> 12));
            s += static_cast<char>(0x80 | ((cp >> 6) & 0x3F));
            s += static_cast<char>(0x80 | (cp & 0x3F));
        } else {
            s += static_cast<char>(0xF0 | (cp >> 18));
            s += static_cast<char>(0x80 | ((cp >> 12) & 0x3F));
            s += static_cast<char>(0x80 | ((cp >> 6) & 0x3F));
            s += static_cast<char>(0x80 | (cp & 0x3F));
        }
    }

    bool parseArray(Value& out) {
        pos_++;  // '['
        out.type = Value::Type::kArray;
        skipWs();
        if (pos_ < text_.size() && text_[pos_] == ']') { pos_++; return true; }
        while (true) {
            Value v;
            if (!parseValue(v)) return false;
            out.array.push_back(std::move(v));
            skipWs();
            if (pos_ >= text_.size()) { fail("unterminated array"); return false; }
            const char c = text_[pos_++];
            if (c == ']') return true;
            if (c != ',') { fail("expected ',' or ']'"); return false; }
            skipWs();
        }
    }

    bool parseObject(Value& out) {
        pos_++;  // '{'
        out.type = Value::Type::kObject;
        skipWs();
        if (pos_ < text_.size() && text_[pos_] == '}') { pos_++; return true; }
        while (true) {
            skipWs();
            if (pos_ >= text_.size() || text_[pos_] != '"') { fail("expected key"); return false; }
            std::string key;
            if (!parseString(key, nullptr)) return false;
            skipWs();
            if (pos_ >= text_.size() || text_[pos_] != ':') { fail("expected ':'"); return false; }
            pos_++;
            skipWs();
            Value v;
            if (!parseValue(v)) return false;
            out.object.emplace_back(std::move(key), std::move(v));
            skipWs();
            if (pos_ >= text_.size()) { fail("unterminated object"); return false; }
            const char c = text_[pos_++];
            if (c == '}') return true;
            if (c != ',') { fail("expected ',' or '}'"); return false; }
        }
    }

    const std::string& text_;
    size_t pos_ = 0;
    std::string err_;
};

// Escape a string for embedding in JSON output.
std::string escape(const std::string& in) {
    std::string out;
    out.reserve(in.size() + 8);
    for (char c : in) {
        switch (c) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\b': out += "\\b"; break;
            case '\f': out += "\\f"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (static_cast<unsigned char>(c) < 0x20) {
                    char buf[8];
                    std::snprintf(buf, sizeof(buf), "\\u%04x", static_cast<unsigned>(static_cast<unsigned char>(c)));
                    out += buf;
                } else {
                    out += c;
                }
        }
    }
    return out;
}

}  // namespace json

// =============================================================================
// JSON builders (available in both FFmpeg and stub builds)
// =============================================================================

std::string buildErrorJson(const std::string& message) {
    return "{\"status\":\"ERROR\",\"message\":\"" + json::escape(message) + "\"}";
}

std::string buildDoneJson(const std::string& output) {
    return "{\"status\":\"DONE\",\"output\":\"" + json::escape(output) + "\"}";
}

// =============================================================================
// Shared helpers
// =============================================================================

#if FFMPEG_AVAILABLE

static std::string avErrStr(int ret) {
    char buf[AV_ERROR_MAX_STRING_SIZE] = {0};
    av_strerror(ret, buf, sizeof(buf));
    return std::string(buf);
}

static std::string lowerStr(std::string s) {
    std::transform(s.begin(), s.end(), s.begin(), [](unsigned char c) {
        return static_cast<char>(std::tolower(c));
    });
    return s;
}

static std::string extOf(const std::string& path) {
    const size_t dot = path.find_last_of('.');
    const size_t slash = path.find_last_of('/');
    if (dot == std::string::npos) return std::string();
    if (slash != std::string::npos && dot < slash) return std::string();
    return lowerStr(path.substr(dot + 1));
}

static std::string fmtNum(double v) {
    char buf[64];
    std::snprintf(buf, sizeof(buf), "%.6g", v);
    return std::string(buf);
}

// Set a buffersink/abuffersink format-list option portably. Option NAMES
// drifted across FFmpeg versions (7.1: pix_fmts/sample_fmts; 9:
// pixel_formats/sample_formats) and the av_opt_set_int_list macro was
// removed in 9, but the '|'-separated name-list form of av_opt_set() works
// everywhere — try both names. Failure is logged, not fatal: the filter
// chains pin their output format explicitly (format=/aformat= tails).
static void setSinkFormatList(AVFilterContext* sink, const char* optA,
                              const char* optB, const std::string& names) {
    int ret = av_opt_set(sink, optA, names.c_str(), AV_OPT_SEARCH_CHILDREN);
    if (ret < 0 && optB) ret = av_opt_set(sink, optB, names.c_str(), AV_OPT_SEARCH_CHILDREN);
    if (ret < 0) {
        const std::string why = avErrStr(ret);
        LOG_W(kTag, "sink format list %s (via %s) not applied: %s",
              names.c_str(), optA, why.c_str());
    }
}

static std::string fmtJsonNum(double v) {
    char buf[64];
    std::snprintf(buf, sizeof(buf), "%.17g", v);
    return std::string(buf);
}

// Byte-position progress (container-agnostic estimate), capped at 98% like
// ffmpeg_pipeline so read-ahead never reports completion early.
static float inputReadProgress(const AVFormatContext* fmt, int64_t total) {
    if (!fmt || !fmt->pb) return -1.0F;
    const int64_t position = avio_tell(fmt->pb);
    if (total <= 0 || position < 0) return -1.0F;
    const double fraction = static_cast<double>(position) / static_cast<double>(total);
    return static_cast<float>(std::min(fraction, 0.98));
}

// =============================================================================
// Progress file writer — rewrites {"progress":…,"status":"PROCESSING"} every
// ~200 ms, then a final DONE/ERROR line. Writes atomically (tmp + rename).
// =============================================================================
class ProgressWriter {
public:
    explicit ProgressWriter(std::string path) : path_(std::move(path)) {}

    void update(float progress) {
        // Session routing (runJsonV2): pipe lines replace the file entirely,
        // but the SAME 200 ms / minimum-delta / monotonic throttle applies —
        // the V2 path must never write one line per callback invocation (a
        // full pipe must stay impossible-by-rate, and non-blocking drops are
        // the backstop, not the plan). Cancelled sessions drop progress
        // (loops exit via the cooperative-cancel callback).
        stt::PipeProgress* sessionPipe = MediaSession::currentPipe();
        if (path_.empty() && sessionPipe == nullptr) return;
        const double p = std::clamp(static_cast<double>(progress), 0.0, 1.0);
        const auto now = std::chrono::steady_clock::now();
        const auto elapsed = std::chrono::duration_cast<std::chrono::milliseconds>(now - lastWrite_).count();
        const bool force = p >= 1.0 && (p > lastProgress_ + 1e-6);
        if (elapsed < 200 && !force) return;
        lastWrite_ = now;
        if (p < lastProgress_ - 1e-6) return;  // monotonic
        lastProgress_ = p;
        if (auto* sessionPipe = MediaSession::currentPipe()) {
            if (MediaSession::currentCancelled()) return;
            sessionPipe->report(static_cast<float>(p));
            return;
        }
        if (path_.empty() || finished_) return;
        writeAtomic("{\"progress\":" + fmtJsonNum(p) + ",\"status\":\"PROCESSING\"}");
    }

    void done(const std::string& output) {
        if (auto* sessionPipe = MediaSession::currentPipe()) {
            if (MediaSession::currentCancelled()) {
                sessionPipe->reportCancelled();
                return;
            }
            sessionPipe->reportDone(output);
            return;
        }
        if (path_.empty() || finished_) return;
        finished_ = true;
        writeAtomic("{\"status\":\"DONE\",\"output\":\"" + json::escape(output) + "\"}");
    }

    void error(const std::string& message) {
        if (auto* sessionPipe = MediaSession::currentPipe()) {
            if (MediaSession::currentCancelled()) {
                sessionPipe->reportCancelled();  // cancelled jobs are never FAILED
                return;
            }
            sessionPipe->reportFailed(message);
            return;
        }
        if (path_.empty()) return;
        if (finished_) return;  // DONE already reported; keep it authoritative
        finished_ = true;
        writeAtomic("{\"status\":\"ERROR\",\"message\":\"" + json::escape(message) + "\"}");
    }

private:
    void writeAtomic(const std::string& content) {
        const std::string tmp = path_ + ".tmp";
        std::ofstream out(tmp, std::ios::out | std::ios::trunc);
        if (!out.is_open()) return;
        out << content;
        out.flush();
        out.close();
        std::rename(tmp.c_str(), path_.c_str());
    }

    std::string path_;
    std::chrono::steady_clock::time_point lastWrite_{};
    double lastProgress_ = -1.0;
    bool finished_ = false;
};

using ProgressFn = std::function<bool(float)>;

// =============================================================================
// Lightweight stream probe (shared by probeJson and dispatch logic).
// =============================================================================
// StreamInfo + probeStreams moved to media/probe_util.h (Phase 6); the
// hearth::media declarations there resolve for every use below unchanged.


// Pre-flight validation of ONE file the request will read. Produces a
// per-file reason (missing / empty / unreadable container / no streams) so
// bad inputs fail with an actionable message BEFORE any filter graph is
// built — never as a late "filter graph config failed".
static bool validateInputFile(const std::string& path, std::string& reason) {
    reason.clear();
#if MEDIA_HAVE_STAT
    struct stat st {};
    if (::stat(path.c_str(), &st) != 0) {
        reason = errno == ENOENT ? "file does not exist"
            : (errno == EACCES ? "file is not readable (permission denied)"
                               : "cannot stat file");
        return false;
    }
    if (S_ISDIR(st.st_mode)) {
        reason = "path is a directory, not a media file";
        return false;
    }
    if (st.st_size == 0) {
        reason = "file is empty (0 bytes)";
        return false;
    }
#else
    FILE* probe = std::fopen(path.c_str(), "rb");
    if (!probe) { reason = "file does not exist or is not readable"; return false; }
    std::fclose(probe);
#endif
    const StreamInfo info = probeStreams(path);
    if (!info.ok) {
        reason = "unreadable container (no media data could be parsed)";
        return false;
    }
    if (!info.hasVideo && !info.hasAudio) {
        reason = "no audio or video streams found";
        return false;
    }
    return true;
}

// =============================================================================
// Request model
// =============================================================================

struct Op {
    std::string name;
    json::Value options;
};

struct Request {
    std::vector<std::string> inputs;
    std::vector<Op> ops;
    std::string output;
    std::string format;
    bool preview = false;
    std::string progressFile;
};

static bool parseRequest(const std::string& text, Request& out, std::string& err) {
    json::Value root;
    if (!json::Parser::parse(text, root, err)) return false;
    if (!root.isObject()) { err = "request must be a JSON object"; return false; }

    const json::Value* inputs = root.find("inputs");
    if (!inputs || !inputs->isArray() || inputs->array.empty()) {
        err = "request.inputs must be a non-empty array";
        return false;
    }
    for (const auto& v : inputs->array) {
        if (v.type != json::Value::Type::kString || v.string.empty()) {
            err = "request.inputs must contain non-empty strings";
            return false;
        }
        out.inputs.push_back(v.string);
    }

    out.output = root.getString("output");
    if (out.output.empty()) { err = "request.output must be a non-empty string"; return false; }

    const json::Value* ops = root.find("ops");
    if (ops) {
        if (!ops->isArray()) { err = "request.ops must be an array"; return false; }
        for (const auto& v : ops->array) {
            if (!v.isObject()) { err = "each op must be an object"; return false; }
            Op op;
            op.name = lowerStr(v.getString("op"));
            if (op.name.empty()) { err = "op name missing"; return false; }
            const json::Value* options = v.find("options");
            if (options && options->isObject()) op.options = *options;
            out.ops.push_back(std::move(op));
        }
    }

    out.format = lowerStr(root.getString("format"));
    out.preview = root.getBool("preview", false);
    out.progressFile = root.getString("progress_file");
    return true;
}

static const json::Value* opOptions(const Op& op) {
    return op.options.isObject() ? &op.options : nullptr;
}

static std::string optStr(const Op& op, const std::string& key, const std::string& def = "") {
    const json::Value* o = opOptions(op);
    return o ? o->getString(key, def) : def;
}

static double optNum(const Op& op, const std::string& key, double def = 0.0) {
    const json::Value* o = opOptions(op);
    return o ? o->getNumber(key, def) : def;
}

#endif  // FFMPEG_AVAILABLE

// =============================================================================
// Compile the ordered op list into per-stream filter chains + encoder settings.
// =============================================================================
#if FFMPEG_AVAILABLE

struct CompiledOps {
    std::string videoChain;   // comma-joined single-input video filters
    std::string audioChain;   // comma-joined single-input audio filters
    bool anyVideoFilter = false;
    bool anyAudioFilter = false;
    bool stripAudio = false;
    bool forceVideoEncode = false;
    bool forceAudioEncode = false;
    bool trimOp = false;
    bool speedOp = false;
    bool reverseOp = false;
    double trimStart = -1.0;
    double trimEnd = -1.0;
    double speedFactor = 1.0;
    double curDurSec = -1.0;  // running estimate of output duration (for fade-out st)
    double crf = -1.0;
    std::string preset;
    std::string containerFormat;  // set by convert{}
    bool containerSet = false;
    bool thumbnailOp = false;
    bool gifOp = false;
    bool splitOp = false;
    bool replaceAudioOp = false;
    bool mergeAudioOp = false;
    bool concatOp = false;
    bool extractAudioOp = false;
    double thumbTime = 0.0;
    double gifStart = 0.0;
    double gifDuration = 3.0;
    int gifFps = 10;
    int gifWidth = 480;
    std::string replaceAudioPath;
    std::string replaceAudioMode;   // "loop" | "cut"
    std::string mergeAudioPath;
    std::vector<std::string> concatFiles;
    std::string concatTransition;   // "" / "none" => plain concat
    double concatTransitionDur = 0.5;
    double splitStart = -1.0;
    double splitEnd = -1.0;
    // engine-v2 ops (docs/engine-v2-ops.md) — built from bundled filters only
    bool beepOp = false;          // censor beep (aevalsrc + amix)
    double beepStart = 0.0;
    double beepEnd = -1.0;        // optional range clamp
    double beepFreq = 1000.0;
    double beepDuration = 0.25;
};

static void appendFilter(std::string& chain, const std::string& piece) {
    if (!chain.empty()) chain += ",";
    chain += piece;
}

// atempo only supports 0.5–2.0; chain filters for wider ranges (same split
// strategy as GoodBot's FfmpegMediaEditAdapter).
static std::string atempoChain(double factor) {
    std::string out;
    double remaining = factor;
    while (remaining > 2.0 + 1e-9) {
        appendFilter(out, "atempo=2");
        remaining /= 2.0;
    }
    while (remaining < 0.5 - 1e-9) {
        appendFilter(out, "atempo=0.5");
        remaining /= 0.5;
    }
    if (remaining > 0) appendFilter(out, "atempo=" + fmtNum(remaining));
    return out;
}

// Round down to an even number (yuv420p requires even dimensions).
static int toEven(int v) { return v >= 0 ? (v / 2) * 2 : v; }

// GoodBot's Rec. 601 luma weights — true grayscale / black & white.
static const char* kGrayscaleFilter =
    "colorchannelmixer=.3:.4:.3:0:.3:.4:.3:0:.3:.4:.3";
static const char* kSepiaFilter =
    "colorchannelmixer=.393:.769:.189:0:.349:.686:.168:0:.272:.534:.131";

static bool compileOps(const Request& req, bool hasVideo, bool hasAudio,
                       double srcDurSec, CompiledOps& out, std::string& err) {
    out.curDurSec = srcDurSec;
    for (const Op& op : req.ops) {
        if (op.name == "trim") {
            const double start = optNum(op, "start", 0.0);
            const bool hasEnd = opOptions(op) && opOptions(op)->find("end");
            const double end = optNum(op, "end", -1.0);
            if (start < 0) { err = "trim: start must be >= 0"; return false; }
            out.trimOp = true;
            out.trimStart = start;
            out.trimEnd = hasEnd ? end : -1.0;
            if (hasEnd && end <= start) { err = "trim: end must be > start"; return false; }
            {
                stt::media::FilterChainPair frag;
                (void)stt::media::opbuilders::trim(hasEnd ? std::map<std::string,double>{{"start", start}, {"end", end}}
                                             : std::map<std::string,double>{{"start", start}},
                                {}, hasVideo, hasAudio, frag);
                if (!frag.video.empty()) appendFilter(out.videoChain, frag.video);
                if (!frag.audio.empty()) appendFilter(out.audioChain, frag.audio);
            }
            if (srcDurSec >= 0) {
                const double effEnd = (hasEnd && end < srcDurSec) ? end : srcDurSec;
                out.curDurSec = std::max(0.0, effEnd - start);
            } else {
                out.curDurSec = -1.0;
            }
        } else if (op.name == "speed") {
            const double factor = optNum(op, "factor", 1.0);
            if (!(factor > 0)) { err = "speed: factor must be > 0"; return false; }
            out.speedOp = true;
            out.speedFactor = factor;
            {
                stt::media::FilterChainPair frag;
                (void)stt::media::opbuilders::speed({{"factor", factor}}, {}, hasVideo, hasAudio, frag);
                if (!frag.video.empty()) appendFilter(out.videoChain, frag.video);
                if (!frag.audio.empty()) appendFilter(out.audioChain, frag.audio);
            }
            if (out.curDurSec >= 0) out.curDurSec /= factor;
        } else if (op.name == "volume") {
            const double factor = optNum(op, "factor", 1.0);
            if (!(factor >= 0)) { err = "volume: factor must be >= 0"; return false; }
            if (hasAudio) {
                stt::media::FilterChainPair frag;
                (void)stt::media::opbuilders::volume({{"factor", factor}}, {}, false, true, frag);
                if (!frag.audio.empty()) appendFilter(out.audioChain, frag.audio);
                out.anyAudioFilter = true;
            }
        } else if (op.name == "resize") {
            const double wd = optNum(op, "w", -1.0);
            const double hd = optNum(op, "h", -1.0);
            if (wd < 0 && hd < 0) { err = "resize: w or h required"; return false; }
            if (hasVideo) {
                stt::media::FilterChainPair frag;
                (void)stt::media::opbuilders::resize({{"w", wd}, {"h", hd}}, {}, true, false, frag);
                if (!frag.video.empty()) {
                    appendFilter(out.videoChain, frag.video);
                    out.anyVideoFilter = true;
                }
            }
        } else if (op.name == "crop") {
            const int x = static_cast<int>(optNum(op, "x", 0.0));
            const int y = static_cast<int>(optNum(op, "y", 0.0));
            const double wd = optNum(op, "w", -1.0);
            const double hd = optNum(op, "h", -1.0);
            if (wd < 0 || hd < 0) { err = "crop: w and h required"; return false; }
            if (hasVideo) {
                stt::media::FilterChainPair frag;
                (void)stt::media::opbuilders::crop({{"x", static_cast<double>(x)}, {"y", static_cast<double>(y)},
                                          {"w", wd}, {"h", hd}}, {}, true, false, frag);
                if (!frag.video.empty()) {
                    appendFilter(out.videoChain, frag.video);
                    out.anyVideoFilter = true;
                }
            }
        } else if (op.name == "fps") {
            const std::string v = optStr(op, "v");
            if (v.empty()) { err = "fps: v required"; return false; }
            if (hasVideo) {
                stt::media::FilterChainPair frag;
                (void)stt::media::opbuilders::fps({}, {{"v", v}}, true, false, frag);
                if (!frag.video.empty()) {
                    appendFilter(out.videoChain, frag.video);
                    out.anyVideoFilter = true;
                }
            }
        } else if (op.name == "rotate") {
            const std::string degrees = optStr(op, "degrees", "90");
            if (degrees != "90" && degrees != "180" && degrees != "270") {
                err = "rotate: degrees must be 90|180|270"; return false;
            }
            if (hasVideo) {
                stt::media::FilterChainPair frag;
                (void)stt::media::opbuilders::rotate({}, {{"degrees", degrees}}, true, false, frag);
                if (!frag.video.empty()) {
                    appendFilter(out.videoChain, frag.video);
                    out.anyVideoFilter = true;
                }
            }
        } else if (op.name == "flip") {
            const std::string axis = lowerStr(optStr(op, "axis", "h"));
            if (axis != "h" && axis != "v") { err = "flip: axis must be h|v"; return false; }
            if (hasVideo) {
                stt::media::FilterChainPair frag;
                (void)stt::media::opbuilders::flip({}, {{"axis", axis}}, true, false, frag);
                if (!frag.video.empty()) {
                    appendFilter(out.videoChain, frag.video);
                    out.anyVideoFilter = true;
                }
            }
        } else if (op.name == "reverse") {
            out.reverseOp = true;
            {
                stt::media::FilterChainPair frag;
                (void)stt::media::opbuilders::reverse({}, {}, hasVideo, hasAudio, frag);
                if (!frag.video.empty()) {
                    appendFilter(out.videoChain, frag.video);
                    out.anyVideoFilter = true;
                }
                if (!frag.audio.empty()) {
                    appendFilter(out.audioChain, frag.audio);
                    out.anyAudioFilter = true;
                }
            }
        } else if (op.name == "grayscale") {
            if (hasVideo) {
                stt::media::FilterChainPair frag;
                (void)stt::media::opbuilders::grayscale({}, {}, true, false, frag);
                if (!frag.video.empty()) {
                    appendFilter(out.videoChain, frag.video);
                    out.anyVideoFilter = true;
                }
            }
        } else if (op.name == "pixelate") {
            int blocks = static_cast<int>(optNum(op, "blocks", 10.0));
            if (blocks < 2) blocks = 10;
            if (hasVideo) {
                stt::media::FilterChainPair frag;
                (void)stt::media::opbuilders::pixelate({{"blocks", static_cast<double>(blocks)}}, {}, true, false, frag);
                if (!frag.video.empty()) {
                    appendFilter(out.videoChain, frag.video);
                    out.anyVideoFilter = true;
                }
            }
        } else if (op.name == "effect") {
            const std::string name = lowerStr(optStr(op, "name"));
            if (name != "blur" && name != "bw" && name != "grayscale" && name != "blackwhite" &&
                name != "sepia" && name != "vintage") {
                err = "effect: unknown name '" + name + "' (expected blur|bw|sepia|vintage)"; return false;
            }
            if (hasVideo) {
                stt::media::FilterChainPair frag;
                (void)stt::media::opbuilders::effect({}, {{"name", name}}, true, false, frag);
                if (!frag.video.empty()) {
                    appendFilter(out.videoChain, frag.video);
                    out.anyVideoFilter = true;
                }
            }
        } else if (op.name == "watermark") {
            // drawtext requires libfreetype, which is NOT part of the bundled
            // FFmpeg build (verified against libavfilter.so). Fail loudly
            // instead of silently dropping the op.
            err = "watermark: drawtext filter is not available in the bundled FFmpeg build "
                  "(no libfreetype) — this op is not supported by the native engine";
            return false;
        } else if (op.name == "fade") {
            const double fin = optNum(op, "in", 0.0);
            const double fout = optNum(op, "out", 0.0);
            const double dur = out.curDurSec;
            if (hasVideo) {
                if (fin > 0) appendFilter(out.videoChain, "fade=t=in:st=0:d=" + fmtNum(fin));
                if (fout > 0) {
                    if (dur >= 0) {
                        const double st = std::max(0.0, dur - fout);
                        appendFilter(out.videoChain, "fade=t=out:st=" + fmtNum(st) + ":d=" + fmtNum(fout));
                    } else {
                        LOG_W(kTag, "fade: unknown duration, skipping fade-out");
                    }
                }
                if (fin > 0 || fout > 0) out.anyVideoFilter = true;
            }
            if (hasAudio) {
                if (fin > 0) appendFilter(out.audioChain, "afade=t=in:st=0:d=" + fmtNum(fin));
                if (fout > 0 && dur >= 0) {
                    const double st = std::max(0.0, dur - fout);
                    appendFilter(out.audioChain, "afade=t=out:st=" + fmtNum(st) + ":d=" + fmtNum(fout));
                }
                if (fin > 0 || fout > 0) out.anyAudioFilter = true;
            }
        } else if (op.name == "gif") {
            out.gifOp = true;
            out.gifStart = optNum(op, "start", 0.0);
            out.gifDuration = optNum(op, "duration", 3.0);
            out.gifFps = static_cast<int>(optNum(op, "fps", 10.0));
            out.gifWidth = static_cast<int>(optNum(op, "width", 480.0));
            if (out.gifDuration <= 0) { err = "gif: duration must be > 0"; return false; }
            if (out.gifFps < 1) out.gifFps = 10;
            if (out.gifWidth < 16) out.gifWidth = 480;
        } else if (op.name == "thumbnail") {
            out.thumbnailOp = true;
            out.thumbTime = optNum(op, "time", 0.0);
            if (out.thumbTime < 0) { err = "thumbnail: time must be >= 0"; return false; }
        } else if (op.name == "compress") {
            out.crf = optNum(op, "crf", -1.0);
            out.preset = optStr(op, "preset");
            out.forceVideoEncode = true;
            out.forceAudioEncode = true;
        } else if (op.name == "convert") {
            out.containerFormat = lowerStr(optStr(op, "format"));
            if (out.containerFormat.empty()) { err = "convert: format required"; return false; }
            out.containerSet = true;
        } else if (op.name == "replace_audio") {
            out.replaceAudioOp = true;
            out.replaceAudioPath = optStr(op, "audio");
            out.replaceAudioMode = lowerStr(optStr(op, "mode", "cut"));
            if (out.replaceAudioPath.empty()) { err = "replace_audio: audio path required"; return false; }
            if (out.replaceAudioMode != "loop" && out.replaceAudioMode != "cut") {
                err = "replace_audio: mode must be loop|cut";
                return false;
            }
        } else if (op.name == "merge_audio") {
            out.mergeAudioOp = true;
            out.mergeAudioPath = optStr(op, "audio");
            if (out.mergeAudioPath.empty()) { err = "merge_audio: audio path required"; return false; }
        } else if (op.name == "extract_audio") {
            out.extractAudioOp = true;
        } else if (op.name == "normalize_audio") {
            if (hasAudio) {
                appendFilter(out.audioChain, "loudnorm=I=-16:TP=-1.5:LRA=11");
                out.anyAudioFilter = true;
            }
        } else if (op.name == "loudnorm") {
            // Single-pass loudnorm (EBU R128). Honest: ONE pass, not the
            // two-pass measured+linear form. Options are strings per the
            // frozen contract; defaults mirror normalize_audio's.
            const std::string i = optStr(op, "I", "-16");
            const std::string tp = optStr(op, "TP", "-1.5");
            const std::string lra = optStr(op, "LRA", "11");
            auto isNumeric = [](const std::string& s) {
                if (s.empty()) return false;
                char* end = nullptr;
                const double d = std::strtod(s.c_str(), &end);
                return end != nullptr && *end == '\0' && std::isfinite(d);
            };
            if (!isNumeric(i) || !isNumeric(tp) || !isNumeric(lra)) {
                err = "loudnorm: I, TP and LRA must be numeric strings";
                return false;
            }
            if (hasAudio) {
                appendFilter(out.audioChain, "loudnorm=I=" + i + ":TP=" + tp + ":LRA=" + lra);
                out.anyAudioFilter = true;
            }
        } else if (op.name == "strip_audio") {
            out.stripAudio = true;
        } else if (op.name == "concat") {
            out.concatOp = true;
            const json::Value* o = opOptions(op);
            const json::Value* files = o ? o->find("files") : nullptr;
            if (files && files->isArray()) {
                for (const auto& v : files->array) {
                    if (v.type == json::Value::Type::kString && !v.string.empty()) {
                        out.concatFiles.push_back(v.string);
                    }
                }
            }
            out.concatTransition = lowerStr(optStr(op, "transition", "none"));
            out.concatTransitionDur = optNum(op, "transition_duration", 0.5);
            if (out.concatTransitionDur < 0) out.concatTransitionDur = 0.5;
        } else if (op.name == "split") {
            out.splitOp = true;
            out.splitStart = optNum(op, "start", 0.0);
            out.splitEnd = optNum(op, "end", -1.0);
            if (out.splitStart < 0 || out.splitEnd <= out.splitStart) {
                err = "split: need 0 <= start < end";
                return false;
            }
        } else if (op.name == "mute_segment") {
            // docs/engine-v2-ops.md: silence the audio in [start,end) with a
            // volume envelope (timeline-gated volume, no structural change).
            const double start = optNum(op, "start", 0.0);
            const bool hasEnd = opOptions(op) && opOptions(op)->find("end");
            const double end = optNum(op, "end", -1.0);
            if (start < 0) { err = "mute_segment: start must be >= 0"; return false; }
            if (hasEnd && end <= start) { err = "mute_segment: end must be > start"; return false; }
            if (hasAudio) {
                std::string vf = "volume=volume=0:enable='between(t," +
                    fmtNum(start) + "," + fmtNum(hasEnd ? end : start + 3600.0) + ")'";
                appendFilter(out.audioChain, vf);
                out.anyAudioFilter = true;
            }
        } else if (op.name == "beep") {
            // Censor beep: mute nothing, ADD an audible sine over [start,
            // start+duration) via aevalsrc+adelay+amix (see buildBeepChain).
            out.beepOp = true;
            out.beepStart = optNum(op, "start", 0.0);
            out.beepEnd = optNum(op, "end", -1.0);
            out.beepFreq = optNum(op, "freq", 1000.0);
            out.beepDuration = optNum(op, "duration", 0.25);
            if (out.beepStart < 0) { err = "beep: start must be >= 0"; return false; }
            if (!(out.beepDuration > 0)) { err = "beep: duration must be > 0"; return false; }
            if (out.beepEnd > 0 && out.beepEnd <= out.beepStart) {
                err = "beep: end must be > start";
                return false;
            }
            if (out.beepFreq < 20.0 || out.beepFreq > 20000.0) {
                err = "beep: freq must be within 20..20000 Hz";
                return false;
            }
        } else if (op.name == "canvas") {
            // Letterbox/pillarbox onto an explicit WxH canvas: scale the
            // source to FIT INSIDE preserving aspect, pad the remainder
            // centered with a solid color. Video-only; hasAudio irrelevant.
            const double wd = optNum(op, "w", -1.0);
            const double hd = optNum(op, "h", -1.0);
            const std::string color = optStr(op, "color", "black");
            if (wd < 0 || hd < 0) { err = "canvas: w and h required"; return false; }
            if (!(wd > 0)) { err = "canvas: w must be > 0"; return false; }
            if (!(hd > 0)) { err = "canvas: h must be > 0"; return false; }
            if (hasVideo) {
                stt::media::FilterChainPair frag;
                (void)stt::media::opbuilders::canvas({{"w", wd}, {"h", hd}}, {{"color", color}}, true, false, frag);
                if (!frag.video.empty()) {
                    appendFilter(out.videoChain, frag.video);
                    out.anyVideoFilter = true;
                }
            }
        } else if (op.name == "freeze") {
            // Freeze-frame: hold the current frame for d seconds. TRUE
            // mid-video freeze needs trim|tpad|concat (multi-segment graph),
            // out of scope for single-chain ops — so t is honestly where the
            // clip ENDS before the freeze tail: t < 0 (default) holds the
            // last frame at end-of-clip; t >= 0 trims to [0, t) first.
            // Video-only; audio neither trims nor extends.
            const double d = optNum(op, "d", -1.0);
            const double t = optNum(op, "t", -1.0);
            if (!(d > 0)) { err = "freeze: d must be > 0"; return false; }
            if (t == 0) { err = "freeze: t must be > 0 or negative (= clip end)"; return false; }
            if (hasVideo) {
                stt::media::FilterChainPair frag;
                (void)stt::media::opbuilders::freeze({{"d", d}, {"t", t}}, {}, true, false, frag);
                if (!frag.video.empty()) {
                    appendFilter(out.videoChain, frag.video);
                    out.anyVideoFilter = true;
                }
                // The freeze tail extends the output by exactly d seconds
                // (after a t >= 0 cut shrinks the base to at most t).
                if (out.curDurSec >= 0) {
                    const double base = t > 0 ? std::min(t, out.curDurSec) : out.curDurSec;
                    out.curDurSec = base + d;
                }
            }
        } else if (op.name == "eq") {
            // eq= is a built-in filter; 0 = unchanged for every option, so
            // brightness maps 1:1 and contrast/saturation shift by +1.
            const double b = std::clamp(optNum(op, "brightness", 0.0), -1.0, 1.0);
            const double c = std::clamp(1.0 + optNum(op, "contrast", 0.0), 0.1, 4.0);
            const double s = std::clamp(1.0 + optNum(op, "saturation", 0.0), 0.0, 4.0);
            if (hasVideo) {
                appendFilter(out.videoChain, "eq=brightness=" + fmtNum(b) +
                    ":contrast=" + fmtNum(c) + ":saturation=" + fmtNum(s));
                out.anyVideoFilter = true;
            }
        } else if (op.name == "denoise") {
            // hqdn3d at three strength presets. nlmeans (the doc's "strong"
            // choice) is 1-2 orders of magnitude slower on mobile SoCs and
            // buys little at edit resolutions; strong uses hqdn3d's top end.
            const std::string strength = lowerStr(optStr(op, "strength", "medium"));
            std::string vf;
            if (strength == "light") vf = "hqdn3d=1.5:1.2";
            else if (strength == "medium") vf = "hqdn3d=3:2";
            else if (strength == "strong") vf = "hqdn3d=6:4:6:4.5";
            else { err = "denoise: strength must be light|medium|strong"; return false; }
            if (hasVideo) {
                appendFilter(out.videoChain, vf);
                out.anyVideoFilter = true;
            }
        } else if (op.name == "deshake") {
            const std::string strength = lowerStr(optStr(op, "strength", "light"));
            // NOTE: deshake's rx/ry must be multiples of 16 (0..64) or the
            // filter refuses to init with AVERROR_PATCHWELCOME.
            std::string vf;
            if (strength == "light") vf = "deshake=rx=16:ry=16";
            else if (strength == "strong") vf = "deshake=rx=32:ry=32";
            else { err = "deshake: strength must be light|strong"; return false; }
            if (hasVideo) {
                appendFilter(out.videoChain, vf);
                out.anyVideoFilter = true;
            }
        } else if (op.name == "compressor") {
            // acompressor (built-in); defaults mirror the filter's own.
            double threshold = optNum(op, "threshold", 0.125);
            double ratio = optNum(op, "ratio", 2.0);
            double attack = optNum(op, "attack", 20.0);
            double release = optNum(op, "release", 250.0);
            if (!(threshold > 0.0) || threshold > 1.0) {
                err = "compressor: threshold must be in (0,1] (linear, 0.125 ~= -18 dB)";
                return false;
            }
            if (ratio < 1.0 || ratio > 20.0) { err = "compressor: ratio must be in [1,20]"; return false; }
            if (attack < 0.01 || attack > 2000.0) { err = "compressor: attack must be in [0.01,2000] ms"; return false; }
            if (release < 1.0 || release > 9000.0) { err = "compressor: release must be in [1,9000] ms"; return false; }
            if (hasAudio) {
                appendFilter(out.audioChain, "acompressor=threshold=" + fmtNum(threshold) +
                    ":ratio=" + fmtNum(ratio) + ":attack=" + fmtNum(attack) +
                    ":release=" + fmtNum(release));
                out.anyAudioFilter = true;
            }
        } else {
            err = "unknown op: '" + op.name + "'";
            return false;
        }
    }
    // The beep op needs its own complex audio graph; on requests where a
    // competing op owns the graph (concat/xfade, amix, aloop, gif, split,
    // thumbnail) it would be silently dropped — refuse instead, honestly.
    if (out.beepOp && (out.gifOp || out.thumbnailOp || out.splitOp ||
                       out.replaceAudioOp || out.mergeAudioOp || out.concatOp)) {
        err = "beep cannot be combined with concat/split/gif/thumbnail/"
              "replace_audio/merge_audio in one request";
        return false;
    }
    return true;
}

// Append the preview low-quality fast pass to a video chain and tune the
// encoder for speed: scale=360:-2,fps=12 + ultrafast preset + CRF 30.
// (Preview is meant for quick renders, not deliverable quality.)
static void applyPreview(CompiledOps& o, bool hasVideo) {
    if (!hasVideo) return;
    if (o.videoChain.empty()) o.videoChain = "scale=360:-2,fps=12";
    else o.videoChain += ",scale=360:-2,fps=12";
    o.anyVideoFilter = true;
    o.forceVideoEncode = true;
    o.preset = "ultrafast";
    o.crf = 30.0;
}

// Complex audio chain for the censor beep: the input track (with any other
// audio ops applied) is kept, a sine is synthesized inside the graph by
// aevalsrc, delayed to the segment start, and summed with amix
// (normalize=0 => true sum, no ducking of the surrounding audio).
// duration=first keeps the input's length. withInput=false builds the
// beep-only variant used when the input has no audio track at all.
static std::string buildBeepChain(const CompiledOps& o, bool withInput) {
    const double freq = o.beepFreq;
    double dur = o.beepDuration;
    if (o.beepEnd > o.beepStart) dur = std::min(dur, o.beepEnd - o.beepStart);
    const long long delayMs = static_cast<long long>(std::llround(o.beepStart * 1000.0));
    const std::string delay = std::to_string(delayMs);
    const std::string norm =
        "aformat=sample_rates=48000:sample_fmts=fltp:channel_layouts=stereo";
    const std::string sine = "aevalsrc=0.25*sin(2*PI*" + fmtNum(freq) + "*t):s=48000:d=" +
        fmtNum(dur) + "," + norm + ",adelay=" + delay + "|" + delay;
    if (!withInput) {
        // No input audio: the beep itself becomes the output track.
        return sine + "[beep];[beep]anull";
    }
    std::string head = "[in0]";
    if (!o.audioChain.empty()) head += o.audioChain + ",";
    head += "asetpts=N/SR/TB," + norm;
    return head + "[b0];" + sine + "[b1];" +
        "[b0][b1]amix=inputs=2:duration=first:dropout_transition=0:normalize=0";
}

#endif  // FFMPEG_AVAILABLE

// =============================================================================
// probeJsonImpl — no output file, pure metadata.
// =============================================================================
std::string probeJsonImpl(const std::string& path) {
#if FFMPEG_AVAILABLE
    try {
        AVFormatContext* fmt = nullptr;
        int ret = avformat_open_input(&fmt, path.c_str(), nullptr, nullptr);
        if (ret < 0) {
            return "{\"ok\":false,\"error\":\"avformat_open_input failed: " +
                   json::escape(avErrStr(ret)) + "\"}";
        }
        std::string result;
        int width = 0, height = 0;
        bool hasVideo = false, hasAudio = false;
        std::string vCodec, aCodec;
        int64_t durationMs = 0;
        int64_t bitrate = 0;
        std::string formatName;

        if (avformat_find_stream_info(fmt, nullptr) < 0) {
            LOG_W(kTag, "probeJson: find_stream_info failed for %s", path.c_str());
        }
        if (fmt->duration > 0) durationMs = fmt->duration / 1000;  // AV_TIME_BASE µs
        bitrate = fmt->bit_rate;
        if (fmt->iformat && fmt->iformat->name) formatName = fmt->iformat->name;
        for (unsigned i = 0; i < fmt->nb_streams; i++) {
            const AVCodecParameters* par = fmt->streams[i]->codecpar;
            if (par->codec_type == AVMEDIA_TYPE_VIDEO && !hasVideo) {
                hasVideo = true;
                width = par->width;
                height = par->height;
                const AVCodec* c = avcodec_find_decoder(par->codec_id);
                vCodec = c ? c->name : "";
            } else if (par->codec_type == AVMEDIA_TYPE_AUDIO && !hasAudio) {
                hasAudio = true;
                const AVCodec* c = avcodec_find_decoder(par->codec_id);
                aCodec = c ? c->name : "";
            }
        }
        avformat_close_input(&fmt);

        int64_t sizeBytes = -1;
        FILE* f = std::fopen(path.c_str(), "rb");
        if (f) {
            if (std::fseek(f, 0, SEEK_END) == 0) {
                const long sz = std::ftell(f);
                if (sz >= 0) sizeBytes = static_cast<int64_t>(sz);
            }
            std::fclose(f);
        }

        result = "{\"ok\":true";
        result += ",\"duration_ms\":" + std::to_string(durationMs);
        result += ",\"width\":" + std::to_string(width);
        result += ",\"height\":" + std::to_string(height);
        result += std::string(",\"has_video\":") + (hasVideo ? "true" : "false");
        result += std::string(",\"has_audio\":") + (hasAudio ? "true" : "false");
        result += ",\"format\":\"" + json::escape(formatName) + "\"";
        result += ",\"video_codec\":\"" + json::escape(vCodec) + "\"";
        result += ",\"audio_codec\":\"" + json::escape(aCodec) + "\"";
        result += ",\"bitrate\":" + std::to_string(bitrate);
        result += ",\"size_bytes\":" + std::to_string(sizeBytes);
        result += "}";
        return result;
    } catch (const std::exception& e) {
        return "{\"ok\":false,\"error\":\"" + json::escape(e.what()) + "\"}";
    } catch (...) {
        return "{\"ok\":false,\"error\":\"unknown error\"}";
    }
#else
    (void)path;
    return "{\"ok\":false,\"error\":\"FFmpeg not available in this build\"}";
#endif
}

#if FFMPEG_AVAILABLE

// =============================================================================
// Remux (stream copy) engine — used for convert, strip_audio, solo trim and
// split. Same smart-copy philosophy as ffmpeg_pipeline's extractAudioSmart.
// =============================================================================
struct RemuxJob {
    std::string input;
    std::string output;
    std::string containerFormat;  // optional explicit container
    std::string inputFormat;      // optional explicit demuxer (e.g. "concat")
    bool stripAudio = false;
    double startSec = -1.0;  // window start (-1 = beginning)
    double endSec = -1.0;    // window end (-1 = open ended)
    const ProgressFn* progress = nullptr;
};

// The matroska muxer registers under the NAME "matroska"; "mkv" is only an
// extension. av_guess_format falls back to the filename, but requests where
// the format string and the output extension disagree returned EINVAL on the
// bundled NDK build ("alloc output failed: Invalid argument") — canonicalize
// before every avformat_alloc_output_context2 short-name use.
static std::string canonicalContainerName(const std::string& format) {
    if (format == "mkv") return "matroska";
    return format;
}

static bool runRemux(const RemuxJob& job, std::string& err) {
    AVFormatContext* inFmt = nullptr;
    AVFormatContext* outFmt = nullptr;
    AVPacket* pkt = nullptr;
    AVDictionary* muxOpts = nullptr;
    AVDictionary* inOpts = nullptr;
    bool success = false;
    int ret = 0;
    int64_t inputSize = -1;
    int64_t firstPtsAvtb = AV_NOPTS_VALUE;  // pts of first kept packet, AV_TIME_BASE
    bool haveWindow = job.startSec >= 0 || job.endSec >= 0;
    stt::ProgressReporter reporter(job.progress ? *job.progress : ProgressFn{});

    reporter.start();

    {
        const AVInputFormat* ifmt = job.inputFormat.empty()
            ? nullptr : av_find_input_format(job.inputFormat.c_str());
        if (!job.inputFormat.empty() && !ifmt) {
            err = "remux: unknown input format '" + job.inputFormat + "'";
            goto remux_cleanup;
        }
        if (!job.inputFormat.empty()) av_dict_set(&inOpts, "safe", "0", 0);
        ret = avformat_open_input(&inFmt, job.input.c_str(), ifmt, &inOpts);
        if (ret < 0) { err = "remux open input failed: " + avErrStr(ret); goto remux_cleanup; }
    }
    // Building the stream index gives exact seek positions for trimmed
    // windows (the mov demuxer otherwise estimates fractional dts). Skipped
    // for the concat demuxer: probing the outer context would attach the
    // h264_mp4toannexb bitstream filter and corrupt the stream copy.
    if (job.inputFormat != "concat") {
        ret = avformat_find_stream_info(inFmt, nullptr);
        if (ret < 0) { err = "remux find_stream_info failed: " + avErrStr(ret); goto remux_cleanup; }
    }
    if (inFmt->pb) inputSize = avio_size(inFmt->pb);

    ret = avformat_alloc_output_context2(&outFmt, nullptr,
        job.containerFormat.empty() ? nullptr : canonicalContainerName(job.containerFormat).c_str(),
        job.output.c_str());
    if (ret < 0 || !outFmt) {
        err = "remux alloc output failed: " + avErrStr(ret);
        goto remux_cleanup;
    }

    {
        std::vector<int> indexMap(inFmt->nb_streams, -1);
        bool videoPassedEnd = false;
        const std::string ext = job.containerFormat.empty()
            ? extOf(job.output) : job.containerFormat;
        for (unsigned i = 0; i < inFmt->nb_streams; i++) {
            AVStream* inStream = inFmt->streams[i];
            if (job.stripAudio && inStream->codecpar->codec_type == AVMEDIA_TYPE_AUDIO) continue;
            if (inStream->codecpar->codec_type != AVMEDIA_TYPE_VIDEO &&
                inStream->codecpar->codec_type != AVMEDIA_TYPE_AUDIO) {
                continue;
            }
            AVStream* outStream = avformat_new_stream(outFmt, nullptr);
            if (!outStream) { err = "remux new_stream failed"; goto remux_cleanup; }
            ret = avcodec_parameters_copy(outStream->codecpar, inStream->codecpar);
            if (ret < 0) { err = "remux params_copy failed: " + avErrStr(ret); goto remux_cleanup; }
            outStream->codecpar->codec_tag = 0;
            outStream->time_base = inStream->time_base;
            indexMap[i] = outStream->index;
        }

        // Seek for a trimmed window (keyframe-accurate, like -ss before -i).
        if (job.startSec > 0) {
            ret = av_seek_frame(inFmt, -1,
                static_cast<int64_t>(job.startSec * AV_TIME_BASE), AVSEEK_FLAG_BACKWARD);
            if (ret < 0) {
                err = "remux seek failed: " + avErrStr(ret);
                goto remux_cleanup;
            }
        }

        if (ext == "mp4" || ext == "mov" || ext == "m4v" || ext == "m4a" || ext == "3gp") {
            av_dict_set(&muxOpts, "movflags", "+faststart", 0);
            av_dict_set(&muxOpts, "avoid_negative_ts", "make_zero", 0);
        }

        if (!(outFmt->oformat->flags & AVFMT_NOFILE)) {
            ret = avio_open(&outFmt->pb, job.output.c_str(), AVIO_FLAG_WRITE);
            if (ret < 0) { err = "remux avio_open failed: " + avErrStr(ret); goto remux_cleanup; }
        }

        ret = avformat_write_header(outFmt, &muxOpts);
        if (ret < 0) { err = "remux write_header failed: " + avErrStr(ret); goto remux_cleanup; }

        pkt = av_packet_alloc();
        if (!pkt) { err = "remux packet_alloc failed"; goto remux_cleanup; }

        // The concat demuxer (and a few others) can emit briefly backward dts
        // at file junctions; apply a per-stream forward offset like the ffmpeg
        // CLI's timestamp-discontinuity correction so the muxer never sees
        // non-monotonic dts.
        std::vector<int64_t> lastDts(inFmt->nb_streams, AV_NOPTS_VALUE);
        std::vector<int64_t> dtsShift(inFmt->nb_streams, 0);
        bool sawFirstKeptVideo = false;

        while (av_read_frame(inFmt, pkt) >= 0) {
            const int inIdx = pkt->stream_index;
            if (inIdx < 0 || inIdx >= static_cast<int>(indexMap.size()) || indexMap[inIdx] < 0) {
                av_packet_unref(pkt);
                continue;
            }
            if (!reporter.poll(inputReadProgress(inFmt, inputSize))) {
                err = "remux cancelled";
                av_packet_unref(pkt);
                goto remux_cleanup;
            }
            AVStream* inStream = inFmt->streams[inIdx];
            const bool isVideo = inStream->codecpar->codec_type == AVMEDIA_TYPE_VIDEO;

            if (haveWindow) {
                int64_t ptsAvtb = AV_NOPTS_VALUE;
                if (pkt->pts != AV_NOPTS_VALUE) {
                    ptsAvtb = av_rescale_q(pkt->pts, inStream->time_base, AV_TIME_BASE_Q);
                } else if (pkt->dts != AV_NOPTS_VALUE) {
                    ptsAvtb = av_rescale_q(pkt->dts, inStream->time_base, AV_TIME_BASE_Q);
                }
                const double ptsSec = ptsAvtb == AV_NOPTS_VALUE
                    ? -1.0 : static_cast<double>(ptsAvtb) / AV_TIME_BASE;
                // Note: no `ptsSec >= 0` guard — negative pts (AAC priming)
                // are still before the window start and must be dropped,
                // otherwise a negative offset would shift the whole output.
                if (job.startSec >= 0 && ptsAvtb != AV_NOPTS_VALUE && ptsSec < job.startSec) {
                    av_packet_unref(pkt);
                    continue;
                }
                // The end cut uses dts for video: with B-frames, presentation
                // pts is non-monotonic in file (dts) order, so cutting on pts
                // would stop a few frames early. Audio dts == pts.
                const double refSec = isVideo && pkt->dts != AV_NOPTS_VALUE
                    ? static_cast<double>(pkt->dts) * av_q2d(inStream->time_base)
                    : ptsSec;
                if (job.endSec >= 0 && refSec >= job.endSec) {
                    if (isVideo) videoPassedEnd = true;
                    av_packet_unref(pkt);
                    if (videoPassedEnd) break;  // governing video stream finished the window
                    continue;
                }
                if (firstPtsAvtb == AV_NOPTS_VALUE && ptsAvtb != AV_NOPTS_VALUE) {
                    firstPtsAvtb = ptsAvtb;
                }
                // Stream copy of a window that does not start on a keyframe
                // would reference missing frames (the pre-start packets were
                // dropped). Abort early so the caller can fall back to a
                // frame-accurate re-encode.
                if (isVideo && job.startSec > 0 && !sawFirstKeptVideo) {
                    sawFirstKeptVideo = true;
                    if (!(pkt->flags & AV_PKT_FLAG_KEY)) {
                        err = "window start is not on a keyframe (stream copy needs a keyframe)";
                        av_packet_unref(pkt);
                        goto remux_cleanup;
                    }
                }
            }

            // Backward-dts correction (before the window offset below).
            {
                const int64_t corr = (pkt->dts != AV_NOPTS_VALUE &&
                                      lastDts[inIdx] != AV_NOPTS_VALUE &&
                                      pkt->dts + dtsShift[inIdx] < lastDts[inIdx])
                    ? lastDts[inIdx] - (pkt->dts + dtsShift[inIdx]) + 1 : 0;
                if (corr > 0) dtsShift[inIdx] += corr;
                if (pkt->dts != AV_NOPTS_VALUE) {
                    pkt->dts += dtsShift[inIdx];
                    lastDts[inIdx] = pkt->dts;
                }
                if (pkt->pts != AV_NOPTS_VALUE) pkt->pts += dtsShift[inIdx];
            }

            AVStream* outStream = outFmt->streams[indexMap[inIdx]];
            if (haveWindow && firstPtsAvtb != AV_NOPTS_VALUE) {
                // Shift the kept window so it starts at 0 (split/trim output).
                const int64_t offset = av_rescale_q(firstPtsAvtb, AV_TIME_BASE_Q, outStream->time_base);
                pkt->pts = pkt->pts == AV_NOPTS_VALUE ? AV_NOPTS_VALUE :
                    std::max<int64_t>(0, av_rescale_q(pkt->pts, inStream->time_base, outStream->time_base) - offset);
                pkt->dts = pkt->dts == AV_NOPTS_VALUE ? AV_NOPTS_VALUE :
                    std::max<int64_t>(0, av_rescale_q(pkt->dts, inStream->time_base, outStream->time_base) - offset);
            } else {
                av_packet_rescale_ts(pkt, inStream->time_base, outStream->time_base);
            }
            pkt->pos = -1;
            pkt->stream_index = indexMap[inIdx];
            ret = av_interleaved_write_frame(outFmt, pkt);
            av_packet_unref(pkt);
            if (ret < 0) {
                err = "remux write_frame failed: " + avErrStr(ret);
                goto remux_cleanup;
            }
        }

        ret = av_write_trailer(outFmt);
        if (ret < 0) { err = "remux write_trailer failed: " + avErrStr(ret); goto remux_cleanup; }
        if (!reporter.finish()) { err = "remux cancelled"; goto remux_cleanup; }
        success = true;
    }

remux_cleanup:
    if (inOpts) av_dict_free(&inOpts);
    if (muxOpts) av_dict_free(&muxOpts);
    if (pkt) av_packet_free(&pkt);
    if (outFmt) {
        if (!(outFmt->oformat->flags & AVFMT_NOFILE) && outFmt->pb) avio_closep(&outFmt->pb);
        avformat_free_context(outFmt);
    }
    if (inFmt) avformat_close_input(&inFmt);
    return success;
}

// =============================================================================
// Generic filter-graph transcode engine.
//
// Covers: single-input op chains, replace_audio, merge_audio, extract_audio,
// concat (transition / filter path) and any fallback re-encode. One graph,
// N input legs; each leg decodes video/audio (or stream-copies when a chain
// is empty and no re-encode is forced).
// =============================================================================

static const int kProgressInputPts = 0;   // trim/speed/reverse: input timestamps
static const int kProgressPackets = 1;    // processed packets vs estimate
static const int kProgressBytes = 2;      // input byte position
static const int kProgressOutputPts = 3;  // output frame timestamps (multi-input)

struct TranscodeLeg {
    std::string path;
    std::string videoChain;
    std::string audioChain;
    bool useVideo = false;          // decode & filter video
    bool useAudio = false;          // decode & filter audio
    bool videoPassthrough = false;  // stream-copy video packets (no filter)
    bool audioPassthrough = false;  // stream-copy audio packets
    bool loopAudio = false;         // replace_audio loop: aloop until video ends
    bool videoComplex = false;      // video fed to shared complex chain
    bool audioComplex = false;      // audio fed to shared complex chain

    // runtime state
    AVFormatContext* fmt = nullptr;
    AVStream* vSt = nullptr;
    AVStream* aSt = nullptr;
    int vIdx = -1;
    int aIdx = -1;
    AVCodecContext* vDec = nullptr;
    AVCodecContext* aDec = nullptr;
    AVFilterContext* vSrc = nullptr;
    AVFilterContext* aSrc = nullptr;
    AVFrame* vPending = nullptr;
    AVFrame* aPending = nullptr;
    bool vPendingPush = false;
    bool aPendingPush = false;
    bool fileEof = false;
    bool vFlushSent = false;   // decoder flush (send NULL) issued
    bool aFlushSent = false;
    bool vNullPushed = false;  // NULL pushed into filter source
    bool aNullPushed = false;
    int64_t aSamples = 0;      // audio pts fallback counter (in 1/sample_rate)
    int64_t loopPtsOffset = 0; // replace_audio loop: pts offset across rewinds
    int loopCount = 0;
    double feedCapSec = -1.0;  // replace_audio: stop audio past this time
    int64_t vPkts = 0;
    int64_t aPkts = 0;
    double lastVidPktSec = 0.0;  // last video packet pts (kProgressInputPts)
    int64_t inputSize = -1;
    int64_t audioSamplesTotal = 0;  // for aloop size (replace_audio loop)
};

struct TranscodeJob {
    std::vector<TranscodeLeg> legs;
    bool outVideo = false;
    bool outAudio = false;
    bool videoGoverns = false;  // replace_audio: output length = video length
    std::string complexVideo;   // labeled chain across legs (concat xfade)
    std::string complexAudio;   // labeled chain across legs (amix/acrossfade/concat)

    std::string outputPath;
    std::string containerFormat;
    std::string videoEncName;   // resolved at runtime with fallbacks
    std::string audioEncName;
    double crf = 23.0;
    std::string preset = "medium";
    int audioBitrate = 128000;
    AVSampleFormat audioSampleFmt = AV_SAMPLE_FMT_FLTP;
    int audioRateHint = 0;  // >0 = encoder accepts only this sample rate (opus)

    int progressMode = kProgressPackets;
    double progressBaseSec = 0.0;
    double progressSpanSec = -1.0;
    double totalDurSec = -1.0;
    double estVideoPackets = -1.0;
    double estAudioPackets = -1.0;
    int progressLeg = 0;
    const ProgressFn* progressFn = nullptr;

    // runtime
    AVFilterGraph* graph = nullptr;
    AVFilterContext* vSink = nullptr;
    AVFilterContext* aSink = nullptr;
    AVFormatContext* ofmt = nullptr;
    AVStream* vOutSt = nullptr;
    AVStream* aOutSt = nullptr;
    AVCodecContext* vEnc = nullptr;
    AVCodecContext* aEnc = nullptr;
    AVRational vSrcTb{0, 0};
    AVRational aSrcTb{0, 0};
    int vOutIdx = -1;
    int aOutIdx = -1;
};

static bool openInputLeg(TranscodeLeg& leg, std::string& err) {
    int ret = avformat_open_input(&leg.fmt, leg.path.c_str(), nullptr, nullptr);
    if (ret < 0) {
        err = "open input failed for " + leg.path + ": " + avErrStr(ret);
        return false;
    }
    ret = avformat_find_stream_info(leg.fmt, nullptr);
    if (ret < 0) {
        err = "find_stream_info failed for " + leg.path + ": " + avErrStr(ret);
        return false;
    }
    if (leg.fmt->pb) leg.inputSize = avio_size(leg.fmt->pb);
    for (unsigned i = 0; i < leg.fmt->nb_streams; i++) {
        AVStream* st = leg.fmt->streams[i];
        if (st->codecpar->codec_type == AVMEDIA_TYPE_VIDEO && leg.vIdx < 0) {
            leg.vIdx = static_cast<int>(i);
            leg.vSt = st;
        } else if (st->codecpar->codec_type == AVMEDIA_TYPE_AUDIO && leg.aIdx < 0) {
            leg.aIdx = static_cast<int>(i);
            leg.aSt = st;
        }
    }
    if (leg.useVideo && leg.vIdx < 0) {
        err = "no video stream in " + leg.path;
        return false;
    }
    if (leg.useAudio && leg.aIdx < 0) {
        err = "no audio stream in " + leg.path;
        return false;
    }
    if (leg.useVideo && !leg.videoPassthrough) {
        const AVCodec* dec = avcodec_find_decoder(leg.vSt->codecpar->codec_id);
        if (!dec) {
            err = "no decoder for video codec in " + leg.path;
            return false;
        }
        leg.vDec = avcodec_alloc_context3(dec);
        if (!leg.vDec) { err = "avcodec_alloc_context3 (video) failed"; return false; }
        ret = avcodec_parameters_to_context(leg.vDec, leg.vSt->codecpar);
        if (ret < 0) { err = "video parameters_to_context failed: " + avErrStr(ret); return false; }
        const unsigned hc = std::max(1u, std::min(8u, std::thread::hardware_concurrency()));
        leg.vDec->thread_count = static_cast<int>(hc);
        leg.vDec->thread_type = FF_THREAD_FRAME | FF_THREAD_SLICE;
        ret = avcodec_open2(leg.vDec, dec, nullptr);
        if (ret < 0) { err = "video avcodec_open2 failed: " + avErrStr(ret); return false; }
    }
    if (leg.useAudio && !leg.audioPassthrough) {
        const AVCodec* dec = avcodec_find_decoder(leg.aSt->codecpar->codec_id);
        if (!dec) {
            err = "no decoder for audio codec in " + leg.path;
            return false;
        }
        leg.aDec = avcodec_alloc_context3(dec);
        if (!leg.aDec) { err = "avcodec_alloc_context3 (audio) failed"; return false; }
        ret = avcodec_parameters_to_context(leg.aDec, leg.aSt->codecpar);
        if (ret < 0) { err = "audio parameters_to_context failed: " + avErrStr(ret); return false; }
        ret = avcodec_open2(leg.aDec, dec, nullptr);
        if (ret < 0) { err = "audio avcodec_open2 failed: " + avErrStr(ret); return false; }
        // Duration in samples, for aloop sizing (loop the whole file).
        const double dur = streamDurationSec(leg.fmt, leg.aSt);
        if (dur > 0) leg.audioSamplesTotal = static_cast<int64_t>(dur * leg.aDec->sample_rate);
    }
    return true;
}

static bool createVideoSource(AVFilterGraph* graph, TranscodeLeg& leg,
                              int index, std::string& err) {
    char name[32];
    std::snprintf(name, sizeof(name), "in%d", index);
    const AVCodecParameters* par = leg.vSt->codecpar;
    // Codecpar geometry is usually filled by find_stream_info, but a few
    // containers leave it at 0 until the first decoded frame; the opened
    // decoder's dimensions are the fallback (a 0x0 buffer source can never
    // configure).
    int w = par->width;
    int h = par->height;
    if (w <= 0 || h <= 0) {
        if (leg.vDec && leg.vDec->width > 0 && leg.vDec->height > 0) {
            w = leg.vDec->width;
            h = leg.vDec->height;
        }
    }
    if (w <= 0 || h <= 0) {
        err = "video stream has no usable dimensions in " + leg.path;
        return false;
    }
    AVRational sar = par->sample_aspect_ratio;
    if (sar.num <= 0 || sar.den <= 0) { sar.num = 1; sar.den = 1; }
    AVRational fr = av_guess_frame_rate(leg.fmt, leg.vSt, nullptr);
    if (fr.num <= 0 || fr.den <= 0) fr = leg.vSt->r_frame_rate;
    if (fr.num <= 0 || fr.den <= 0) { fr.num = 25; fr.den = 1; }
    char args[512];
    std::snprintf(args, sizeof(args),
        "video_size=%dx%d:pix_fmt=%d:time_base=%d/%d:pixel_aspect=%d/%d:frame_rate=%d/%d",
        w, h, par->format,
        leg.vSt->time_base.num, leg.vSt->time_base.den,
        sar.num, sar.den, fr.num, fr.den);
    int ret = avfilter_graph_create_filter(&leg.vSrc,
        avfilter_get_by_name("buffer"), name, args, nullptr, graph);
    if (ret < 0) { err = "buffer source failed: " + avErrStr(ret); return false; }
    return true;
}

static bool createAudioSource(AVFilterGraph* graph, TranscodeLeg& leg,
                              int index, std::string& err) {
    char name[32];
    std::snprintf(name, sizeof(name), "in%d", index);
    const AVCodecParameters* par = leg.aSt->codecpar;
    // Some containers never fill codecpar->format/sample_rate (they are
    // decoder-derived); a -1 format made av_get_sample_fmt_name() return
    // nullptr and the abuffer args unparseable ("graph config failed" on
    // device). The opened decoder is the authority; s16/48 kHz stereo are
    // the last-resort defaults.
    const int rate = par->sample_rate > 0 ? par->sample_rate
        : (leg.aDec && leg.aDec->sample_rate > 0 ? leg.aDec->sample_rate : 48000);
    const AVSampleFormat fmt = par->format >= 0 ? static_cast<AVSampleFormat>(par->format)
        : (leg.aDec && leg.aDec->sample_fmt != AV_SAMPLE_FMT_NONE
            ? leg.aDec->sample_fmt : AV_SAMPLE_FMT_S16);
    AVChannelLayout layout{};
    if (par->ch_layout.nb_channels > 0) {
        av_channel_layout_copy(&layout, &par->ch_layout);
    } else if (leg.aDec && leg.aDec->ch_layout.nb_channels > 0) {
        av_channel_layout_copy(&layout, &leg.aDec->ch_layout);
    } else {
        av_channel_layout_default(&layout, 2);
    }
    char layoutName[256] = {0};
    av_channel_layout_describe(&layout, layoutName, sizeof(layoutName));
    av_channel_layout_uninit(&layout);
    if (layoutName[0] == '\0') std::snprintf(layoutName, sizeof(layoutName), "stereo");
    const char* fmtName = av_get_sample_fmt_name(fmt);
    if (!fmtName) fmtName = "s16";
    char args[512];
    std::snprintf(args, sizeof(args),
        "time_base=1/%d:sample_rate=%d:sample_fmt=%s:channel_layout=%s",
        rate, rate, fmtName, layoutName);
    int ret = avfilter_graph_create_filter(&leg.aSrc,
        avfilter_get_by_name("abuffer"), name, args, nullptr, graph);
    if (ret < 0) { err = "abuffer source failed: " + avErrStr(ret); return false; }
    return true;
}

// Connect a single (unlabeled) filter chain between src and sink.
//
// avfilter_graph_parse2() does NOT link the chain's open pads — the correct
// API is avfilter_graph_parse_ptr(): the chain's open INPUTS are matched by
// label against the caller's "outputs" list (our sources), its open OUTPUTS
// against the caller's "inputs" list (our sinks). We label the chain
// explicitly ([in]…[out]) so the connection is unambiguous on every FFmpeg
// version.
static bool linkSimpleChain(AVFilterGraph* graph, AVFilterContext* src,
                            AVFilterContext* sink, const std::string& chain,
                            std::string& err) {
    if (chain.empty()) {
        if (avfilter_link(src, 0, sink, 0) < 0) { err = "filter link failed"; return false; }
        return true;
    }
    const std::string labeled = "[in]" + chain + "[out]";
    AVFilterInOut* inputs = avfilter_inout_alloc();   // sinks: chain outputs feed here
    AVFilterInOut* outputs = avfilter_inout_alloc();  // sources: feed chain inputs
    if (!inputs || !outputs) {
        err = "inout_alloc failed";
        avfilter_inout_free(&inputs);
        avfilter_inout_free(&outputs);
        return false;
    }
    inputs->name = av_strdup("out");
    inputs->filter_ctx = sink;
    inputs->pad_idx = 0;
    outputs->name = av_strdup("in");
    outputs->filter_ctx = src;
    outputs->pad_idx = 0;
    int ret = avfilter_graph_parse_ptr(graph, labeled.c_str(), &inputs, &outputs, nullptr);
    if (ret < 0) {
        err = "filter graph parse failed for '" + chain + "': " + avErrStr(ret);
        avfilter_inout_free(&inputs);
        avfilter_inout_free(&outputs);
        return false;
    }
    if (inputs || outputs) {
        err = "filter chain '" + chain + "' has unmatched pads";
        avfilter_inout_free(&inputs);
        avfilter_inout_free(&outputs);
        return false;
    }
    return true;
}

// Connect a labeled complex chain spanning sources (named in0..inN-1) to sink.
static bool linkComplexChain(AVFilterGraph* graph,
                             const std::vector<AVFilterContext*>& sources,
                             AVFilterContext* sink, const std::string& chain,
                             std::string& err) {
    AVFilterInOut* inputs = avfilter_inout_alloc();   // sink ("out")
    AVFilterInOut* outputs = nullptr;                 // sources ("in<i>")
    AVFilterInOut** tail = &outputs;
    if (!inputs) { err = "inout_alloc failed"; return false; }
    inputs->name = av_strdup("out");
    inputs->filter_ctx = sink;
    inputs->pad_idx = 0;
    for (size_t i = 0; i < sources.size(); i++) {
        *tail = avfilter_inout_alloc();
        if (!*tail) {
            err = "inout_alloc failed";
            avfilter_inout_free(&inputs);
            avfilter_inout_free(&outputs);
            return false;
        }
        char name[32];
        std::snprintf(name, sizeof(name), "in%zu", i);
        (*tail)->name = av_strdup(name);
        (*tail)->filter_ctx = sources[i];
        (*tail)->pad_idx = 0;
        (*tail)->next = nullptr;
        tail = &(*tail)->next;
    }
    const std::string labeled = chain + "[out]";
    int ret = avfilter_graph_parse_ptr(graph, labeled.c_str(), &inputs, &outputs, nullptr);
    if (ret < 0) {
        err = "complex filter graph parse failed: " + avErrStr(ret);
        avfilter_inout_free(&inputs);
        avfilter_inout_free(&outputs);
        return false;
    }
    if (inputs || outputs) {
        err = "complex filter graph has unmatched pads";
        avfilter_inout_free(&inputs);
        avfilter_inout_free(&outputs);
        return false;
    }
    return true;
}

// Build the whole filter graph: sources, sinks (only when a source exists for
// that media type), chains, then negotiation. Sink output formats are
// constrained here so the single avfilter_graph_config pass inserts any
// needed pix/sample format conversion.
static bool buildGraph(TranscodeJob& job, std::string& err) {
    job.graph = avfilter_graph_alloc();
    if (!job.graph) { err = "avfilter_graph_alloc failed"; return false; }

    std::vector<AVFilterContext*> vSources;
    std::vector<AVFilterContext*> aSources;
    for (size_t i = 0; i < job.legs.size(); i++) {
        TranscodeLeg& leg = job.legs[i];
        if (leg.useVideo && !leg.videoPassthrough) {
            if (!createVideoSource(job.graph, leg, static_cast<int>(i), err)) return false;
            vSources.push_back(leg.vSrc);
        }
        if (leg.useAudio && !leg.audioPassthrough) {
            if (!createAudioSource(job.graph, leg, static_cast<int>(i), err)) return false;
            aSources.push_back(leg.aSrc);
        }
    }

    if (job.outVideo && !vSources.empty()) {
        int ret = avfilter_graph_create_filter(&job.vSink,
            avfilter_get_by_name("buffersink"), "outv", nullptr, nullptr, job.graph);
        if (ret < 0) { err = "buffersink failed: " + avErrStr(ret); return false; }
        setSinkFormatList(job.vSink, "pix_fmts", "pixel_formats", "yuv420p");
    }
    if (job.outAudio && (!aSources.empty() || !job.complexAudio.empty())) {
        // NOTE: a sink is also created when the audio comes entirely from a
        // source filter inside a complex chain (e.g. the beep op's aevalsrc
        // on a video-only input), where no leg contributes an abuffer.
        int ret = avfilter_graph_create_filter(&job.aSink,
            avfilter_get_by_name("abuffersink"), "outa", nullptr, nullptr, job.graph);
        if (ret < 0) { err = "abuffersink failed: " + avErrStr(ret); return false; }
        const char* fmtName = av_get_sample_fmt_name(job.audioSampleFmt);
        setSinkFormatList(job.aSink, "sample_fmts", "sample_formats", fmtName ? fmtName : "fltp");
    }

    if (job.outVideo && job.vSink) {
        if (!job.complexVideo.empty()) {
            if (!linkComplexChain(job.graph, vSources, job.vSink, job.complexVideo, err)) return false;
        } else {
            int owner = -1;
            for (size_t i = 0; i < job.legs.size(); i++) {
                if (job.legs[i].vSrc) { owner = static_cast<int>(i); break; }
            }
            if (owner >= 0) {
                // Dimension sanity FIRST: yuv420p encoders (libx264 etc.)
                // reject odd width/height, and real-world clips do arrive
                // with odd geometry (cropped camera output, partial gifs).
                // Snap to even at the head of the chain, before any user
                // filter, so every downstream pad and the encoder see even
                // dimensions. Stream-copy paths never come through here.
                std::string chain = job.legs[owner].videoChain;
                const AVCodecParameters* vp =
                    job.legs[owner].vSt ? job.legs[owner].vSt->codecpar : nullptr;
                if (vp && vp->width > 0 && vp->height > 0 &&
                    ((vp->width % 2) != 0 || (vp->height % 2) != 0)) {
                    const std::string evener = "scale=trunc(iw/2)*2:trunc(ih/2)*2";
                    LOG_I(kTag, "odd input geometry %dx%d, scaling to even before filters",
                          vp->width, vp->height);
                    chain = chain.empty() ? evener : evener + "," + chain;
                }
                // Explicitly force yuv420p: filters like colorchannelmixer or
                // curves negotiate RGB output, which libx264/vp9 reject.
                chain = chain.empty() ? "format=yuv420p" : chain + ",format=yuv420p";
                if (!linkSimpleChain(job.graph, job.legs[owner].vSrc, job.vSink,
                                     chain, err)) {
                    return false;
                }
            }
        }
    }
    if (job.outAudio && job.aSink) {
        if (!job.complexAudio.empty()) {
            if (!linkComplexChain(job.graph, aSources, job.aSink, job.complexAudio, err)) return false;
        } else {
            // Find the leg owning the simple audio chain (single-input audio).
            int owner = -1;
            for (size_t i = 0; i < job.legs.size(); i++) {
                if (job.legs[i].aSrc && !job.legs[i].audioComplex) {
                    owner = static_cast<int>(i);
                    break;
                }
            }
            if (owner < 0) { err = "no audio source for output"; return false; }
            // Force the encoder's sample format and a supported rate: loudnorm
            // outputs dbl @192 kHz, which fixed-point encoders (aac etc.)
            // reject; aformat negotiates the conversion via auto-inserted
            // aresample (input rate is kept when listed first). aformat list
            // values use '|' as separator.
            //
            // Channel layouts are pinned the same way: the input layout is
            // listed first so mono stays mono and 5.1 stays 5.1, with stereo
            // as the fallback for anything the container/encoder rejects
            // (identical policy to the complex amix/acrossfade paths, which
            // always normalize to stereo).
            std::string chain = job.legs[owner].audioChain;
            const int inRate = job.legs[owner].aSt && job.legs[owner].aSt->codecpar->sample_rate > 0
                ? job.legs[owner].aSt->codecpar->sample_rate : 48000;
            const char* fmtName = av_get_sample_fmt_name(job.audioSampleFmt);
            std::string rates;
            if (job.audioRateHint > 0) {
                // Rate-constrained encoder (e.g. libopus accepts only 48 kHz).
                rates = std::to_string(job.audioRateHint);
            } else {
                rates = std::to_string(inRate);
                if (inRate != 44100) rates += "|44100";
                if (inRate != 48000) rates += "|48000";
            }
            std::string layouts = "stereo";
            if (job.legs[owner].aSt) {
                const AVChannelLayout* lay = &job.legs[owner].aSt->codecpar->ch_layout;
                char lname[64] = {0};
                AVChannelLayout roundtrip{};
                if (lay->nb_channels > 0 &&
                    av_channel_layout_describe(lay, lname, sizeof(lname)) == 0 &&
                    lname[0] != '\0' &&
                    av_channel_layout_from_string(&roundtrip, lname) == 0 &&
                    roundtrip.nb_channels == lay->nb_channels) {
                    // Describe/parse round-trips: the name is reusable in a
                    // filtergraph, so keep it (with stereo as fallback).
                    layouts = std::string(lname) + "|stereo";
                }
                if (roundtrip.nb_channels > 0) av_channel_layout_uninit(&roundtrip);
            }
            const std::string tail = std::string("aformat=sample_fmts=") + (fmtName ? fmtName : "fltp") +
                ":sample_rates=" + rates +
                ":channel_layouts=" + layouts;
            chain = chain.empty() ? tail : chain + "," + tail;
            if (!linkSimpleChain(job.graph, job.legs[owner].aSrc, job.aSink,
                                 chain, err)) {
                return false;
            }
        }
    }

    if (avfilter_graph_config(job.graph, nullptr) < 0) {
        // Name the offending filter/pads: dump the graph into the error so
        // device failures are actionable instead of a one-line mystery.
        const std::string dumpPath = job.outputPath + ".graph.log";
        avfilter_graph_dump(job.graph, dumpPath.c_str());
        std::ifstream d(dumpPath);
        std::string dump((std::istreambuf_iterator<char>(d)), std::istreambuf_iterator<char>());
        err = "filter graph config failed:\n" + dump.substr(0, 2000);
        return false;
    }
    return true;
}

// Pick video encoder for a container extension; returns name or empty on error.
static std::string pickVideoEncoder(const std::string& ext, std::string& err) {
    if (ext == "webm") {
        if (avcodec_find_encoder_by_name("libvpx-vp9")) return "libvpx-vp9";
        err = "no VP9 encoder available for webm output";
        return "";
    }
    if (avcodec_find_encoder_by_name("libx264")) return "libx264";
    if (avcodec_find_encoder_by_name("mpeg4")) return "mpeg4";
    err = "no H.264 (libx264) encoder available in bundled FFmpeg";
    return "";
}

static std::string pickAudioEncoder(const std::string& ext, AVSampleFormat* fmt,
                                    int* bitrate, int* rate, std::string& err) {
    *bitrate = 128000;
    *rate = 0;  // 0 = any rate the aformat tail negotiates
    if (ext == "webm" || ext == "ogg") {
        if (avcodec_find_encoder_by_name("libopus")) {
            *fmt = AV_SAMPLE_FMT_FLT;
            *bitrate = 128000;
            *rate = 48000;  // libopus rejects everything but 48 kHz
            return "libopus";
        }
        err = "no Opus encoder available";
        return "";
    }
    if (ext == "mp3") {
        if (avcodec_find_encoder_by_name("libmp3lame")) {
            *fmt = AV_SAMPLE_FMT_FLTP;
            *bitrate = 192000;
            return "libmp3lame";
        }
        err = "no MP3 (libmp3lame) encoder available";
        return "";
    }
    if (ext == "wav") {
        *fmt = AV_SAMPLE_FMT_S16;
        *bitrate = 0;
        return "pcm_s16le";
    }
    if (ext == "flac") {
        *fmt = AV_SAMPLE_FMT_S16;
        *bitrate = 0;
        return "flac";
    }
    if (ext == "opus") {
        if (avcodec_find_encoder_by_name("libopus")) {
            *fmt = AV_SAMPLE_FMT_FLT;
            *bitrate = 128000;
            *rate = 48000;  // libopus rejects everything but 48 kHz
            return "libopus";
        }
        err = "no Opus encoder available";
        return "";
    }
    // mp4/m4a/mov/mkv and friends: native AAC first, with fallbacks.
    if (avcodec_find_encoder_by_name("aac")) {
        *fmt = AV_SAMPLE_FMT_FLTP;
        *bitrate = 128000;
        return "aac";
    }
    if (avcodec_find_encoder_by_name("aac_fixed")) {
        *fmt = AV_SAMPLE_FMT_FLTP;
        *bitrate = 128000;
        return "aac_fixed";
    }
    if (avcodec_find_encoder_by_name("libmp3lame")) {
        *fmt = AV_SAMPLE_FMT_FLTP;
        *bitrate = 192000;
        LOG_W(kTag, "no AAC encoder; using MP3 for audio in %s container", ext.c_str());
        return "libmp3lame";
    }
    err = "no AAC/MP3 audio encoder available";
    return "";
}

static bool setupVideoEncoder(TranscodeJob& job, std::string& err) {
    AVFilterLink* link = job.vSink->inputs[0];
    const AVCodec* enc = nullptr;
    bool hwEncoder = false;
    // V2 hardware path (Phase 4): only when the session asked for it AND the
    // resolved software choice was libx264 (excludes webm/vp9 and the mpeg4
    // emergency fallback). The picker verifies mediacodec usability against
    // THIS pipeline's sink format; any failure falls back to the exact
    // legacy software path below. Legacy calls (no session) never enter.
    if (MediaSession::currentHwEncode() && job.videoEncName == "libx264") {
        CodecPicker picker;
        AVRational tbProbe = av_buffersink_get_time_base(job.vSink);
        AVRational frProbe = av_buffersink_get_frame_rate(job.vSink);
        EncoderChoice choice = picker.pickVideo(
            /*wantHw=*/true, "mp4",
            static_cast<AVPixelFormat>(link->format), link->w, link->h,
            tbProbe, frProbe, err);
        if (choice.picked() && choice.hardware) {
            enc = choice.codec;
            hwEncoder = true;
        }
        err.clear();  // the software fallback below owns error wording
    }
    if (!enc) enc = avcodec_find_encoder_by_name(job.videoEncName.c_str());
    if (!enc) { err = "video encoder '" + job.videoEncName + "' not found"; return false; }
    job.vEnc = avcodec_alloc_context3(enc);
    if (!job.vEnc) { err = "avcodec_alloc_context3 (video enc) failed"; return false; }
    job.vEnc->width = link->w;
    job.vEnc->height = link->h;
    job.vEnc->sample_aspect_ratio = {1, 1};
    job.vEnc->pix_fmt = static_cast<AVPixelFormat>(link->format);
    AVRational fr = av_buffersink_get_frame_rate(job.vSink);
    if (fr.num <= 0 || fr.den <= 0) { fr.num = 25; fr.den = 1; }
    // Use the negotiated sink time base for the encoder (like the ffmpeg
    // CLI). Deriving 1/fps would round pts after speed/fps ops into
    // non-monotonic collisions.
    AVRational tb = av_buffersink_get_time_base(job.vSink);
    if (tb.num <= 0 || tb.den <= 0) { tb.num = 1; tb.den = 90000; }
    job.vEnc->time_base = tb;
    job.vEnc->framerate = fr;
    if (hwEncoder) {
        // MediaCodec has no CRF/preset: bitrate from the conservative w*h*fps
        // heuristic in codec_picker.h (tunable after on-device measurement).
        job.vEnc->bit_rate = CodecPicker::hwBitrateFor(link->w, link->h, fr);
    } else if (job.videoEncName == "libx264") {
        av_opt_set(job.vEnc->priv_data, "preset", job.preset.c_str(), 0);
        av_opt_set(job.vEnc->priv_data, "crf", fmtNum(job.crf).c_str(), 0);
    } else if (job.videoEncName == "libvpx-vp9") {
        av_opt_set(job.vEnc->priv_data, "crf", fmtNum(job.crf <= 0 ? 31.0 : job.crf).c_str(), 0);
        av_opt_set(job.vEnc->priv_data, "row-mt", "1", 0);
    }
    const unsigned hc = std::max(1u, std::min(8u, std::thread::hardware_concurrency()));
    job.vEnc->thread_count = static_cast<int>(hc);
    int ret = avcodec_open2(job.vEnc, enc, nullptr);
    if (ret < 0) { err = "video encoder open failed: " + avErrStr(ret); return false; }

    job.vOutSt = avformat_new_stream(job.ofmt, nullptr);
    if (!job.vOutSt) { err = "new video stream failed"; return false; }
    ret = avcodec_parameters_from_context(job.vOutSt->codecpar, job.vEnc);
    if (ret < 0) { err = "video params_from_context failed: " + avErrStr(ret); return false; }
    job.vOutSt->time_base = job.vEnc->time_base;
    job.vOutIdx = job.vOutSt->index;
    job.vSrcTb = av_buffersink_get_time_base(job.vSink);
    return true;
}

static bool setupAudioEncoder(TranscodeJob& job, std::string& err) {
    AVFilterLink* link = job.aSink->inputs[0];
    const AVCodec* enc = avcodec_find_encoder_by_name(job.audioEncName.c_str());
    if (!enc) { err = "audio encoder '" + job.audioEncName + "' not found"; return false; }
    job.aEnc = avcodec_alloc_context3(enc);
    if (!job.aEnc) { err = "avcodec_alloc_context3 (audio enc) failed"; return false; }
    job.aEnc->sample_rate = link->sample_rate;
    job.aEnc->sample_fmt = static_cast<AVSampleFormat>(link->format);
    if (av_channel_layout_copy(&job.aEnc->ch_layout, &link->ch_layout) < 0) {
        av_channel_layout_default(&job.aEnc->ch_layout, 2);
    }
    job.aEnc->bit_rate = job.audioBitrate;
    job.aEnc->time_base = AVRational{1, job.aEnc->sample_rate};
    int ret = avcodec_open2(job.aEnc, enc, nullptr);
    if (ret < 0) { err = "audio encoder open failed: " + avErrStr(ret); return false; }

    job.aOutSt = avformat_new_stream(job.ofmt, nullptr);
    if (!job.aOutSt) { err = "new audio stream failed"; return false; }
    ret = avcodec_parameters_from_context(job.aOutSt->codecpar, job.aEnc);
    if (ret < 0) { err = "audio params_from_context failed: " + avErrStr(ret); return false; }
    job.aOutSt->time_base = job.aEnc->time_base;
    job.aOutIdx = job.aOutSt->index;
    job.aSrcTb = av_buffersink_get_time_base(job.aSink);
    return true;
}

// Encode one frame (or flush with nullptr) and mux the produced packets.
static int encodeAndWrite(AVCodecContext* enc, AVFormatContext* ofmt, AVStream* ost,
                          AVFrame* frame, AVRational srcTb) {
    if (frame) {
        if (frame->pts != AV_NOPTS_VALUE) {
            frame->pts = av_rescale_q_rnd(frame->pts, srcTb, enc->time_base,
                static_cast<AVRounding>(AV_ROUND_NEAR_INF | AV_ROUND_PASS_MINMAX));
        }
    }
    int ret = avcodec_send_frame(enc, frame);
    if (ret < 0) return ret;
    while (true) {
        AVPacket* pkt = av_packet_alloc();
        if (!pkt) return AVERROR(ENOMEM);
        ret = avcodec_receive_packet(enc, pkt);
        if (ret == AVERROR(EAGAIN) || ret == AVERROR_EOF) {
            av_packet_free(&pkt);
            return 0;
        }
        if (ret < 0) {
            av_packet_free(&pkt);
            return ret;
        }
        av_packet_rescale_ts(pkt, enc->time_base, ost->time_base);
        pkt->stream_index = ost->index;
        const int wr = av_interleaved_write_frame(ofmt, pkt);
        av_packet_free(&pkt);
        if (wr < 0) return wr;
    }
}

// Push a decoded frame into a filter source. Returns 0 ok, 1 busy (EAGAIN),
// -2 = the filter graph side has finished (stop feeding this stream),
// <0 other hard error.
static int pushFrame(AVFilterContext* src, AVFrame* frame) {
    const int ret = av_buffersrc_add_frame_flags(src, frame, AV_BUFFERSRC_FLAG_KEEP_REF);
    if (ret >= 0) return 0;
    if (ret == AVERROR(EAGAIN) || ret == AVERROR(ENOSPC)) return 1;
    if (ret == AVERROR_EOF) return -2;
    return ret;
}

// Drain a decoder into its filter source after input EOF. Returns 0 when the
// NULL frame was pushed (stream flushed), 1 = keep calling (more work),
// <0 hard error. Pending frame retry happens through leg.vPendingPush.
//
// Order matters: avcodec_send_frame(NULL) fails with EPERM while the decoder
// still has decoded frames queued, so we receive until EAGAIN/EOF first.
static int drainDecoder(TranscodeLeg& leg, bool video, AVFrame* work, int* errOut) {
    AVCodecContext* dec = video ? leg.vDec : leg.aDec;
    AVFilterContext* src = video ? leg.vSrc : leg.aSrc;
    bool* flushSent = video ? &leg.vFlushSent : &leg.aFlushSent;
    bool* nullPushed = video ? &leg.vNullPushed : &leg.aNullPushed;
    AVFrame** pending = video ? &leg.vPending : &leg.aPending;
    bool* pendingFlag = video ? &leg.vPendingPush : &leg.aPendingPush;

    int ret = avcodec_receive_frame(dec, work);
    if (ret >= 0) {
        const int p = pushFrame(src, work);
        if (p == -2) {
            // Graph side finished early (e.g. trim ended): stop feeding.
            av_frame_unref(work);
            *nullPushed = true;
            return 0;
        }
        if (p < 0) { *errOut = p; return -1; }
        if (p == 1) {
            av_frame_move_ref(*pending, work);
            *pendingFlag = true;
            return 1;
        }
        av_frame_unref(work);
        return 1;  // more decoded frames may follow
    }
    if (ret != AVERROR(EAGAIN) && ret != AVERROR_EOF) {
        *errOut = ret;
        return -1;
    }
    if (ret == AVERROR_EOF) {
        *flushSent = true;  // decoder already flushed itself
    }
    if (!*flushSent) {
        // Decoders are flushed with send_packet(NULL), not send_frame.
        const int s = avcodec_send_packet(dec, nullptr);
        if (s < 0 && s != AVERROR_EOF) { *errOut = s; return -1; }
        *flushSent = true;
        return 1;  // drain the flush output on the next call
    }
    if (!*nullPushed) {
        const int p = av_buffersrc_add_frame_flags(src, nullptr, AV_BUFFERSRC_FLAG_KEEP_REF);
        if (p < 0) { *errOut = p; return -1; }
        *nullPushed = true;
    }
    return 0;
}

// Feed one leg: retry pending pushes, then read one packet and route it.
// Returns 0 ok, <0 hard error.
static int feedLeg(TranscodeJob& job, TranscodeLeg& leg, AVPacket* pkt,
                   AVFrame* work, std::string& err) {
    // Retry pending graph pushes first (filter input queue was full).
    if (leg.vPendingPush) {
        const int p = pushFrame(leg.vSrc, leg.vPending);
        if (p < 0) { err = "video filter push failed: " + avErrStr(p); return -1; }
        if (p == 0) { av_frame_unref(leg.vPending); leg.vPendingPush = false; }
        else return 0;  // still busy
    }
    if (leg.aPendingPush) {
        const int p = pushFrame(leg.aSrc, leg.aPending);
        if (p < 0) { err = "audio filter push failed: " + avErrStr(p); return -1; }
        if (p == 0) { av_frame_unref(leg.aPending); leg.aPendingPush = false; }
        else return 0;
    }

    if (leg.fileEof) {
        // Continue flushing decoders into the graph.
        int r = 0;
        if (leg.useVideo && !leg.videoPassthrough && !leg.vNullPushed) {
            r = drainDecoder(leg, true, work, &r);
            if (r < 0) { err = "video decoder flush failed: " + avErrStr(r); return -1; }
            return 0;
        }
        if (leg.useAudio && !leg.audioPassthrough && !leg.aNullPushed) {
            r = drainDecoder(leg, false, work, &r);
            if (r < 0) { err = "audio decoder flush failed: " + avErrStr(r); return -1; }
            return 0;
        }
        return 0;
    }

    int ret = av_read_frame(leg.fmt, pkt);
    if (ret < 0) {
        if (leg.loopAudio && leg.aIdx >= 0 && leg.useAudio && !leg.audioPassthrough) {
            // replace_audio loop mode: rewind the audio file and keep
            // feeding, offsetting pts so the track advances monotonically.
            // (Mirrors -stream_loop -1; the aloop filter resets pts and
            // would break timestamp monotonicity.) Video governs the end.
            if (++leg.loopCount > 100000) { err = "replace_audio loop limit reached"; return -1; }
            ret = av_seek_frame(leg.fmt, leg.aIdx, 0, AVSEEK_FLAG_BACKWARD);
            if (ret < 0) { err = "audio loop seek failed: " + avErrStr(ret); return -1; }
            avcodec_flush_buffers(leg.aDec);
            leg.loopPtsOffset = leg.aSamples;
            return 0;
        }
        leg.fileEof = true;
        return 0;
    }

    if (pkt->stream_index == leg.vIdx) {
        if (leg.useVideo && !leg.videoPassthrough) {
            if (leg.vNullPushed) { av_packet_unref(pkt); return 0; }  // graph done
            // Input-timestamp progress capture (trim/speed/reverse).
            const int64_t ts = pkt->pts != AV_NOPTS_VALUE ? pkt->pts : pkt->dts;
            if (ts != AV_NOPTS_VALUE && leg.vSt->time_base.den > 0) {
                leg.lastVidPktSec = static_cast<double>(ts) *
                    static_cast<double>(leg.vSt->time_base.num) /
                    static_cast<double>(leg.vSt->time_base.den);
            }
            ret = avcodec_send_packet(leg.vDec, pkt);
            if (ret < 0) { err = "video send_packet failed: " + avErrStr(ret); av_packet_unref(pkt); return -1; }
            while (true) {
                ret = avcodec_receive_frame(leg.vDec, work);
                if (ret == AVERROR(EAGAIN) || ret == AVERROR_EOF) break;
                if (ret < 0) { err = "video receive_frame failed: " + avErrStr(ret); av_packet_unref(pkt); return -1; }
                leg.vPkts++;
                const int p = pushFrame(leg.vSrc, work);
                if (p == -2) { av_frame_unref(work); leg.vNullPushed = true; break; }
                if (p < 0) { err = "video filter push failed: " + avErrStr(p); av_packet_unref(pkt); return -1; }
                if (p == 1) {
                    av_frame_move_ref(leg.vPending, work);
                    leg.vPendingPush = true;
                    break;
                }
                av_frame_unref(work);
            }
        } else if (leg.videoPassthrough) {
            // Mutate pkt in place (never shallow-copy: av_interleaved_write_frame
            // may move the packet's buffer reference, which would dangle the
            // caller's original and double-free it).
            av_packet_rescale_ts(pkt, leg.vSt->time_base, job.vOutSt->time_base);
            pkt->stream_index = job.vOutIdx;
            pkt->pos = -1;
            ret = av_interleaved_write_frame(job.ofmt, pkt);
            if (ret < 0) { err = "video copy write failed: " + avErrStr(ret); av_packet_unref(pkt); return -1; }
        }
    } else if (pkt->stream_index == leg.aIdx) {
        if (leg.useAudio && !leg.audioPassthrough) {
            if (leg.aNullPushed) { av_packet_unref(pkt); return 0; }  // graph done
            // -shortest semantics for replace_audio: never feed audio past the
            // governing video's end (the interleave queue would otherwise hold
            // audio beyond the video and flush it at trailer time).
            if (leg.feedCapSec > 0) {
                const int64_t ts = pkt->pts != AV_NOPTS_VALUE ? pkt->pts : pkt->dts;
                if (ts != AV_NOPTS_VALUE && leg.aSt->time_base.den > 0) {
                    const double pktSec = static_cast<double>(ts) * av_q2d(leg.aSt->time_base);
                    const double effSec = pktSec +
                        (leg.aDec && leg.aDec->sample_rate > 0
                            ? static_cast<double>(leg.loopPtsOffset) / leg.aDec->sample_rate : 0.0);
                    if (effSec >= leg.feedCapSec) {
                        av_packet_unref(pkt);
                        leg.fileEof = true;  // drain decoder + flush source
                        return 0;
                    }
                }
            }
            ret = avcodec_send_packet(leg.aDec, pkt);
            if (ret < 0) { err = "audio send_packet failed: " + avErrStr(ret); av_packet_unref(pkt); return -1; }
            while (true) {
                ret = avcodec_receive_frame(leg.aDec, work);
                if (ret == AVERROR(EAGAIN) || ret == AVERROR_EOF) break;
                if (ret < 0) { err = "audio receive_frame failed: " + avErrStr(ret); av_packet_unref(pkt); return -1; }
                leg.aPkts++;
                // Normalize decoded pts to 1/sample_rate (the abuffer time
                // base). Decoder pts live in the packet time base, which for
                // e.g. mp3 is not 1/sample_rate; mixing raw pts with the
                // sample counter here produced non-monotonic timestamps.
                if (work->pts == AV_NOPTS_VALUE) {
                    work->pts = leg.aSamples;
                } else {
                    const AVRational srcTb = (leg.aDec->pkt_timebase.num > 0 && leg.aDec->pkt_timebase.den > 0)
                        ? leg.aDec->pkt_timebase : leg.aSt->time_base;
                    work->pts = av_rescale_q(work->pts, srcTb, AVRational{1, leg.aDec->sample_rate}) +
                        leg.loopPtsOffset;
                }
                leg.aSamples = work->pts + work->nb_samples;
                const int p = pushFrame(leg.aSrc, work);
                if (p == -2) { av_frame_unref(work); leg.aNullPushed = true; break; }
                if (p < 0) { err = "audio filter push failed: " + avErrStr(p); av_packet_unref(pkt); return -1; }
                if (p == 1) {
                    av_frame_move_ref(leg.aPending, work);
                    leg.aPendingPush = true;
                    break;
                }
                av_frame_unref(work);
            }
        } else if (leg.audioPassthrough) {
            av_packet_rescale_ts(pkt, leg.aSt->time_base, job.aOutSt->time_base);
            pkt->stream_index = job.aOutIdx;
            pkt->pos = -1;
            ret = av_interleaved_write_frame(job.ofmt, pkt);
            if (ret < 0) { err = "audio copy write failed: " + avErrStr(ret); av_packet_unref(pkt); return -1; }
        }
    }
    av_packet_unref(pkt);
    return 0;
}

static bool allLegsFed(const TranscodeJob& job) {
    for (const TranscodeLeg& leg : job.legs) {
        if (!leg.fileEof) return false;
        if (leg.useVideo && !leg.videoPassthrough && !leg.vNullPushed) return false;
        if (leg.useAudio && !leg.audioPassthrough && !leg.aNullPushed) return false;
        if (leg.vPendingPush || leg.aPendingPush) return false;
    }
    return true;
}

static bool runTranscode(TranscodeJob& job, std::string& err) {
    AVFormatContext* ofmt = nullptr;
    AVPacket* pkt = nullptr;
    AVFrame* work = nullptr;
    AVDictionary* muxOpts = nullptr;
    bool success = false;
    int ret = 0;
    bool vDone = false;
    bool aDone = false;
    bool vGraphEof = false;
    bool aGraphEof = false;
    int64_t aOutPts = 0;  // audio pts fallback counter

    stt::ProgressReporter reporter(job.progressFn ? *job.progressFn : ProgressFn{});
    reporter.start();

    const std::string outExt = job.containerFormat.empty()
        ? extOf(job.outputPath) : job.containerFormat;

    // ---- open inputs ----
    for (TranscodeLeg& leg : job.legs) {
        if (!openInputLeg(leg, err)) goto tc_cleanup;
    }

    // ---- output context ----
    ret = avformat_alloc_output_context2(&ofmt, nullptr,
        job.containerFormat.empty() ? nullptr : canonicalContainerName(job.containerFormat).c_str(),
        job.outputPath.c_str());
    if (ret < 0 || !ofmt) {
        err = "alloc output failed for " + job.outputPath + ": " + avErrStr(ret);
        goto tc_cleanup;
    }
    job.ofmt = ofmt;

    // ---- encoder selection (audio sample format feeds the sink options) ----
    if (job.outVideo && job.videoEncName.empty()) {
        job.videoEncName = pickVideoEncoder(outExt, err);
        if (job.videoEncName.empty()) goto tc_cleanup;
    }
    if (job.outAudio && job.audioEncName.empty()) {
        job.audioEncName = pickAudioEncoder(outExt, &job.audioSampleFmt, &job.audioBitrate, &job.audioRateHint, err);
        if (job.audioEncName.empty()) goto tc_cleanup;
    }

    // ---- graph (single negotiation pass; sink formats constrained inside) ----
    if (!buildGraph(job, err)) goto tc_cleanup;

    // ---- encoders (dims/formats read from negotiated sink links) ----
    if (job.outVideo && job.vSink) {
        if (!setupVideoEncoder(job, err)) goto tc_cleanup;
    }
    if (job.outAudio && job.aSink) {
        if (!setupAudioEncoder(job, err)) goto tc_cleanup;
    }

    // ---- stream-copy (passthrough) output streams ----
    for (const TranscodeLeg& leg : job.legs) {
        if (job.outVideo && !job.vOutSt && leg.videoPassthrough && leg.vSt) {
            AVStream* out = avformat_new_stream(ofmt, nullptr);
            if (!out) { err = "new passthrough video stream failed"; goto tc_cleanup; }
            ret = avcodec_parameters_copy(out->codecpar, leg.vSt->codecpar);
            if (ret < 0) { err = "passthrough params_copy failed: " + avErrStr(ret); goto tc_cleanup; }
            out->codecpar->codec_tag = 0;
            out->time_base = leg.vSt->time_base;
            job.vOutSt = out;
            job.vOutIdx = out->index;
        }
        if (job.outAudio && !job.aOutSt && leg.audioPassthrough && leg.aSt) {
            AVStream* out = avformat_new_stream(ofmt, nullptr);
            if (!out) { err = "new passthrough audio stream failed"; goto tc_cleanup; }
            ret = avcodec_parameters_copy(out->codecpar, leg.aSt->codecpar);
            if (ret < 0) { err = "passthrough params_copy failed: " + avErrStr(ret); goto tc_cleanup; }
            out->codecpar->codec_tag = 0;
            out->time_base = leg.aSt->time_base;
            job.aOutSt = out;
            job.aOutIdx = out->index;
        }
    }

    // ---- muxer ----
    {
        const std::string ext = job.containerFormat.empty()
            ? extOf(job.outputPath) : job.containerFormat;
        if (ext == "mp4" || ext == "mov" || ext == "m4v" || ext == "m4a" || ext == "3gp") {
            av_dict_set(&muxOpts, "movflags", "+faststart", 0);
        }
        if (!(ofmt->oformat->flags & AVFMT_NOFILE)) {
            ret = avio_open(&ofmt->pb, job.outputPath.c_str(), AVIO_FLAG_WRITE);
            if (ret < 0) { err = "avio_open failed: " + avErrStr(ret); goto tc_cleanup; }
        }
        ret = avformat_write_header(ofmt, &muxOpts);
        if (ret < 0) { err = "write_header failed: " + avErrStr(ret); goto tc_cleanup; }
    }

    pkt = av_packet_alloc();
    work = av_frame_alloc();
    if (!pkt || !work) { err = "packet/frame alloc failed"; goto tc_cleanup; }

    // ---- main loop ----
    while (true) {
        bool didWork = false;
        for (TranscodeLeg& leg : job.legs) {
            const bool legDone = leg.fileEof &&
                (!(leg.useVideo && !leg.videoPassthrough) || leg.vNullPushed) &&
                (!(leg.useAudio && !leg.audioPassthrough) || leg.aNullPushed) &&
                !leg.vPendingPush && !leg.aPendingPush;
            if (legDone) continue;
            const int fr = feedLeg(job, leg, pkt, work, err);
            if (fr < 0) goto tc_cleanup;
            didWork = true;
        }

        if (job.outVideo && job.vSink && !vDone) {
            ret = av_buffersink_get_frame(job.vSink, work);
            if (ret >= 0) {
                if (job.progressMode == kProgressOutputPts && job.totalDurSec > 0) {
                    const double secs = work->pts == AV_NOPTS_VALUE ? -1.0 :
                        static_cast<double>(work->pts) * av_q2d(job.vSrcTb);
                    if (secs >= 0) reporter.poll(static_cast<float>(secs / job.totalDurSec));
                }
                ret = encodeAndWrite(job.vEnc, ofmt, job.vOutSt, work, job.vSrcTb);
                av_frame_unref(work);
                if (ret < 0) { err = "video encode failed: " + avErrStr(ret); goto tc_cleanup; }
                didWork = true;
            } else if (ret == AVERROR_EOF) {
                vGraphEof = true;
                vDone = true;
            } else if (ret != AVERROR(EAGAIN)) {
                err = "video sink failed: " + avErrStr(ret);
                goto tc_cleanup;
            }
        }
        if (job.outAudio && job.aSink && !aDone) {
            // Fixed-frame-size encoders (libmp3lame etc.) require exactly
            // frame_size samples per non-final frame; get_samples buffers
            // partial frames internally and handles the last short frame.
            ret = (job.aEnc && job.aEnc->frame_size > 0)
                ? av_buffersink_get_samples(job.aSink, work, job.aEnc->frame_size)
                : av_buffersink_get_frame(job.aSink, work);
            if (ret >= 0) {
                // Frames generated inside the graph (aevalsrc for the beep
                // op) can arrive with AV_NOPTS_VALUE pts — and filters like
                // adelay then emit NOPTS+offset garbage that would corrupt
                // the muxer's dts. Any implausible pts falls back to the
                // running sample counter, which is always monotonic.
                const bool implausiblePts = work->pts == AV_NOPTS_VALUE ||
                    work->pts < -(1LL << 62) || work->pts > (1LL << 62);
                if (implausiblePts) work->pts = aOutPts;
                aOutPts = work->pts + work->nb_samples;
                ret = encodeAndWrite(job.aEnc, ofmt, job.aOutSt, work, job.aSrcTb);
                av_frame_unref(work);
                if (ret < 0) { err = "audio encode failed: " + avErrStr(ret); goto tc_cleanup; }
                didWork = true;
            } else if (ret == AVERROR_EOF) {
                aGraphEof = true;
                aDone = true;
            } else if (ret != AVERROR(EAGAIN)) {
                err = "audio sink failed: " + avErrStr(ret);
                goto tc_cleanup;
            }
        }

        // ---- progress (input-driven modes) ----
        if (job.progressMode == kProgressInputPts) {
            const TranscodeLeg& leg = job.legs[job.progressLeg < static_cast<int>(job.legs.size()) ? job.progressLeg : 0];
            const double span = job.progressSpanSec > 0 ? job.progressSpanSec : 1.0;
            const double p = std::clamp((leg.lastVidPktSec - job.progressBaseSec) / span, 0.0, 1.0);
            reporter.poll(static_cast<float>(p));
        } else if (job.progressMode == kProgressPackets) {
            const TranscodeLeg& leg = job.legs[job.progressLeg < static_cast<int>(job.legs.size()) ? job.progressLeg : 0];
            const double est = job.estVideoPackets > 0 ? job.estVideoPackets : job.estAudioPackets;
            const int64_t done = job.estVideoPackets > 0 ? leg.vPkts : leg.aPkts;
            if (est > 0) reporter.poll(static_cast<float>(std::min(1.0, static_cast<double>(done) / est)));
        } else if (job.progressMode == kProgressBytes) {
            const TranscodeLeg& leg = job.legs[0];
            reporter.poll(inputReadProgress(leg.fmt, leg.inputSize));
        }

        // ---- completion ----
        const bool vFinished = !job.outVideo ||
            (job.legs[0].videoPassthrough ? job.legs[0].fileEof : vDone);
        const bool aFinished = !job.outAudio ||
            (job.legs[0].audioPassthrough ? job.legs[0].fileEof : aDone);
        if (job.videoGoverns) {
            if (vFinished) break;
        } else if (vFinished && aFinished) {
            break;
        }

        // Deadlock guard: everything fed, graph produced no EOF -> broken graph.
        if (allLegsFed(job) && !didWork && !vGraphEof && !aGraphEof) {
            err = "filter graph stalled (all inputs consumed, no output)";
            goto tc_cleanup;
        }
        if (!didWork) std::this_thread::sleep_for(std::chrono::milliseconds(2));
    }

    // ---- flush encoders + trailer ----
    if (job.outVideo && job.vEnc) {
        ret = encodeAndWrite(job.vEnc, ofmt, job.vOutSt, nullptr, job.vSrcTb);
        if (ret < 0) { err = "video encoder flush failed: " + avErrStr(ret); goto tc_cleanup; }
    }
    if (job.outAudio && job.aEnc) {
        ret = encodeAndWrite(job.aEnc, ofmt, job.aOutSt, nullptr, job.aSrcTb);
        if (ret < 0) { err = "audio encoder flush failed: " + avErrStr(ret); goto tc_cleanup; }
    }
    ret = av_write_trailer(ofmt);
    if (ret < 0) { err = "write_trailer failed: " + avErrStr(ret); goto tc_cleanup; }
    reporter.finish();
    success = true;

tc_cleanup:
    if (work) av_frame_free(&work);
    if (pkt) av_packet_free(&pkt);
    if (muxOpts) av_dict_free(&muxOpts);
    if (ofmt) {
        if (!(ofmt->oformat->flags & AVFMT_NOFILE) && ofmt->pb) avio_closep(&ofmt->pb);
        avformat_free_context(ofmt);
    }
    for (TranscodeLeg& leg : job.legs) {
        if (leg.vPending) av_frame_free(&leg.vPending);
        if (leg.aPending) av_frame_free(&leg.aPending);
        if (leg.vDec) avcodec_free_context(&leg.vDec);
        if (leg.aDec) avcodec_free_context(&leg.aDec);
        if (leg.fmt) avformat_close_input(&leg.fmt);
    }
    if (job.graph) avfilter_graph_free(&job.graph);
    return success;
}

// =============================================================================
// Op-specific pipelines
// =============================================================================

// Thumbnail: decode a single video frame at `timeSec`, encode as JPEG.
static bool runThumbnail(const std::string& input, double timeSec,
                         const std::string& output, std::string& err) {
    AVFormatContext* inFmt = nullptr;
    AVCodecContext* dec = nullptr;
    AVFormatContext* ofmt = nullptr;
    AVStream* outSt = nullptr;
    AVCodecContext* enc = nullptr;
    AVPacket* pkt = nullptr;
    AVFrame* frame = nullptr;
    AVFrame* scaled = nullptr;
    AVFrame* outFrame = nullptr;
    AVDictionary* muxOpts = nullptr;
    SwsContext* sws = nullptr;
    bool success = false;
    bool got = false;
    AVRational tb{0, 0};
    int ret = 0;
    int vIdx = -1;

    ret = avformat_open_input(&inFmt, input.c_str(), nullptr, nullptr);
    if (ret < 0) { err = "thumbnail open failed: " + avErrStr(ret); goto th_cleanup; }
    ret = avformat_find_stream_info(inFmt, nullptr);
    if (ret < 0) { err = "thumbnail find_stream_info failed: " + avErrStr(ret); goto th_cleanup; }
    for (unsigned i = 0; i < inFmt->nb_streams; i++) {
        if (inFmt->streams[i]->codecpar->codec_type == AVMEDIA_TYPE_VIDEO) { vIdx = static_cast<int>(i); break; }
    }
    if (vIdx < 0) { err = "thumbnail: no video stream"; goto th_cleanup; }
    {
        AVStream* st = inFmt->streams[vIdx];
        const AVCodec* codec = avcodec_find_decoder(st->codecpar->codec_id);
        if (!codec) { err = "thumbnail: no decoder"; goto th_cleanup; }
        dec = avcodec_alloc_context3(codec);
        ret = avcodec_parameters_to_context(dec, st->codecpar);
        if (ret < 0) { err = "thumbnail params failed: " + avErrStr(ret); goto th_cleanup; }
        ret = avcodec_open2(dec, codec, nullptr);
        if (ret < 0) { err = "thumbnail open2 failed: " + avErrStr(ret); goto th_cleanup; }
        if (timeSec > 0) {
            ret = av_seek_frame(inFmt, vIdx,
                av_rescale_q(static_cast<int64_t>(timeSec * AV_TIME_BASE), AV_TIME_BASE_Q, st->time_base),
                AVSEEK_FLAG_BACKWARD);
            if (ret < 0) LOG_W(kTag, "thumbnail seek failed, decoding from start");
        }
    }

    pkt = av_packet_alloc();
    frame = av_frame_alloc();
    if (!pkt || !frame) { err = "thumbnail alloc failed"; goto th_cleanup; }

    tb = inFmt->streams[vIdx]->time_base;
    while (av_read_frame(inFmt, pkt) >= 0) {
        if (pkt->stream_index != vIdx) { av_packet_unref(pkt); continue; }
        ret = avcodec_send_packet(dec, pkt);
        av_packet_unref(pkt);
        if (ret < 0) continue;
        ret = avcodec_receive_frame(dec, frame);
        if (ret >= 0) {
            const double ptsSec = frame->pts == AV_NOPTS_VALUE
                ? -1.0 : static_cast<double>(frame->pts) * av_q2d(tb);
            if (ptsSec < 0 || ptsSec >= timeSec - 0.001) {
                got = true;
                // MJPEG wants a JPEG-range pixel format; convert when needed.
                const AVPixelFormat fmt = static_cast<AVPixelFormat>(frame->format);
                if (fmt == AV_PIX_FMT_YUVJ420P || fmt == AV_PIX_FMT_YUVJ422P ||
                    fmt == AV_PIX_FMT_YUVJ444P) {
                    outFrame = frame;
                } else {
                    scaled = av_frame_alloc();
                    scaled->format = AV_PIX_FMT_YUVJ420P;
                    scaled->width = frame->width;
                    scaled->height = frame->height;
                    av_frame_get_buffer(scaled, 32);
                    sws = sws_getContext(frame->width, frame->height, fmt,
                        scaled->width, scaled->height, AV_PIX_FMT_YUVJ420P,
                        SWS_BICUBIC, nullptr, nullptr, nullptr);
                    if (!sws) { err = "thumbnail sws_getContext failed"; goto th_cleanup; }
                    sws_scale_frame(sws, scaled, frame);
                    scaled->color_range = AVCOL_RANGE_JPEG;
                    outFrame = scaled;
                }
                break;
            }
        } else if (ret != AVERROR(EAGAIN)) {
            break;
        }
    }
    if (!got || !outFrame) { err = "thumbnail: no video frame at time " + fmtNum(timeSec); goto th_cleanup; }

    ret = avformat_alloc_output_context2(&ofmt, nullptr, nullptr, output.c_str());
    if (ret < 0 || !ofmt) { err = "thumbnail alloc output failed: " + avErrStr(ret); goto th_cleanup; }
    {
        const AVCodec* codec = avcodec_find_encoder_by_name("mjpeg");
        if (!codec) { err = "thumbnail: no mjpeg encoder"; goto th_cleanup; }
        enc = avcodec_alloc_context3(codec);
        enc->width = outFrame->width;
        enc->height = outFrame->height;
        enc->time_base = AVRational{1, 25};
        enc->pix_fmt = static_cast<AVPixelFormat>(outFrame->format);
        enc->flags |= AV_CODEC_FLAG_QSCALE;
        enc->global_quality = 2 * FF_QP2LAMBDA;  // -q:v 2
        ret = avcodec_open2(enc, codec, nullptr);
        if (ret < 0) { err = "thumbnail encoder open failed: " + avErrStr(ret); goto th_cleanup; }
        outSt = avformat_new_stream(ofmt, nullptr);
        ret = avcodec_parameters_from_context(outSt->codecpar, enc);
        if (ret < 0) { err = "thumbnail params failed: " + avErrStr(ret); goto th_cleanup; }
        outSt->time_base = enc->time_base;
    }
    if (!(ofmt->oformat->flags & AVFMT_NOFILE)) {
        ret = avio_open(&ofmt->pb, output.c_str(), AVIO_FLAG_WRITE);
        if (ret < 0) { err = "thumbnail avio_open failed: " + avErrStr(ret); goto th_cleanup; }
    }
    // image2 needs -update for single-image output (not a sequence pattern).
    if (ofmt->oformat->name && std::strcmp(ofmt->oformat->name, "image2") == 0) {
        av_dict_set(&muxOpts, "update", "1", 0);
    }
    ret = avformat_write_header(ofmt, &muxOpts);
    if (ret < 0) { err = "thumbnail write_header failed: " + avErrStr(ret); goto th_cleanup; }
    outFrame->pts = 0;
    ret = encodeAndWrite(enc, ofmt, outSt, outFrame, AVRational{1, 25});
    if (ret < 0) { err = "thumbnail encode failed: " + avErrStr(ret); goto th_cleanup; }
    ret = encodeAndWrite(enc, ofmt, outSt, nullptr, AVRational{1, 25});
    if (ret < 0) { err = "thumbnail flush failed: " + avErrStr(ret); goto th_cleanup; }
    ret = av_write_trailer(ofmt);
    if (ret < 0) { err = "thumbnail write_trailer failed: " + avErrStr(ret); goto th_cleanup; }
    success = true;

th_cleanup:
    if (muxOpts) av_dict_free(&muxOpts);
    if (sws) sws_freeContext(sws);
    if (scaled && scaled != frame) av_frame_free(&scaled);
    if (frame) av_frame_free(&frame);
    if (pkt) av_packet_free(&pkt);
    if (enc) avcodec_free_context(&enc);
    if (ofmt) {
        if (!(ofmt->oformat->flags & AVFMT_NOFILE) && ofmt->pb) avio_closep(&ofmt->pb);
        avformat_free_context(ofmt);
    }
    if (dec) avcodec_free_context(&dec);
    if (inFmt) avformat_close_input(&inFmt);
    return success;
}

// Feed the decoded window [startSec, startSec+durationSec) of a video stream
// into a filter source, then flush the source with a NULL frame. The decoder
// is flushed before seeking so a previous pass/seek leaves no stale state.
static int feedGifWindow(AVFormatContext* inFmt, AVCodecContext* dec, int vIdx,
                         double startSec, double durationSec,
                         AVFilterContext* src, AVPacket* pkt, AVFrame* frame) {
    int ret = 0;
    avcodec_flush_buffers(dec);
    ret = av_seek_frame(inFmt, -1, static_cast<int64_t>(startSec * AV_TIME_BASE),
                        AVSEEK_FLAG_BACKWARD);
    if (ret < 0) return ret;
    const AVRational tb = inFmt->streams[vIdx]->time_base;
    const double endSec = startSec + durationSec;
    bool finished = false;
    while (!finished && av_read_frame(inFmt, pkt) >= 0) {
        if (pkt->stream_index != vIdx) { av_packet_unref(pkt); continue; }
        ret = avcodec_send_packet(dec, pkt);
        av_packet_unref(pkt);
        if (ret < 0) { if (ret == AVERROR(EAGAIN)) continue; return ret; }
        while (true) {
            ret = avcodec_receive_frame(dec, frame);
            if (ret == AVERROR(EAGAIN) || ret == AVERROR_EOF) break;
            if (ret < 0) return ret;
            const double ptsSec = frame->pts == AV_NOPTS_VALUE
                ? -1.0 : static_cast<double>(frame->pts) * av_q2d(tb);
            if (ptsSec >= 0 && ptsSec < startSec) { av_frame_unref(frame); continue; }
            if (ptsSec >= 0 && ptsSec >= endSec) {
                finished = true;
                av_frame_unref(frame);
                break;
            }
            const int p = pushFrame(src, frame);
            if (p == -2) { av_frame_unref(frame); finished = true; break; }
            if (p < 0) { av_frame_unref(frame); return p; }
            if (p == 1) {
                // Source queue full; drop on this rare path instead of
                // deadlocking (gif is best-effort).
                av_frame_unref(frame);
            } else {
                av_frame_unref(frame);
            }
        }
    }
    // Discard buffered frames past the window before flushing the source.
    avcodec_flush_buffers(dec);
    ret = av_buffersrc_add_frame_flags(src, nullptr, AV_BUFFERSRC_FLAG_KEEP_REF);
    return ret;
}

// GIF: sequential two-pass palette (palettegen, then paletteuse). The input
// window is decoded twice — deliberate simplicity over memory-bound one-pass.
static bool runGif(const std::string& input, double startSec, double durationSec,
                   int fps, int width, const std::string& output,
                   const ProgressFn& progress, std::string& err) {
    AVFormatContext* inFmt = nullptr;
    AVCodecContext* dec = nullptr;
    AVFilterGraph* g1 = nullptr;
    AVFilterGraph* g2 = nullptr;
    AVFilterContext* src1 = nullptr;
    AVFilterContext* sink1 = nullptr;
    AVFilterContext* srcMain = nullptr;
    AVFilterContext* srcPalette = nullptr;
    AVFilterContext* sink2 = nullptr;
    AVFormatContext* ofmt = nullptr;
    AVStream* outSt = nullptr;
    AVCodecContext* enc = nullptr;
    AVPacket* pkt = nullptr;
    AVFrame* frame = nullptr;
    AVFrame* palette = nullptr;
    bool success = false;
    int ret = 0;
    int vIdx = -1;
    int64_t frames = 0;
    AVRational outTb{0, 0};
    const std::string pre = "fps=" + std::to_string(fps) +
        ",scale=" + std::to_string(width) + ":-1:flags=lanczos";
    stt::ProgressReporter reporter(progress);

    reporter.start();

    ret = avformat_open_input(&inFmt, input.c_str(), nullptr, nullptr);
    if (ret < 0) { err = "gif open failed: " + avErrStr(ret); goto gif_cleanup; }
    ret = avformat_find_stream_info(inFmt, nullptr);
    if (ret < 0) { err = "gif find_stream_info failed: " + avErrStr(ret); goto gif_cleanup; }
    for (unsigned i = 0; i < inFmt->nb_streams; i++) {
        if (inFmt->streams[i]->codecpar->codec_type == AVMEDIA_TYPE_VIDEO) { vIdx = static_cast<int>(i); break; }
    }
    if (vIdx < 0) { err = "gif: no video stream"; goto gif_cleanup; }
    {
        AVStream* st = inFmt->streams[vIdx];
        const AVCodec* codec = avcodec_find_decoder(st->codecpar->codec_id);
        if (!codec) { err = "gif: no decoder"; goto gif_cleanup; }
        dec = avcodec_alloc_context3(codec);
        ret = avcodec_parameters_to_context(dec, st->codecpar);
        if (ret < 0) { err = "gif params failed: " + avErrStr(ret); goto gif_cleanup; }
        ret = avcodec_open2(dec, codec, nullptr);
        if (ret < 0) { err = "gif open2 failed: " + avErrStr(ret); goto gif_cleanup; }
    }

    pkt = av_packet_alloc();
    frame = av_frame_alloc();
    palette = av_frame_alloc();
    if (!pkt || !frame || !palette) { err = "gif alloc failed"; goto gif_cleanup; }

    // ---- pass 1: palettegen ----
    g1 = avfilter_graph_alloc();
    if (!g1) { err = "gif graph alloc failed"; goto gif_cleanup; }
    {
        AVStream* st = inFmt->streams[vIdx];
        AVRational fr = av_guess_frame_rate(inFmt, st, nullptr);
        if (fr.num <= 0 || fr.den <= 0) fr = st->r_frame_rate;
        if (fr.num <= 0 || fr.den <= 0) { fr.num = 25; fr.den = 1; }
        char args[512];
        std::snprintf(args, sizeof(args),
            "video_size=%dx%d:pix_fmt=%d:time_base=%d/%d:pixel_aspect=1/1:frame_rate=%d/%d",
            st->codecpar->width, st->codecpar->height, st->codecpar->format,
            st->time_base.num, st->time_base.den, fr.num, fr.den);
        ret = avfilter_graph_create_filter(&src1, avfilter_get_by_name("buffer"),
            "in0", args, nullptr, g1);
        if (ret < 0) { err = "gif buffer source failed: " + avErrStr(ret); goto gif_cleanup; }
        ret = avfilter_graph_create_filter(&sink1, avfilter_get_by_name("buffersink"),
            "out1", nullptr, nullptr, g1);
        if (ret < 0) { err = "gif buffersink failed: " + avErrStr(ret); goto gif_cleanup; }
        if (!linkSimpleChain(g1, src1, sink1, pre + ",palettegen", err)) goto gif_cleanup;
        if (avfilter_graph_config(g1, nullptr) < 0) { err = "gif pass1 config failed"; goto gif_cleanup; }
    }
    ret = feedGifWindow(inFmt, dec, vIdx, startSec, durationSec, src1, pkt, frame);
    if (ret < 0) { err = "gif pass1 feed failed: " + avErrStr(ret); goto gif_cleanup; }
    ret = av_buffersink_get_frame(sink1, palette);
    if (ret < 0) {
        err = "gif palettegen produced no palette (" + avErrStr(ret) + ")";
        goto gif_cleanup;
    }

    // ---- pass 2: paletteuse ----
    g2 = avfilter_graph_alloc();
    if (!g2) { err = "gif pass2 graph alloc failed"; goto gif_cleanup; }
    {
        AVStream* st = inFmt->streams[vIdx];
        AVRational fr = av_guess_frame_rate(inFmt, st, nullptr);
        if (fr.num <= 0 || fr.den <= 0) fr = st->r_frame_rate;
        if (fr.num <= 0 || fr.den <= 0) { fr.num = 25; fr.den = 1; }
        char args[512];
        std::snprintf(args, sizeof(args),
            "video_size=%dx%d:pix_fmt=%d:time_base=%d/%d:pixel_aspect=1/1:frame_rate=%d/%d",
            st->codecpar->width, st->codecpar->height, st->codecpar->format,
            st->time_base.num, st->time_base.den, fr.num, fr.den);
        ret = avfilter_graph_create_filter(&srcMain, avfilter_get_by_name("buffer"),
            "in0", args, nullptr, g2);
        if (ret < 0) { err = "gif main source failed: " + avErrStr(ret); goto gif_cleanup; }
        char pargs[256];
        std::snprintf(pargs, sizeof(pargs),
            "video_size=%dx%d:pix_fmt=%d:time_base=1/25:pixel_aspect=1/1:frame_rate=25/1",
            palette->width, palette->height, static_cast<int>(palette->format));
        ret = avfilter_graph_create_filter(&srcPalette, avfilter_get_by_name("buffer"),
            "in1", pargs, nullptr, g2);
        if (ret < 0) { err = "gif palette source failed: " + avErrStr(ret); goto gif_cleanup; }
        ret = avfilter_graph_create_filter(&sink2, avfilter_get_by_name("buffersink"),
            "out2", nullptr, nullptr, g2);
        if (ret < 0) { err = "gif pass2 sink failed: " + avErrStr(ret); goto gif_cleanup; }
        setSinkFormatList(sink2, "pix_fmts", "pixel_formats", "pal8");
        const std::string chain = "[in0]" + pre + "[pre];[pre][in1]paletteuse";
        const std::vector<AVFilterContext*> sources = {srcMain, srcPalette};
        if (!linkComplexChain(g2, sources, sink2, chain, err)) goto gif_cleanup;
        if (avfilter_graph_config(g2, nullptr) < 0) { err = "gif pass2 config failed"; goto gif_cleanup; }
    }

    // Palette first, so paletteuse never buffers the whole clip.
    ret = pushFrame(srcPalette, palette);
    if (ret < 0) { err = "gif palette push failed: " + avErrStr(ret); goto gif_cleanup; }
    ret = av_buffersrc_add_frame_flags(srcPalette, nullptr, AV_BUFFERSRC_FLAG_KEEP_REF);
    if (ret < 0) { err = "gif palette flush failed: " + avErrStr(ret); goto gif_cleanup; }

    // Output context + gif encoder.
    ret = avformat_alloc_output_context2(&ofmt, nullptr, nullptr, output.c_str());
    if (ret < 0 || !ofmt) { err = "gif alloc output failed: " + avErrStr(ret); goto gif_cleanup; }
    {
        const AVCodec* codec = avcodec_find_encoder_by_name("gif");
        if (!codec) { err = "gif: no gif encoder in bundled FFmpeg"; goto gif_cleanup; }
        AVFilterLink* link = sink2->inputs[0];
        enc = avcodec_alloc_context3(codec);
        enc->width = link->w;
        enc->height = link->h;
        enc->pix_fmt = static_cast<AVPixelFormat>(link->format);
        enc->time_base = AVRational{1, std::max(1, fps)};
        ret = avcodec_open2(enc, codec, nullptr);
        if (ret < 0) { err = "gif encoder open failed: " + avErrStr(ret); goto gif_cleanup; }
        outSt = avformat_new_stream(ofmt, nullptr);
        ret = avcodec_parameters_from_context(outSt->codecpar, enc);
        if (ret < 0) { err = "gif params failed: " + avErrStr(ret); goto gif_cleanup; }
        outSt->time_base = enc->time_base;
    }
    if (!(ofmt->oformat->flags & AVFMT_NOFILE)) {
        ret = avio_open(&ofmt->pb, output.c_str(), AVIO_FLAG_WRITE);
        if (ret < 0) { err = "gif avio_open failed: " + avErrStr(ret); goto gif_cleanup; }
    }
    ret = avformat_write_header(ofmt, nullptr);
    if (ret < 0) { err = "gif write_header failed: " + avErrStr(ret); goto gif_cleanup; }

    // Feed the main window again (sequential two-pass: decode twice).
    ret = feedGifWindow(inFmt, dec, vIdx, startSec, durationSec, srcMain, pkt, frame);
    if (ret < 0) { err = "gif pass2 feed failed: " + avErrStr(ret); goto gif_cleanup; }

    outTb = av_buffersink_get_time_base(sink2);
    while (true) {
        ret = av_buffersink_get_frame(sink2, frame);
        if (ret == AVERROR_EOF) break;
        if (ret == AVERROR(EAGAIN)) {
            std::this_thread::sleep_for(std::chrono::milliseconds(2));
            continue;
        }
        if (ret < 0) { err = "gif sink failed: " + avErrStr(ret); goto gif_cleanup; }
        frames++;
        reporter.poll(static_cast<float>(std::min(1.0, static_cast<double>(frames) /
            std::max(1.0, durationSec * fps))));
        ret = encodeAndWrite(enc, ofmt, outSt, frame, outTb);
        av_frame_unref(frame);
        if (ret < 0) { err = "gif encode failed: " + avErrStr(ret); goto gif_cleanup; }
    }
    ret = encodeAndWrite(enc, ofmt, outSt, nullptr, outTb);
    if (ret < 0) { err = "gif flush failed: " + avErrStr(ret); goto gif_cleanup; }
    ret = av_write_trailer(ofmt);
    if (ret < 0) { err = "gif write_trailer failed: " + avErrStr(ret); goto gif_cleanup; }
    reporter.finish();
    success = true;

gif_cleanup:
    if (frame) av_frame_free(&frame);
    if (palette) av_frame_free(&palette);
    if (pkt) av_packet_free(&pkt);
    if (enc) avcodec_free_context(&enc);
    if (ofmt) {
        if (!(ofmt->oformat->flags & AVFMT_NOFILE) && ofmt->pb) avio_closep(&ofmt->pb);
        avformat_free_context(ofmt);
    }
    if (g2) avfilter_graph_free(&g2);
    if (g1) avfilter_graph_free(&g1);
    if (dec) avcodec_free_context(&dec);
    if (inFmt) avformat_close_input(&inFmt);
    return success;
}

// Frame-accurate trim via the filter engine. Fallback for split/trim when
// the stream-copy window does not start on a keyframe (re-encode is always
// correct, just slower).
static bool runTrimTranscode(const std::string& input, const std::string& output,
                             double startSec, double endSec, const std::string& format,
                             const ProgressFn& progress, std::string& err) {
    const StreamInfo info = probeStreams(input);
    if (!info.ok) { err = "cannot open input: " + input; return false; }

    TranscodeJob job;
    job.outputPath = output;
    job.containerFormat = format;
    job.outVideo = info.hasVideo;
    job.outAudio = info.hasAudio;
    job.videoGoverns = false;
    job.progressMode = kProgressInputPts;
    job.progressBaseSec = startSec;
    const double effEnd = (endSec > 0 && info.durSec > 0 && endSec < info.durSec)
        ? endSec : info.durSec;
    job.progressSpanSec = std::max(0.1, effEnd - startSec);
    job.progressFn = &progress;

    TranscodeLeg leg;
    leg.path = input;
    if (info.hasVideo) {
        leg.useVideo = true;
        std::string vf = "trim=start=" + fmtNum(startSec);
        if (endSec > 0) vf += ":end=" + fmtNum(endSec);
        leg.videoChain = vf + ",setpts=PTS-STARTPTS";
    }
    if (info.hasAudio) {
        leg.useAudio = true;
        std::string af = "atrim=start=" + fmtNum(startSec);
        if (endSec > 0) af += ":end=" + fmtNum(endSec);
        leg.audioChain = af + ",asetpts=PTS-STARTPTS";
    }
    job.legs.push_back(std::move(leg));

    const std::string outExt = format.empty() ? extOf(output) : format;
    if (info.hasVideo) {
        job.videoEncName = pickVideoEncoder(outExt, err);
        if (job.videoEncName.empty()) return false;
    }
    if (info.hasAudio) {
        job.audioEncName = pickAudioEncoder(outExt, &job.audioSampleFmt, &job.audioBitrate, &job.audioRateHint, err);
        if (job.audioEncName.empty()) return false;
    }
    return runTranscode(job, err);
}

// Split: two remux passes — output = [start,end), output+".part2" = [end,EOF).
// Falls back to frame-accurate re-encode when the cut is not keyframe-aligned.
static bool runSplit(const Request& req, const CompiledOps& o,
                     double srcDurSec, const ProgressFn& progress, std::string& err) {
    stt::ProgressReporter reporter(progress);
    reporter.start();
    RemuxJob part1;
    part1.input = req.inputs[0];
    part1.output = req.output;
    part1.containerFormat = req.format;
    part1.startSec = o.splitStart;
    part1.endSec = o.splitEnd;
    ProgressFn part1Fn = [&](float p) { return reporter.poll(p * 0.5F); };
    part1.progress = &part1Fn;
    const bool part1Ok = runRemux(part1, err);
    if (!part1Ok && err.find("keyframe") == std::string::npos) return false;

    const std::string part2Format = req.format.empty() ? extOf(req.output) : req.format;
    const bool emptyPart2 = srcDurSec > 0 && o.splitEnd >= srcDurSec;
    if (!part1Ok) {
        LOG_W(kTag, "split: cut is not keyframe-aligned, re-encoding both parts");
        if (!runTrimTranscode(req.inputs[0], req.output, o.splitStart, o.splitEnd,
                              part1.containerFormat, part1Fn, err)) {
            return false;
        }
        if (emptyPart2) { reporter.finish(); return true; }
        ProgressFn part2Fn = [&](float p) { return reporter.poll(0.5F + p * 0.5F); };
        return runTrimTranscode(req.inputs[0], req.output + ".part2", o.splitEnd, -1.0,
                                part2Format, part2Fn, err);
    }

    if (emptyPart2) {
        LOG_I(kTag, "split: end >= duration, skipping empty part2");
        reporter.finish();
        return true;
    }
    RemuxJob part2;
    part2.input = req.inputs[0];
    part2.output = req.output + ".part2";
    // ".part2" is not a known container suffix — pin the format explicitly.
    part2.containerFormat = part2Format;
    part2.startSec = o.splitEnd;
    part2.endSec = -1.0;
    ProgressFn part2Fn = [&](float p) { return reporter.poll(0.5F + p * 0.5F); };
    part2.progress = &part2Fn;
    if (!runRemux(part2, err)) {
        if (err.find("keyframe") != std::string::npos) {
            LOG_W(kTag, "split: part2 cut is not keyframe-aligned, re-encoding part2");
            return runTrimTranscode(req.inputs[0], req.output + ".part2", o.splitEnd, -1.0,
                                    part2Format, part2Fn, err);
        }
        return false;
    }
    reporter.finish();
    return true;
}

// Plain concat via the concat demuxer (stream copy) — needs a temp list file.
static bool runConcatDemuxer(const std::vector<std::string>& files,
                             const std::string& output, const std::string& format,
                             const ProgressFn& progress, std::string& err) {
    const std::string listPath = output + ".concat.list";
    {
        std::ofstream list(listPath, std::ios::out | std::ios::trunc);
        if (!list.is_open()) { err = "concat: cannot write list file " + listPath; return false; }
        for (const std::string& f : files) {
            std::string esc = f;
            std::string::size_type pos = 0;
            while ((pos = esc.find('\'', pos)) != std::string::npos) {
                esc.replace(pos, 1, "'\\''");
                pos += 4;
            }
            list << "file '" << esc << "'\n";
        }
    }
    RemuxJob job;
    job.input = listPath;
    job.output = output;
    job.containerFormat = format;
    job.inputFormat = "concat";
    job.progress = &progress;
    const bool ok = runRemux(job, err);
    std::remove(listPath.c_str());
    return ok;
}

// Concat with a transition (xfade + acrossfade), or filter-based concat when
// inputs don't match. All inputs normalized to the first file's geometry.
static bool runConcatTranscode(const Request& req, const CompiledOps& o,
                               const ProgressFn& progress, std::string& err) {
    const std::vector<std::string>& files = o.concatFiles;
    if (files.size() < 2) { err = "concat: need at least 2 files"; return false; }

    std::vector<StreamInfo> infos;
    infos.reserve(files.size());
    for (const std::string& f : files) {
        StreamInfo si = probeStreams(f);
        if (!si.ok || !si.hasVideo) {
            err = "concat: '" + f + "' is not a readable video file";
            return false;
        }
        infos.push_back(std::move(si));
    }

    const StreamInfo& first = infos[0];
    // Normalize the shared geometry to even values up front: every leg is
    // scaled to (outW,outH) and yuv420p encoders reject odd dimensions.
    int outW = toEven(first.width);
    int outH = toEven(first.height);
    if (outW <= 0) outW = 640;
    if (outH <= 0) outH = 360;
    double outFps = first.fps.num > 0 && first.fps.den > 0 ? av_q2d(first.fps) : 25.0;
    if (req.preview) { outW = 360; outH = toEven(static_cast<int>(360.0 * first.height / std::max(1, first.width))); outFps = 12.0; }

    const bool useTransition = !o.concatTransition.empty() && o.concatTransition != "none";
    const double D = o.concatTransitionDur;
    double total = 0.0;
    for (const StreamInfo& si : infos) total += (si.durSec > 0 ? si.durSec : 1.0);
    if (useTransition) total -= D * static_cast<double>(files.size() - 1);
    const bool allHaveAudio = std::all_of(infos.begin(), infos.end(),
        [](const StreamInfo& si) { return si.hasAudio; });

    TranscodeJob job;
    job.outputPath = req.output;
    job.containerFormat = req.format;
    job.outVideo = true;
    job.outAudio = allHaveAudio;
    job.videoGoverns = true;
    job.progressMode = kProgressOutputPts;
    job.totalDurSec = std::max(0.1, total);
    job.progressFn = &progress;
    job.crf = req.preview ? 30.0 : (o.crf > 0 ? o.crf : 23.0);
    job.preset = req.preview ? "ultrafast" : (o.preset.empty() ? "medium" : o.preset);

    const std::string normVideo = "settb=AVTB,fps=" + fmtNum(outFps) +
        ",scale=" + std::to_string(outW) + ":" + std::to_string(outH) +
        ",setsar=1,format=yuv420p";

    // Legs: decode video (+audio when all inputs have it).
    for (size_t i = 0; i < files.size(); i++) {
        TranscodeLeg leg;
        leg.path = files[i];
        leg.useVideo = true;
        leg.videoComplex = true;
        leg.useAudio = allHaveAudio;
        leg.audioComplex = allHaveAudio;
        job.legs.push_back(std::move(leg));
    }

    // Complex video chain: normalized legs joined by xfade (transition) or
    // the concat filter (no transition).
    std::string vchain;
    if (useTransition) {
        std::vector<std::string> vid;
        for (size_t i = 0; i < files.size(); i++) {
            vid.push_back("[in" + std::to_string(i) + "]" + normVideo + "[v" + std::to_string(i) + "]");
        }
        double cum = infos[0].durSec > 0 ? infos[0].durSec : 1.0;
        std::string acc = "v0";
        for (size_t i = 1; i < files.size(); i++) {
            const double offset = std::max(0.0, cum - D);
            const std::string next = "v" + std::to_string(i);
            const std::string joined = "v" + std::to_string(i) + "j";
            vid.push_back("[" + acc + "][" + next + "]xfade=transition=" +
                o.concatTransition + ":duration=" + fmtNum(D) +
                ":offset=" + fmtNum(offset) + "[" + joined + "]");
            acc = joined;
            cum += (infos[i].durSec > 0 ? infos[i].durSec : 1.0) - D;
        }
        for (const std::string& s : vid) vchain += s + ";";
        vchain += "[" + acc + "]null";
    } else {
        std::string heads;
        for (size_t i = 0; i < files.size(); i++) {
            heads += "[in" + std::to_string(i) + "]" + normVideo + "[v" + std::to_string(i) + "];";
        }
        std::string joins;
        for (size_t i = 0; i < files.size(); i++) joins += "[v" + std::to_string(i) + "]";
        vchain = heads + joins + "concat=n=" + std::to_string(files.size()) + ":v=1:a=0";
    }
    job.complexVideo = vchain;

    if (allHaveAudio) {
        const std::string normAudio =
            "asetpts=N/SR/TB,aformat=sample_rates=48000:sample_fmts=fltp:channel_layouts=stereo";
        if (useTransition) {
            std::vector<std::string> aud;
            for (size_t i = 0; i < files.size(); i++) {
                aud.push_back("[in" + std::to_string(i) + "]" + normAudio + "[a" + std::to_string(i) + "]");
            }
            std::string acc = "a0";
            for (size_t i = 1; i < files.size(); i++) {
                const std::string next = "a" + std::to_string(i);
                const std::string joined = "a" + std::to_string(i) + "j";
                aud.push_back("[" + acc + "][" + next + "]acrossfade=d=" + fmtNum(D) + "[" + joined + "]");
                acc = joined;
            }
            for (const std::string& s : aud) job.complexAudio += s + ";";
            job.complexAudio += "[" + acc + "]anull";
        } else {
            std::string heads;
            for (size_t i = 0; i < files.size(); i++) {
                heads += "[in" + std::to_string(i) + "]" + normAudio + "[a" + std::to_string(i) + "];";
            }
            std::string joins;
            for (size_t i = 0; i < files.size(); i++) joins += "[a" + std::to_string(i) + "]";
            job.complexAudio = heads + joins + "concat=n=" + std::to_string(files.size()) + ":v=0:a=1";
        }
        job.audioSampleFmt = AV_SAMPLE_FMT_FLTP;
    }

    LOG_I(kTag, "concat: %zu files, transition=%s, allAudio=%d", files.size(),
          useTransition ? o.concatTransition.c_str() : "none", allHaveAudio ? 1 : 0);
    return runTranscode(job, err);
}

// Generic single-input path (filter chains + passthrough smart-copy).
static bool runSingleInput(const Request& req, const CompiledOps& o,
                           const StreamInfo& info, const ProgressFn& progress,
                           std::string& err) {
    const bool hasVideo = info.hasVideo;
    const bool hasAudio = info.hasAudio && !o.stripAudio;

    // Solo remux-able op sets take the stream-copy fast path.
    bool remuxOnly = true;
    for (const Op& op : req.ops) {
        if (op.name != "trim" && op.name != "convert" && op.name != "strip_audio") {
            remuxOnly = false;
            break;
        }
    }
    if (remuxOnly && !req.preview) {
        RemuxJob job;
        job.input = req.inputs[0];
        job.output = req.output;
        job.containerFormat = o.containerSet ? o.containerFormat : req.format;
        job.stripAudio = o.stripAudio;
        job.startSec = o.trimStart;
        job.endSec = o.trimEnd;
        ProgressFn remuxProgress = progress;
        job.progress = &remuxProgress;
        if (runRemux(job, err)) return true;
        LOG_W(kTag, "remux path failed (%s), falling back to transcode", err.c_str());
        err.clear();
    }

    const std::string outExt = o.containerSet ? o.containerFormat
        : (req.format.empty() ? extOf(req.output) : req.format);

    TranscodeJob job;
    job.outputPath = req.output;
    job.containerFormat = o.containerSet ? o.containerFormat : req.format;
    job.outVideo = hasVideo;
    job.outAudio = hasAudio;
    job.videoGoverns = false;
    job.progressFn = &progress;
    job.crf = req.preview ? 30.0 : (o.crf > 0 ? o.crf : 23.0);
    job.preset = req.preview ? "ultrafast" : (o.preset.empty() ? "medium" : o.preset);

    TranscodeLeg leg;
    leg.path = req.inputs[0];
    leg.videoChain = o.videoChain;
    leg.audioChain = o.audioChain;
    // An explicit container swap that failed to remux must re-encode.
    const bool videoFilters = !o.videoChain.empty() || o.forceVideoEncode || o.containerSet;
    // The beep op mixes a synthesized sine into the audio, so the audio is
    // always routed through the (complex) graph even when otherwise untouched.
    const bool audioFilters = !o.audioChain.empty() || o.forceAudioEncode ||
        o.containerSet || o.beepOp;
    if (hasVideo) {
        if (videoFilters) {
            leg.useVideo = true;
            leg.videoPassthrough = false;
        } else {
            leg.useVideo = false;
            leg.videoPassthrough = true;
        }
    }
    if (hasAudio) {
        if (audioFilters) {
            leg.useAudio = true;
            leg.audioPassthrough = false;
        } else {
            leg.useAudio = false;
            leg.audioPassthrough = true;
        }
    }
    job.legs.push_back(std::move(leg));

    // Censor beep: complex chain over the input audio (or beep-only when the
    // input is silent). Audio complexity must be declared on the leg AFTER it
    // is moved into the job.
    if (o.beepOp) {
        job.outAudio = true;
        job.complexAudio = buildBeepChain(o, hasAudio);
        if (hasAudio) job.legs[0].audioComplex = true;
    }

    // Progress strategy per the spec: input timestamps for trim/speed/reverse,
    // processed packets otherwise, bytes when stream-copying.
    if ((o.trimOp || o.speedOp || o.reverseOp) && hasVideo) {
        job.progressMode = kProgressInputPts;
        if (o.trimOp) {
            job.progressBaseSec = o.trimStart;
            const double effEnd = (o.trimEnd > 0 && info.durSec > 0 && o.trimEnd < info.durSec)
                ? o.trimEnd : info.durSec;
            job.progressSpanSec = std::max(0.1, effEnd - o.trimStart);
        } else {
            job.progressBaseSec = 0.0;
            job.progressSpanSec = std::max(0.1, info.durSec);
        }
    } else if (!videoFilters && hasVideo) {
        job.progressMode = kProgressBytes;
    } else if (hasVideo) {
        job.progressMode = kProgressPackets;
        const double fps = info.fps.num > 0 && info.fps.den > 0 ? av_q2d(info.fps) : 25.0;
        job.estVideoPackets = std::max(1.0, info.durSec * fps);
    } else if (hasAudio) {
        job.progressMode = kProgressPackets;
        const double sr = info.sampleRate > 0 ? info.sampleRate : 48000.0;
        job.estAudioPackets = std::max(1.0, info.durSec * sr / 1024.0);
    }

    // Encoder names for non-default containers.
    if (hasVideo) {
        job.videoEncName = pickVideoEncoder(outExt, err);
        if (job.videoEncName.empty()) return false;
    }
    if (hasAudio) {
        job.audioEncName = pickAudioEncoder(outExt, &job.audioSampleFmt, &job.audioBitrate, &job.audioRateHint, err);
        if (job.audioEncName.empty()) return false;
    }

    return runTranscode(job, err);
}

// replace_audio: video from inputs[0], audio replaced by inputs[1].
//   loop: audio is looped (aloop over its full duration) until the video ends.
//   cut:  audio plays once; video keeps its length, silence after audio ends.
static bool runReplaceAudio(const Request& req, const CompiledOps& o,
                            const StreamInfo& info, const ProgressFn& progress,
                            std::string& err) {
    if (!info.hasVideo) { err = "replace_audio: primary input has no video stream"; return false; }
    const StreamInfo audioInfo = probeStreams(o.replaceAudioPath);
    if (!audioInfo.ok || !audioInfo.hasAudio) {
        err = "replace_audio: '" + o.replaceAudioPath + "' has no audio stream";
        return false;
    }

    TranscodeJob job;
    job.outputPath = req.output;
    job.containerFormat = req.format;
    job.outVideo = true;
    job.outAudio = true;
    job.videoGoverns = true;  // output length = video length (both modes)
    job.progressMode = kProgressInputPts;
    job.progressBaseSec = o.trimOp ? o.trimStart : 0.0;
    job.progressSpanSec = std::max(0.1, info.durSec - (o.trimOp ? o.trimStart : 0.0));
    job.progressFn = &progress;
    job.crf = req.preview ? 30.0 : (o.crf > 0 ? o.crf : 23.0);
    job.preset = req.preview ? "ultrafast" : (o.preset.empty() ? "medium" : o.preset);

    TranscodeLeg videoLeg;
    videoLeg.path = req.inputs[0];
    videoLeg.videoChain = o.videoChain;
    // Stream-copy the video when nothing touches it (the reference adapter
    // uses -c:v copy for replace_audio).
    videoLeg.useVideo = !o.videoChain.empty() || req.preview || o.forceVideoEncode;
    videoLeg.videoPassthrough = !videoLeg.useVideo;
    job.legs.push_back(std::move(videoLeg));

    TranscodeLeg audioLeg;
    audioLeg.path = o.replaceAudioPath;
    audioLeg.useAudio = true;
    audioLeg.audioChain = o.audioChain;
    // Loop mode rewinds the audio input at EOF with a monotonic pts offset
    // (see feedLeg) — equivalent to `-stream_loop -1 -shortest` with the
    // video governing the output length. Both modes cap the audio at the
    // video's end so the output never runs past the video.
    audioLeg.loopAudio = (o.replaceAudioMode == "loop");
    audioLeg.feedCapSec = info.durSec > 0 ? info.durSec : -1.0;
    job.legs.push_back(std::move(audioLeg));
    if (videoLeg.videoPassthrough) job.progressMode = kProgressBytes;

    const std::string outExt = req.format.empty() ? extOf(req.output) : req.format;
    job.videoEncName = pickVideoEncoder(outExt, err);
    if (job.videoEncName.empty()) return false;
    job.audioEncName = pickAudioEncoder(outExt, &job.audioSampleFmt, &job.audioBitrate, &job.audioRateHint, err);
    if (job.audioEncName.empty()) return false;

    return runTranscode(job, err);
}

// merge_audio: overlay inputs[1]'s audio over the existing track (amix).
static bool runMergeAudio(const Request& req, const CompiledOps& o,
                          const StreamInfo& info, const ProgressFn& progress,
                          std::string& err) {
    if (!info.hasVideo) { err = "merge_audio: primary input has no video stream"; return false; }
    if (!info.hasAudio) { err = "merge_audio: primary input has no audio stream"; return false; }
    const StreamInfo overlayInfo = probeStreams(o.mergeAudioPath);
    if (!overlayInfo.ok || !overlayInfo.hasAudio) {
        err = "merge_audio: '" + o.mergeAudioPath + "' has no audio stream";
        return false;
    }

    TranscodeJob job;
    job.outputPath = req.output;
    job.containerFormat = req.format;
    job.outVideo = true;
    job.outAudio = true;
    job.videoGoverns = false;
    job.progressMode = kProgressPackets;
    const double fps = info.fps.num > 0 && info.fps.den > 0 ? av_q2d(info.fps) : 25.0;
    job.estVideoPackets = std::max(1.0, info.durSec * fps);
    job.progressFn = &progress;
    job.crf = req.preview ? 30.0 : (o.crf > 0 ? o.crf : 23.0);
    job.preset = req.preview ? "ultrafast" : (o.preset.empty() ? "medium" : o.preset);

    TranscodeLeg mainLeg;
    mainLeg.path = req.inputs[0];
    mainLeg.videoChain = o.videoChain;
    // Stream-copy the video when nothing touches it (mirrors the reference
    // adapter's -c:v copy for audio-overlay jobs).
    mainLeg.useVideo = !o.videoChain.empty() || req.preview || o.forceVideoEncode;
    mainLeg.videoPassthrough = !mainLeg.useVideo;
    mainLeg.useAudio = true;
    mainLeg.audioComplex = true;
    job.legs.push_back(std::move(mainLeg));

    TranscodeLeg overlayLeg;
    overlayLeg.path = o.mergeAudioPath;
    overlayLeg.useAudio = true;
    overlayLeg.audioComplex = true;
    job.legs.push_back(std::move(overlayLeg));

    std::string normAudio =
        "asetpts=N/SR/TB,aformat=sample_rates=48000:sample_fmts=fltp:channel_layouts=stereo";
    std::string a0 = "asetpts=N/SR/TB";
    if (!o.audioChain.empty()) a0 += "," + o.audioChain;
    a0 += ",aformat=sample_rates=48000:sample_fmts=fltp:channel_layouts=stereo";
    job.complexAudio =
        "[in0]" + a0 + "[a0];" +
        "[in1]" + normAudio + "[a1];" +
        "[a0][a1]amix=inputs=2:duration=first";
    job.audioSampleFmt = AV_SAMPLE_FMT_FLTP;

    const std::string outExt = req.format.empty() ? extOf(req.output) : req.format;
    job.videoEncName = pickVideoEncoder(outExt, err);
    if (job.videoEncName.empty()) return false;
    job.audioEncName = pickAudioEncoder(outExt, &job.audioSampleFmt, &job.audioBitrate, &job.audioRateHint, err);
    if (job.audioEncName.empty()) return false;

    return runTranscode(job, err);
}

// extract_audio: audio-only transcode; audio-affecting ops apply.
static bool runExtractAudio(const Request& req, const CompiledOps& o,
                            const StreamInfo& info, const ProgressFn& progress,
                            std::string& err) {
    if (!info.hasAudio) { err = "extract_audio: input has no audio stream"; return false; }

    TranscodeJob job;
    job.outputPath = req.output;
    job.containerFormat = req.format;
    job.outVideo = false;
    job.outAudio = true;
    job.videoGoverns = false;
    job.progressMode = kProgressPackets;
    const double sr = info.sampleRate > 0 ? info.sampleRate : 48000.0;
    job.estAudioPackets = std::max(1.0, info.durSec * sr / 1024.0);
    job.progressFn = &progress;

    TranscodeLeg leg;
    leg.path = req.inputs[0];
    leg.audioChain = o.audioChain;
    leg.useAudio = true;
    job.legs.push_back(std::move(leg));

    // Censor beep on an audio extraction: same chain, video absent.
    if (o.beepOp) {
        job.complexAudio = buildBeepChain(o, true);
        job.legs[0].audioComplex = true;
    }

    const std::string outExt = o.containerSet ? o.containerFormat
        : (req.format.empty() ? extOf(req.output) : req.format);
    job.audioEncName = pickAudioEncoder(outExt, &job.audioSampleFmt, &job.audioBitrate, &job.audioRateHint, err);
    if (job.audioEncName.empty()) return false;

    return runTranscode(job, err);
}

#endif  // FFMPEG_AVAILABLE

// =============================================================================
// runJsonImpl — the synchronous request dispatcher.
// =============================================================================
std::string runJsonImpl(const std::string& requestJson) {
#if FFMPEG_AVAILABLE
    try {
        Request req;
        std::string err;
        if (!parseRequest(requestJson, req, err)) {
            return buildErrorJson("invalid request: " + err);
        }
        if (req.inputs.empty() || req.output.empty()) {
            return buildErrorJson("request requires inputs[] and output");
        }

        LOG_I(kTag, "runJson: input=%s output=%s ops=%zu preview=%d",
              req.inputs[0].c_str(), req.output.c_str(), req.ops.size(), req.preview ? 1 : 0);

        ProgressWriter writer(req.progressFile);
        ProgressFn progress = [&writer](float p) -> bool {
            // Cooperative cancellation for every decode/encode/remux loop:
            // returning false here makes each runner take its existing
            // "cancelled" exit path. Legacy calls (no session) never fire.
            if (MediaSession::currentCancelled()) return false;
            writer.update(p);
            return true;
        };

        // Probe the primary input once and reuse it across dispatch.
        const StreamInfo info = probeStreams(req.inputs[0]);
        if (!info.ok) {
            std::string reason = "unreadable container";
            std::string refined;
            if (!validateInputFile(req.inputs[0], refined)) reason = refined;
            const std::string msg = "cannot open input " + req.inputs[0] + ": " + reason;
            writer.error(msg);
            return buildErrorJson(msg);
        }
        const bool hasVideo = info.hasVideo;
        // Audio-affecting ops on replace_audio/merge_audio target files other
        // than the primary input, so treat audio as present for compilation.
        bool wantsAudio = info.hasAudio;
        for (const Op& op : req.ops) {
            if (op.name == "replace_audio" || op.name == "merge_audio") { wantsAudio = true; break; }
        }
        const bool hasAudio = wantsAudio;

        CompiledOps o;
        if (!compileOps(req, hasVideo, hasAudio, info.durSec, o, err)) {
            writer.error(err);
            return buildErrorJson(err);
        }

        // Pre-flight EVERY file the job will read (primary inputs plus the
        // concat/replace/merge op targets) before any graph is built. Each
        // bad file gets its own reason; the concat op falls back to
        // req.inputs when it carries no explicit file list, which is already
        // in the validated set.
        {
            std::vector<std::string> files = req.inputs;
            if (o.concatFiles.size() < 2 && req.inputs.size() >= 2) {
                files = req.inputs;  // concat fallback set
            }
            for (const std::string& f : o.concatFiles) files.push_back(f);
            if (!o.replaceAudioPath.empty()) files.push_back(o.replaceAudioPath);
            if (!o.mergeAudioPath.empty()) files.push_back(o.mergeAudioPath);
            std::string problems;
            for (const std::string& f : files) {
                std::string reason;
                if (!validateInputFile(f, reason)) {
                    if (!problems.empty()) problems += "; ";
                    problems += f + " (" + reason + ")";
                }
            }
            if (!problems.empty()) {
                const std::string msg = "invalid input(s): " + problems;
                LOG_E(kTag, "runJson: %s", msg.c_str());
                writer.error(msg);
                return buildErrorJson(msg);
            }
        }

        if (req.preview) applyPreview(o, hasVideo);

        bool ok = false;
        if (o.thumbnailOp) {
            ok = runThumbnail(req.inputs[0], o.thumbTime, req.output, err);
        } else if (o.gifOp) {
            ok = runGif(req.inputs[0], o.gifStart, o.gifDuration, o.gifFps, o.gifWidth,
                        req.output, progress, err);
        } else if (o.splitOp) {
            ok = runSplit(req, o, info.durSec, progress, err);
        } else if (o.replaceAudioOp) {
            ok = runReplaceAudio(req, o, info, progress, err);
        } else if (o.mergeAudioOp) {
            ok = runMergeAudio(req, o, info, progress, err);
        } else if (o.concatOp) {
            // Use the concat op's file list (falls back to request inputs).
            std::vector<std::string> files = o.concatFiles;
            if (files.size() < 2 && req.inputs.size() >= 2) {
                files = req.inputs;
                o.concatFiles = files;
            }
            const bool useTransition = !o.concatTransition.empty() && o.concatTransition != "none";
            if (!useTransition) {
                // Stream-copy demuxer when every input matches in codec/geometry.
                bool match = true;
                StreamInfo ref = files.empty() ? StreamInfo{} : probeStreams(files[0]);
                for (size_t i = 1; i < files.size() && match; i++) {
                    const StreamInfo si = probeStreams(files[i]);
                    match = si.ok && ref.ok && si.hasVideo == ref.hasVideo &&
                        si.vCodec == ref.vCodec && si.aCodec == ref.aCodec &&
                        si.width == ref.width && si.height == ref.height &&
                        si.sampleRate == ref.sampleRate;
                    ref = std::move(si);
                }
                if (files.size() >= 2 && match) {
                    ok = runConcatDemuxer(files, req.output, req.format, progress, err);
                } else {
                    LOG_I(kTag, "concat: inputs differ, using filter-based concat");
                    ok = runConcatTranscode(req, o, progress, err);
                }
            } else {
                ok = runConcatTranscode(req, o, progress, err);
            }
        } else if (o.extractAudioOp) {
            ok = runExtractAudio(req, o, info, progress, err);
        } else {
            ok = runSingleInput(req, o, info, progress, err);
        }

        if (!ok) {
            if (err.empty()) err = "unknown error";
            LOG_E(kTag, "runJson failed: %s", err.c_str());
            writer.error(err);
            return buildErrorJson(err);
        }
        writer.done(req.output);
        return buildDoneJson(req.output);
    } catch (const std::exception& e) {
        const std::string msg = std::string("internal error: ") + e.what();
        LOG_E(kTag, "%s", msg.c_str());
        return buildErrorJson(msg);
    } catch (...) {
        return buildErrorJson("internal error: unknown exception");
    }
#else
    (void)requestJson;
    return buildErrorJson("FFmpeg not available in this build");
#endif
}

}  // namespace

// Hand the JavaVM to FFmpeg so h264_mediacodec can reach MediaCodec through
// JNI. Called from JNI_OnLoad (common_jni_bridge.cpp) via a weak symbol so
// non-FFmpeg builds still link; Android-only (desktop/host ffmpeg has no
// jni.h glue — hw encode simply stays unavailable there).
#if FFMPEG_AVAILABLE && defined(__ANDROID__)
extern "C" {
#include <libavcodec/jni.h>
}

int hearth_media_set_java_vm(void* vm) { return av_jni_set_java_vm(vm, nullptr); }
#else
int hearth_media_set_java_vm(void* vm) { (void)vm; return 0; }
#endif

std::string probeJson(const std::string& path) { return probeJsonImpl(path); }
std::string runRawImpl(const std::string& requestJson);  // defined below

std::string runJson(const std::string& requestJson) {
    // The FREE FFMPEG raw box speaks {"type":"raw","argv":[...]}.
    if (requestJson.find("\"type\":\"raw\"") != std::string::npos) {
        return runRawImpl(requestJson);
    }
    return runJsonImpl(requestJson);
}

std::string runJsonV2(const std::string& requestJson) {
#if FFMPEG_AVAILABLE
    try {
        // Optional V2 fields — see media_engine.h. Absent all three, this is
        // a legacy request and must be byte-identical to runJson.
        json::Value root;
        std::string parseErr;
        int progressFd = -1;
        int cancelFd = -1;
        bool hwEncode = false;
        bool hasAny = false;
        if (json::Parser::parse(requestJson, root, parseErr) && root.isObject()) {
            const json::Value* field = root.find("progress_fd");
            if (field && field->type == json::Value::Type::kNumber) {
                progressFd = static_cast<int>(field->number);
                hasAny = true;
            }
            field = root.find("cancel_fd");
            if (field && field->type == json::Value::Type::kNumber) {
                cancelFd = static_cast<int>(field->number);
                hasAny = true;
            }
            field = root.find("hw_encode");
            if (field && field->type == json::Value::Type::kBool) {
                hwEncode = field->boolean;
                hasAny = true;
            }
        }
        if (!hasAny) return runJson(requestJson);

        MediaSession session(progressFd, cancelFd, hwEncode);
        session.start();  // cancel-fd poller (no-op without a cancel fd)
        MediaSession::Current current(&session);
        session.pipe().reportPreparing();
        const std::string result = runJson(requestJson);
        if (session.cancelled()) {
            session.pipe().reportCancelled();
            return R"({"status":"CANCELLED"})";
        }
        return result;
    } catch (const std::exception& e) {
        return buildErrorJson(std::string("internal error: ") + e.what());
    } catch (...) {
        return buildErrorJson("internal error: unknown exception");
    }
#else
    (void)requestJson;
    return buildErrorJson("FFmpeg not available in this build");
#endif
}

// ── raw argv runner (free ffmpeg box) ───────────────────────────────────────
// Parses the documented flag subset and maps it onto the engine's existing
// remux (copy/trim) and transcode (filters/re-encode) runners.
struct RawParsed {
    std::vector<std::string> inputs;
    double startSec = -1.0;
    double durationSec = -1.0;
    std::string videoChain;
    std::string audioChain;
    std::string filterComplex;   // raw -filter_complex graph
    std::vector<std::string> maps;  // -map specs in order ("[v]", "0:v", "1:a")
    bool shortest = false;
    bool videoCopy = false;
    bool audioCopy = false;
    std::string container;
    double crf = -1.0;
    std::string preset;
    std::string output;
    std::string progressFile;
};

static bool parseRawArgv(const std::string& json, RawParsed& out, std::string& err) {
    const size_t argvAt = json.find("\"argv\"");
    if (argvAt == std::string::npos) { err = "raw request has no argv array"; return false; }
    size_t i = json.find('[', argvAt);
    if (i == std::string::npos) { err = "raw argv is not an array"; return false; }
    std::vector<std::string> argv;
    i++;
    while (i < json.size()) {
        while (i < json.size() && (json[i] == ' ' || json[i] == ',' || json[i] == '\n' || json[i] == '\t')) i++;
        if (i >= json.size() || json[i] == ']') break;
        if (json[i] != '"') { err = "raw argv entries must be strings"; return false; }
        i++;
        std::string token;
        while (i < json.size() && json[i] != '"') {
            if (json[i] == '\\' && i + 1 < json.size()) {
                i++;
                switch (json[i]) {
                    case 'n': token += '\n'; break;
                    case 't': token += '\t'; break;
                    case 'r': token += '\r'; break;
                    default: token += json[i]; break;
                }
            } else {
                token += json[i];
            }
            i++;
        }
        if (i >= json.size()) { err = "unterminated string in raw argv"; return false; }
        i++;
        argv.push_back(token);
    }
    const size_t progAt = json.find("\"progress_file\"");
    if (progAt != std::string::npos) {
        const size_t colon = json.find(':', progAt);
        const size_t q1 = json.find('"', colon);
        const size_t q2 = q1 == std::string::npos ? std::string::npos : json.find('"', q1 + 1);
        if (q1 != std::string::npos && q2 != std::string::npos) {
            out.progressFile = json.substr(q1 + 1, q2 - q1 - 1);
        }
    }
    for (size_t a = 0; a < argv.size(); a++) {
        const std::string& t = argv[a];
        auto next = [&](const char* flag) -> std::string {
            if (a + 1 < argv.size()) return argv[++a];
            err = std::string("flag ") + flag + " needs a value";
            return std::string();
        };
        if (t == "-i") out.inputs.push_back(next("-i"));
        else if (t == "-ss") out.startSec = atof(next("-ss").c_str());
        else if (t == "-t") out.durationSec = atof(next("-t").c_str());
        else if (t == "-to") {
            const double to = atof(next("-to").c_str());
            if (out.startSec >= 0) out.durationSec = to - out.startSec;
            else { out.startSec = 0; out.durationSec = to; }
        }
        else if (t == "-vf") out.videoChain = next("-vf");
        else if (t == "-af") out.audioChain = next("-af");
        else if (t == "-c:v" || t == "-vcodec") out.videoCopy = (next("-c:v") == "copy");
        else if (t == "-c:a" || t == "-acodec") out.audioCopy = (next("-c:a") == "copy");
        else if (t == "-f") out.container = next("-f");
        else if (t == "-crf") out.crf = atof(next("-crf").c_str());
        else if (t == "-preset") out.preset = next("-preset");
        else if (t == "-filter_complex" || t == "-lavfi") out.filterComplex = next("-filter_complex");
        else if (t == "-map") out.maps.push_back(next("-map"));
        else if (t == "-shortest") out.shortest = true;
        else if (t == "-y" || t == "-n" || t == "-hide_banner" || t == "-stats") { /* accepted */ }
        else if (t == "-loglevel") (void)next("-loglevel");
        else if (t == "-b:v" || t == "-b:a" || t == "-maxrate" || t == "-bufsize") (void)next(t.c_str());
        else if (!t.empty() && t[0] == '-') {
            err = "unsupported ffmpeg flag '" + t +
                "' — the free box runs the documented subset (inputs, trim, "
                "filters, codecs, container, quality)";
            return false;
        }
        else out.output = t;
    }
    if (out.inputs.empty()) { err = "no -i input given"; return false; }
    if (out.output.empty()) { err = "no output file given (the last argument)"; return false; }
    return true;
}

std::string runRawImpl(const std::string& requestJson) {
#if FFMPEG_AVAILABLE
    try {
        RawParsed raw;
        std::string err;
        if (!parseRawArgv(requestJson, raw, err)) {
            return buildErrorJson("raw: " + err);
        }
        ProgressWriter writer(raw.progressFile);
        ProgressFn progress = [&writer](float p) -> bool { writer.update(p); return true; };

        // ── Multi-input / -filter_complex path ─────────────────────────
        // Translates ffmpeg label syntax into the engine's complex chains:
        //   [i:v] → [in{i}] in the VIDEO graph, [i:a] → [in{i}] in the AUDIO
        //   graph (separate graphs, same local names — no collision), the
        //   mapped/final label terminates with null/anull into the sink.
        // ── Multi-input / -filter_complex path (deterministic contract) ──
        // Templates MUST end their graph with a mapped label (-map "[v]"
        // or "[a]"). Translation: [i:v]→[in{i}] (video graph), [i:a]→[in{i}]
        // (audio graph — separate graph, same local names). A segment is
        // AUDIO iff it references an [j:a] stream or an audio-only filter.
        // The mapped label terminates with null/anull into the sink.
        if (!raw.filterComplex.empty()) {
            std::string mapped;
            for (auto& m : raw.maps) {
                if (m.size() > 2 && m.front() == '[' && m.back() == ']') {
                    mapped = m.substr(1, m.size() - 2);
                }
            }
            static const char* kAudioFilters[] = {
                "amix", "acrossfade", "sidechaincompress", "afade", "loudnorm",
                "anull", "aformat", "atempo", "aresample", "volume", "adelay",
                "aloop", "aevalsrc", "asplit", "amerge",
            };
            auto isAudioSeg = [&](const std::string& seg) {
                if (seg.find(":a]") != std::string::npos) return true;
                for (const char* f : kAudioFilters) {
                    if (seg.find(f) != std::string::npos) return true;
                }
                return false;
            };
            // split ';' (respecting nothing else — labels/graphs never use ';')
            std::vector<std::string> segs;
            {
                std::string cur;
                for (char c : raw.filterComplex) {
                    if (c == ';') { segs.push_back(cur); cur.clear(); }
                    else cur += c;
                }
                if (!cur.empty()) segs.push_back(cur);
            }
            std::string vGraph, aGraph, vEnd, aEnd;
            for (auto& seg0 : segs) {
                std::string tr = seg0;
                const bool audio = isAudioSeg(seg0);
                                for (size_t k = 0; k < raw.inputs.size(); k++) {
                    const std::string vi = "[" + std::to_string(k) + ":v]";
                    const std::string ai = "[" + std::to_string(k) + ":a]";
                    const std::string rv = "[in" + std::to_string(k) + "]";
                    if (!audio) {
                        size_t at;
                        while ((at = tr.find(vi)) != std::string::npos) tr.replace(at, vi.size(), rv);
                    }
                    size_t at;
                    while ((at = tr.find(ai)) != std::string::npos) tr.replace(at, ai.size(), rv);
                }
                // this segment's output label (last [lab] if the segment ends with ']' after a filter)
                std::string outLab;
                {
                    // last bracket group
                    const size_t lastOpen = tr.rfind('[');
                    if (lastOpen != std::string::npos && tr.find(']', lastOpen) == tr.size() - 1) {
                        std::string cand = tr.substr(lastOpen + 1, tr.size() - lastOpen - 2);
                        if (cand.find(':') == std::string::npos &&
                            cand.find('=') == std::string::npos && !cand.empty()) {
                            outLab = cand;
                        }
                    }
                }
                if (audio) {
                    if (!aGraph.empty()) aGraph += ";";
                    aGraph += tr;
                    if (!outLab.empty() && outLab == mapped) aEnd = outLab;
                } else {
                    if (!vGraph.empty()) vGraph += ";";
                    vGraph += tr;
                    if (!outLab.empty() && outLab == mapped) vEnd = outLab;
                }
            }
            if (mapped.empty()) {
                return buildErrorJson(
                    "raw: multi-input graphs must end with -map \"[v]\" (or \"[a]\") — "
                    "add a final label and map it");
            }
            if (!vEnd.empty()) vGraph += ";[" + vEnd + "]null";
            if (!aEnd.empty()) aGraph += ";[" + aEnd + "]anull";

            TranscodeJob job;
            for (size_t k = 0; k < raw.inputs.size(); k++) {
                TranscodeLeg leg;
                leg.path = raw.inputs[k];
                const std::string tag = "[in" + std::to_string(k) + "]";
                leg.useVideo = vGraph.find(tag) != std::string::npos;
                leg.useAudio = aGraph.find(tag) != std::string::npos;
                leg.videoComplex = leg.useVideo;
                leg.audioComplex = leg.useAudio;
                job.legs.push_back(std::move(leg));
            }
            job.outVideo = !vGraph.empty();
            job.outAudio = !aGraph.empty();
            job.complexVideo = vGraph;
            job.complexAudio = aGraph;
            job.outputPath = raw.output;
            job.containerFormat = raw.container;
            if (raw.crf > 0) job.crf = raw.crf;
            if (!raw.preset.empty()) job.preset = raw.preset;
            job.progressFn = &progress;
            if (!runTranscode(job, err)) return buildErrorJson("raw: " + err);
            return buildDoneJson(raw.output);
        }

        const bool pureCopy = raw.videoCopy && raw.audioChain.empty() && raw.videoChain.empty();
        if (pureCopy) {
            RemuxJob job;
            job.input = raw.inputs[0];
            job.output = raw.output;
            job.containerFormat = raw.container;
            job.startSec = raw.startSec;
            if (raw.durationSec > 0) {
                job.endSec = (raw.startSec > 0 ? raw.startSec : 0) + raw.durationSec;
            }
            job.progress = &progress;
            if (!runRemux(job, err)) return buildErrorJson("raw: " + err);
            return buildDoneJson(raw.output);
        }

        TranscodeJob job;
        TranscodeLeg leg;
        leg.path = raw.inputs[0];
        leg.videoChain = raw.videoChain;
        leg.audioChain = raw.audioChain;
        const StreamInfo pi = probeStreams(raw.inputs[0]);
        if (pi.ok) {
            leg.useVideo = pi.hasVideo;
            leg.useAudio = pi.hasAudio;
        } else {
            leg.useVideo = true;
            leg.useAudio = true;
        }
        // -c:v copy with filters is impossible; re-encode when any chain exists.
        if (!raw.videoChain.empty()) leg.videoPassthrough = false;
        job.outVideo = leg.useVideo;
        job.outAudio = leg.useAudio;
        job.outputPath = raw.output;
        job.containerFormat = raw.container;
        if (raw.crf > 0) job.crf = raw.crf;
        if (!raw.preset.empty()) job.preset = raw.preset;
        job.legs.push_back(std::move(leg));
        job.progressFn = &progress;
        if (raw.startSec > 0) {
            job.progressMode = kProgressInputPts;
            job.progressBaseSec = raw.startSec;
            job.progressSpanSec = raw.durationSec > 0 ? raw.durationSec : -1.0;
        }
        if (!runTranscode(job, err)) return buildErrorJson("raw: " + err);
        return buildDoneJson(raw.output);
    } catch (const std::exception& e) {
        return buildErrorJson(std::string("raw exception: ") + e.what());
    } catch (...) {
        return buildErrorJson("raw: unknown exception");
    }
#else
    (void)requestJson;
    return buildErrorJson("FFmpeg not available in this build");
#endif
}

}  // namespace media
}  // namespace hearth

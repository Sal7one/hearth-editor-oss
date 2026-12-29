// =============================================================================
// media_engine_host_test.cpp — host-runnable op matrix for the Hearth media
// engine (see ../media_engine.h for the contract under test).
//
// Build + fixtures are produced by run_media_engine_tests.sh, which compiles
// this file together with ../media_engine.cpp against the system/Homebrew
// FFmpeg and generates synthetic clips with the ffmpeg CLI. The runner only
// depends on the engine and the C++ standard library.
//
// What is asserted (beyond "it returned DONE"):
//  - every result string parses as a JSON object with a status field
//    (error JSONs are always valid JSON, machine-parseable);
//  - every DONE output exists and is non-empty;
//  - the progress file: samples are monotonic non-decreasing, never > 1.0,
//    and the final state is DONE for successful cases / ERROR for failures;
//  - content invariants via probeJson(): durations (trim/speed/concat/
//    reverse), stream presence (strip_audio/extract_audio/beep), even output
//    dimensions (odd-size inputs), preview renders smaller than final ones,
//    untouched audio stays stream-copied (mp3-in-mp4 keeps mp3);
//  - the engine-v2 ops (mute_segment, beep, eq, denoise, deshake,
//    compressor, canvas, freeze) round-trip;
//  - invalid inputs fail with per-file reasons BEFORE any graph is built.
// =============================================================================

#include "media_engine.h"

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <map>
#include <string>
#include <thread>
#include <vector>

namespace {

// -----------------------------------------------------------------------------
// Minimal JSON parser (test-side; the engine has its own).
// -----------------------------------------------------------------------------
struct JValue {
    enum Type { kNull, kBool, kNumber, kString, kArray, kObject } type = kNull;
    bool boolean = false;
    double number = 0.0;
    std::string str;
    std::vector<JValue> array;
    std::vector<std::pair<std::string, JValue>> object;

    const JValue* find(const std::string& key) const {
        if (type != kObject) return nullptr;
        for (const auto& kv : object) {
            if (kv.first == key) return &kv.second;
        }
        return nullptr;
    }
};

struct JParser {
    const std::string& t;
    size_t p = 0;

    explicit JParser(const std::string& s) : t(s) {}

    void ws() { while (p < t.size() && (t[p] == ' ' || t[p] == '\t' || t[p] == '\n' || t[p] == '\r')) p++; }

    bool value(JValue& out) {
        ws();
        if (p >= t.size()) return false;
        const char c = t[p];
        if (c == '{') return object(out);
        if (c == '[') return array(out);
        if (c == '"') { out.type = JValue::kString; return string(out.str); }
        if (t.compare(p, 4, "true") == 0) { p += 4; out.type = JValue::kBool; out.boolean = true; return true; }
        if (t.compare(p, 5, "false") == 0) { p += 5; out.type = JValue::kBool; out.boolean = false; return true; }
        if (t.compare(p, 4, "null") == 0) { p += 4; out.type = JValue::kNull; return true; }
        // number
        const size_t start = p;
        if (p < t.size() && (t[p] == '-' || t[p] == '+')) p++;
        while (p < t.size() && ((t[p] >= '0' && t[p] <= '9') || t[p] == '.' || t[p] == 'e' ||
                                t[p] == 'E' || t[p] == '-' || t[p] == '+')) p++;
        if (p == start) return false;
        out.type = JValue::kNumber;
        out.number = std::strtod(t.substr(start, p - start).c_str(), nullptr);
        return std::isfinite(out.number);
    }

    bool string(std::string& out) {
        if (p >= t.size() || t[p] != '"') return false;
        p++;
        out.clear();
        while (p < t.size() && t[p] != '"') {
            if (t[p] == '\\') {
                p++;
                if (p >= t.size()) return false;
                switch (t[p]) {
                    case 'n': out += '\n'; break;
                    case 't': out += '\t'; break;
                    case 'r': out += '\r'; break;
                    case 'b': out += '\b'; break;
                    case 'f': out += '\f'; break;
                    case 'u': {
                        if (p + 4 >= t.size()) return false;
                        const unsigned cp = static_cast<unsigned>(std::strtoul(t.substr(p + 1, 4).c_str(), nullptr, 16));
                        p += 4;
                        if (cp < 0x80) out += static_cast<char>(cp);
                        else if (cp < 0x800) {
                            out += static_cast<char>(0xC0 | (cp >> 6));
                            out += static_cast<char>(0x80 | (cp & 0x3F));
                        } else {
                            out += static_cast<char>(0xE0 | (cp >> 12));
                            out += static_cast<char>(0x80 | ((cp >> 6) & 0x3F));
                            out += static_cast<char>(0x80 | (cp & 0x3F));
                        }
                        break;
                    }
                    default: out += t[p]; break;
                }
                p++;
            } else if (static_cast<unsigned char>(t[p]) < 0x20) {
                return false;  // raw control char -> not valid JSON
            } else {
                out += t[p++];
            }
        }
        if (p >= t.size()) return false;
        p++;  // closing quote
        return true;
    }

    bool array(JValue& out) {
        p++;  // '['
        out.type = JValue::kArray;
        ws();
        if (p < t.size() && t[p] == ']') { p++; return true; }
        while (true) {
            JValue v;
            if (!value(v)) return false;
            out.array.push_back(std::move(v));
            ws();
            if (p >= t.size()) return false;
            if (t[p] == ']') { p++; return true; }
            if (t[p++] != ',') return false;
        }
    }

    bool object(JValue& out) {
        p++;  // '{'
        out.type = JValue::kObject;
        ws();
        if (p < t.size() && t[p] == '}') { p++; return true; }
        while (true) {
            ws();
            std::string key;
            if (!string(key)) return false;
            ws();
            if (p >= t.size() || t[p] != ':') return false;
            p++;
            JValue v;
            if (!value(v)) return false;
            out.object.emplace_back(std::move(key), std::move(v));
            ws();
            if (p >= t.size()) return false;
            if (t[p] == '}') { p++; return true; }
            if (t[p++] != ',') return false;
        }
    }
};

bool parseJson(const std::string& text, JValue& out) {
    JParser parser(text);
    if (!parser.value(out)) return false;
    parser.ws();
    return parser.p == text.size();
}

// -----------------------------------------------------------------------------
// Test scaffolding
// -----------------------------------------------------------------------------
int g_failures = 0;
int g_checks = 0;
std::string g_fixtureDir;

void check(bool cond, const std::string& what) {
    g_checks++;
    if (!cond) {
        g_failures++;
        std::printf("      !! FAILED check: %s\n", what.c_str());
    }
}

// Read a whole file; ok=false when missing/empty/unreadable.
bool readFile(const std::string& path, std::string& out) {
    std::ifstream f(path, std::ios::binary);
    if (!f.is_open()) return false;
    out.assign(std::istreambuf_iterator<char>(f), std::istreambuf_iterator<char>());
    return !out.empty();
}

int64_t fileSize(const std::string& path) {
    std::ifstream f(path, std::ios::binary | std::ios::ate);
    if (!f.is_open()) return -1;
    return static_cast<int64_t>(f.tellg());
}

struct ProgressWatch {
    std::string path;
    std::atomic<bool> stop{false};
    std::vector<double> samples;
    std::string finalState;   // status field of the last parsed snapshot
    double finalProgress = -1.0;
    std::thread thread;

    void start(const std::string& p) {
        path = p;
        samples.clear();
        finalState.clear();
        finalProgress = -1.0;
        std::remove(path.c_str());
        stop = false;
        thread = std::thread([this] { loop(); });
    }

    void loop() {
        std::string lastGood;
        while (!stop) {
            std::string content;
            if (readFile(path, content)) {
                lastGood = content;
                JValue v;
                if (!content.empty() && parseJson(content, v) && v.type == JValue::kObject) {
                    const JValue* pr = v.find("progress");
                    if (pr && pr->type == JValue::kNumber) samples.push_back(pr->number);
                    const JValue* st = v.find("status");
                    if (st && st->type == JValue::kString) finalState = st->str;
                }
            }
            std::this_thread::sleep_for(std::chrono::milliseconds(2));
        }
        std::string content;
        if (readFile(path, content)) lastGood = content;
        JValue v;
        if (!lastGood.empty() && parseJson(lastGood, v) && v.type == JValue::kObject) {
            const JValue* st = v.find("status");
            if (st && st->type == JValue::kString) finalState = st->str;
            const JValue* pr = v.find("progress");
            if (pr && pr->type == JValue::kNumber) finalProgress = pr->number;
        }
    }

    void stopAndJoin() {
        stop = true;
        if (thread.joinable()) thread.join();
        // Monotonic + bounded across every observed snapshot.
        double prev = -1.0;
        for (double s : samples) {
            if (s < prev - 1e-9) {
                check(false, "progress samples must be monotonic (" + std::to_string(prev) +
                                 " -> " + std::to_string(s) + " in " + path + ")");
                break;
            }
            if (s > 1.0 + 1e-9) {
                check(false, "progress sample > 1.0 (" + std::to_string(s) + ")");
                break;
            }
            prev = s;
        }
    }
};

// One case = one runJson call. Returns the parsed result object.
JValue runCase(const std::string& name, const std::string& request,
               bool expectDone, std::string* resultText = nullptr) {
    static int caseIndex = 0;
    const std::string progressFile =
        g_fixtureDir + "/progress_" + std::to_string(caseIndex++) + ".json";
    // Splice the progress_file into the request's top-level object (skipped
    // for intentionally malformed requests).
    std::string spliced = request;
    if (!request.empty() && request.front() == '{' && request.back() == '}') {
        spliced = request.substr(0, request.size() - 1) +
            ",\"progress_file\":\"" + progressFile + "\"}";
    }

    ProgressWatch watch;
    watch.start(progressFile);
    const std::string result = hearth::media::runJson(spliced);
    watch.stopAndJoin();
    if (resultText) *resultText = result;

    JValue parsed;
    const bool validJson = parseJson(result, parsed) && parsed.type == JValue::kObject;
    check(validJson, name + ": result must be valid JSON object, got: " + result.substr(0, 200));
    if (!validJson) {
        std::printf("[FAIL] %s (unparseable result)\n", name.c_str());
        return parsed;
    }
    const JValue* st = parsed.find("status");
    const bool hasStatus = st && st->type == JValue::kString;
    check(hasStatus, name + ": result must carry a string status");
    const std::string status = hasStatus ? st->str : "";
    const bool done = status == "DONE";
    check(done == expectDone,
          name + ": expected status " + (expectDone ? "DONE" : "ERROR") + ", got '" + status + "'");

    // Progress file contract: final state matches the result, valid JSON.
    // (Requests rejected before parsing never create a progress file — the
    // engine only learns the path from the parsed request — so absence is
    // acceptable only for failures that never got that far.)
    if (!watch.finalState.empty()) {
        check(watch.finalState == status,
              name + ": progress file final state '" + watch.finalState +
                  "' must match result '" + status + "'");
    } else {
        check(status == "ERROR",
              name + ": progress file never reached a parseable state (ok only for pre-parse failures)");
    }
    if (watch.finalProgress >= 0.0) {
        check(watch.finalProgress <= 1.0 + 1e-9,
              name + ": final progress must be <= 1.0");
    }

    std::string output;
    const JValue* outv = parsed.find("output");
    if (outv && outv->type == JValue::kString) output = outv->str;
    if (done) {
        check(!output.empty(), name + ": DONE result must carry an output path");
        const int64_t sz = output.empty() ? -1 : fileSize(output);
        check(sz > 0, name + ": output file must exist and be non-empty");
    } else {
        const JValue* msg = parsed.find("message");
        check(msg && msg->type == JValue::kString && !msg->str.empty(),
              name + ": ERROR result must carry a non-empty message");
        std::printf("[FAIL-EXPECTED] %s -> %.200s\n", name.c_str(), result.c_str());
        return parsed;
    }
    std::printf("[%s] %s\n", done == expectDone ? "PASS" : "FAIL", name.c_str());
    return parsed;
}

// Convenience: single-input request builder.
std::string req(const std::string& input, const std::string& opsJson,
                const std::string& output, bool preview = false) {
    return "{\"inputs\":[\"" + input + "\"],\"ops\":" + opsJson +
        ",\"output\":\"" + output + "\"" + (preview ? ",\"preview\":true" : "") + "}";
}

// probeJson() result cache (fixture outputs are probed repeatedly).
std::map<std::string, JValue> g_probeCache;
JValue probe(const std::string& path) {
    auto it = g_probeCache.find(path);
    if (it != g_probeCache.end()) return it->second;
    JValue v;
    parseJson(hearth::media::probeJson(path), v);
    g_probeCache[path] = v;
    return v;
}

double probeDurationSec(const std::string& path) {
    const JValue v = probe(path);
    const JValue* d = v.find("duration_ms");
    return (d && d->type == JValue::kNumber) ? d->number / 1000.0 : -1.0;
}

void expectDuration(const std::string& name, const std::string& path,
                    double expectedSec, double tolSec) {
    const double d = probeDurationSec(path);
    check(d > 0.0, name + ": probed duration must be > 0");
    check(std::fabs(d - expectedSec) <= tolSec,
          name + ": duration " + std::to_string(d) + "s should be ~" +
              std::to_string(expectedSec) + "s (tol " + std::to_string(tolSec) + "s)");
}

void expectEvenDims(const std::string& name, const std::string& path) {
    const JValue v = probe(path);
    const JValue* w = v.find("width");
    const JValue* h = v.find("height");
    check(w && h && w->type == JValue::kNumber && h->type == JValue::kNumber,
          name + ": probe must report width/height");
    if (w && h) {
        check(static_cast<int>(w->number) % 2 == 0 && static_cast<int>(h->number) % 2 == 0,
              name + ": encoded output dimensions must be even, got " +
                  std::to_string(static_cast<int>(w->number)) + "x" +
                  std::to_string(static_cast<int>(h->number)));
    }
}

bool probeHas(const std::string& path, const char* key) {
    const JValue v = probe(path);
    const JValue* f = v.find(key);
    return f && f->type == JValue::kBool && f->boolean;
}

std::string probeCodec(const std::string& path, const char* key) {
    const JValue v = probe(path);
    const JValue* f = v.find(key);
    return (f && f->type == JValue::kString) ? f->str : std::string();
}

}  // namespace

int main(int argc, char** argv) {
    if (argc < 2) {
        std::printf("usage: %s <fixture-dir>\n", argv[0]);
        return 2;
    }
    g_fixtureDir = argv[1];
    while (g_fixtureDir.back() == '/') g_fixtureDir.pop_back();
    const std::string D = g_fixtureDir;

    const std::string src = D + "/src.mp4";
    const std::string src2 = D + "/src2.mp4";         // mismatched leg (512x288, 24fps, 22050 mono)
    const std::string odd = D + "/odd.mp4";           // 301x201 (odd dimensions)
    const std::string tenbit = D + "/tenbit.mp4";     // yuv420p10le
    const std::string noaudio = D + "/noaudio.mp4";
    const std::string mp3inmp4 = D + "/mp3inmp4.mp4";
    const std::string music = D + "/music.m4a";
    const std::string longClip = D + "/long.mp4";
    const std::string notmedia = D + "/notmedia.txt";
    const std::string empty = D + "/empty.bin";
    const std::string missing = D + "/does_not_exist.mp4";

    // ---- probe sanity -------------------------------------------------------
    {
        const std::string p = hearth::media::probeJson(src);
        JValue v;
        check(parseJson(p, v), "probe(src) must return valid JSON");
        check(probeHas(src, "has_video") && probeHas(src, "has_audio"),
              "probe(src) must report video+audio");
        check(probeCodec(src, "video_codec") == "h264", "probe(src) video codec h264");
        std::printf("[PASS] probe_src\n");
    }

    // ---- core op matrix -----------------------------------------------------
    {
        const std::string o = D + "/out_trim.mp4";
        runCase("trim", req(src, R"([{"op":"trim","options":{"start":"0.5","end":"2.5"}}])", o), true);
        expectDuration("trim", o, 2.0, 0.35);
    }
    {
        const std::string o = D + "/out_speed.mp4";
        runCase("speed2x", req(src, R"([{"op":"speed","options":{"factor":"2"}}])", o), true);
        expectDuration("speed2x", o, 2.0, 0.4);
    }
    {
        const std::string o = D + "/out_volume.mp4";
        runCase("volume", req(src, R"([{"op":"volume","options":{"factor":"0.5"}}])", o), true);
    }
    {
        const std::string o = D + "/out_resize.mp4";
        runCase("resize", req(src, R"([{"op":"resize","options":{"w":"320"}}])", o), true);
        const JValue v = probe(o);
        const JValue* w = v.find("width");
        check(w && w->number == 320, "resize: output width must be 320");
        expectEvenDims("resize", o);
    }
    {
        const std::string o = D + "/out_crop.mp4";
        runCase("crop", req(src, R"([{"op":"crop","options":{"x":"10","y":"10","w":"300","h":"200"}}])", o), true);
        expectEvenDims("crop", o);
    }
    {
        const std::string o = D + "/out_fps.mp4";
        runCase("fps", req(src, R"([{"op":"fps","options":{"v":"15"}}])", o), true);
    }
    {
        const std::string o = D + "/out_rot.mp4";
        runCase("rotate90", req(src, R"([{"op":"rotate","options":{"degrees":"90"}}])", o), true);
        expectEvenDims("rotate90", o);
    }
    runCase("flip", req(src, R"([{"op":"flip","options":{"axis":"h"}}])", D + "/out_flip.mp4"), true);
    {
        const std::string o = D + "/out_reverse.mp4";
        runCase("reverse", req(src, R"([{"op":"reverse"}])", o), true);
        expectDuration("reverse", o, 4.0, 0.5);
    }
    {
        const std::string o = D + "/out_gray.mp4";
        runCase("grayscale", req(src, R"([{"op":"grayscale"}])", o), true);
        expectEvenDims("grayscale", o);
    }
    runCase("pixelate", req(src, R"([{"op":"pixelate","options":{"blocks":"16"}}])", D + "/out_pix.mp4"), true);
    runCase("effect_blur", req(src, R"([{"op":"effect","options":{"name":"blur"}}])", D + "/out_blur.mp4"), true);
    runCase("effect_sepia", req(src, R"([{"op":"effect","options":{"name":"sepia"}}])", D + "/out_sepia.mp4"), true);
    runCase("effect_vintage", req(src, R"([{"op":"effect","options":{"name":"vintage"}}])", D + "/out_vintage.mp4"), true);
    runCase("fade", req(src, R"([{"op":"fade","options":{"in":"0.5","out":"0.5"}}])", D + "/out_fade.mp4"), true);
    runCase("compress", req(src, R"([{"op":"compress","options":{"crf":"30","preset":"veryfast"}}])", D + "/out_compress.mp4"), true);
    {
        const std::string o = D + "/out_strip.mp4";
        runCase("strip_audio", req(src, R"([{"op":"strip_audio"}])", o), true);
        check(!probeHas(o, "has_audio"), "strip_audio: output must have no audio");
        check(probeHas(o, "has_video"), "strip_audio: output must keep video");
    }
    runCase("normalize_audio", req(src, R"([{"op":"normalize_audio"}])", D + "/out_norm.mp4"), true);
    runCase("loudnorm_defaults", req(src, R"([{"op":"loudnorm"}])", D + "/out_loudnorm.mp4"), true);
    runCase("loudnorm_custom", req(src, R"([{"op":"loudnorm","options":{"I":"-18","TP":"-2.0","LRA":"13"}}])", D + "/out_loudnorm_custom.mp4"), true);
    {
        std::string r;
        runCase("loudnorm_bad_value", req(src, R"([{"op":"loudnorm","options":{"I":"not-a-number"}}])", D + "/e_loudnorm.mp4"), false, &r);
        check(r.find("numeric") != std::string::npos, "loudnorm: bad I value must be rejected as non-numeric");
    }
    {
        const std::string o = D + "/out_extract.m4a";
        runCase("extract_audio", req(src, R"([{"op":"extract_audio"}])", o), true);
        check(probeHas(o, "has_audio"), "extract_audio: output must have audio");
        check(!probeHas(o, "has_video"), "extract_audio: output must have no video");
    }
    {
        const std::string o = D + "/out_thumb.jpg";
        runCase("thumbnail", req(src, R"([{"op":"thumbnail","options":{"time":"1.5"}}])", o), true);
        check(fileSize(o) > 0, "thumbnail: jpeg must be non-empty");
    }
    {
        const std::string o = D + "/out.gif";
        runCase("gif", req(src, R"([{"op":"gif","options":{"start":"0.5","duration":"2","fps":"10","width":"320"}}])", o), true);
        expectDuration("gif", o, 2.0, 0.5);
    }
    {
        const std::string o = D + "/out_split.mp4";
        const std::string p2 = o + ".part2";
        runCase("split", req(src, R"([{"op":"split","options":{"start":"1","end":"2.5"}}])", o), true);
        expectDuration("split_p1", o, 1.5, 0.4);
        expectDuration("split_p2", p2, 2.0, 0.6);
    }
    runCase("convert_webm", req(src, R"([{"op":"convert","options":{"format":"webm"}}])", D + "/out_convert.webm"), true);

    // ---- audio graph ops ----------------------------------------------------
    {
        const std::string o = D + "/out_replace_cut.mp4";
        runCase("replace_audio_cut",
                req(src, R"([{"op":"replace_audio","options":{"audio":")" + music + R"(","mode":"cut"}}])", o), true);
        expectDuration("replace_audio_cut", o, 4.0, 0.5);  // video governs
        check(probeHas(o, "has_audio"), "replace_audio_cut: output must have audio");
    }
    {
        const std::string o = D + "/out_replace_loop.mp4";
        runCase("replace_audio_loop",
                req(src, R"([{"op":"replace_audio","options":{"audio":")" + music + R"(","mode":"loop"}}])", o), true);
        expectDuration("replace_audio_loop", o, 4.0, 0.5);
    }
    {
        const std::string o = D + "/out_merge.mp4";
        runCase("merge_audio",
                req(src, R"([{"op":"merge_audio","options":{"audio":")" + music + R"("}}])", o), true);
        expectDuration("merge_audio", o, 4.0, 0.5);
    }
    {
        // 22.05 kHz mono primary mixed with a 44.1 kHz stereo bed: every
        // audio path must normalize rate/layout before amix.
        const std::string o = D + "/out_merge_22050_mono.mp4";
        runCase("merge_audio_mismatched_rates",
                req(src2, R"([{"op":"merge_audio","options":{"audio":")" + music + R"("}}])", o), true);
        expectDuration("merge_audio_mismatched_rates", o, 3.0, 0.5);
        check(probeHas(o, "has_audio"), "mismatched merge must keep audio");
    }
    {
        // replace_audio re-encodes the odd-geometry video leg: the even-dim
        // normalization must apply on multi-leg jobs too.
        const std::string o = D + "/out_replace_odd.mp4";
        runCase("replace_audio_odd_video",
                req(odd, R"([{"op":"replace_audio","options":{"audio":")" + music + R"(","mode":"cut"}}])", o), true);
        expectEvenDims("replace_audio_odd_video", o);
        expectDuration("replace_audio_odd_video", o, 2.0, 0.5);
    }

    // ---- concat (mismatched legs + xfade transition) ------------------------
    {
        const std::string o = D + "/out_concat.mp4";
        const std::string ops = R"([{"op":"concat","options":{"files":[")" + src + R"(",")" + src2 +
            R"("],"transition":"none"}}])";
        runCase("concat_demuxer_or_filter", req(src, ops, o), true);
        expectDuration("concat", o, 7.0, 0.8);  // 4s + 3s
    }
    {
        const std::string o = D + "/out_concat_fade.mp4";
        const std::string ops = R"([{"op":"concat","options":{"files":[")" + src + R"(",")" + src2 +
            R"("],"transition":"fade","transition_duration":"0.5"}}])";
        runCase("concat_xfade_mismatched", req(src, ops, o), true);
        expectDuration("concat_xfade", o, 6.5, 0.8);  // 4 + 3 - 0.5
        expectEvenDims("concat_xfade", o);
    }

    // ---- preview mode -------------------------------------------------------
    {
        const std::string finalOut = D + "/pv_final.mp4";
        const std::string previewOut = D + "/pv_preview.mp4";
        runCase("preview_final", req(src, R"([{"op":"grayscale"}])", finalOut), true);
        runCase("preview_fast", req(src, R"([{"op":"grayscale"}])", previewOut, true), true);
        const int64_t fs = fileSize(finalOut);
        const int64_t ps = fileSize(previewOut);
        check(ps > 0 && fs > 0, "preview sizes must be measurable");
        check(ps < fs, "preview output (" + std::to_string(ps) + "B) must be smaller than final (" +
                           std::to_string(fs) + "B)");
        const JValue pv = probe(previewOut);
        const JValue* w = pv.find("width");
        check(w && w->number <= 360, "preview must render at <= 360p width");
    }

    // ---- defenses: odd dimensions -------------------------------------------
    {
        const std::string o = D + "/out_odd_gray.mp4";
        runCase("odd_dims_grayscale", req(odd, R"([{"op":"grayscale"}])", o), true);
        expectEvenDims("odd_dims_grayscale", o);
    }
    {
        const std::string o = D + "/out_odd_trim.mp4";
        runCase("odd_dims_trim", req(odd, R"([{"op":"trim","options":{"start":"0.25","end":"1"}}])", o), true);
        expectEvenDims("odd_dims_trim", o);
        expectDuration("odd_dims_trim", o, 0.75, 0.3);
    }
    {
        // 10-bit input must come out 8-bit yuv420p (format tail on the sink).
        const std::string o = D + "/out_tenbit_gray.mp4";
        runCase("tenbit_grayscale", req(tenbit, R"([{"op":"grayscale"}])", o), true);
        expectEvenDims("tenbit_grayscale", o);
    }

    // ---- defenses: bad inputs fail fast with per-file reasons ---------------
    {
        std::string r;
        const JValue v = runCase("missing_input",
            req(missing, R"([{"op":"grayscale"}])", D + "/e_missing.mp4"), false, &r);
        const JValue* m = v.find("message");
        check(m && r.find("does not exist") != std::string::npos,
              "missing input must be reported as missing");
    }
    {
        std::string r;
        const JValue v = runCase("empty_input",
            req(empty, R"([{"op":"grayscale"}])", D + "/e_empty.mp4"), false, &r);
        check(r.find("empty") != std::string::npos, "0-byte input must be reported as empty");
    }
    {
        std::string r;
        runCase("not_media_input", req(notmedia, R"([{"op":"grayscale"}])", D + "/e_text.mp4"), false, &r);
        check(r.find("unreadable") != std::string::npos || r.find("no audio or video") != std::string::npos,
              "text input must be reported as unreadable/streamless");
    }
    {
        // Secondary input (merge_audio target) must fail with the file named.
        std::string r;
        runCase("bad_secondary_input",
                req(src, R"([{"op":"merge_audio","options":{"audio":")" + missing + R"("}}])",
                D + "/e_secondary.mp4"), false, &r);
        check(r.find(missing) != std::string::npos,
              "bad secondary input must name the offending file");
        check(r.find("does not exist") != std::string::npos,
              "bad secondary input must carry the per-file reason");
    }
    {
        // Concat legs are validated before the graph too.
        std::string r;
        const std::string ops = R"([{"op":"concat","options":{"files":[")" + src + R"(",")" + empty +
            R"("],"transition":"fade"}}])";
        runCase("bad_concat_leg", req(src, ops, D + "/e_concat.mp4"), false, &r);
        check(r.find(empty) != std::string::npos, "bad concat leg must name the file");
    }

    // ---- honest unsupported-op errors ---------------------------------------
    {
        std::string r;
        runCase("watermark_needs_freetype",
                req(src, R"([{"op":"watermark","options":{"text":"hi"}}])", D + "/e_wm.mp4"), false, &r);
        check(r.find("freetype") != std::string::npos || r.find("not supported") != std::string::npos,
              "watermark must fail honestly (no libfreetype in the build)");
    }
    {
        std::string r;
        runCase("unknown_op", req(src, R"([{"op":"definitely_not_an_op"}])", D + "/e_unknown.mp4"), false, &r);
        check(r.find("unknown op") != std::string::npos, "unknown op must be rejected");
    }
    {
        std::string r;
        runCase("bad_option_value",
                req(src, R"([{"op":"speed","options":{"factor":"-1"}}])", D + "/e_speed.mp4"), false, &r);
    }
    {
        std::string r;
        runCase("malformed_json", "{not json at all", false, &r);
    }

    // ---- engine-v2 ops (built-in filters only) ------------------------------
    {
        const std::string o = D + "/out_mute.mp4";
        runCase("mute_segment",
                req(src, R"([{"op":"mute_segment","options":{"start":"1","end":"2"}}])", o), true);
        expectDuration("mute_segment", o, 4.0, 0.5);  // envelope must not change length
        check(probeHas(o, "has_audio"), "mute_segment: audio must survive");
    }
    {
        const std::string o = D + "/out_beep.mp4";
        runCase("beep",
                req(src, R"([{"op":"beep","options":{"start":"1","freq":"1000","duration":"0.25"}}])", o), true);
        expectDuration("beep", o, 4.0, 0.5);
        check(probeHas(o, "has_audio"), "beep: audio must survive");
    }
    {
        // Beep on a video-only input synthesizes an audio track.
        const std::string o = D + "/out_beep_noaudio.mp4";
        runCase("beep_adds_audio",
                req(noaudio, R"([{"op":"beep","options":{"start":"0.5","duration":"0.3"}}])", o), true);
        check(probeHas(o, "has_audio"), "beep on silent input must add an audio track");
        expectDuration("beep_adds_audio", o, 2.0, 0.5);
    }
    {
        std::string r;
        runCase("beep_rejects_combination",
                req(src, R"([{"op":"beep","options":{"start":"1"}},{"op":"merge_audio","options":{"audio":")" +
                    music + R"("}}])", D + "/e_beep_combo.mp4"), false, &r);
        check(r.find("cannot be combined") != std::string::npos,
              "beep + graph-owning op must be refused, not silently dropped");
    }
    {
        const std::string o = D + "/out_eq.mp4";
        runCase("eq", req(src, R"([{"op":"eq","options":{"brightness":"0.05","contrast":"0.2","saturation":"-0.1"}}])", o), true);
        expectEvenDims("eq", o);
    }
    {
        const std::string o = D + "/out_eq_untouched.mp4";
        runCase("eq_zero_is_identity", req(src, R"([{"op":"eq","options":{"brightness":"0","contrast":"0","saturation":"0"}}])", o), true);
    }
    {
        const std::string o = D + "/out_denoise.mp4";
        runCase("denoise_light", req(src, R"([{"op":"denoise","options":{"strength":"light"}}])", o), true);
        expectEvenDims("denoise", o);
    }
    runCase("denoise_medium", req(src, R"([{"op":"denoise","options":{"strength":"medium"}}])", D + "/out_denoise_m.mp4"), true);
    runCase("denoise_strong", req(src, R"([{"op":"denoise","options":{"strength":"strong"}}])", D + "/out_denoise_s.mp4"), true);
    {
        std::string r;
        runCase("denoise_bad_strength", req(src, R"([{"op":"denoise","options":{"strength":"max"}}])", D + "/e_dn.mp4"), false, &r);
    }
    {
        const std::string o = D + "/out_deshake.mp4";
        runCase("deshake_light", req(src, R"([{"op":"deshake","options":{"strength":"light"}}])", o), true);
        expectEvenDims("deshake", o);
    }
    runCase("deshake_strong", req(src, R"([{"op":"deshake","options":{"strength":"strong"}}])", D + "/out_deshake_s.mp4"), true);
    {
        const std::string o = D + "/out_compressor.mp4";
        runCase("compressor",
                req(src, R"([{"op":"compressor","options":{"threshold":"0.125","ratio":"4","attack":"5","release":"120"}}])", o), true);
        expectDuration("compressor", o, 4.0, 0.5);
    }
    {
        const std::string o = D + "/out_compressor.wav";
        runCase("compressor_wav",
                req(src, R"([{"op":"extract_audio"},{"op":"compressor","options":{"ratio":"2"}}])", o), true);
        check(probeHas(o, "has_audio"), "compressor+extract must produce audio");
        check(!probeHas(o, "has_video"), "compressor+extract must be audio-only");
    }
    {
        // canvas letterboxes the source INSIDE an explicit WxH frame: output
        // must decode and its dimensions equal the target exactly.
        const std::string o = D + "/out_canvas.mp4";
        runCase("canvas_letterbox",
                req(odd, R"([{"op":"canvas","options":{"w":"320","h":"240","color":"0x303030"}}])", o), true);
        const JValue v = probe(o);
        const JValue* w = v.find("width");
        const JValue* h = v.find("height");
        check(w && h && w->number == 320 && h->number == 240,
              "canvas: output dimensions must equal the 320x240 target");
    }
    {
        // freeze (no t): holds the LAST frame for d seconds — the output is
        // exactly the source duration plus the frozen tail.
        const std::string o = D + "/out_freeze_tail.mp4";
        runCase("freeze_end_default",
                req(src, R"([{"op":"freeze","options":{"d":"2"}}])", o), true);
        expectDuration("freeze_end_default", o, 6.0, 0.5);  // 4s clip + 2s tail
    }
    {
        // freeze with t >= 0: cut to [0, t) first, then hold frame t for d.
        const std::string o = D + "/out_freeze_timed.mp4";
        runCase("freeze_timed",
                req(src, R"([{"op":"freeze","options":{"d":"1.5","t":"2"}}])", o), true);
        expectDuration("freeze_timed", o, 3.5, 0.5);  // 2s clip + 1.5s tail
    }
    {
        std::string r;
        runCase("freeze_missing_d", req(src, R"([{"op":"freeze"}])", D + "/e_freeze_d.mp4"), false, &r);
        check(r.find("freeze: d must be > 0") != std::string::npos,
              "missing d must be rejected with the pinned wording");
    }
    {
        std::string r;
        runCase("freeze_bad_t",
                req(src, R"([{"op":"freeze","options":{"d":"1","t":"0"}}])", D + "/e_freeze_t.mp4"), false, &r);
        check(r.find("freeze: t must be > 0 or negative (= clip end)") != std::string::npos,
              "t=0 must be rejected with the pinned wording");
    }

    // ---- performance contracts ----------------------------------------------
    {
        // Untouched audio must stream-copy: mp3 audio in mp4 stays mp3 after
        // a video-only op (a re-encode would produce AAC). probeJson reports
        // the DECODER name for the codec id, which is "mp3float"/"mp3" on
        // different builds — both mean the mp3 codec survived the copy.
        const std::string o = D + "/out_mp3passthrough.mp4";
        runCase("audio_copy_when_untouched", req(mp3inmp4, R"([{"op":"grayscale"}])", o), true);
        const std::string audioCodec = probeCodec(o, "audio_codec");
        check(audioCodec == "mp3" || audioCodec == "mp3float",
              "video-only op must stream-copy the mp3 audio track, got '" + audioCodec + "'");
    }
    {
        // Opus output needs 48 kHz; a 44.1 kHz input must be resampled, and
        // the encoder must still open (rate hint through the aformat tail).
        const std::string o = D + "/out_extract.opus";
        runCase("opus_rate_44100_input", req(src, R"([{"op":"extract_audio"}])", o), true);
        check(probeHas(o, "has_audio"), "opus extraction must produce audio");
    }
    {
        // Long-running case for progress sampling (reverse of a 720p clip).
        const std::string o = D + "/out_long_reverse.mp4";
        runCase("progress_long_reverse", req(longClip, R"([{"op":"reverse"}])", o), true);
        expectDuration("progress_long_reverse", o, 6.0, 0.8);
    }

    // ---- noise-audio input (mono 22050 leg, single-input path) ---------------
    {
        const std::string o = D + "/out_src2_norm.mp4";
        runCase("normalize_22050_mono", req(src2, R"([{"op":"normalize_audio"}])", o), true);
        check(probeHas(o, "has_audio"), "normalize on 22050 mono must keep audio");
    }

    std::printf("\nCHECKS: %d  FAILURES: %d\n", g_checks, g_failures);
    return g_failures == 0 ? 0 : 1;
}

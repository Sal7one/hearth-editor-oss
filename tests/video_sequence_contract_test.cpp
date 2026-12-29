// Sequence v1 contract: back-to-back video ranges and held stills plus A1, conformed
// to one canvas. Every assertion is made on output decoded independently by the
// ffmpeg CLI (frame colours, frame count, sample count, tone placement).
#include "hearth/media.h"
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <iterator>
#include <string>
#include <vector>
#include <unistd.h>
#define CHECK(e) do { if (!(e)) { std::fprintf(stderr, "CHECK failed: %s (%s:%d)\n", #e, __FILE__, __LINE__); std::abort(); } } while (0)
namespace fs = std::filesystem;
namespace {
constexpr double kPi = 3.14159265358979323846;
std::vector<unsigned char> read(const std::string& path) {
    std::ifstream in(path, std::ios::binary);
    CHECK(in.good());
    return {std::istreambuf_iterator<char>(in), {}};
}
void run(const std::string& command) { CHECK(std::system(command.c_str()) == 0); }
std::string capture(const std::string& command) {
    std::string text;
    FILE* pipe = popen(command.c_str(), "r");
    CHECK(pipe);
    char buffer[256];
    while (std::fgets(buffer, sizeof(buffer), pipe)) text += buffer;
    CHECK(pclose(pipe) == 0);
    while (!text.empty() && (text.back() == '\n' || text.back() == '\r')) text.pop_back();
    return text;
}
int cancelAfter = 1000000;
int progress(void* calls, double fraction) {
    CHECK(std::isfinite(fraction) && fraction >= 0 && fraction <= 0.99);
    return ++*static_cast<int*>(calls) < cancelAfter;
}
struct Request {
    std::vector<HearthSequenceSegment> segments;
    std::vector<std::string> paths;
    HearthMediaSequenceRequest req{};
    std::string audio;
};
HearthStatus render(Request& r, const std::string& output, std::string* message = nullptr) {
    for (size_t i = 0; i < r.segments.size(); ++i) r.segments[i].path = r.paths[i].c_str();
    r.req.struct_size = sizeof(r.req);
    r.req.abi_version = HEARTH_MEDIA_SEQUENCE_ABI;
    r.req.segments = r.segments.data();
    r.req.segment_count = static_cast<uint32_t>(r.segments.size());
    r.req.output_path = output.c_str();
    r.req.audio_path = r.audio.empty() ? nullptr : r.audio.c_str();
    HearthBytes error{};
    int calls = 0;
    const auto status = hearth_media_render_sequence(&r.req, progress, &calls, &error);
    if (message) *message = error.data ? std::string(reinterpret_cast<char*>(error.data), error.length) : "";
    if (status != HEARTH_OK && error.data)
        std::fprintf(stderr, "Expected/observed sequence error: %.*s\n", static_cast<int>(error.length), error.data);
    hearth_bytes_release(&error);
    return status;
}
void add(Request& r, uint32_t kind, const std::string& path, int64_t in, int64_t out, int w = 0, int h = 0) {
    r.paths.push_back(path);
    r.segments.push_back({kind, nullptr, in, out, w, h});
}
struct Rgb { int r, g, b; };
std::vector<std::vector<unsigned char>> frames(const std::string& media, int w, int h, const std::string& dir) {
    const auto raw = dir + "/frames.rgb";
    run("ffmpeg -nostdin -v error -y -i '" + media + "' -map 0:v:0 -fps_mode passthrough -f rawvideo -pix_fmt rgb24 '" + raw + "'");
    const auto bytes = read(raw);
    fs::remove(raw);
    const size_t size = static_cast<size_t>(w) * h * 3;
    CHECK(bytes.size() % size == 0);
    std::vector<std::vector<unsigned char>> out;
    for (size_t i = 0; i < bytes.size(); i += size) out.emplace_back(bytes.begin() + i, bytes.begin() + i + size);
    return out;
}
Rgb at(const std::vector<unsigned char>& f, int w, int x, int y) {
    const size_t o = (static_cast<size_t>(y) * w + x) * 3;
    return {f[o], f[o + 1], f[o + 2]};
}
bool near(Rgb c, int r, int g, int b) { return std::abs(c.r - r) < 40 && std::abs(c.g - g) < 40 && std::abs(c.b - b) < 40; }
struct Pcm { std::vector<float> s; int rate = 0; size_t frames() const { return s.size() / 2; } };
Pcm pcm(const std::string& media, const std::string& dir) {
    Pcm p;
    const auto probe = capture("ffprobe -v error -select_streams a:0 -show_entries stream=codec_name,sample_rate,channels "
        "-of csv=p=0 '" + media + "'");
    CHECK(probe.rfind("aac,", 0) == 0 && probe.substr(probe.rfind(',') + 1) == "2");
    p.rate = std::atoi(probe.c_str() + 4);
    const auto raw = dir + "/decoded.f32";
    run("ffmpeg -nostdin -v error -y -i '" + media + "' -vn -f f32le '" + raw + "'");
    const auto bytes = read(raw);
    fs::remove(raw);
    p.s.resize(bytes.size() / sizeof(float));
    std::memcpy(p.s.data(), bytes.data(), bytes.size());
    return p;
}
double power(const Pcm& p, size_t first, size_t count, double frequency) {
    const double k = 2 * std::cos(2 * kPi * frequency / p.rate);
    double s1 = 0, s2 = 0;
    for (size_t i = 0; i < count; ++i) {
        const double s0 = p.s[(first + i) * 2] + k * s1 - s2;
        s2 = s1; s1 = s0;
    }
    return (s1 * s1 + s2 * s2 - k * s1 * s2) / (static_cast<double>(count) * count);
}
constexpr double kTone = 1e-4;
// True when `frequency` is present in every 10 ms window of [from, to) seconds and absent
// (below half the threshold; the other tone leaks ~2e-5 into a 10 ms window) outside it,
// ignoring one window at each edge. A present tone reads ~4e-3.
void tone(const Pcm& p, double frequency, double from, double to) {
    const size_t win = static_cast<size_t>(p.rate / 100);
    for (size_t i = 0; (i + 1) * win <= p.frames(); ++i) {
        const double t = static_cast<double>(i) / 100;
        const double level = power(p, i * win, win, frequency);
        if (t >= from + 0.01 && t + 0.01 <= to - 0.01) CHECK(level > kTone);
        else if (t + 0.01 <= from - 0.01 || t >= to + 0.01) CHECK(level < kTone / 2);
    }
}
bool noStages(const std::string& dir) {
    for (const auto& entry : fs::directory_iterator(dir))
        if (entry.path().filename().string().find(".hearth-trim-") != std::string::npos) return false;
    return true;
}
}

int main() {
    char pattern[] = "/tmp/hearth-video-sequence-XXXXXX";
    CHECK(mkdtemp(pattern));
    const std::string dir = pattern;
    const auto f1 = dir + "/f1.mp4", f2 = dir + "/f2.mp4", still = dir + "/still.rgba", a1 = dir + "/a1.m4a";
    // F1: green then blue halves with a 440 Hz bed; F2: 320x180 @25 fps red-free grey, no audio.
    run("ffmpeg -nostdin -v error -y -f lavfi -i color=c=0x00C800:s=160x90:r=30:d=1 -f lavfi -i color=c=0x0000C8:s=160x90:r=30:d=1 "
        "-f lavfi -i sine=frequency=440:sample_rate=48000:duration=2 -filter_complex '[0:v][1:v]concat=n=2:v=1:a=0,format=yuv420p[v]' "
        "-map '[v]' -map 2:a -c:v libx264 -bf 0 -g 30 -c:a aac -ac 2 '" + f1 + "'");
    run("ffmpeg -nostdin -v error -y -f lavfi -i color=c=0xC8C8C8:s=320x180:r=25:d=1 -pix_fmt yuv420p -c:v libx264 -bf 2 '" + f2 + "'");
    run("ffmpeg -nostdin -v error -y -f lavfi -i sine=frequency=1000:sample_rate=44100:duration=2 -c:a aac '" + a1 + "'");
    {   // 100x100 red, straight alpha 255 on the left half and 128 on the right half.
        std::vector<unsigned char> rgba(100 * 100 * 4);
        for (int y = 0; y < 100; ++y)
            for (int x = 0; x < 100; ++x) {
                unsigned char* p = &rgba[(y * 100 + x) * 4];
                p[0] = 255; p[1] = 0; p[2] = 0; p[3] = x < 50 ? 255 : 128;
            }
        std::ofstream(still, std::ios::binary).write(reinterpret_cast<const char*>(rgba.data()), rgba.size());
    }
    const auto out = dir + "/out.mp4";
    Request r;
    add(r, HEARTH_SEGMENT_VIDEO, f1, 500000, 1500000);       // 0.0–1.0: green 0.5 s then blue 0.5 s
    add(r, HEARTH_SEGMENT_STILL_RGBA, still, 0, 1000000, 100, 100); // 1.0–2.0: still, letterboxed
    add(r, HEARTH_SEGMENT_VIDEO, f2, 200000, 800000);        // 2.0–2.6: grey, 25 -> 30 fps, 2x downscale
    r.req.canvas_width = 160; r.req.canvas_height = 90; r.req.fps_num = 30; r.req.fps_den = 1; r.req.sample_rate = 48000;
    r.audio = a1; r.req.audio_in_us = 0; r.req.audio_out_us = 2000000; r.req.audio_start_us = 1800000;
    CHECK(render(r, out) == HEARTH_OK);
    CHECK(capture("ffprobe -v error -select_streams v:0 -show_entries stream=width,height,r_frame_rate -of csv=p=0 '" + out + "'") ==
        "160,90,30/1");
    const auto video = frames(out, 160, 90, dir);
    CHECK(video.size() == 78); // ceil(2.6 * 30)
    for (size_t n = 0; n < video.size(); ++n) {
        const Rgb centre = at(video[n], 160, 80, 45);
        if (n < 15) CHECK(near(centre, 0, 200, 0));
        else if (n < 30) CHECK(near(centre, 0, 0, 200));
        else if (n < 60) {
            // 100x100 fits as 90x90 at x 34..124: opaque red left, half-alpha red right, black bars.
            CHECK(near(at(video[n], 160, 50, 45), 255, 0, 0));
            CHECK(near(at(video[n], 160, 110, 45), 128, 0, 0));
            CHECK(near(at(video[n], 160, 10, 45), 0, 0, 0) && near(at(video[n], 160, 150, 45), 0, 0, 0));
        } else CHECK(near(centre, 200, 200, 200) && near(at(video[n], 160, 2, 2), 200, 200, 200));
    }
    const Pcm audio = pcm(out, dir);
    CHECK(audio.rate == 48000);
    CHECK(audio.frames() >= 124800 && audio.frames() <= 124800 + 1024); // AAC may pad the last packet
    CHECK(capture("ffprobe -v error -select_streams a:0 -show_entries stream=duration_ts,time_base -of csv=p=0 '" + out + "'") ==
        "1/48000,124800");
    tone(audio, 440, 0.0, 1.0);  // only the first (video) segment carries the bed
    tone(audio, 1000, 1.8, 2.6); // A1 placed at 1.8 s on the sequence, truncated at the end
    CHECK(noStages(dir));

    // Cancellation and rejection leave an existing destination untouched and no stages behind.
    std::ofstream(out, std::ios::binary) << "preserve";
    cancelAfter = 3;
    CHECK(render(r, out) == HEARTH_CANCELLED);
    cancelAfter = 1000000;
    const auto kept = read(out);
    CHECK(std::string(kept.begin(), kept.end()) == "preserve" && noStages(dir));
    const auto reject = [&](auto change) {
        Request bad = r;
        change(bad);
        std::string message;
        CHECK(render(bad, out, &message) == HEARTH_INVALID_ARGUMENT);
        CHECK(!message.empty());
        const auto still = read(out);
        CHECK(std::string(still.begin(), still.end()) == "preserve");
    };
    reject([](Request& b) { b.segments.clear(); b.paths.clear(); });
    reject([](Request& b) { b.segments[1].width = 99; });                 // file length mismatch
    reject([](Request& b) { b.segments[1].in_us = 1; });                  // still must start at 0
    reject([](Request& b) { b.segments[0].out_us = 3000000; });           // beyond decoded video
    reject([](Request& b) { b.req.canvas_width = 161; });
    reject([](Request& b) { b.req.fps_num = 61; });
    reject([](Request& b) { b.req.sample_rate = 22050; });
    reject([&](Request& b) { b.paths[0] = out; });                        // aliases the output
    reject([](Request& b) { b.req.audio_start_us = 2600000; });           // A1 must start inside
    reject([](Request& b) { b.segments[0].kind = 7; });
    {
        Request many = r;
        for (int i = 0; i < 64; ++i) add(many, HEARTH_SEGMENT_STILL_RGBA, still, 0, 100000, 100, 100);
        std::string message;
        CHECK(render(many, out, &message) == HEARTH_INVALID_ARGUMENT);
    }
    CHECK(noStages(dir));
    fs::remove_all(dir);
    std::puts("video sequence contract passed");
    return 0;
}

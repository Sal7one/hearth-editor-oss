// A1 contract: one external audio clip placed on the trimmed video timeline.
// Every timing assertion is made on independently decoded output audio.
#include "hearth/media.h"
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <iterator>
#include <memory>
#include <string>
#include <thread>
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
void sentinel(const std::string& output) { std::ofstream(output, std::ios::binary) << "preserve-existing-destination"; }
void preserved(const std::string& output) {
    const auto data = read(output);
    CHECK(std::string(data.begin(), data.end()) == "preserve-existing-destination");
}
void clean(const std::string& dir) {
    for (const auto& entry : fs::directory_iterator(dir))
        CHECK(entry.path().filename().string().find(".hearth-trim-") == std::string::npos);
}
struct Observe {
    std::thread::id caller = std::this_thread::get_id();
    double last = 0, cancelAt = 2, stoppedAt = -1;
    unsigned calls = 0;
    static int report(void* p, double fraction) {
        auto& self = *static_cast<Observe*>(p);
        CHECK(std::this_thread::get_id() == self.caller);
        CHECK(std::isfinite(fraction) && fraction >= self.last && fraction <= 0.99);
        self.last = fraction; ++self.calls;
        if (fraction >= self.cancelAt && self.stoppedAt < 0) self.stoppedAt = fraction;
        return fraction < self.cancelAt;
    }
};
struct Clip { std::string path; int64_t inUs, outUs, startUs; };
HearthStatus render(const std::string& source, const std::string& output, int64_t inUs, int64_t outUs,
                    const Clip* clip, Observe& observer, std::string* message = nullptr) {
    HearthMediaTrimRequest req{};
    req.struct_size = sizeof(req); req.abi_version = HEARTH_MEDIA_TRIM_ABI;
    req.input_path = source.c_str(); req.output_path = output.c_str(); req.in_us = inUs; req.out_us = outUs;
    if (clip) {
        req.audio_path = clip->path.c_str(); req.audio_in_us = clip->inUs;
        req.audio_out_us = clip->outUs; req.audio_start_us = clip->startUs;
    }
    HearthBytes error{};
    const auto status = hearth_media_trim(&req, Observe::report, &observer, &error);
    if (message) *message = error.data ? std::string(reinterpret_cast<char*>(error.data), error.length) : "";
    if (status != HEARTH_OK && status != HEARTH_CANCELLED && error.data)
        std::fprintf(stderr, "Expected/observed A1 error: %.*s\n", static_cast<int>(error.length), error.data);
    hearth_bytes_release(&error);
    return status;
}
// Decoded interleaved float PCM from the ffmpeg CLI, independent of the library.
struct Pcm { std::vector<float> samples; int channels = 0, rate = 0; size_t frames() const { return samples.size() / channels; } };
Pcm decode(const std::string& media, const std::string& dir) {
    Pcm pcm;
    const auto probe = capture("ffprobe -v error -select_streams a:0 -show_entries stream=codec_name,sample_rate,channels "
        "-of csv=p=0 '" + media + "'");
    CHECK(probe.rfind("aac,", 0) == 0);
    pcm.rate = std::atoi(probe.c_str() + 4);
    pcm.channels = std::atoi(probe.c_str() + probe.rfind(',') + 1);
    CHECK(pcm.channels == 2);
    const auto raw = dir + "/decoded.f32";
    run("ffmpeg -nostdin -v error -y -i '" + media + "' -vn -f f32le '" + raw + "'");
    const auto bytes = read(raw);
    CHECK(bytes.size() % (sizeof(float) * pcm.channels) == 0);
    pcm.samples.resize(bytes.size() / sizeof(float));
    std::memcpy(pcm.samples.data(), bytes.data(), bytes.size());
    fs::remove(raw);
    return pcm;
}
// Goertzel power of one channel over [first, first+count), normalized so a sine of
// amplitude a at the probed frequency reads about a*a/4.
double power(const Pcm& pcm, size_t first, size_t count, double frequency) {
    const double k = 2 * std::cos(2 * kPi * frequency / pcm.rate);
    double s1 = 0, s2 = 0;
    for (size_t i = 0; i < count; ++i) {
        const double s0 = pcm.samples[(first + i) * pcm.channels] + k * s1 - s2;
        s2 = s1; s1 = s0;
    }
    return (s1 * s1 + s2 * s2 - k * s1 * s2) / (static_cast<double>(count) * count);
}
constexpr double kTone = 1e-4; // amplitude ~0.02; fixture tones read ~2e-3 after AAC
struct Windows { size_t size = 0; std::vector<double> clip, base; long first = -1, last = -1; };
Windows windows(const Pcm& pcm) {
    Windows w; w.size = static_cast<size_t>(pcm.rate / 100); // 10 ms
    for (size_t i = 0; (i + 1) * w.size <= pcm.frames(); ++i) {
        w.clip.push_back(power(pcm, i * w.size, w.size, 1000));
        w.base.push_back(power(pcm, i * w.size, w.size, 440));
        if (w.clip.back() > kTone) { if (w.first < 0) w.first = static_cast<long>(i); w.last = static_cast<long>(i); }
    }
    return w;
}
double mean(const std::vector<double>& values, long first, long last) {
    double sum = 0;
    for (long i = first; i <= last; ++i) sum += values[static_cast<size_t>(i)];
    return sum / static_cast<double>(last - first + 1);
}
// Placed clip must start within one window of `start` and end within one of `end` (window indices).
void placed(const Windows& w, long start, long end) {
    CHECK(w.first >= start - 1 && w.first <= start + 1);
    CHECK(w.last >= end - 1 && w.last <= end + 1);
    for (long i = w.first; i <= w.last; ++i) CHECK(w.clip[static_cast<size_t>(i)] > kTone);
}
double rms(const Pcm& pcm, size_t first, size_t count) {
    double sum = 0;
    for (size_t i = first * pcm.channels; i < (first + count) * pcm.channels; ++i) sum += pcm.samples[i] * pcm.samples[i];
    return std::sqrt(sum / static_cast<double>(count * pcm.channels));
}
long firstAbove(const Pcm& pcm, float level) {
    for (size_t i = 0; i < pcm.frames(); ++i) if (std::fabs(pcm.samples[i * pcm.channels]) > level) return static_cast<long>(i);
    return -1;
}
long lastAbove(const Pcm& pcm, float level) {
    for (size_t i = pcm.frames(); i-- > 0;) if (std::fabs(pcm.samples[i * pcm.channels]) > level) return static_cast<long>(i);
    return -1;
}
size_t videoFrames(const std::string& media) {
    return static_cast<size_t>(std::atol(capture("ffprobe -v error -select_streams v:0 -count_frames -show_entries "
        "stream=nb_read_frames -of csv=p=0 '" + media + "'").c_str()));
}
}

int main() {
    char pattern[] = "/tmp/hearth-video-a1-XXXXXX";
    CHECK(mkdtemp(pattern));
    const std::string dir(pattern), source = dir + "/source.mp4", silent = dir + "/silent.mp4",
        tone = dir + "/tone.wav", output = dir + "/output.mp4";
    run("ffmpeg -nostdin -v error -y -f lavfi -i testsrc2=size=160x90:rate=30 -f lavfi -i sine=frequency=440:sample_rate=48000 "
        "-t 3 -c:v libx264 -g 60 -bf 2 -pix_fmt yuv420p -c:a aac '" + source + "'");
    run("ffmpeg -nostdin -v error -y -f lavfi -i testsrc2=size=160x90:rate=30 -t 3 -c:v libx264 -g 60 -bf 2 "
        "-pix_fmt yuv420p '" + silent + "'");
    // 44.1 kHz mono forces resampling into the 48 kHz output.
    run("ffmpeg -nostdin -v error -y -f lavfi -i sine=frequency=1000:sample_rate=44100 -t 2 -c:a pcm_s16le '" + tone + "'");
    const auto sourceBytes = read(source), toneBytes = read(tone);

    // 1. Trim [0.5s,2.5s) + A1 [0.2s,1.2s) at 0.7s: D = 2s = 96000 samples at 48 kHz.
    const Clip main{tone, 200000, 1200000, 700000};
    Observe observer;
    CHECK(render(source, output, 500000, 2500000, &main, observer) == HEARTH_OK);
    CHECK(observer.calls > 4 && observer.last >= 0.8);
    clean(dir);
    CHECK(videoFrames(output) == 60);
    const Pcm mixed = decode(output, dir);
    CHECK(mixed.rate == 48000 && mixed.frames() == 96000);
    const Windows mw = windows(mixed);
    std::printf("A1 mix: %zu samples, 1 kHz windows %ld..%ld (expected 70..169)\n", mixed.frames(), mw.first, mw.last);
    placed(mw, 70, 169);
    for (double value : mw.base) CHECK(value > kTone); // V1 tone present across the whole output
    // Outside the clip the 1 kHz bin holds only 440 Hz leakage and AAC noise (~1e-5).
    double outside = 0;
    for (size_t i = 0; i < mw.clip.size(); ++i)
        if (static_cast<long>(i) < mw.first - 1 || static_cast<long>(i) > mw.last + 1) outside = std::max(outside, mw.clip[i]);
    std::printf("A1 mix: 1 kHz power inside %.2e, max outside %.2e\n", mean(mw.clip, 75, 165), outside);
    CHECK(outside < kTone / 3);
    // Unity-gain sum: the 440 Hz bed keeps its level under the clip.
    const double bedRatio = mean(mw.base, 75, 165) / ((mean(mw.base, 0, 65) + mean(mw.base, 175, 199)) / 2);
    std::printf("A1 mix: 440 Hz level under clip / outside = %.3f\n", bedRatio);
    CHECK(bedRatio > 0.8 && bedRatio < 1.25);
    const auto mixedBytes = read(output);

    // Video mapping is the plain trim's: first/last frames equal source frames 15 and 74.
    run("ffmpeg -nostdin -v error -y -i '" + source + "' -an -pix_fmt yuv420p -f rawvideo '" + dir + "/source.yuv'");
    run("ffmpeg -nostdin -v error -y -i '" + output + "' -an -pix_fmt yuv420p -f rawvideo '" + dir + "/output.yuv'");
    {
        const auto src = read(dir + "/source.yuv"), actual = read(dir + "/output.yuv");
        constexpr size_t frame = 160 * 90 * 3 / 2;
        CHECK(actual.size() == 60 * frame);
        auto mae = [&](size_t a, size_t b) {
            double sum = 0;
            for (size_t i = 0; i < frame; ++i) sum += std::abs(static_cast<int>(actual[a * frame + i]) - src[b * frame + i]);
            return sum / frame;
        };
        CHECK(mae(0, 15) < 3.0 && mae(59, 74) < 3.0 && mae(0, 16) > mae(0, 15));
        fs::remove(dir + "/source.yuv"); fs::remove(dir + "/output.yuv");
    }

    // 2. Video without audio + A1: 48 kHz stereo, exactly D samples, silence outside the clip.
    Observe loneObserver;
    CHECK(render(silent, output, 500000, 2500000, &main, loneObserver) == HEARTH_OK);
    const Pcm lone = decode(output, dir);
    CHECK(lone.rate == 48000 && lone.frames() == 96000);
    const Windows lw = windows(lone);
    const long onset = firstAbove(lone, 0.01f), end = lastAbove(lone, 0.01f);
    std::printf("A1 alone: %zu samples, 1 kHz windows %ld..%ld (expected 70..169), |x|>0.01 samples %ld..%ld "
        "(expected 33600..81599)\n", lone.frames(), lw.first, lw.last, onset, end);
    placed(lw, 70, 169);
    CHECK(std::labs(onset - 33600) <= 1024 && std::labs(end - 81599) <= 1024);
    for (size_t i = 0; i + 2 < static_cast<size_t>(lw.first); ++i) CHECK(rms(lone, i * lw.size, lw.size) < 1e-3);
    for (size_t i = static_cast<size_t>(lw.last) + 3; i < lw.clip.size(); ++i) CHECK(rms(lone, i * lw.size, lw.size) < 1e-3);
    // Same clip level with and without a bed: the sum is not normalized.
    const double clipRatio = mean(mw.clip, 75, 165) / mean(lw.clip, 75, 165);
    std::printf("A1 clip level mixed / alone = %.3f\n", clipRatio);
    CHECK(clipRatio > 0.8 && clipRatio < 1.25);

    // 3. A1 longer than the remaining timeline is truncated at D (both graph shapes).
    const Clip longClip{tone, 0, 2000000, 1500000};
    for (const auto* video : {&source, &silent}) {
        Observe any;
        CHECK(render(*video, output, 500000, 2500000, &longClip, any) == HEARTH_OK);
        const Pcm pcm = decode(output, dir);
        const Windows w = windows(pcm);
        std::printf("A1 truncated (%s): %zu samples, 1 kHz windows %ld..%ld (expected 150..199)\n",
            video == &source ? "with bed" : "no bed", pcm.frames(), w.first, w.last);
        CHECK(pcm.frames() == 96000);
        placed(w, 150, 199);
    }
    // Placement at zero on a 44.1 kHz stereo bed with a 48 kHz M4A clip: R follows the video.
    {
        const auto bed = dir + "/bed44.mp4", m4a = dir + "/tone48.m4a";
        run("ffmpeg -nostdin -v error -y -f lavfi -i testsrc2=size=160x90:rate=30 -f lavfi -i "
            "sine=frequency=440:sample_rate=44100 -t 3 -c:v libx264 -g 60 -bf 2 -pix_fmt yuv420p -c:a aac -ac 2 '" + bed + "'");
        run("ffmpeg -nostdin -v error -y -f lavfi -i sine=frequency=1000:sample_rate=48000 -t 2 -c:a aac '" + m4a + "'");
        const Clip zero{m4a, 500000, 1000000, 0};
        Observe any;
        CHECK(render(bed, output, 500000, 2500000, &zero, any) == HEARTH_OK);
        const Pcm pcm = decode(output, dir);
        const Windows w = windows(pcm);
        std::printf("A1 at zero on 44.1 kHz bed: %zu samples @%d, 1 kHz windows %ld..%ld (expected 0..49)\n",
            pcm.frames(), pcm.rate, w.first, w.last);
        CHECK(pcm.rate == 44100 && pcm.frames() == 88200);
        placed(w, 0, 49);
        fs::remove(bed); fs::remove(m4a);
    }

    // 4. Rejections leave no output or stage and preserve an existing destination.
    {
        const auto noAudio = dir + "/no-audio.mp4", garbage = dir + "/garbage.wav", surround = dir + "/surround.wav";
        fs::copy_file(silent, noAudio);
        std::ofstream(garbage) << "not a media file";
        run("ffmpeg -nostdin -v error -y -f lavfi -i sine=frequency=1000:sample_rate=44100 -t 1 -ac 3 '" + surround + "'");
        struct Bad { Clip clip; HearthStatus status; const char* text; };
        const Bad cases[] = {
            {{tone, 200000, 1200000, -1}, HEARTH_INVALID_ARGUMENT, "audioStartUs"},
            {{tone, 200000, 1200000, 2000000}, HEARTH_INVALID_ARGUMENT, "audioStartUs"},
            {{tone, 1000000, 1000000, 0}, HEARTH_INVALID_ARGUMENT, "audioOutUs"},
            {{tone, 1000000, 900000, 0}, HEARTH_INVALID_ARGUMENT, "audioOutUs"},
            {{tone, -1, 900000, 0}, HEARTH_INVALID_ARGUMENT, "audioInUs"},
            {{tone, 2500000, 3000000, 0}, HEARTH_INVALID_ARGUMENT, "exceeds"},
            {{tone, 1500000, 2000001, 0}, HEARTH_INVALID_ARGUMENT, "exceeds"},
            {{dir + "/missing.wav", 0, 1000000, 0}, HEARTH_INVALID_ARGUMENT, "readable"},
            {{"", 0, 1000000, 0}, HEARTH_INVALID_ARGUMENT, "nonempty"},
            {{dir, 0, 1000000, 0}, HEARTH_INVALID_ARGUMENT, "regular"},
            {{source, 0, 1000000, 0}, HEARTH_INVALID_ARGUMENT, "alias"},
            {{output, 0, 1000000, 0}, HEARTH_INVALID_ARGUMENT, "alias"},
            {{noAudio, 0, 1000000, 0}, HEARTH_INVALID_ARGUMENT, "no audio stream"},
            {{garbage, 0, 1000000, 0}, HEARTH_ENGINE_ERROR, "A1 audio clip:"},
            {{surround, 0, 500000, 0}, HEARTH_UNAVAILABLE, "mono/stereo"},
        };
        for (const auto& bad : cases) {
            sentinel(output); Observe invalid; std::string message;
            CHECK(render(source, output, 500000, 2500000, &bad.clip, invalid, &message) == bad.status);
            CHECK(message.find(bad.text) != std::string::npos);
            preserved(output); clean(dir);
        }
        // A1 path equal to (or linked to) the output: the clip itself is the destination and survives.
        const Clip self{tone, 0, 1000000, 0};
        Observe invalid;
        CHECK(render(source, tone, 500000, 2500000, &self, invalid) == HEARTH_INVALID_ARGUMENT);
        CHECK(read(tone) == toneBytes);
        const auto link = dir + "/link.mp4";
        fs::create_symlink(tone, link);
        CHECK(render(source, link, 500000, 2500000, &self, invalid) == HEARTH_INVALID_ARGUMENT);
        fs::remove(link);
        CHECK(::link(tone.c_str(), link.c_str()) == 0);
        CHECK(render(source, link, 500000, 2500000, &self, invalid) == HEARTH_INVALID_ARGUMENT);
        fs::remove(link);
        CHECK(read(tone) == toneBytes && read(source) == sourceBytes);
        clean(dir);
        // A size between the v1 and A1 layouts is an ABI mismatch, not a silent plain trim.
        HearthMediaTrimRequest req{};
        req.struct_size = static_cast<uint32_t>(HEARTH_MEDIA_TRIM_REQUEST_V1_SIZE + sizeof(void*));
        req.abi_version = HEARTH_MEDIA_TRIM_ABI; req.input_path = source.c_str(); req.output_path = output.c_str();
        req.in_us = 500000; req.out_us = 2500000; req.audio_path = tone.c_str(); req.audio_out_us = 1000000;
        sentinel(output);
        HearthBytes error{};
        CHECK(hearth_media_trim(&req, nullptr, nullptr, &error) == HEARTH_ABI_MISMATCH);
        hearth_bytes_release(&error);
        preserved(output);
        fs::remove(noAudio); fs::remove(garbage); fs::remove(surround);
    }

    // 5. A v1-size request (A1 bytes never read) or NULL audio_path is exactly the plain trim.
    {
        const auto plain = dir + "/plain.mp4";
        Observe any;
        CHECK(render(source, plain, 500000, 2500000, nullptr, any) == HEARTH_OK);
        const auto plainBytes = read(plain);
        CHECK(plainBytes != mixedBytes);
        // Exactly V1_SIZE bytes are allocated, so an over-read would trip ASan.
        std::unique_ptr<unsigned char[]> old(new unsigned char[HEARTH_MEDIA_TRIM_REQUEST_V1_SIZE]);
        HearthMediaTrimRequest full{};
        full.struct_size = static_cast<uint32_t>(HEARTH_MEDIA_TRIM_REQUEST_V1_SIZE); full.abi_version = HEARTH_MEDIA_TRIM_ABI;
        full.input_path = source.c_str(); full.output_path = output.c_str(); full.in_us = 500000; full.out_us = 2500000;
        std::memcpy(old.get(), &full, HEARTH_MEDIA_TRIM_REQUEST_V1_SIZE);
        HearthBytes error{};
        CHECK(hearth_media_trim(reinterpret_cast<const HearthMediaTrimRequest*>(old.get()), nullptr, nullptr, &error) == HEARTH_OK);
        hearth_bytes_release(&error);
        CHECK(read(output) == plainBytes);
        // Full-size struct whose A1 times are garbage but audio_path is NULL.
        full.struct_size = sizeof(full); full.audio_path = nullptr;
        full.audio_in_us = 7; full.audio_out_us = 3; full.audio_start_us = -5;
        CHECK(hearth_media_trim(&full, nullptr, nullptr, &error) == HEARTH_OK);
        hearth_bytes_release(&error);
        CHECK(read(output) == plainBytes);
        const Pcm pcm = decode(output, dir);
        CHECK(pcm.frames() == 96000 && windows(pcm).first < 0); // no 1 kHz anywhere
        fs::remove(plain); clean(dir);
    }

    // 6. Cancellation before/during/after the A1 render removes stages and keeps the destination.
    for (double point : {0.0, 0.15, 0.5, 0.79, 0.9, 0.99}) {
        for (const auto* video : {&source, &silent}) {
            sentinel(output); Observe cancel; cancel.cancelAt = point;
            CHECK(render(*video, output, 500000, 2500000, &main, cancel) == HEARTH_CANCELLED);
            // The A1 render reports [0.15,0.80); a 0.5 request must stop inside it.
            if (point == 0.5) CHECK(cancel.stoppedAt >= 0.5 && cancel.stoppedAt < 0.8);
            preserved(output); clean(dir);
        }
    }
    // Independent sessions: one A1 render cancelled mid-way, one completing in parallel.
    HearthStatus statuses[2]{};
    std::thread first([&] { Observe cancel; cancel.cancelAt = 0.5;
        statuses[0] = render(source, dir + "/cancel.mp4", 500000, 2500000, &main, cancel); });
    std::thread second([&] { Observe keep;
        statuses[1] = render(silent, dir + "/parallel.mp4", 500000, 2500000, &main, keep); });
    first.join(); second.join();
    CHECK(statuses[0] == HEARTH_CANCELLED && statuses[1] == HEARTH_OK);
    CHECK(!fs::exists(dir + "/cancel.mp4")); clean(dir);
    CHECK(read(source) == sourceBytes && read(tone) == toneBytes);
    fs::remove_all(dir);
}

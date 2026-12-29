#include "hearth/media.h"
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <iterator>
#include <string>
#include <thread>
#include <vector>
#include <unistd.h>
#define CHECK(e) do { if (!(e)) { std::fprintf(stderr, "CHECK failed: %s (%s:%d)\n", #e, __FILE__, __LINE__); std::abort(); } } while (0)
namespace fs = std::filesystem;
namespace {
std::vector<unsigned char> read(const std::string& path) {
    std::ifstream in(path, std::ios::binary);
    CHECK(in.good());
    return {std::istreambuf_iterator<char>(in), {}};
}
void run(const std::string& command) { CHECK(std::system(command.c_str()) == 0); }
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
    double last = 0, cancelAt = 2;
    unsigned calls = 0;
    static int report(void* p, double fraction) {
        auto& self = *static_cast<Observe*>(p);
        CHECK(std::this_thread::get_id() == self.caller);
        CHECK(std::isfinite(fraction) && fraction >= self.last && fraction <= 0.99);
        self.last = fraction; ++self.calls;
        return fraction < self.cancelAt;
    }
};
HearthStatus trim(const std::string& source, const std::string& output, int64_t inUs, int64_t outUs,
                  Observe& observer, std::string* message = nullptr) {
    HearthMediaTrimRequest req{sizeof(req), HEARTH_MEDIA_TRIM_ABI, source.c_str(), output.c_str(), inUs, outUs};
    HearthBytes error{};
    const auto status = hearth_media_trim(&req, Observe::report, &observer, &error);
    if (message) *message = error.data ? std::string(reinterpret_cast<char*>(error.data), error.length) : "";
    if (status != HEARTH_OK && status != HEARTH_CANCELLED && error.data)
        std::fprintf(stderr, "Expected/observed trim error: %.*s\n", static_cast<int>(error.length), error.data);
    hearth_bytes_release(&error);
    return status;
}
double mae(const unsigned char* a, const unsigned char* b, size_t length) {
    double value = 0;
    for (size_t i = 0; i < length; ++i) value += std::abs(static_cast<int>(a[i]) - b[i]);
    return value / length;
}
}
int main() {
    char pattern[] = "/tmp/hearth-video-trim-XXXXXX";
    CHECK(mkdtemp(pattern));
    const std::string dir(pattern), source = dir + "/source.mp4", output = dir + "/output.mp4";
    run("ffmpeg -nostdin -v error -y -f lavfi -i testsrc2=size=160x90:rate=30 "
        "-f lavfi -i sine=frequency=440:sample_rate=48000 -t 3 -c:v libx264 -g 60 -bf 2 -pix_fmt yuv420p -c:a aac '" + source + "'");
    const auto sourceBytes = read(source);
    Observe observer;
    CHECK(trim(source, output, 510000, 1730000, observer) == HEARTH_OK);
    CHECK(observer.calls > 1);
    clean(dir);
    run("ffmpeg -nostdin -v error -y -i '" + source + "' -vf 'trim=start=0.51:end=1.73,setpts=PTS-STARTPTS' "
        "-af 'atrim=start=0.51:end=1.73,asetpts=PTS-STARTPTS' -c:v libx264 -crf 18 -preset ultrafast -c:a aac -b:a 128k -ac 2 '" + dir + "/reference.mp4'");
    for (const auto* name : {"source", "output", "reference"})
        run("ffmpeg -nostdin -v error -y -i '" + dir + "/" + name + ".mp4' -an -pix_fmt yuv420p -f rawvideo '" + dir + "/" + name + ".yuv'");
    const auto src = read(dir + "/source.yuv"), actual = read(dir + "/output.yuv"), reference = read(dir + "/reference.yuv");
    constexpr size_t frameBytes = 160 * 90 * 3 / 2;
    CHECK(src.size() == 90 * frameBytes);
    CHECK(actual.size() == 36 * frameBytes && reference.size() == actual.size());
    // Long GOP + B frames + non-keyframe boundaries: first=16 and last=51,
    // determined from the independent source decode, not packet counts.
    CHECK(mae(actual.data(), src.data() + 16 * frameBytes, frameBytes) < 3.0);
    CHECK(mae(actual.data() + 35 * frameBytes, src.data() + 51 * frameBytes, frameBytes) < 3.0);
    CHECK(mae(actual.data(), reference.data(), actual.size()) < 1.0);
    for (const auto* name : {"output", "reference"})
        run("ffmpeg -nostdin -v error -y -i '" + dir + "/" + name + ".mp4' -vn -f f32le '" + dir + "/" + name + ".f32'");
    const auto audio = read(dir + "/output.f32"), expectedAudio = read(dir + "/reference.f32");
    // AAC edit lists retain precisely 1.22s*48000 samples per stereo channel.
    CHECK(audio.size() == 58560 * 2 * sizeof(float));
    CHECK(audio.size() == expectedAudio.size());
    // Same decoder/filter/encoder profile should yield matching samples, with
    // a small tolerance for alternate FFmpeg builds' floating-point behavior.
    double audioError = 0;
    for (size_t i = 0; i < audio.size(); i += sizeof(float)) {
        float a, b;
        std::memcpy(&a, audio.data() + i, sizeof(a)); std::memcpy(&b, expectedAudio.data() + i, sizeof(b));
        audioError += std::abs(a - b);
    }
    CHECK(audioError / (audio.size() / sizeof(float)) < 0.002);
    CHECK(read(source) == sourceBytes);

    for (double point : {0.0, 0.15, 0.90, 0.99}) {
        sentinel(output); Observe cancel; cancel.cancelAt = point;
        CHECK(trim(source, output, 510000, 1730000, cancel) == HEARTH_CANCELLED);
        preserved(output); clean(dir);
    }
    for (auto times : {std::pair<int64_t,int64_t>{-1, 1000000}, {1000000,1000000}, {0,4000000}, {510000,520000}}) {
        sentinel(output); Observe invalid;
        CHECK(trim(source, output, times.first, times.second, invalid) == HEARTH_INVALID_ARGUMENT);
        preserved(output); clean(dir);
    }
    {
        Observe invalid; std::string message;
        CHECK(trim(source, source, 0, 1000000, invalid, &message) == HEARTH_INVALID_ARGUMENT);
        CHECK(message.find("alias") != std::string::npos); CHECK(read(source) == sourceBytes);
        const auto alias = dir + "/hardlink.mp4"; CHECK(link(source.c_str(), alias.c_str()) == 0);
        CHECK(trim(source, alias, 0, 1000000, invalid) == HEARTH_INVALID_ARGUMENT);
        fs::remove(alias); fs::create_symlink(source, alias);
        CHECK(trim(source, alias, 0, 1000000, invalid) == HEARTH_INVALID_ARGUMENT);
        fs::remove(alias);
    }
    {
        const auto bad = dir + "/bad.mp4"; std::ofstream(bad) << "not a media file";
        sentinel(output); Observe invalid;
        CHECK(trim(bad, output, 0, 1000000, invalid) == HEARTH_ENGINE_ERROR);
        preserved(output); clean(dir);
        HearthMediaTrimRequest request{4, HEARTH_MEDIA_TRIM_ABI, source.c_str(), output.c_str(), 0, 1000000};
        HearthBytes error{};
        CHECK(hearth_media_trim(&request, nullptr, nullptr, &error) == HEARTH_ABI_MISMATCH);
        hearth_bytes_release(&error);
        request.struct_size = sizeof(request); request.abi_version = 99;
        CHECK(hearth_media_trim(&request, nullptr, nullptr, &error) == HEARTH_ABI_MISMATCH);
        hearth_bytes_release(&error);
        preserved(output);
    }
    {
        const auto blocked = dir + "/blocked.mp4"; fs::create_directory(blocked);
        sentinel(blocked + "/child"); Observe fail;
        CHECK(trim(source, blocked, 510000, 1730000, fail) == HEARTH_ENGINE_ERROR);
        preserved(blocked + "/child"); clean(dir);
    }
    {
        const auto vfr = dir + "/vfr.mp4";
        run("ffmpeg -nostdin -v error -y -i '" + source + "' -vf \"select='not(eq(n,20))'\" -fps_mode vfr -an -c:v libx264 '" + vfr + "'");
        sentinel(output); Observe invalid;
        CHECK(trim(vfr, output, 510000, 1730000, invalid) == HEARTH_UNAVAILABLE);
        preserved(output); clean(dir);
        const auto rotated = dir + "/rotated.mp4";
        run("ffmpeg -nostdin -v error -y -display_rotation:v:0 90 -i '" + source + "' -c copy '" + rotated + "'");
        CHECK(trim(rotated, output, 510000, 1730000, invalid) == HEARTH_UNAVAILABLE);
        preserved(output); clean(dir);
    }
    // Two independent sessions must not share cancellation pipes or stages.
    HearthStatus statuses[2]{};
    std::thread first([&] { Observe cancel; cancel.cancelAt = 0.15; statuses[0] = trim(source, dir + "/cancel.mp4", 0, 1000000, cancel); });
    std::thread second([&] { Observe keep; statuses[1] = trim(source, dir + "/parallel.mp4", 1000000, 2000000, keep); });
    first.join(); second.join();
    CHECK(statuses[0] == HEARTH_CANCELLED && statuses[1] == HEARTH_OK);
    CHECK(!fs::exists(dir + "/cancel.mp4")); clean(dir);
    fs::remove_all(dir);
}

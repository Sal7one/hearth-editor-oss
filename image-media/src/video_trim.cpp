#include "hearth/media.h"
#include "hearth/foundation_cpp.h"
#include "../legacy/media/media_engine.h"
#include "../legacy/common/json_utils.h"
extern "C" {
#include <libavcodec/avcodec.h>
#include <libavfilter/avfilter.h>
#include <libavfilter/buffersink.h>
#include <libavfilter/buffersrc.h>
#include <libavformat/avformat.h>
#include <libavutil/channel_layout.h>
#include <libavutil/opt.h>
#include <libavutil/pixdesc.h>
#include <libavutil/audio_fifo.h>
#include <libavutil/imgutils.h>
#include <libswresample/swresample.h>
#include <libswscale/swscale.h>
}
#include <algorithm>
#include <atomic>
#include <cerrno>
#include <climits>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <exception>
#include <fcntl.h>
#include <memory>
#include <poll.h>
#include <stdexcept>
#include <string>
#include <sys/stat.h>
#include <thread>
#include <unistd.h>
#include <vector>

namespace {
constexpr AVRational micros{1, 1000000};
struct Failure : std::runtime_error {
    HearthStatus status;
    Failure(HearthStatus s, const std::string& text) : std::runtime_error(text), status(s) {}
};
void check(int result, const char* operation) {
    if (result >= 0) return;
    char text[AV_ERROR_MAX_STRING_SIZE]{};
    av_strerror(result, text, sizeof(text));
    throw Failure(HEARTH_ENGINE_ERROR, std::string(operation) + ": " + text);
}
void require(bool condition, const char* text, HearthStatus status = HEARTH_UNAVAILABLE) {
    if (!condition) throw Failure(status, text);
}
struct Progress {
    HearthProgressCallback fn;
    void* context;
    double last = 0;
    bool cancelled = false;
    bool report(double value) {
        last = std::max(last, std::clamp(value, 0.0, 0.99));
        if (!cancelled && fn && fn(context, last) == 0) cancelled = true;
        return !cancelled;
    }
    void tick(double value) {
        if (!report(value)) throw Failure(HEARTH_CANCELLED, "Video trim cancelled");
    }
};
struct Input {
    AVFormatContext* fmt = nullptr;
    explicit Input(const std::string& path) {
        AVDictionary* opts = nullptr;
        av_dict_set(&opts, "protocol_whitelist", "file", 0);
        av_dict_set_int(&opts, "probesize", 4 * 1024 * 1024, 0);
        av_dict_set_int(&opts, "analyzeduration", 2000000, 0);
        const int result = avformat_open_input(&fmt, path.c_str(), nullptr, &opts);
        av_dict_free(&opts);
        check(result, "Open trim input");
        try { check(avformat_find_stream_info(fmt, nullptr), "Probe trim input"); }
        catch (...) { avformat_close_input(&fmt); throw; }
    }
    ~Input() { avformat_close_input(&fmt); }
};
struct Decoder {
    AVCodecContext* ctx = nullptr;
    explicit Decoder(AVStream* stream, int threads = 1) {
        const AVCodec* codec = avcodec_find_decoder(stream->codecpar->codec_id);
        require(codec, "No decoder for trim stream");
        ctx = avcodec_alloc_context3(codec);
        if (!ctx) throw std::bad_alloc();
        try {
            check(avcodec_parameters_to_context(ctx, stream->codecpar), "Copy decoder parameters");
            ctx->pkt_timebase = stream->time_base;
            ctx->thread_count = threads;
            check(avcodec_open2(ctx, codec, nullptr), "Open trim decoder");
        } catch (...) { avcodec_free_context(&ctx); throw; }
    }
    ~Decoder() { avcodec_free_context(&ctx); }
};
struct Packet {
    AVPacket* p = av_packet_alloc();
    Packet() { if (!p) throw std::bad_alloc(); }
    ~Packet() { av_packet_free(&p); }
};
struct Frame {
    AVFrame* p = av_frame_alloc();
    Frame() { if (!p) throw std::bad_alloc(); }
    ~Frame() { av_frame_free(&p); }
};
struct Stage {
    std::string path;
    explicit Stage(const std::string& output) : path(output + ".hearth-trim-XXXXXX.mp4") {
        int fd = mkstemps(path.data(), 4);
        if (fd < 0) throw Failure(HEARTH_ENGINE_ERROR,
            std::string("Create trim stage: ") + std::strerror(errno));
        if (close(fd)) {
            const std::string cause = std::strerror(errno);
            std::remove(path.c_str());
            throw Failure(HEARTH_ENGINE_ERROR, "Close trim stage: " + cause);
        }
    }
    ~Stage() { std::remove(path.c_str()); }
};
struct Profile {
    int video = -1, audio = -1, rate = 0;
    AVRational frameRate{}, timeBase{};
    int64_t audioSamples = 0, selected = 0;
};
Profile profile(AVFormatContext* fmt) {
    Profile result;
    require(fmt->iformat && std::string(fmt->iformat->name).find("mov") != std::string::npos,
        "Trim v1 supports MP4/MOV input only");
    require(fmt->duration > 0 && fmt->duration <= 600000000,
        "Trim v1 requires a source duration of at most 600 seconds");
    for (unsigned i = 0; i < fmt->nb_streams; ++i) {
        AVStream* st = fmt->streams[i];
        AVCodecParameters* p = st->codecpar;
        if (p->codec_type == AVMEDIA_TYPE_VIDEO && result.video < 0) {
            result.video = static_cast<int>(i);
            require(!(st->disposition & AV_DISPOSITION_ATTACHED_PIC), "Attached pictures are unsupported");
            require(p->width > 0 && p->height > 0 && p->width <= 1920 && p->height <= 1080 &&
                p->width % 2 == 0 && p->height % 2 == 0, "Trim v1 supports even video dimensions up to 1920x1080");
            require(p->format == AV_PIX_FMT_YUV420P, "Trim v1 supports 8-bit SDR yuv420p only");
            require((p->sample_aspect_ratio.num == 0 || av_cmp_q(p->sample_aspect_ratio, {1, 1}) == 0) &&
                (st->sample_aspect_ratio.num == 0 || av_cmp_q(st->sample_aspect_ratio, {1, 1}) == 0),
                "Trim v1 requires square pixels");
            require(p->color_trc != AVCOL_TRC_SMPTE2084 && p->color_trc != AVCOL_TRC_ARIB_STD_B67 &&
                p->color_primaries != AVCOL_PRI_BT2020, "Trim v1 does not support HDR/wide-gamut video");
            for (int j = 0; j < p->nb_coded_side_data; ++j)
                require(p->coded_side_data[j].type != AV_PKT_DATA_DISPLAYMATRIX,
                    "Trim v1 does not support display rotation metadata");
            require(!av_dict_get(st->metadata, "rotate", nullptr, 0), "Trim v1 does not support rotation");
            result.frameRate = st->avg_frame_rate;
            result.timeBase = st->time_base;
            require(result.frameRate.num > 0 && result.frameRate.den > 0 &&
                av_q2d(result.frameRate) >= 1 && av_q2d(result.frameRate) <= 60,
                "Trim v1 requires a known CFR frame rate from 1 to 60 fps");
        } else if (p->codec_type == AVMEDIA_TYPE_AUDIO && result.audio < 0) {
            result.audio = static_cast<int>(i);
            result.rate = p->sample_rate;
            require((p->sample_rate == 44100 || p->sample_rate == 48000) &&
                p->ch_layout.nb_channels >= 1 && p->ch_layout.nb_channels <= 2,
                "Trim v1 requires mono/stereo audio at 44100 or 48000 Hz");
            require(st->start_time == 0 && st->duration > 0, "Trim v1 requires known audio duration starting at zero");
            result.audioSamples = av_rescale_q(st->duration, st->time_base, {1, p->sample_rate});
        } else {
            throw Failure(HEARTH_UNAVAILABLE, "Trim v1 supports one video and at most one audio stream only");
        }
    }
    require(result.video >= 0, "Trim v1 requires a video stream");
    return result;
}
// Decode with a single reusable frame/packet; verify the actual grid, not metadata alone.
int64_t scanVideo(Input& input, const Profile& p, int64_t inUs, int64_t outUs,
                  Progress& progress, double base, double span, bool source) {
    AVStream* st = input.fmt->streams[p.video];
    Decoder decoder(st);
    Frame frame; Packet packet;
    int64_t count = 0, selected = 0;
    auto receive = [&] {
        for (;;) {
            const int rc = avcodec_receive_frame(decoder.ctx, frame.p);
            if (rc == AVERROR(EAGAIN) || rc == AVERROR_EOF) break;
            check(rc, "Decode trim video");
            const int64_t pts = frame.p->best_effort_timestamp;
            require(!av_frame_get_side_data(frame.p, AV_FRAME_DATA_DISPLAYMATRIX) &&
                frame.p->color_trc != AVCOL_TRC_SMPTE2084 && frame.p->color_trc != AVCOL_TRC_ARIB_STD_B67 &&
                frame.p->color_primaries != AVCOL_PRI_BT2020,
                "Trim v1 rejects per-frame rotation/HDR metadata");
            require(frame.p->format == AV_PIX_FMT_YUV420P &&
                frame.p->width == st->codecpar->width && frame.p->height == st->codecpar->height,
                "Trim v1 rejects changing video format/dimensions");
            const int64_t expected = av_rescale_q(count, av_inv_q(p.frameRate), st->time_base);
            require(pts != AV_NOPTS_VALUE && pts == expected,
                "Trim v1 requires decoded CFR timestamps starting at zero");
            if (av_compare_ts(pts, st->time_base, inUs, micros) >= 0 &&
                av_compare_ts(pts, st->time_base, outUs, micros) < 0) ++selected;
            ++count;
            require(count <= 36001, "Trim v1 frame budget exceeded");
            if (count % 16 == 0) progress.tick(base + span * std::min(1.0,
                av_q2d(st->time_base) * static_cast<double>(pts) / (input.fmt->duration / 1000000.0)));
            av_frame_unref(frame.p);
        }
    };
    int rc;
    while ((rc = av_read_frame(input.fmt, packet.p)) >= 0) {
        if (packet.p->stream_index == p.video) {
            check(avcodec_send_packet(decoder.ctx, packet.p), "Send trim video packet");
            receive();
        }
        av_packet_unref(packet.p);
    }
    if (rc != AVERROR_EOF) check(rc, "Read trim input");
    check(avcodec_send_packet(decoder.ctx, nullptr), "Flush trim decoder");
    receive();
    if (source) {
        require(count > 0 && selected > 0, "Trim range contains no video frames", HEARTH_INVALID_ARGUMENT);
        require(av_compare_ts(outUs, micros, count, av_inv_q(p.frameRate)) <= 0,
            "Trim range exceeds decoded video duration", HEARTH_INVALID_ARGUMENT);
        if (p.audio >= 0) {
            AVStream* audio = input.fmt->streams[p.audio];
            require(audio->duration != AV_NOPTS_VALUE &&
                av_compare_ts(outUs, micros, audio->duration, audio->time_base) <= 0,
                "Trim range exceeds audio duration", HEARTH_INVALID_ARGUMENT);
        }
        return selected;
    }
    return count;
}
// Decode the complete published audio candidate as well. AAC can expose up to
// one padded codec frame beyond the container's exact sample duration; retain
// the packet skip-sample metadata and separately require that exact duration.
void validateAudio(const std::string& path, int64_t expected, Progress& progress, bool source = false) {
    Input input(path);
    const int index = av_find_best_stream(input.fmt, AVMEDIA_TYPE_AUDIO, -1, -1, nullptr, 0);
    check(index, "Find trim audio stream");
    Decoder decoder(input.fmt->streams[index]); Frame frame; Packet packet;
    int64_t samples = 0;
    auto receive = [&] {
        for (;;) {
            int rc = avcodec_receive_frame(decoder.ctx, frame.p);
            if (rc == AVERROR(EAGAIN) || rc == AVERROR_EOF) break;
            check(rc, "Decode trim audio");
            require(frame.p->nb_samples > 0, "Trim audio decoder returned no samples", HEARTH_ENGINE_ERROR);
            const auto pts = frame.p->best_effort_timestamp;
            require(pts != AV_NOPTS_VALUE && pts == av_rescale_q(samples, {1, decoder.ctx->sample_rate},
                input.fmt->streams[index]->time_base), "Trim v1 requires continuous zero-origin audio timestamps",
                source ? HEARTH_UNAVAILABLE : HEARTH_ENGINE_ERROR);
            samples += frame.p->nb_samples;
            require(samples <= expected + 1024, "Trim audio exceeds selected sample range", HEARTH_ENGINE_ERROR);
            progress.tick(source ? 0.149 : 0.99);
            av_frame_unref(frame.p);
        }
    };
    int rc;
    while ((rc = av_read_frame(input.fmt, packet.p)) >= 0) {
        if (packet.p->stream_index == index) {
            check(avcodec_send_packet(decoder.ctx, packet.p), "Send trim audio packet");
            receive();
        }
        av_packet_unref(packet.p);
    }
    if (rc != AVERROR_EOF) check(rc, "Read trim audio");
    check(avcodec_send_packet(decoder.ctx, nullptr), "Flush trim audio decoder");
    receive();
    require(samples >= expected, "Trim audio contains fewer samples than requested", HEARTH_ENGINE_ERROR);
}
struct Pipe {
    int fd[2]{-1, -1};
    Pipe() {
        if (pipe(fd)) throw Failure(HEARTH_ENGINE_ERROR, "Create trim progress/cancel pipe failed");
        for (int value : fd) {
            if (fcntl(value, F_SETFL, fcntl(value, F_GETFL) | O_NONBLOCK) < 0) {
                close(fd[0]); close(fd[1]); fd[0] = fd[1] = -1;
                throw Failure(HEARTH_ENGINE_ERROR, "Configure trim pipe failed");
            }
        }
    }
    ~Pipe() { if (fd[0] >= 0) close(fd[0]); if (fd[1] >= 0) close(fd[1]); }
};
std::string quote(const std::string& s) { return "\"" + stt::JsonUtils::escape(s) + "\""; }
void execute(const HearthMediaTrimRequest& req, const Profile& p, const Stage& stage, Progress& progress) {
    Pipe events, cancel;
    const int64_t first = av_rescale_q_rnd(req.in_us, micros, p.timeBase, AV_ROUND_UP);
    const int64_t end = av_rescale_q_rnd(req.out_us, micros, p.timeBase, AV_ROUND_UP);
    std::string argv = quote("-i") + "," + quote(req.input_path) + "," + quote("-vf") + "," +
        quote("trim=start_pts=" + std::to_string(first) + ":end_pts=" + std::to_string(end) + ",setpts=PTS-STARTPTS");
    if (p.audio >= 0) {
        const int64_t firstSample = av_rescale_q_rnd(req.in_us, micros, {1, p.rate}, AV_ROUND_UP);
        const int64_t endSample = av_rescale_q_rnd(req.out_us, micros, {1, p.rate}, AV_ROUND_UP);
        argv += "," + quote("-af") + "," + quote("atrim=start_sample=" + std::to_string(firstSample) +
            ":end_sample=" + std::to_string(endSample) + ",asetpts=PTS-STARTPTS");
    }
    argv += ",\"-crf\",\"18\",\"-preset\",\"ultrafast\",\"-f\",\"mp4\"," + quote(stage.path);
    const std::string request = "{\"type\":\"raw\",\"argv\":[" + argv + "],\"progress_fd\":" +
        std::to_string(events.fd[1]) + ",\"cancel_fd\":" + std::to_string(cancel.fd[0]) + "}";
    std::atomic<bool> done{false};
    std::string response;
    std::exception_ptr workerError;
    std::thread worker([&] {
        try { response = hearth::media::runJsonV2(request); } catch (...) { workerError = std::current_exception(); }
        done.store(true, std::memory_order_release);
    });
    // Always signal and join before destroying pipes or propagating a callback/parser exception.
    auto signal = [&] { char byte = 1; (void)write(cancel.fd[1], &byte, 1); };
    try {
        std::string line;
        line.reserve(4096);
        while (!done.load(std::memory_order_acquire)) {
            pollfd fd{events.fd[0], POLLIN, 0};
            const int rc = poll(&fd, 1, 50);
            if (rc < 0 && errno != EINTR) throw Failure(HEARTH_ENGINE_ERROR, "Trim progress poll failed");
            char buffer[1024];
            const ssize_t length = read(events.fd[0], buffer, sizeof(buffer));
            for (ssize_t i = 0; i < length; ++i) {
                if (buffer[i] == '\n') {
                    stt::JsonValue json; std::string error; double fraction;
                    if (stt::JsonUtils::parse(line, json, &error)) {
                        const auto* value = json.find("progress");
                        if (value && value->asDouble(fraction) && std::isfinite(fraction))
                            progress.report(0.15 + 0.65 * std::clamp(fraction, 0.0, 1.0));
                    }
                    line.clear();
                } else if (line.size() < 4096) line += buffer[i];
            }
            if (!progress.report(progress.last)) signal();
        }
        worker.join();
    } catch (...) { signal(); worker.join(); throw; }
    progress.tick(0.80);
    if (workerError) std::rethrow_exception(workerError);
    stt::JsonValue json; std::string parseError, status, message;
    require(stt::JsonUtils::parse(response, json, &parseError) && json.find("status") &&
        json.find("status")->asString(status), "Invalid trim engine response", HEARTH_ENGINE_ERROR);
    if (status != "DONE") {
        if (json.find("message")) json.find("message")->asString(message);
        throw Failure(status == "CANCELLED" ? HEARTH_CANCELLED : HEARTH_ENGINE_ERROR,
            message.empty() ? response : message);
    }
}
struct Output {
    AVFormatContext* fmt = nullptr;
    explicit Output(const std::string& path) {
        check(avformat_alloc_output_context2(&fmt, nullptr, "mp4", path.c_str()), "Create trim muxer");
        require(fmt, "Missing trim muxer", HEARTH_ENGINE_ERROR);
    }
    ~Output() { if (fmt) { if (fmt->pb) avio_closep(&fmt->pb); avformat_free_context(fmt); } }
};
// The frozen encoder emits a zero-duration final video packet. MP4 marks it
// discard via its edit list. Repair only our own checked no-B-frame CFR stage;
// preserve all audio packet timestamps/durations/skip-sample side data unchanged.
void repairStage(const Stage& raw, const Stage& fixed, const Profile& p, Progress& progress) {
    Input input(raw.path); Output output(fixed.path);
    int video = -1;
    for (unsigned i = 0; i < input.fmt->nb_streams; ++i) {
        AVStream* src = input.fmt->streams[i];
        AVStream* dst = avformat_new_stream(output.fmt, nullptr);
        if (!dst) throw std::bad_alloc();
        check(avcodec_parameters_copy(dst->codecpar, src->codecpar), "Copy trim mux parameters");
        dst->codecpar->codec_tag = 0;
        dst->time_base = src->time_base;
        if (src->codecpar->codec_type == AVMEDIA_TYPE_VIDEO) {
            video = static_cast<int>(i);
            require(src->codecpar->codec_id == AV_CODEC_ID_H264, "Trim requires libx264 H264 output");
            dst->avg_frame_rate = dst->r_frame_rate = p.frameRate;
        }
    }
    require(video >= 0, "Trim stage has no video", HEARTH_ENGINE_ERROR);
    check(avio_open(&output.fmt->pb, fixed.path.c_str(), AVIO_FLAG_WRITE), "Open repaired trim stage");
    check(avformat_write_header(output.fmt, nullptr), "Write trim header");
    Packet packet; int64_t count = 0; int rc;
    while ((rc = av_read_frame(input.fmt, packet.p)) >= 0) {
        AVStream* src = input.fmt->streams[packet.p->stream_index];
        AVStream* dst = output.fmt->streams[packet.p->stream_index];
        if (packet.p->stream_index == video) {
            const auto expected = av_rescale_q(count, av_inv_q(p.frameRate), src->time_base);
            require(packet.p->pts == expected && packet.p->dts == expected,
                "Trim stage is not the required no-B-frame CFR profile", HEARTH_ENGINE_ERROR);
            packet.p->duration = av_rescale_q(count + 1, av_inv_q(p.frameRate), src->time_base) - expected;
            packet.p->flags &= ~AV_PKT_FLAG_DISCARD;
            ++count;
            progress.tick(0.80 + 0.10 * static_cast<double>(count) / p.selected);
        }
        av_packet_rescale_ts(packet.p, src->time_base, dst->time_base);
        packet.p->pos = -1;
        check(av_interleaved_write_frame(output.fmt, packet.p), "Write repaired trim packet");
        av_packet_unref(packet.p);
    }
    if (rc != AVERROR_EOF) check(rc, "Read encoded trim stage");
    require(count == p.selected, "Trim encoded frame count differs from selected source frames", HEARTH_ENGINE_ERROR);
    check(av_write_trailer(output.fmt), "Finalize trim MP4");
    check(avio_closep(&output.fmt->pb), "Close trim MP4");
}
void validatePaths(const HearthMediaTrimRequest& req) {
    require(req.input_path && req.output_path && *req.input_path && *req.output_path &&
        strnlen(req.input_path, 4097) <= 4096 && strnlen(req.output_path, 4097) <= 4096,
        "Trim requires nonempty local paths of at most 4096 bytes", HEARTH_INVALID_ARGUMENT);
    struct stat in{}, out{};
    require(stat(req.input_path, &in) == 0 && S_ISREG(in.st_mode), "Trim input must be a readable regular local file", HEARTH_INVALID_ARGUMENT);
    require(in.st_size > 0 && in.st_size <= 512LL * 1024 * 1024,
        "Trim v1 supports nonempty source files up to 512 MiB");
    if (stat(req.output_path, &out) == 0)
        require(in.st_dev != out.st_dev || in.st_ino != out.st_ino,
            "Trim output must not alias its source", HEARTH_INVALID_ARGUMENT);
    char* input = realpath(req.input_path, nullptr);
    char* output = realpath(req.output_path, nullptr);
    const bool same = input && output && std::strcmp(input, output) == 0;
    free(input); free(output);
    require(!same, "Trim output must not alias its source", HEARTH_INVALID_ARGUMENT);
}

// ---- Optional A1 audio clip ------------------------------------------------
// The legacy raw box cannot run this graph: its -filter_complex adapter names
// buffer sources by per-type position, so a video-only source plus an audio-only
// clip leaves unmatched pads (and it reserves the "out" label). A1 therefore
// decodes, filters and encodes here with the same trim filter and H264 CRF18
// ultrafast / AAC 128k settings, then shares the stage repair, decoded
// verification and publication path of the plain trim.
int64_t ceilSamples(int64_t us, int rate) { return av_rescale_q_rnd(us, micros, {1, rate}, AV_ROUND_UP); }
struct ClipPlan {
    bool present = false;
    int stream = -1, clipRate = 0, rate = 0;
    int64_t clipFirst = 0, clipEnd = 0; // A1 source samples at clipRate
    int64_t start = 0, samples = 0;     // timeline placement and output length at rate
};
bool sameFile(const char* a, const char* b) {
    struct stat x{}, y{};
    if (stat(a, &x) == 0 && stat(b, &y) == 0 && x.st_dev == y.st_dev && x.st_ino == y.st_ino) return true;
    char* left = realpath(a, nullptr);
    char* right = realpath(b, nullptr);
    const bool same = left && right && std::strcmp(left, right) == 0;
    free(left); free(right);
    return same;
}
void validateClipRequest(const HearthMediaTrimRequest& req) {
    require(*req.audio_path && strnlen(req.audio_path, 4097) <= 4096,
        "A1 audio clip requires a nonempty local path of at most 4096 bytes", HEARTH_INVALID_ARGUMENT);
    require(req.audio_in_us >= 0 && req.audio_out_us > req.audio_in_us,
        "A1 audio clip requires 0 <= audioInUs < audioOutUs", HEARTH_INVALID_ARGUMENT);
    require(req.audio_start_us >= 0 && req.audio_start_us < req.out_us - req.in_us,
        "A1 audio clip requires 0 <= audioStartUs < trimmed duration", HEARTH_INVALID_ARGUMENT);
    struct stat st{};
    require(stat(req.audio_path, &st) == 0 && S_ISREG(st.st_mode) && access(req.audio_path, R_OK) == 0,
        "A1 audio clip must be a readable regular local file", HEARTH_INVALID_ARGUMENT);
    require(st.st_size > 0 && st.st_size <= 512LL * 1024 * 1024, "A1 audio clip supports nonempty files up to 512 MiB");
    require(!sameFile(req.audio_path, req.output_path) && !sameFile(req.audio_path, req.input_path),
        "A1 audio clip must not alias the trim input or output", HEARTH_INVALID_ARGUMENT);
}
std::unique_ptr<Input> openClip(const char* path) {
    try { return std::make_unique<Input>(path); }
    catch (const Failure& e) { throw Failure(e.status, std::string("A1 audio clip: ") + e.what()); }
}
// Runs before any video decode: one decodable mono/stereo stream whose declared
// duration covers the range. Rendering re-checks the range against decoded audio.
ClipPlan probeClip(const HearthMediaTrimRequest& req) {
    ClipPlan plan;
    plan.present = true;
    auto input = openClip(req.audio_path);
    plan.stream = av_find_best_stream(input->fmt, AVMEDIA_TYPE_AUDIO, -1, -1, nullptr, 0);
    require(plan.stream >= 0, "A1 audio clip has no audio stream", HEARTH_INVALID_ARGUMENT);
    AVStream* st = input->fmt->streams[plan.stream];
    const AVCodecParameters* par = st->codecpar;
    require(par->sample_rate >= 8000 && par->sample_rate <= 192000 &&
        par->ch_layout.nb_channels >= 1 && par->ch_layout.nb_channels <= 2,
        "A1 audio clip requires mono/stereo audio at 8000..192000 Hz");
    plan.clipRate = par->sample_rate;
    plan.clipFirst = ceilSamples(req.audio_in_us, plan.clipRate);
    plan.clipEnd = ceilSamples(req.audio_out_us, plan.clipRate);
    require(plan.clipEnd > plan.clipFirst, "A1 audio clip range selects no samples", HEARTH_INVALID_ARGUMENT);
    int64_t available = 0;
    if (st->duration != AV_NOPTS_VALUE && st->duration > 0)
        available = av_rescale_q(st->duration, st->time_base, {1, plan.clipRate});
    else if (input->fmt->duration > 0)
        available = av_rescale_q(input->fmt->duration, AV_TIME_BASE_Q, {1, plan.clipRate});
    require(available > 0, "A1 audio clip requires a known duration");
    require(plan.clipEnd <= available, "A1 audio clip range exceeds its duration", HEARTH_INVALID_ARGUMENT);
    Decoder decoder(st); Frame frame; Packet packet;
    int got = AVERROR(EAGAIN), rc;
    while (got == AVERROR(EAGAIN) && (rc = av_read_frame(input->fmt, packet.p)) != AVERROR_EOF) {
        check(rc, "Read A1 audio clip");
        if (packet.p->stream_index == plan.stream) {
            const int sent = avcodec_send_packet(decoder.ctx, packet.p);
            av_packet_unref(packet.p);
            check(sent, "Decode A1 audio clip");
            got = avcodec_receive_frame(decoder.ctx, frame.p);
        } else {
            av_packet_unref(packet.p);
        }
    }
    if (got == AVERROR(EAGAIN)) {
        check(avcodec_send_packet(decoder.ctx, nullptr), "Flush A1 audio clip");
        got = avcodec_receive_frame(decoder.ctx, frame.p);
    }
    if (got != AVERROR_EOF) check(got, "Decode A1 audio clip");
    require(got >= 0 && frame.p->nb_samples > 0, "A1 audio clip decodes no samples");
    require(frame.p->sample_rate == plan.clipRate && frame.p->ch_layout.nb_channels == par->ch_layout.nb_channels,
        "A1 audio clip decodes to a different format than it declares");
    return plan;
}
void placeClip(ClipPlan& plan, const HearthMediaTrimRequest& req, const Profile& video) {
    plan.rate = video.audio >= 0 ? video.rate : 48000;
    plan.start = ceilSamples(req.audio_start_us, plan.rate);
    plan.samples = ceilSamples(req.out_us, plan.rate) - ceilSamples(req.in_us, plan.rate);
}
struct Graph {
    AVFilterGraph* graph = avfilter_graph_alloc();
    Graph() { if (!graph) throw std::bad_alloc(); }
    ~Graph() { avfilter_graph_free(&graph); }
};
struct Links {
    AVFilterInOut* list = nullptr;
    ~Links() { avfilter_inout_free(&list); }
    void add(const char* name, AVFilterContext* filter) {
        AVFilterInOut* item = avfilter_inout_alloc();
        if (!item) throw std::bad_alloc();
        item->next = list;
        list = item;
        item->filter_ctx = filter;
        item->pad_idx = 0;
        if (!(item->name = av_strdup(name))) throw std::bad_alloc();
    }
};
struct Encoder {
    AVCodecContext* ctx = nullptr;
    explicit Encoder(const char* name) {
        const AVCodec* codec = avcodec_find_encoder_by_name(name);
        require(codec, "Trim v1 requires packaged libx264 and AAC encoders");
        if (!(ctx = avcodec_alloc_context3(codec))) throw std::bad_alloc();
    }
    ~Encoder() { avcodec_free_context(&ctx); }
};
AVFilterContext* endpoint(Graph& graph, const char* type, const char* name, const std::string& args) {
    const AVFilter* filter = avfilter_get_by_name(type);
    require(filter, "Packaged FFmpeg lacks an A1 render buffer filter");
    AVFilterContext* context = nullptr;
    check(avfilter_graph_create_filter(&context, filter, name, args.empty() ? nullptr : args.c_str(),
        nullptr, graph.graph), "Create A1 render filter endpoint");
    return context;
}
// False once the graph no longer accepts frames from this source.
bool push(AVFilterContext* source, AVFrame* frame) {
    const int rc = av_buffersrc_add_frame_flags(source, frame, AV_BUFFERSRC_FLAG_KEEP_REF);
    if (rc == AVERROR_EOF) return false;
    check(rc, "Push A1 render frame");
    return true;
}
void finish(AVFilterContext* source) {
    const int rc = av_buffersrc_add_frame_flags(source, nullptr, 0);
    if (rc != AVERROR_EOF) check(rc, "Close A1 render source");
}
// One decoded audio stream feeding an abuffer. Its timestamps must be continuous
// from the first decoded sample; the pushed PTS is that sample index. The source
// is closed once `end` samples were pushed (atrim discards everything after).
struct AudioInput {
    AVStream* stream = nullptr;
    std::unique_ptr<Decoder> decoder;
    AVFilterContext* source = nullptr;
    AVChannelLayout layout{};
    int64_t samples = 0, origin = AV_NOPTS_VALUE, end = 0;
    bool open = false;
    ~AudioInput() { av_channel_layout_uninit(&layout); }
    void init(AVStream* st, int64_t last) {
        stream = st;
        end = last;
        decoder = std::make_unique<Decoder>(st);
        av_channel_layout_default(&layout, decoder->ctx->ch_layout.nb_channels);
        open = true;
    }
    std::string args() const {
        char name[64]{};
        require(av_channel_layout_describe(&layout, name, sizeof(name)) > 0, "Describe A1 render audio layout",
            HEARTH_ENGINE_ERROR);
        const char* format = av_get_sample_fmt_name(decoder->ctx->sample_fmt);
        require(format, "A1 render audio decoder has no sample format");
        const std::string rate = std::to_string(decoder->ctx->sample_rate);
        return "time_base=1/" + rate + ":sample_rate=" + rate + ":sample_fmt=" + format + ":channel_layout=" + name;
    }
    void receive(AVFrame* frame) {
        for (;;) {
            const int rc = avcodec_receive_frame(decoder->ctx, frame);
            if (rc == AVERROR(EAGAIN) || rc == AVERROR_EOF) return;
            check(rc, "Decode A1 render audio");
            if (open) {
                require(frame->nb_samples > 0 && frame->sample_rate == decoder->ctx->sample_rate &&
                    frame->format == decoder->ctx->sample_fmt && frame->ch_layout.nb_channels == layout.nb_channels,
                    "A1 render audio changes format mid-stream");
                const int64_t ts = frame->best_effort_timestamp;
                if (ts != AV_NOPTS_VALUE) {
                    const int64_t at = av_rescale_q(ts, stream->time_base, {1, frame->sample_rate});
                    if (origin == AV_NOPTS_VALUE) origin = at - samples;
                    require(std::llabs(at - origin - samples) <= 1, "A1 render requires continuous audio timestamps");
                }
                av_channel_layout_uninit(&frame->ch_layout);
                check(av_channel_layout_copy(&frame->ch_layout, &layout), "Copy A1 render audio layout");
                frame->pts = samples;
                samples += frame->nb_samples;
                open = push(source, frame) && samples < end;
                if (!open) finish(source);
            }
            av_frame_unref(frame);
        }
    }
    void send(AVPacket* packet) {
        const int rc = avcodec_send_packet(decoder->ctx, packet);
        if (packet) av_packet_unref(packet);
        check(rc, "Send A1 render audio packet");
    }
};
void encode(AVCodecContext* encoder, AVFormatContext* fmt, AVStream* stream, AVFrame* frame, AVPacket* packet) {
    check(avcodec_send_frame(encoder, frame), "Encode A1 render frame");
    for (;;) {
        const int rc = avcodec_receive_packet(encoder, packet);
        if (rc == AVERROR(EAGAIN) || rc == AVERROR_EOF) return;
        check(rc, "Receive A1 render packet");
        av_packet_rescale_ts(packet, encoder->time_base, stream->time_base);
        packet->stream_index = stream->index;
        check(av_interleaved_write_frame(fmt, packet), "Write A1 render packet");
    }
}
// Single-threaded pull loop: the output stream that is behind is pulled first,
// and the input whose fed position (in output-timeline microseconds) is earliest
// is read next, so decoded audio/video queues stay near one packet deep.
void renderWithClip(const HearthMediaTrimRequest& req, const Profile& p, const ClipPlan& plan,
                    const Stage& stage, Progress& progress) {
    Input video(req.input_path);
    auto clip = openClip(req.audio_path);
    AVStream* vst = video.fmt->streams[p.video];
    const int threads = static_cast<int>(std::clamp(std::thread::hardware_concurrency(), 1u, 8u));
    Decoder vdec(vst, threads);
    const int64_t firstPts = av_rescale_q_rnd(req.in_us, micros, p.timeBase, AV_ROUND_UP);
    const int64_t endPts = av_rescale_q_rnd(req.out_us, micros, p.timeBase, AV_ROUND_UP);
    const int64_t baseFirst = ceilSamples(req.in_us, plan.rate), baseEnd = ceilSamples(req.out_us, plan.rate);
    AudioInput base, music;
    if (p.audio >= 0) base.init(video.fmt->streams[p.audio], baseEnd);
    music.init(clip->fmt->streams[plan.stream], plan.clipEnd);

    Graph graph;
    const auto text = [](int64_t value) { return std::to_string(value); };
    AVFilterContext* vsrc = endpoint(graph, "buffer", "v", "video_size=" + text(vst->codecpar->width) + "x" +
        text(vst->codecpar->height) + ":pix_fmt=" + text(vst->codecpar->format) + ":time_base=" +
        text(p.timeBase.num) + "/" + text(p.timeBase.den) + ":pixel_aspect=1/1:frame_rate=" +
        text(p.frameRate.num) + "/" + text(p.frameRate.den));
    AVFilterContext* vsink = endpoint(graph, "buffersink", "vo", "");
    AVFilterContext* asink = endpoint(graph, "abuffersink", "ao", "");
    music.source = endpoint(graph, "abuffer", "m", music.args());
    if (base.open) base.source = endpoint(graph, "abuffer", "b", base.args());
    const std::string rate = text(plan.rate);
    const std::string format = "aformat=sample_fmts=fltp:sample_rates=" + rate + ":channel_layouts=stereo";
    std::string description = "[v]trim=start_pts=" + text(firstPts) + ":end_pts=" + text(endPts) +
        ",setpts=PTS-STARTPTS,format=yuv420p[vo];[m]atrim=start_sample=" + text(plan.clipFirst) +
        ":end_sample=" + text(plan.clipEnd) + ",asetpts=PTS-STARTPTS,aresample=" + rate + "," + format +
        ",adelay=delays=" + text(plan.start) + "S:all=1";
    if (base.open) {
        description += "[clip];[b]atrim=start_sample=" + text(baseFirst) + ":end_sample=" + text(baseEnd) +
            ",asetpts=PTS-STARTPTS," + format + "[base];[base][clip]amix=inputs=2:duration=first:normalize=0[ao]";
    } else {
        description += ",apad,atrim=end_sample=" + text(plan.samples) + "[ao]";
    }
    {
        Links sinks, sources; // avfilter_graph_parse_ptr names these "inputs" and "outputs"
        sinks.add("vo", vsink); sinks.add("ao", asink);
        sources.add("v", vsrc); sources.add("m", music.source);
        if (base.source) sources.add("b", base.source);
        check(avfilter_graph_parse_ptr(graph.graph, description.c_str(), &sinks.list, &sources.list, nullptr),
            "Parse A1 render filter graph");
        require(!sinks.list && !sources.list, "A1 render filter graph has unmatched pads", HEARTH_ENGINE_ERROR);
    }
    check(avfilter_graph_config(graph.graph, nullptr), "Configure A1 render filter graph");

    Output out(stage.path);
    const bool globalHeader = out.fmt->oformat->flags & AVFMT_GLOBALHEADER;
    Encoder venc("libx264"), aenc("aac");
    venc.ctx->width = av_buffersink_get_w(vsink);
    venc.ctx->height = av_buffersink_get_h(vsink);
    venc.ctx->pix_fmt = static_cast<AVPixelFormat>(av_buffersink_get_format(vsink));
    venc.ctx->sample_aspect_ratio = {1, 1};
    venc.ctx->time_base = av_buffersink_get_time_base(vsink);
    venc.ctx->framerate = p.frameRate;
    venc.ctx->thread_count = threads;
    if (globalHeader) venc.ctx->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
    check(av_opt_set(venc.ctx->priv_data, "preset", "ultrafast", 0), "Set A1 render video preset");
    check(av_opt_set(venc.ctx->priv_data, "crf", "18", 0), "Set A1 render video quality");
    check(avcodec_open2(venc.ctx, venc.ctx->codec, nullptr), "Open A1 render video encoder");
    aenc.ctx->sample_rate = av_buffersink_get_sample_rate(asink);
    aenc.ctx->sample_fmt = static_cast<AVSampleFormat>(av_buffersink_get_format(asink));
    check(av_buffersink_get_ch_layout(asink, &aenc.ctx->ch_layout), "Read A1 render channel layout");
    require(aenc.ctx->sample_rate == plan.rate && aenc.ctx->sample_fmt == AV_SAMPLE_FMT_FLTP &&
        aenc.ctx->ch_layout.nb_channels == 2, "A1 render audio format negotiation failed", HEARTH_ENGINE_ERROR);
    aenc.ctx->bit_rate = 128000;
    aenc.ctx->time_base = {1, plan.rate};
    if (globalHeader) aenc.ctx->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
    check(avcodec_open2(aenc.ctx, aenc.ctx->codec, nullptr), "Open A1 render audio encoder");
    require(aenc.ctx->frame_size > 0, "A1 render AAC encoder has no frame size", HEARTH_ENGINE_ERROR);
    AVStream* vout = avformat_new_stream(out.fmt, nullptr);
    AVStream* aout = vout ? avformat_new_stream(out.fmt, nullptr) : nullptr;
    if (!aout) throw std::bad_alloc();
    check(avcodec_parameters_from_context(vout->codecpar, venc.ctx), "Copy A1 render video parameters");
    check(avcodec_parameters_from_context(aout->codecpar, aenc.ctx), "Copy A1 render audio parameters");
    vout->time_base = venc.ctx->time_base;
    vout->avg_frame_rate = p.frameRate;
    aout->time_base = aenc.ctx->time_base;
    check(avio_open(&out.fmt->pb, stage.path.c_str(), AVIO_FLAG_WRITE), "Open A1 render stage");
    check(avformat_write_header(out.fmt, nullptr), "Write A1 render header");

    Packet packet; Frame frame, filtered;
    bool videoOpen = true, videoDone = false, clipDone = false, videoEnd = false, audioEnd = false;
    int64_t videoPos = INT64_MIN, videoTime = 0, audioSamples = 0;
    const auto receiveVideo = [&] {
        for (;;) {
            const int rc = avcodec_receive_frame(vdec.ctx, frame.p);
            if (rc == AVERROR(EAGAIN) || rc == AVERROR_EOF) return;
            check(rc, "Decode A1 render video");
            if (videoOpen) {
                frame.p->pts = frame.p->best_effort_timestamp;
                videoOpen = push(vsrc, frame.p) && frame.p->pts < endPts;
                if (!videoOpen) finish(vsrc);
            }
            av_frame_unref(frame.p);
        }
    };
    const auto feedVideo = [&] {
        const int rc = av_read_frame(video.fmt, packet.p);
        if (rc == AVERROR_EOF) {
            check(avcodec_send_packet(vdec.ctx, nullptr), "Flush A1 render video");
            receiveVideo();
            if (videoOpen) finish(vsrc);
            if (base.open) { base.send(nullptr); base.receive(frame.p); }
            if (base.open) finish(base.source);
            videoOpen = base.open = false;
        } else {
            check(rc, "Read A1 render video input");
            const int64_t ts = packet.p->dts != AV_NOPTS_VALUE ? packet.p->dts : packet.p->pts;
            if (ts != AV_NOPTS_VALUE)
                videoPos = av_rescale_q(ts, video.fmt->streams[packet.p->stream_index]->time_base, micros) - req.in_us;
            if (packet.p->stream_index == p.video && videoOpen) {
                const int sent = avcodec_send_packet(vdec.ctx, packet.p);
                av_packet_unref(packet.p);
                check(sent, "Send A1 render video packet");
                receiveVideo();
            } else if (packet.p->stream_index == p.audio && base.open) {
                base.send(packet.p);
                base.receive(frame.p);
            } else {
                av_packet_unref(packet.p);
            }
        }
    };
    const auto feedClip = [&] {
        const int rc = av_read_frame(clip->fmt, packet.p);
        if (rc == AVERROR_EOF) {
            music.send(nullptr);
            music.receive(frame.p);
            if (music.open) {
                // Declared duration covered the range, yet decoding ended early: fail
                // unless the missing samples would land after the output ends anyway.
                const int64_t landing = plan.start + av_rescale_q(music.samples - plan.clipFirst,
                    {1, plan.clipRate}, {1, plan.rate});
                require(landing >= plan.samples, "A1 audio clip range exceeds its decoded audio", HEARTH_INVALID_ARGUMENT);
                finish(music.source);
                music.open = false;
            }
        } else {
            check(rc, "Read A1 audio clip");
            if (packet.p->stream_index == plan.stream) {
                music.send(packet.p);
                music.receive(frame.p);
            } else {
                av_packet_unref(packet.p);
            }
        }
        clipDone = !music.open;
    };
    // A1 is read up to its in point first; atrim drops those samples unbuffered.
    const auto clipPos = [&] {
        return music.samples < plan.clipFirst ? INT64_MIN : req.audio_start_us +
            av_rescale_q(music.samples - plan.clipFirst, {1, plan.clipRate}, micros);
    };
    const AVRational videoBase = av_buffersink_get_time_base(vsink);
    for (unsigned step = 1;; ++step) {
        for (;;) {
            const int64_t audioTime = av_rescale_q(audioSamples, {1, plan.rate}, micros);
            const bool pullVideo = !videoEnd && (audioEnd || videoTime <= audioTime);
            if (!pullVideo && audioEnd) break;
            const int rc = pullVideo ? av_buffersink_get_frame(vsink, filtered.p)
                : av_buffersink_get_samples(asink, filtered.p, aenc.ctx->frame_size);
            if (rc == AVERROR(EAGAIN)) break;
            if (rc == AVERROR_EOF) { (pullVideo ? videoEnd : audioEnd) = true; continue; }
            check(rc, "Pull A1 render frame");
            if (pullVideo) {
                videoTime = av_rescale_q(filtered.p->pts, videoBase, micros);
                filtered.p->pict_type = AV_PICTURE_TYPE_NONE;
                encode(venc.ctx, out.fmt, vout, filtered.p, packet.p);
            } else {
                filtered.p->pts = audioSamples;
                audioSamples += filtered.p->nb_samples;
                encode(aenc.ctx, out.fmt, aout, filtered.p, packet.p);
            }
            av_frame_unref(filtered.p);
        }
        if (videoEnd && audioEnd) break;
        if (videoEnd) videoOpen = false;
        if (audioEnd) {
            base.open = music.open = false;
            clipDone = true;
        }
        videoDone = videoDone || (!videoOpen && !base.open);
        if (!videoDone && (clipDone || videoPos <= clipPos())) feedVideo();
        else if (!clipDone) feedClip();
        else throw Failure(HEARTH_ENGINE_ERROR, "A1 render filter graph stalled");
        if (step % 16 == 0)
            progress.tick(0.15 + 0.65 * std::clamp(static_cast<double>(videoTime) / (req.out_us - req.in_us), 0.0, 1.0));
    }
    encode(venc.ctx, out.fmt, vout, nullptr, packet.p);
    encode(aenc.ctx, out.fmt, aout, nullptr, packet.p);
    check(av_write_trailer(out.fmt), "Finalize A1 render stage");
    check(avio_closep(&out.fmt->pb), "Close A1 render stage");
    require(audioSamples == plan.samples, "A1 render produced a different audio sample count than the timeline",
        HEARTH_ENGINE_ERROR);
    progress.tick(0.80);
}
} // namespace

extern "C" HearthStatus hearth_media_trim(const HearthMediaTrimRequest* request,
        HearthProgressCallback callback, void* context, HearthBytes* error) {
    hearth::foundation::clear_bytes(error);
    try {
        require(error && request, "Trim requires request and error output", HEARTH_INVALID_ARGUMENT);
        require(request->struct_size >= HEARTH_MEDIA_TRIM_REQUEST_V1_SIZE && request->abi_version == HEARTH_MEDIA_TRIM_ABI,
            "Unsupported video trim request size or ABI", HEARTH_ABI_MISMATCH);
        require(request->struct_size == HEARTH_MEDIA_TRIM_REQUEST_V1_SIZE ||
            request->struct_size >= HEARTH_MEDIA_TRIM_REQUEST_A1_SIZE,
            "Video trim request size is between the v1 and A1 layouts", HEARTH_ABI_MISMATCH);
        require(request->in_us >= 0 && request->out_us > request->in_us && request->out_us <= 600000000,
            "Trim requires 0 <= inUs < outUs <= 600 seconds", HEARTH_INVALID_ARGUMENT);
        // Bytes past struct_size are never read: a v1-size request or NULL audio_path is the plain trim.
        HearthMediaTrimRequest clipRequest{};
        std::memcpy(&clipRequest, request, std::min<size_t>(request->struct_size, sizeof(clipRequest)));
        const bool withClip = request->struct_size >= HEARTH_MEDIA_TRIM_REQUEST_A1_SIZE && clipRequest.audio_path;
        validatePaths(*request);
        if (withClip) validateClipRequest(clipRequest);
        Progress progress{callback, context}; progress.tick(0);
        require(avcodec_find_encoder_by_name("libx264") && avcodec_find_encoder_by_name("aac"),
            "Trim v1 requires packaged libx264 and AAC encoders");
        ClipPlan clip;
        if (withClip) clip = probeClip(clipRequest);
        Profile source;
        {
            Input input(request->input_path);
            source = profile(input.fmt);
            source.selected = scanVideo(input, source, request->in_us, request->out_us, progress, 0, 0.15, true);
        }
        if (source.audio >= 0) validateAudio(request->input_path, source.audioSamples, progress, true);
        if (clip.present) placeClip(clip, clipRequest, source);
        Stage raw(request->output_path), fixed(request->output_path);
        if (clip.present) renderWithClip(clipRequest, source, clip, raw, progress);
        else execute(*request, source, raw, progress);
        repairStage(raw, fixed, source, progress);
        {
            Input input(fixed.path);
            Profile result = profile(input.fmt);
            require((result.audio >= 0) == (source.audio >= 0 || clip.present), "Trim output lost or added audio",
                HEARTH_ENGINE_ERROR);
            if (clip.present) {
                // The container must declare exactly the timeline's sample count.
                AVStream* audio = input.fmt->streams[result.audio];
                require(result.rate == clip.rate && audio->codecpar->ch_layout.nb_channels == 2 &&
                    audio->codecpar->codec_id == AV_CODEC_ID_AAC &&
                    av_rescale_q(audio->duration, audio->time_base, {1, clip.rate}) == clip.samples,
                    "A1 output audio sample duration/profile differs from the timeline", HEARTH_ENGINE_ERROR);
            } else if (source.audio >= 0) {
                AVStream* audio = input.fmt->streams[result.audio];
                const int64_t expectedSamples = av_rescale_q_rnd(request->out_us, micros, {1, source.rate}, AV_ROUND_UP) -
                    av_rescale_q_rnd(request->in_us, micros, {1, source.rate}, AV_ROUND_UP);
                require(result.rate == source.rate && audio->codecpar->ch_layout.nb_channels == 2 &&
                    audio->codecpar->codec_id == AV_CODEC_ID_AAC &&
                    std::llabs(av_rescale_q(audio->duration, audio->time_base, {1, source.rate}) - expectedSamples) <= 1,
                    "Trim audio sample duration/profile differs from requested range", HEARTH_ENGINE_ERROR);
            }
            require(scanVideo(input, result, 0, 600000000, progress, 0.90, 0.09, false) == source.selected,
                "Trim output does not decode all selected frames", HEARTH_ENGINE_ERROR);
        }
        if (clip.present) {
            validateAudio(fixed.path, clip.samples, progress);
        } else if (source.audio >= 0) {
            const int64_t samples = av_rescale_q_rnd(request->out_us, micros, {1, source.rate}, AV_ROUND_UP) -
                av_rescale_q_rnd(request->in_us, micros, {1, source.rate}, AV_ROUND_UP);
            validateAudio(fixed.path, samples, progress);
        }
        progress.tick(0.99);
        validatePaths(*request);
        if (clip.present) validateClipRequest(clipRequest);
        if (std::rename(fixed.path.c_str(), request->output_path))
            throw Failure(HEARTH_ENGINE_ERROR, std::string("Publish trim output: ") + std::strerror(errno));
        return HEARTH_OK;
    } catch (const Failure& e) {
        if (error) try { hearth::foundation::copy_bytes(error, e.what()); } catch (...) {}
        return e.status;
    } catch (const std::bad_alloc&) {
        if (error) try { hearth::foundation::copy_bytes(error, "Native trim out of memory"); } catch (...) {}
        return HEARTH_OUT_OF_MEMORY;
    } catch (const std::exception& e) {
        if (error) try { hearth::foundation::copy_bytes(error, e.what()); } catch (...) {}
        return HEARTH_ENGINE_ERROR;
    } catch (...) {
        if (error) try { hearth::foundation::copy_bytes(error, "Unknown native trim failure"); } catch (...) {}
        return HEARTH_INTERNAL_ERROR;
    }
}

// ---- Sequence v1 --------------------------------------------------------------
// Back-to-back VIDEO ranges and held STILL_RGBA images plus the optional A1 clip,
// decoded, conformed to one canvas and encoded directly with libav*. Video frames
// and audio chunks are produced in output-time order, so the muxer interleaves
// with bounded buffers; every segment is opened only while it is being read.
namespace {
using Wide = __int128;
struct Canvas {
    int width = 0, height = 0, rate = 0;
    AVRational fps{}; // frames per second (num/den)
};
struct SeqSegment {
    uint32_t kind = 0;
    std::string path;
    int64_t in = 0, out = 0, start = 0; // µs; start is T_i on the output timeline
    int width = 0, height = 0;
    Profile source;                     // VIDEO only
    int64_t firstFrame = 0, endFrame = 0, firstSample = 0, endSample = 0;
    int64_t duration() const { return out - in; }
};
int64_t framesAt(int64_t us, const Canvas& c) { return av_rescale_q_rnd(us, micros, av_inv_q(c.fps), AV_ROUND_UP); }
std::string checkedPath(const char* value, const char* what) {
    require(value && *value && strnlen(value, 4097) <= 4096, what, HEARTH_INVALID_ARGUMENT);
    return value;
}
void requireInputFile(const std::string& path, const char* what) {
    struct stat st{};
    require(stat(path.c_str(), &st) == 0 && S_ISREG(st.st_mode) && access(path.c_str(), R_OK) == 0, what,
        HEARTH_INVALID_ARGUMENT);
    require(st.st_size > 0 && st.st_size <= 512LL * 1024 * 1024, "Sequence inputs must be nonempty files up to 512 MiB");
}
// A canvas frame: fitted picture centred on limited-range black.
struct Fit {
    int x = 0, y = 0, w = 0, h = 0;
};
Fit fitInto(int w, int h, const Canvas& c) {
    Fit f;
    if (w == c.width && h == c.height) return {0, 0, w, h};
    if (static_cast<int64_t>(w) * c.height <= static_cast<int64_t>(h) * c.width) {
        f.h = c.height;
        f.w = static_cast<int>(static_cast<int64_t>(w) * c.height / h);
    } else {
        f.w = c.width;
        f.h = static_cast<int>(static_cast<int64_t>(h) * c.width / w);
    }
    f.w = std::max(2, f.w & ~1);
    f.h = std::max(2, f.h & ~1);
    f.x = ((c.width - f.w) / 2) & ~1;
    f.y = ((c.height - f.h) / 2) & ~1;
    return f;
}
AVFrame* blackCanvas(const Canvas& c) {
    AVFrame* f = av_frame_alloc();
    if (!f) throw std::bad_alloc();
    f->format = AV_PIX_FMT_YUV420P;
    f->width = c.width;
    f->height = c.height;
    if (av_frame_get_buffer(f, 0) < 0) { av_frame_free(&f); throw std::bad_alloc(); }
    for (int y = 0; y < c.height; ++y) std::memset(f->data[0] + y * f->linesize[0], 16, c.width);
    for (int y = 0; y < c.height / 2; ++y) {
        std::memset(f->data[1] + y * f->linesize[1], 128, c.width / 2);
        std::memset(f->data[2] + y * f->linesize[2], 128, c.width / 2);
    }
    return f;
}
struct Scaler {
    SwsContext* ctx = nullptr;
    ~Scaler() { sws_freeContext(ctx); }
    // Scales [src] (format/size) into the fit rectangle of a fresh black canvas frame.
    AVFrame* place(const uint8_t* const src[], const int stride[], int w, int h, AVPixelFormat format,
                   const Canvas& c) {
        const Fit fit = fitInto(w, h, c);
        AVFrame* dst = blackCanvas(c);
        uint8_t* planes[4] = {dst->data[0] + fit.y * dst->linesize[0] + fit.x,
            dst->data[1] + fit.y / 2 * dst->linesize[1] + fit.x / 2,
            dst->data[2] + fit.y / 2 * dst->linesize[2] + fit.x / 2, nullptr};
        if (format == AV_PIX_FMT_YUV420P && fit.w == w && fit.h == h) {
            av_image_copy(planes, dst->linesize, const_cast<const uint8_t**>(src), stride, format, w, h);
            return dst;
        }
        ctx = sws_getCachedContext(ctx, w, h, format, fit.w, fit.h, AV_PIX_FMT_YUV420P, SWS_BILINEAR,
            nullptr, nullptr, nullptr);
        if (!ctx) { av_frame_free(&dst); throw Failure(HEARTH_ENGINE_ERROR, "Create sequence scaler"); }
        sws_scale(ctx, src, stride, 0, h, planes, dst->linesize);
        return dst;
    }
};
// Reads one VIDEO segment's selected frames [firstPts, endPts) in order and
// answers "which selected frame does output frame n show" (rebased, held).
struct VideoSegmentReader {
    const SeqSegment& seg;
    Input input;
    AVStream* stream;
    Decoder decoder;
    Packet packet;
    Frame cur, next;
    int64_t firstPts, endPts, index = -1; // index of `cur` among selected frames
    bool haveNext = false, eof = false;
    VideoSegmentReader(const SeqSegment& s, int threads)
        : seg(s), input(s.path), stream(input.fmt->streams[s.source.video]), decoder(stream, threads) {
        firstPts = av_rescale_q_rnd(s.in, micros, s.source.timeBase, AV_ROUND_UP);
        endPts = av_rescale_q_rnd(s.out, micros, s.source.timeBase, AV_ROUND_UP);
        const int rc = av_seek_frame(input.fmt, s.source.video, firstPts, AVSEEK_FLAG_BACKWARD);
        if (rc < 0) check(av_seek_frame(input.fmt, s.source.video, 0, AVSEEK_FLAG_BACKWARD), "Seek sequence video");
        avcodec_flush_buffers(decoder.ctx);
    }
    // Next selected frame into `next`; false when the range is exhausted.
    bool decodeSelected() {
        for (;;) {
            const int rc = avcodec_receive_frame(decoder.ctx, next.p);
            if (rc >= 0) {
                const int64_t pts = next.p->best_effort_timestamp;
                if (pts == AV_NOPTS_VALUE || pts < firstPts) { av_frame_unref(next.p); continue; }
                if (pts >= endPts) { av_frame_unref(next.p); eof = true; return false; }
                require(next.p->format == AV_PIX_FMT_YUV420P, "Sequence video changed format", HEARTH_ENGINE_ERROR);
                return true;
            }
            if (rc == AVERROR_EOF || eof) return false;
            if (rc != AVERROR(EAGAIN)) check(rc, "Decode sequence video");
            const int read = av_read_frame(input.fmt, packet.p);
            if (read == AVERROR_EOF) { check(avcodec_send_packet(decoder.ctx, nullptr), "Flush sequence video"); eof = true; continue; }
            check(read, "Read sequence video");
            if (packet.p->stream_index == seg.source.video) {
                const int sent = avcodec_send_packet(decoder.ctx, packet.p);
                av_packet_unref(packet.p);
                check(sent, "Send sequence video packet");
            } else {
                av_packet_unref(packet.p);
            }
        }
    }
    // The selected frame for output frame n (already inside this segment).
    const AVFrame* frameFor(int64_t n, const Canvas& c) {
        // k = floor((n*den/num - T) * srcNum/srcDen), exactly, in 128-bit integers.
        const AVRational src = seg.source.frameRate;
        const Wide numer = (static_cast<Wide>(n) * c.fps.den * 1000000 - static_cast<Wide>(seg.start) * c.fps.num) * src.num;
        const Wide denom = static_cast<Wide>(c.fps.num) * 1000000 * src.den;
        const int64_t wanted = static_cast<int64_t>(numer / denom);
        const int64_t k = std::min(wanted, seg.source.selected - 1);
        if (index < 0) {
            require(decodeSelected(), "Sequence video segment has no selected frames", HEARTH_ENGINE_ERROR);
            av_frame_move_ref(cur.p, next.p);
            index = 0;
        }
        while (index < k) {
            if (!decodeSelected()) break; // hold the last selected frame
            av_frame_unref(cur.p);
            av_frame_move_ref(cur.p, next.p);
            ++index;
        }
        return cur.p;
    }
};
// Decodes one audio stream from its first sample, drops `skip` source samples,
// takes `take` more, and resamples them to R stereo float planar.
struct AudioReader {
    Input input;
    AVStream* stream;
    Decoder decoder;
    SwrContext* swr = nullptr;
    AVAudioFifo* fifo = nullptr;
    Packet packet;
    Frame frame;
    int64_t skip, take, seen = 0;
    bool drained = false;
    AudioReader(const std::string& path, int index, int64_t skipSamples, int64_t takeSamples, int rate)
        : input(path), stream(input.fmt->streams[index]), decoder(stream), skip(skipSamples), take(takeSamples) {
        AVChannelLayout in{}, out{};
        av_channel_layout_default(&in, decoder.ctx->ch_layout.nb_channels);
        av_channel_layout_default(&out, 2);
        const int rc = swr_alloc_set_opts2(&swr, &out, AV_SAMPLE_FMT_FLTP, rate, &in, decoder.ctx->sample_fmt,
            decoder.ctx->sample_rate, 0, nullptr);
        av_channel_layout_uninit(&in);
        av_channel_layout_uninit(&out);
        check(rc, "Create sequence resampler");
        check(swr_init(swr), "Open sequence resampler");
        if (!(fifo = av_audio_fifo_alloc(AV_SAMPLE_FMT_FLTP, 2, 4096))) { swr_free(&swr); throw std::bad_alloc(); }
    }
    ~AudioReader() { av_audio_fifo_free(fifo); swr_free(&swr); }
    void convert(const uint8_t** data, int count) {
        const int room = swr_get_out_samples(swr, count);
        require(room >= 0, "Sequence resampler size", HEARTH_ENGINE_ERROR);
        if (room == 0) return;
        uint8_t* planes[2] = {nullptr, nullptr};
        check(av_samples_alloc(planes, nullptr, 2, room, AV_SAMPLE_FMT_FLTP, 0), "Allocate sequence audio");
        const int made = swr_convert(swr, planes, room, data, count);
        if (made > 0 && av_audio_fifo_write(fifo, reinterpret_cast<void**>(planes), made) < made) {
            av_freep(&planes[0]);
            throw std::bad_alloc();
        }
        av_freep(&planes[0]);
        check(made, "Resample sequence audio");
    }
    void receive() {
        for (;;) {
            const int rc = avcodec_receive_frame(decoder.ctx, frame.p);
            if (rc == AVERROR(EAGAIN) || rc == AVERROR_EOF) return;
            check(rc, "Decode sequence audio");
            const int64_t n = frame.p->nb_samples;
            const int64_t from = std::clamp<int64_t>(skip - seen, 0, n);
            const int64_t to = std::clamp<int64_t>(skip + take - seen, 0, n);
            seen += n;
            if (to > from) {
                const int bytes = av_get_bytes_per_sample(static_cast<AVSampleFormat>(frame.p->format));
                const bool planar = av_sample_fmt_is_planar(static_cast<AVSampleFormat>(frame.p->format));
                const int channels = frame.p->ch_layout.nb_channels;
                const uint8_t* data[8]{};
                for (int c = 0; c < (planar ? channels : 1) && c < 8; ++c)
                    data[c] = frame.p->extended_data[c] + from * bytes * (planar ? 1 : channels);
                convert(data, static_cast<int>(to - from));
            }
            av_frame_unref(frame.p);
        }
    }
    // Reads until `want` resampled samples are buffered or the range is exhausted.
    void fill(int want) {
        while (!drained && av_audio_fifo_size(fifo) < want) {
            if (seen >= skip + take) {
                convert(nullptr, 0); // flush the resampler's delay line
                drained = true;
                break;
            }
            const int rc = av_read_frame(input.fmt, packet.p);
            if (rc == AVERROR_EOF) {
                check(avcodec_send_packet(decoder.ctx, nullptr), "Flush sequence audio");
                receive();
                convert(nullptr, 0);
                drained = true;
                break;
            }
            check(rc, "Read sequence audio");
            if (packet.p->stream_index == stream->index) {
                const int sent = avcodec_send_packet(decoder.ctx, packet.p);
                av_packet_unref(packet.p);
                check(sent, "Send sequence audio packet");
                receive();
            } else {
                av_packet_unref(packet.p);
            }
        }
    }
    // Adds (or writes) up to n samples into l/r; returns how many were available.
    int read(float* l, float* r, int n, bool add) {
        fill(n);
        const int got = std::min(n, av_audio_fifo_size(fifo));
        if (got <= 0) return 0;
        std::vector<float> a(got), b(got);
        void* planes[2] = {a.data(), b.data()};
        require(av_audio_fifo_read(fifo, planes, got) == got, "Read sequence audio buffer", HEARTH_ENGINE_ERROR);
        for (int i = 0; i < got; ++i) {
            l[i] = add ? l[i] + a[i] : a[i];
            r[i] = add ? r[i] + b[i] : b[i];
        }
        return got;
    }
};
struct SequencePlan {
    Canvas canvas;
    std::vector<SeqSegment> segments;
    int64_t duration = 0, frames = 0, samples = 0;
    ClipPlan clip;
    HearthMediaTrimRequest clipRequest{}; // A1 fields in trim form, for the shared probe
};
SequencePlan planSequence(const HearthMediaSequenceRequest& r, Progress& progress) {
    SequencePlan plan;
    require(r.segments && r.segment_count >= 1 && r.segment_count <= 64,
        "Sequence requires 1 to 64 segments", HEARTH_INVALID_ARGUMENT);
    const std::string output = checkedPath(r.output_path, "Sequence requires a nonempty output path of at most 4096 bytes");
    Canvas& c = plan.canvas;
    c.width = r.canvas_width;
    c.height = r.canvas_height;
    c.fps = {r.fps_num, r.fps_den};
    c.rate = r.sample_rate;
    require(c.width >= 16 && c.width <= 1920 && c.height >= 16 && c.height <= 1080 && c.width % 2 == 0 &&
        c.height % 2 == 0, "Sequence canvas must be even and at most 1920x1080", HEARTH_INVALID_ARGUMENT);
    require(c.fps.num > 0 && c.fps.den > 0 && av_q2d(c.fps) >= 1 && av_q2d(c.fps) <= 60,
        "Sequence frame rate must be 1 to 60 fps", HEARTH_INVALID_ARGUMENT);
    require(c.rate == 44100 || c.rate == 48000, "Sequence audio rate must be 44100 or 48000 Hz",
        HEARTH_INVALID_ARGUMENT);
    for (uint32_t i = 0; i < r.segment_count; ++i) {
        const HearthSequenceSegment& in = r.segments[i];
        SeqSegment seg;
        seg.kind = in.kind;
        seg.path = checkedPath(in.path, "Sequence segment requires a nonempty path of at most 4096 bytes");
        requireInputFile(seg.path, "Sequence segment must be a readable regular local file");
        require(!sameFile(seg.path.c_str(), output.c_str()), "Sequence output must not alias a segment",
            HEARTH_INVALID_ARGUMENT);
        seg.in = in.in_us;
        seg.out = in.out_us;
        require(seg.in >= 0 && seg.out > seg.in && seg.out <= 600000000,
            "Sequence segment requires 0 <= inUs < outUs <= 600 seconds", HEARTH_INVALID_ARGUMENT);
        if (in.kind == HEARTH_SEGMENT_VIDEO) {
            require(in.width == 0 && in.height == 0, "A video segment must not declare a size", HEARTH_INVALID_ARGUMENT);
            Input input(seg.path);
            seg.source = profile(input.fmt);
            seg.source.selected = scanVideo(input, seg.source, seg.in, seg.out, progress, 0, 0.1, true);
        } else if (in.kind == HEARTH_SEGMENT_STILL_RGBA) {
            require(seg.in == 0, "A still segment starts at 0", HEARTH_INVALID_ARGUMENT);
            require(in.width >= 1 && in.width <= 4096 && in.height >= 1 && in.height <= 4096,
                "A still segment must be 1..4096 pixels per side", HEARTH_INVALID_ARGUMENT);
            struct stat st{};
            require(stat(seg.path.c_str(), &st) == 0 &&
                st.st_size == static_cast<off_t>(in.width) * in.height * 4,
                "A still segment file must be exactly width*height*4 bytes", HEARTH_INVALID_ARGUMENT);
            seg.width = in.width;
            seg.height = in.height;
        } else {
            throw Failure(HEARTH_INVALID_ARGUMENT, "Unknown sequence segment kind");
        }
        require(seg.duration() <= 600000000 - plan.duration, "Sequence is longer than 600 seconds",
            HEARTH_INVALID_ARGUMENT);
        seg.start = plan.duration;
        plan.duration += seg.duration();
        seg.firstFrame = framesAt(seg.start, c);
        seg.endFrame = framesAt(plan.duration, c);
        seg.firstSample = ceilSamples(seg.start, c.rate);
        seg.endSample = ceilSamples(plan.duration, c.rate);
        plan.segments.push_back(std::move(seg));
    }
    // Source audio must be continuous from zero, as for the trim.
    for (const auto& seg : plan.segments)
        if (seg.kind == HEARTH_SEGMENT_VIDEO && seg.source.audio >= 0)
            validateAudio(seg.path, seg.source.audioSamples, progress, true);
    plan.frames = framesAt(plan.duration, c);
    plan.samples = ceilSamples(plan.duration, c.rate);
    require(plan.frames >= 1 && plan.frames <= 36001, "Sequence frame budget exceeded", HEARTH_INVALID_ARGUMENT);
    if (r.audio_path) {
        HearthMediaTrimRequest& clip = plan.clipRequest;
        clip.input_path = plan.segments.front().path.c_str();
        clip.output_path = r.output_path;
        clip.in_us = 0;
        clip.out_us = plan.duration;
        clip.audio_path = r.audio_path;
        clip.audio_in_us = r.audio_in_us;
        clip.audio_out_us = r.audio_out_us;
        clip.audio_start_us = r.audio_start_us;
        validateClipRequest(clip);
        for (const auto& seg : plan.segments)
            require(!sameFile(r.audio_path, seg.path.c_str()), "A1 audio clip must not alias a segment",
                HEARTH_INVALID_ARGUMENT);
        plan.clip = probeClip(clip);
        clip.input_path = nullptr; // pointed into a segment string that moves with the plan
        plan.clip.rate = c.rate;
        plan.clip.start = ceilSamples(r.audio_start_us, c.rate);
        plan.clip.samples = plan.samples;
    }
    return plan;
}
// Opaque RGB24 of a straight-alpha RGBA file composited over black.
std::vector<uint8_t> stillOverBlack(const SeqSegment& seg) {
    std::vector<uint8_t> rgba(static_cast<size_t>(seg.width) * seg.height * 4);
    FILE* file = std::fopen(seg.path.c_str(), "rb");
    require(file, "Open sequence still", HEARTH_INVALID_ARGUMENT);
    const size_t read = std::fread(rgba.data(), 1, rgba.size(), file);
    std::fclose(file);
    require(read == rgba.size(), "Read sequence still", HEARTH_INVALID_ARGUMENT);
    std::vector<uint8_t> rgb(static_cast<size_t>(seg.width) * seg.height * 3);
    for (size_t i = 0, j = 0; i < rgba.size(); i += 4, j += 3) {
        const unsigned a = rgba[i + 3];
        for (int k = 0; k < 3; ++k) rgb[j + k] = static_cast<uint8_t>((rgba[i + k] * a + 127) / 255);
    }
    return rgb;
}
void renderSequence(const SequencePlan& plan, const Stage& stage, Progress& progress) {
    const Canvas& c = plan.canvas;
    const int threads = static_cast<int>(std::clamp(std::thread::hardware_concurrency(), 1u, 8u));
    Output out(stage.path);
    const bool globalHeader = out.fmt->oformat->flags & AVFMT_GLOBALHEADER;
    Encoder venc("libx264"), aenc("aac");
    venc.ctx->width = c.width;
    venc.ctx->height = c.height;
    venc.ctx->pix_fmt = AV_PIX_FMT_YUV420P;
    venc.ctx->sample_aspect_ratio = {1, 1};
    venc.ctx->time_base = av_inv_q(c.fps);
    venc.ctx->framerate = c.fps;
    venc.ctx->thread_count = threads;
    if (globalHeader) venc.ctx->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
    check(av_opt_set(venc.ctx->priv_data, "preset", "ultrafast", 0), "Set sequence video preset");
    check(av_opt_set(venc.ctx->priv_data, "crf", "18", 0), "Set sequence video quality");
    check(avcodec_open2(venc.ctx, venc.ctx->codec, nullptr), "Open sequence video encoder");
    aenc.ctx->sample_rate = c.rate;
    aenc.ctx->sample_fmt = AV_SAMPLE_FMT_FLTP;
    av_channel_layout_default(&aenc.ctx->ch_layout, 2);
    aenc.ctx->bit_rate = 128000;
    aenc.ctx->time_base = {1, c.rate};
    if (globalHeader) aenc.ctx->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
    check(avcodec_open2(aenc.ctx, aenc.ctx->codec, nullptr), "Open sequence audio encoder");
    require(aenc.ctx->frame_size > 0, "Sequence AAC encoder has no frame size", HEARTH_ENGINE_ERROR);
    AVStream* vout = avformat_new_stream(out.fmt, nullptr);
    AVStream* aout = vout ? avformat_new_stream(out.fmt, nullptr) : nullptr;
    if (!aout) throw std::bad_alloc();
    check(avcodec_parameters_from_context(vout->codecpar, venc.ctx), "Copy sequence video parameters");
    check(avcodec_parameters_from_context(aout->codecpar, aenc.ctx), "Copy sequence audio parameters");
    vout->time_base = venc.ctx->time_base;
    vout->avg_frame_rate = c.fps;
    aout->time_base = aenc.ctx->time_base;
    check(avio_open(&out.fmt->pb, stage.path.c_str(), AVIO_FLAG_WRITE), "Open sequence stage");
    check(avformat_write_header(out.fmt, nullptr), "Write sequence header");

    Packet packet;
    Scaler scaler;
    size_t videoSeg = 0, audioSeg = 0;
    std::unique_ptr<VideoSegmentReader> video;
    AVFrame* still = nullptr; // canvas frame of the current still segment
    std::unique_ptr<AudioReader> audio, a1;
    const auto freeStill = [&] { av_frame_free(&still); };
    int64_t vNext = 0, aNext = 0;
    const int chunk = aenc.ctx->frame_size;
    std::vector<float> left(chunk), right(chunk);
    try {
        if (plan.clip.present)
            a1 = std::make_unique<AudioReader>(plan.clipRequest.audio_path, plan.clip.stream, plan.clip.clipFirst,
                plan.clip.clipEnd - plan.clip.clipFirst, c.rate);
        for (unsigned step = 1; vNext < plan.frames || aNext < plan.samples; ++step) {
            const bool doVideo = vNext < plan.frames && (aNext >= plan.samples ||
                av_compare_ts(vNext, av_inv_q(c.fps), aNext, {1, c.rate}) <= 0);
            if (doVideo) {
                while (plan.segments[videoSeg].endFrame <= vNext) {
                    ++videoSeg;
                    video.reset();
                    freeStill();
                }
                const SeqSegment& seg = plan.segments[videoSeg];
                AVFrame* frame = nullptr;
                if (seg.kind == HEARTH_SEGMENT_VIDEO) {
                    if (!video) video = std::make_unique<VideoSegmentReader>(seg, threads);
                    const AVFrame* src = video->frameFor(vNext, c);
                    frame = scaler.place(src->data, src->linesize, src->width, src->height,
                        static_cast<AVPixelFormat>(src->format), c);
                } else {
                    if (!still) {
                        const std::vector<uint8_t> rgb = stillOverBlack(seg);
                        const uint8_t* planes[4] = {rgb.data(), nullptr, nullptr, nullptr};
                        const int stride[4] = {seg.width * 3, 0, 0, 0};
                        still = scaler.place(planes, stride, seg.width, seg.height, AV_PIX_FMT_RGB24, c);
                    }
                    frame = av_frame_clone(still);
                    if (!frame) throw std::bad_alloc();
                }
                frame->pts = vNext;
                frame->pict_type = AV_PICTURE_TYPE_NONE;
                try { encode(venc.ctx, out.fmt, vout, frame, packet.p); } catch (...) { av_frame_free(&frame); throw; }
                av_frame_free(&frame);
                ++vNext;
            } else {
                const int n = static_cast<int>(std::min<int64_t>(chunk, plan.samples - aNext));
                std::fill(left.begin(), left.begin() + n, 0.0f);
                std::fill(right.begin(), right.begin() + n, 0.0f);
                for (int done = 0; done < n;) {
                    const int64_t at = aNext + done;
                    while (plan.segments[audioSeg].endSample <= at) { ++audioSeg; audio.reset(); }
                    const SeqSegment& seg = plan.segments[audioSeg];
                    const int span = static_cast<int>(std::min<int64_t>(n - done, seg.endSample - at));
                    if (seg.kind == HEARTH_SEGMENT_VIDEO && seg.source.audio >= 0) {
                        if (!audio) {
                            const int64_t first = ceilSamples(seg.in, seg.source.rate);
                            audio = std::make_unique<AudioReader>(seg.path, seg.source.audio, first,
                                ceilSamples(seg.out, seg.source.rate) - first, c.rate);
                        }
                        audio->read(left.data() + done, right.data() + done, span, false); // short → silence
                    }
                    done += span;
                }
                if (a1) {
                    const int64_t from = std::max<int64_t>(aNext, plan.clip.start);
                    if (from < aNext + n)
                        a1->read(left.data() + (from - aNext), right.data() + (from - aNext),
                            static_cast<int>(aNext + n - from), true);
                }
                Frame frame;
                frame.p->nb_samples = n;
                frame.p->format = AV_SAMPLE_FMT_FLTP;
                frame.p->sample_rate = c.rate;
                check(av_channel_layout_copy(&frame.p->ch_layout, &aenc.ctx->ch_layout), "Sequence audio layout");
                check(av_frame_get_buffer(frame.p, 0), "Allocate sequence audio frame");
                std::memcpy(frame.p->data[0], left.data(), sizeof(float) * n);
                std::memcpy(frame.p->data[1], right.data(), sizeof(float) * n);
                frame.p->pts = aNext;
                encode(aenc.ctx, out.fmt, aout, frame.p, packet.p);
                aNext += n;
            }
            if (step % 16 == 0)
                progress.tick(0.15 + 0.65 * static_cast<double>(vNext) / static_cast<double>(plan.frames));
        }
        freeStill();
    } catch (...) { freeStill(); throw; }
    encode(venc.ctx, out.fmt, vout, nullptr, packet.p);
    encode(aenc.ctx, out.fmt, aout, nullptr, packet.p);
    check(av_write_trailer(out.fmt), "Finalize sequence stage");
    check(avio_closep(&out.fmt->pb), "Close sequence stage");
    progress.tick(0.80);
}
} // namespace

extern "C" HearthStatus hearth_media_render_sequence(const HearthMediaSequenceRequest* request,
        HearthProgressCallback callback, void* context, HearthBytes* error) {
    hearth::foundation::clear_bytes(error);
    try {
        require(error && request, "Sequence requires request and error output", HEARTH_INVALID_ARGUMENT);
        require(request->struct_size >= sizeof(HearthMediaSequenceRequest) &&
            request->abi_version == HEARTH_MEDIA_SEQUENCE_ABI, "Unsupported sequence request size or ABI",
            HEARTH_ABI_MISMATCH);
        Progress progress{callback, context};
        progress.tick(0);
        require(avcodec_find_encoder_by_name("libx264") && avcodec_find_encoder_by_name("aac"),
            "Sequence rendering requires packaged libx264 and AAC encoders");
        const SequencePlan plan = planSequence(*request, progress);
        progress.tick(0.15);
        Stage raw(request->output_path), fixed(request->output_path);
        renderSequence(plan, raw, progress);
        Profile expected;
        expected.frameRate = plan.canvas.fps;
        expected.selected = plan.frames;
        repairStage(raw, fixed, expected, progress);
        {
            Input input(fixed.path);
            Profile result = profile(input.fmt);
            require(result.audio >= 0 && result.rate == plan.canvas.rate, "Sequence output audio is missing",
                HEARTH_ENGINE_ERROR);
            AVStream* audio = input.fmt->streams[result.audio];
            require(audio->codecpar->ch_layout.nb_channels == 2 && audio->codecpar->codec_id == AV_CODEC_ID_AAC &&
                av_rescale_q(audio->duration, audio->time_base, {1, plan.canvas.rate}) == plan.samples,
                "Sequence output audio sample duration/profile differs from the timeline", HEARTH_ENGINE_ERROR);
            AVStream* video = input.fmt->streams[result.video];
            require(video->codecpar->width == plan.canvas.width && video->codecpar->height == plan.canvas.height,
                "Sequence output size differs from the canvas", HEARTH_ENGINE_ERROR);
            require(scanVideo(input, result, 0, 600000000, progress, 0.90, 0.09, false) == plan.frames,
                "Sequence output does not decode every timeline frame", HEARTH_ENGINE_ERROR);
        }
        validateAudio(fixed.path, plan.samples, progress);
        progress.tick(0.99);
        for (const auto& seg : plan.segments)
            requireInputFile(seg.path, "Sequence segment changed during rendering");
        if (std::rename(fixed.path.c_str(), request->output_path))
            throw Failure(HEARTH_ENGINE_ERROR, std::string("Publish sequence output: ") + std::strerror(errno));
        return HEARTH_OK;
    } catch (const Failure& e) {
        if (error) try { hearth::foundation::copy_bytes(error, e.what()); } catch (...) {}
        return e.status;
    } catch (const std::bad_alloc&) {
        if (error) try { hearth::foundation::copy_bytes(error, "Native sequence render out of memory"); } catch (...) {}
        return HEARTH_OUT_OF_MEMORY;
    } catch (const std::exception& e) {
        if (error) try { hearth::foundation::copy_bytes(error, e.what()); } catch (...) {}
        return HEARTH_ENGINE_ERROR;
    } catch (...) {
        if (error) try { hearth::foundation::copy_bytes(error, "Unknown native sequence failure"); } catch (...) {}
        return HEARTH_INTERNAL_ERROR;
    }
}

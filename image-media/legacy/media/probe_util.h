#ifndef HEARTH_PROBE_UTIL_H
#define HEARTH_PROBE_UTIL_H

// Reusable media probe extracted verbatim from media_engine.cpp's
// probeStreams (Phase 6). Same struct fields, same fill order, same
// fallbacks — the engine consumes this directly, so probeJson behavior is
// unchanged. Consumers: media_engine.cpp (probeStreams + probeJson path);
// editor/picker Kotlin reads the same fields through probeJson.

#include <string>

extern "C" {
#include <libavformat/avformat.h>
#include <libavcodec/avcodec.h>
#include <libavutil/rational.h>
}

namespace hearth {
namespace media {

struct StreamInfo {
    bool ok = false;
    bool hasVideo = false;
    bool hasAudio = false;
    int width = 0;
    int height = 0;
    AVRational fps{0, 0};
    double durSec = -1.0;
    AVCodecID vCodec = AV_CODEC_ID_NONE;
    AVCodecID aCodec = AV_CODEC_ID_NONE;
    int sampleRate = 0;
    int channels = 0;
};

/** Duration of a stream in seconds, falling back to the container duration. */
inline double streamDurationSec(const AVFormatContext* fmt, const AVStream* s) {
    if (s && s->duration > 0 && s->time_base.num > 0) {
        return static_cast<double>(s->duration) * av_q2d(s->time_base);
    }
    if (fmt && fmt->duration > 0) {
        return static_cast<double>(fmt->duration) / static_cast<double>(AV_TIME_BASE);
    }
    return -1.0;
}

/**
 * Open [path] and describe its first video/audio streams. ok=false on any
 * open/find failure; every other field keeps its zero default.
 */
inline StreamInfo probeStreams(const std::string& path) {
    StreamInfo info;
    AVFormatContext* fmt = nullptr;
    int ret = avformat_open_input(&fmt, path.c_str(), nullptr, nullptr);
    if (ret < 0) return info;
    ret = avformat_find_stream_info(fmt, nullptr);
    if (ret < 0) {
        avformat_close_input(&fmt);
        return info;
    }
    info.ok = true;
    info.durSec = fmt->duration > 0 ? static_cast<double>(fmt->duration) / AV_TIME_BASE : -1.0;
    for (unsigned i = 0; i < fmt->nb_streams; i++) {
        AVStream* st = fmt->streams[i];
        const AVCodecParameters* par = st->codecpar;
        if (par->codec_type == AVMEDIA_TYPE_VIDEO && !info.hasVideo) {
            info.hasVideo = true;
            info.width = par->width;
            info.height = par->height;
            info.vCodec = par->codec_id;
            AVRational fr = av_guess_frame_rate(fmt, st, nullptr);
            if (fr.num <= 0 || fr.den <= 0) fr = st->r_frame_rate;
            info.fps = fr;
            const double d = streamDurationSec(fmt, st);
            if (d > 0) info.durSec = d;
        } else if (par->codec_type == AVMEDIA_TYPE_AUDIO && !info.hasAudio) {
            info.hasAudio = true;
            info.aCodec = par->codec_id;
            info.sampleRate = par->sample_rate;
            info.channels = par->ch_layout.nb_channels;
            if (info.durSec <= 0) info.durSec = streamDurationSec(fmt, st);
        }
    }
    avformat_close_input(&fmt);
    return info;
}

}  // namespace media
}  // namespace hearth

#endif  // HEARTH_PROBE_UTIL_H

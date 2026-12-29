#ifndef STT_FFMPEG_RAII_H
#define STT_FFMPEG_RAII_H

// RAII ownership for every FFmpeg handle the media paths use. Each alias
// is the deletor-correct unique_ptr; each maker allocates and returns the
// null handle on failure. utils-first (docs/utils-bible.md): small,
// leak-proof, no engine state — compose, don't fork.

#include <memory>
#include <string>

extern "C" {
#include <libavformat/avformat.h>
#include <libavcodec/avcodec.h>  // AVPacket + av_packet_* (packet.h location varies by version)
#include <libavfilter/avfilter.h>
#include <libavutil/frame.h>
#include <libswscale/swscale.h>
#include <libswresample/swresample.h>
}

namespace stt::media {

struct FormatCtxDeleter {
    void operator()(AVFormatContext* ctx) const {
        if (ctx) avformat_close_input(&ctx);
    }
};
using FormatCtx = std::unique_ptr<AVFormatContext, FormatCtxDeleter>;

struct CodecCtxDeleter {
    void operator()(AVCodecContext* ctx) const {
        if (ctx) avcodec_free_context(&ctx);
    }
};
using CodecCtx = std::unique_ptr<AVCodecContext, CodecCtxDeleter>;

struct FilterGraphDeleter {
    void operator()(AVFilterGraph* graph) const {
        if (graph) avfilter_graph_free(&graph);
    }
};
using FilterGraph = std::unique_ptr<AVFilterGraph, FilterGraphDeleter>;

struct FrameDeleter {
    void operator()(AVFrame* frame) const {
        if (frame) av_frame_free(&frame);
    }
};
using Frame = std::unique_ptr<AVFrame, FrameDeleter>;

struct PacketDeleter {
    void operator()(AVPacket* packet) const {
        if (packet) av_packet_free(&packet);
    }
};
using Packet = std::unique_ptr<AVPacket, PacketDeleter>;

struct SwsCtxDeleter {
    void operator()(SwsContext* ctx) const { sws_freeContext(ctx); }
};
using SwsCtx = std::unique_ptr<SwsContext, SwsCtxDeleter>;

struct SwrCtxDeleter {
    void operator()(SwrContext* ctx) const {
        if (ctx) swr_free(&ctx);
    }
};
using SwrCtx = std::unique_ptr<SwrContext, SwrCtxDeleter>;

/** Open a demuxer; returns an empty handle on failure. */
inline FormatCtx openInput(const std::string& path) {
    AVFormatContext* raw = nullptr;
    if (avformat_open_input(&raw, path.c_str(), nullptr, nullptr) != 0) return {};
    return FormatCtx(raw);
}

inline Frame allocFrame() { return Frame(av_frame_alloc()); }
inline Packet allocPacket() { return Packet(av_packet_alloc()); }
inline FilterGraph allocFilterGraph() {
    return FilterGraph(avfilter_graph_alloc());
}

} // namespace stt::media

#endif // STT_FFMPEG_RAII_H

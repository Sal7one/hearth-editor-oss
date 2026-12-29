#include "ffmpeg_pipeline.h"
#include "progress_reporter.h"

#include "logging.h"
#include "error_codes.h"

#include <mutex>
#include <vector>
#include <cstring>
#include <algorithm>
#include <thread>

#if FFMPEG_AVAILABLE
extern "C" {
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/opt.h>
#include <libavutil/channel_layout.h>
#include <libswresample/swresample.h>
}
#endif

namespace stt {

// Error state is PER-THREAD (ThreadLocalError). `getLastError()` returns the
// error raised by the most recent ffmpeg call on the calling thread, so
// concurrent decodes / extracts no longer clobber each other.
static void setError(const std::string& e) {
    SET_ERROR(e);
    LOG_E(TAG_FFMPEG, "%s", e.c_str());
}

#if FFMPEG_AVAILABLE
// Build a human-readable message from an av return code.
static std::string avErr(int ret) {
    char buf[AV_ERROR_MAX_STRING_SIZE] = {0};
    av_strerror(ret, buf, sizeof(buf));
    return std::string(buf);
}

// Extraction operates on app-private regular files. Byte position is a
// container-agnostic estimate; cap at 98% until the trailer is committed so
// FFmpeg read-ahead never reports completion before the output is durable.
static float inputReadProgress(AVFormatContext* formatCtx, int64_t total) {
    if (!formatCtx || !formatCtx->pb) return -1.0F;
    const int64_t position = avio_tell(formatCtx->pb);
    if (total <= 0 || position < 0) return -1.0F;
    const double fraction = static_cast<double>(position) / static_cast<double>(total);
    return static_cast<float>(std::clamp(fraction, 0.0, 0.98));
}
#endif

std::string FfmpegPipeline::getLastError() {
    return stt::ThreadLocalError::get().hasError()
               ? stt::ThreadLocalError::get().message()
               : std::string();
}

#if FFMPEG_AVAILABLE

// =========================================================
// STATIC HELPER: Decoder Setup (Shared)
// =========================================================
// Sets up the FFmpeg decode chain in a single place and produces actionable
// error messages (no silent `return false` anymore). Also enables frame+slice
// multi-threaded decoding, which roughly halves wall-clock on multi-core.
static bool setupDecoder(
    const std::string& filePath,
    int targetSampleRate,
    AVFormatContext** outFmtCtx,
    AVCodecContext** outCodecCtx,
    SwrContext** outSwrCtx,
    int* outStreamIdx
) {
    AVFormatContext* formatCtx = nullptr;
    AVCodecContext* codecCtx = nullptr;
    SwrContext* swrCtx = nullptr;
    int audioStream = -1;
    int ret = 0;

    ret = avformat_open_input(&formatCtx, filePath.c_str(), nullptr, nullptr);
    if (ret < 0) {
        setError("avformat_open_input failed for " + filePath + ": " + avErr(ret));
        return false;
    }

    ret = avformat_find_stream_info(formatCtx, nullptr);
    if (ret < 0) {
        setError("avformat_find_stream_info failed: " + avErr(ret));
        avformat_close_input(&formatCtx);
        return false;
    }

    for (unsigned int i = 0; i < formatCtx->nb_streams; i++) {
        if (formatCtx->streams[i]->codecpar->codec_type == AVMEDIA_TYPE_AUDIO) {
            audioStream = static_cast<int>(i);
            break;
        }
    }

    if (audioStream < 0) {
        setError("No audio stream found in " + filePath);
        avformat_close_input(&formatCtx);
        return false;
    }

    AVCodecParameters* codecParams = formatCtx->streams[audioStream]->codecpar;
    const AVCodec* codec = avcodec_find_decoder(codecParams->codec_id);
    if (!codec) {
        setError("No decoder for codec id " +
                 std::to_string(static_cast<int>(codecParams->codec_id)));
        avformat_close_input(&formatCtx);
        return false;
    }

    codecCtx = avcodec_alloc_context3(codec);
    if (!codecCtx) {
        setError("avcodec_alloc_context3 failed");
        avformat_close_input(&formatCtx);
        return false;
    }

    ret = avcodec_parameters_to_context(codecCtx, codecParams);
    if (ret < 0) {
        setError("avcodec_parameters_to_context failed: " + avErr(ret));
        avcodec_free_context(&codecCtx);
        avformat_close_input(&formatCtx);
        return false;
    }

    // Multi-threaded decode. thread_count=0 lets the codec pick an optimal
    // value based on available cores; we cap to a sensible upper bound to
    // avoid over-scheduling on big.LITTLE SoCs.
    const unsigned hc = std::max(1u, std::min(8u, std::thread::hardware_concurrency()));
    codecCtx->thread_count = static_cast<int>(hc);
    codecCtx->thread_type  = FF_THREAD_FRAME | FF_THREAD_SLICE;

    ret = avcodec_open2(codecCtx, codec, nullptr);
    if (ret < 0) {
        setError(std::string("avcodec_open2 failed for ") + codec->name + ": " + avErr(ret));
        avcodec_free_context(&codecCtx);
        avformat_close_input(&formatCtx);
        return false;
    }

    // Setup Resampler. Always produce mono S16 at targetSampleRate — STT
    // engines and most downstream consumers want that exact layout.
    AVChannelLayout inChLayout{};
    AVChannelLayout outChLayout{};
    if (codecCtx->ch_layout.nb_channels > 0) {
        av_channel_layout_copy(&inChLayout, &codecCtx->ch_layout);
    } else {
        av_channel_layout_default(&inChLayout, 2);
    }
    av_channel_layout_default(&outChLayout, 1);

    ret = swr_alloc_set_opts2(
        &swrCtx,
        &outChLayout, AV_SAMPLE_FMT_S16, targetSampleRate,
        &inChLayout,  codecCtx->sample_fmt, codecCtx->sample_rate,
        0, nullptr);
    av_channel_layout_uninit(&inChLayout);
    av_channel_layout_uninit(&outChLayout);

    if (ret < 0 || !swrCtx) {
        setError("swr_alloc_set_opts2 failed: " + avErr(ret));
        if (swrCtx) swr_free(&swrCtx);
        avcodec_free_context(&codecCtx);
        avformat_close_input(&formatCtx);
        return false;
    }

    ret = swr_init(swrCtx);
    if (ret < 0) {
        setError("swr_init failed: " + avErr(ret));
        swr_free(&swrCtx);
        avcodec_free_context(&codecCtx);
        avformat_close_input(&formatCtx);
        return false;
    }

    *outFmtCtx = formatCtx;
    *outCodecCtx = codecCtx;
    *outSwrCtx = swrCtx;
    *outStreamIdx = audioStream;
    return true;
}

// =========================================================
// PART 1: Legacy Static Methods (Batch)
// =========================================================

bool FfmpegPipeline::isAvailable() { return true; }

std::vector<int16_t> FfmpegPipeline::decodeFile(const std::string& filePath, int targetSampleRate) {
    std::vector<int16_t> result;
    
    AVFormatContext* formatCtx = nullptr;
    AVCodecContext* codecCtx = nullptr;
    SwrContext* swrCtx = nullptr;
    int audioStream = -1;

    if (!setupDecoder(filePath, targetSampleRate, &formatCtx, &codecCtx, &swrCtx, &audioStream)) {
        setError("Failed to setup decoder for: " + filePath);
        return result;
    }

    // Pre-size the output to the file's reported duration so we avoid log-n
    // reallocations during decode. +10% headroom absorbs VBR drift / swr delay.
    if (formatCtx->duration > 0) {
        const int64_t durationSec = formatCtx->duration / AV_TIME_BASE;
        const size_t expected = static_cast<size_t>(durationSec) *
                                static_cast<size_t>(targetSampleRate);
        result.reserve(expected + expected / 10 + 1024);
    }

    AVFrame*  frame  = av_frame_alloc();
    AVPacket* packet = av_packet_alloc();

    // Reusable resample scratch — grows at most a handful of times, then stays.
    std::vector<int16_t> scratch;
    scratch.reserve(8192);

    auto flushFrame = [&](bool isFlush) {
        // Pull every ready frame out of the decoder.
        while (avcodec_receive_frame(codecCtx, frame) >= 0) {
            const int64_t delay = swr_get_delay(swrCtx, codecCtx->sample_rate);
            const int inNb = isFlush ? 0 : frame->nb_samples;
            const int outSamples = static_cast<int>(av_rescale_rnd(
                delay + inNb, targetSampleRate,
                codecCtx->sample_rate, AV_ROUND_UP));
            if (outSamples <= 0) continue;
            if (static_cast<int>(scratch.size()) < outSamples) {
                scratch.resize(static_cast<size_t>(outSamples));
            }
            uint8_t* outBuf = reinterpret_cast<uint8_t*>(scratch.data());
            const int converted = swr_convert(
                swrCtx, &outBuf, outSamples,
                (const uint8_t**) (isFlush ? nullptr : frame->data),
                isFlush ? 0 : frame->nb_samples);
            if (converted > 0) {
                result.insert(result.end(),
                              scratch.data(),
                              scratch.data() + converted);
            }
        }
    };

    // Main decode loop.
    while (av_read_frame(formatCtx, packet) >= 0) {
        if (packet->stream_index == audioStream) {
            if (avcodec_send_packet(codecCtx, packet) >= 0) {
                flushFrame(false);
            }
        }
        av_packet_unref(packet);
    }

    // Flush decoder.
    avcodec_send_packet(codecCtx, nullptr);
    flushFrame(false);

    // Flush resampler (remaining delay).
    const int64_t tail = swr_get_delay(swrCtx, targetSampleRate);
    if (tail > 0) {
        if (static_cast<int64_t>(scratch.size()) < tail) {
            scratch.resize(static_cast<size_t>(tail));
        }
        uint8_t* outBuf = reinterpret_cast<uint8_t*>(scratch.data());
        const int converted = swr_convert(
            swrCtx, &outBuf, static_cast<int>(tail), nullptr, 0);
        if (converted > 0) {
            result.insert(result.end(),
                          scratch.data(),
                          scratch.data() + converted);
        }
    }

    av_packet_free(&packet);
    av_frame_free(&frame);
    swr_free(&swrCtx);
    avcodec_free_context(&codecCtx);
    avformat_close_input(&formatCtx);
    
    return result;
}

int64_t FfmpegPipeline::getFileDuration(const std::string& filePath) {
    // Share the probe path with getFileInfo — both do the same open +
    // find_stream_info dance; there is no point paying for it twice when a
    // caller needs both duration and codec info back-to-back.
    return getFileInfo(filePath).durationMs;
}

AudioFileInfo FfmpegPipeline::getFileInfo(const std::string& filePath) {
    AudioFileInfo info;
    info.durationMs = -1; // sentinel: "unknown / failed" (matches legacy getFileDuration contract)
    AVFormatContext* formatCtx = nullptr;
    int ret = avformat_open_input(&formatCtx, filePath.c_str(), nullptr, nullptr);
    if (ret < 0) {
        setError("getFileInfo open failed: " + avErr(ret));
        return info;
    }
    ret = avformat_find_stream_info(formatCtx, nullptr);
    if (ret < 0) {
        setError("getFileInfo find_stream_info failed: " + avErr(ret));
        avformat_close_input(&formatCtx);
        return info;
    }

    info.durationMs = formatCtx->duration > 0 ? formatCtx->duration / 1000 : 0;
    info.bitrate = static_cast<int>(formatCtx->bit_rate);
    info.format = formatCtx->iformat ? formatCtx->iformat->name : "unknown";

    for (unsigned int i = 0; i < formatCtx->nb_streams; i++) {
        if (formatCtx->streams[i]->codecpar->codec_type == AVMEDIA_TYPE_AUDIO) {
            info.sampleRate = formatCtx->streams[i]->codecpar->sample_rate;
            info.channels = formatCtx->streams[i]->codecpar->ch_layout.nb_channels;
            break;
        }
    }
    avformat_close_input(&formatCtx);
    return info;
}

bool FfmpegPipeline::extractAudio(
    const std::string& inputPath,
    const std::string& outputPath,
    const std::string& format,
    int bitrateKbps,
    const ProgressCallback& onProgress
) {
    LOG_I(TAG_FFMPEG, "extractAudio: %s -> %s (format=%s, bitrate=%d)", 
          inputPath.c_str(), outputPath.c_str(), format.c_str(), bitrateKbps);

    AVFormatContext* inFmtCtx = nullptr;
    AVFormatContext* outFmtCtx = nullptr;
    AVCodecContext* decCtx = nullptr;
    AVCodecContext* encCtx = nullptr;
    SwrContext* swrCtx = nullptr;
    AVFrame* decFrame = nullptr;
    AVFrame* encFrame = nullptr;
    AVPacket* inPacket = nullptr;
    AVPacket* outPacket = nullptr;
    int audioStreamIdx = -1;
    int64_t inputSize = -1;
    int ret = 0;
    bool success = false;
    ProgressReporter progress(onProgress);

    if (!progress.start()) {
        setError("Audio extraction cancelled");
        return false;
    }

    // Open input
    ret = avformat_open_input(&inFmtCtx, inputPath.c_str(), nullptr, nullptr);
    if (ret < 0) {
        char errbuf[256];
        av_strerror(ret, errbuf, sizeof(errbuf));
        setError(std::string("Failed to open input: ") + errbuf);
        goto cleanup;
    }

    ret = avformat_find_stream_info(inFmtCtx, nullptr);
    if (ret < 0) {
        setError("Failed to find stream info");
        goto cleanup;
    }
    if (inFmtCtx->pb) inputSize = avio_size(inFmtCtx->pb);

    // Find audio stream
    for (unsigned int i = 0; i < inFmtCtx->nb_streams; i++) {
        if (inFmtCtx->streams[i]->codecpar->codec_type == AVMEDIA_TYPE_AUDIO) {
            audioStreamIdx = i;
            break;
        }
    }

    if (audioStreamIdx < 0) {
        setError("No audio stream found");
        goto cleanup;
    }

    {
        // Setup decoder
        AVCodecParameters* inCodecPar = inFmtCtx->streams[audioStreamIdx]->codecpar;
        const AVCodec* decoder = avcodec_find_decoder(inCodecPar->codec_id);
        if (!decoder) {
            setError("Decoder not found");
            goto cleanup;
        }

        decCtx = avcodec_alloc_context3(decoder);
        if (!decCtx) {
            setError("avcodec_alloc_context3 (decoder) failed");
            goto cleanup;
        }
        ret = avcodec_parameters_to_context(decCtx, inCodecPar);
        if (ret < 0) {
            setError("avcodec_parameters_to_context (decoder) failed: " + avErr(ret));
            goto cleanup;
        }
        // Multi-threaded decode (same reasoning as setupDecoder).
        {
            const unsigned hc = std::max(1u, std::min(8u, std::thread::hardware_concurrency()));
            decCtx->thread_count = static_cast<int>(hc);
            decCtx->thread_type  = FF_THREAD_FRAME | FF_THREAD_SLICE;
        }
        ret = avcodec_open2(decCtx, decoder, nullptr);
        if (ret < 0) {
            setError("Failed to open decoder: " + avErr(ret));
            goto cleanup;
        }

        // Determine output codec
        const AVCodec* encoder = nullptr;
        AVSampleFormat outSampleFmt = AV_SAMPLE_FMT_S16;
        int outSampleRate = decCtx->sample_rate;
        int outBitrate = bitrateKbps > 0 ? bitrateKbps * 1000 : 128000;

        if (format == "mp3") {
            encoder = avcodec_find_encoder_by_name("libmp3lame");
            if (!encoder) encoder = avcodec_find_encoder(AV_CODEC_ID_MP3);
            outSampleFmt = AV_SAMPLE_FMT_S16P;
        } else if (format == "aac" || format == "m4a") {
            encoder = avcodec_find_encoder(AV_CODEC_ID_AAC);
            outSampleFmt = AV_SAMPLE_FMT_FLTP;
        } else if (format == "opus") {
            encoder = avcodec_find_encoder_by_name("libopus");
            if (!encoder) encoder = avcodec_find_encoder(AV_CODEC_ID_OPUS);
            outSampleFmt = AV_SAMPLE_FMT_S16;
            outSampleRate = 48000; // Opus prefers 48kHz
        } else if (format == "flac") {
            encoder = avcodec_find_encoder(AV_CODEC_ID_FLAC);
            outSampleFmt = AV_SAMPLE_FMT_S16;
        } else if (format == "wav") {
            encoder = avcodec_find_encoder(AV_CODEC_ID_PCM_S16LE);
            outSampleFmt = AV_SAMPLE_FMT_S16;
        } else if (format == "ogg") {
            encoder = avcodec_find_encoder(AV_CODEC_ID_VORBIS);
            if (!encoder) encoder = avcodec_find_encoder_by_name("libvorbis");
            outSampleFmt = AV_SAMPLE_FMT_FLTP;
        } else {
            // Default to PCM WAV
            encoder = avcodec_find_encoder(AV_CODEC_ID_PCM_S16LE);
            outSampleFmt = AV_SAMPLE_FMT_S16;
        }

        if (!encoder) {
            setError("Encoder not found for format: " + format);
            goto cleanup;
        }

        LOG_I(TAG_FFMPEG, "Using encoder: %s", encoder->name);

        // Create output format context
        ret = avformat_alloc_output_context2(&outFmtCtx, nullptr, nullptr, outputPath.c_str());
        if (ret < 0 || !outFmtCtx) {
            setError("Failed to create output context");
            goto cleanup;
        }

        // Create output stream
        AVStream* outStream = avformat_new_stream(outFmtCtx, nullptr);
        if (!outStream) {
            setError("Failed to create output stream");
            goto cleanup;
        }

        // Setup encoder context
        encCtx = avcodec_alloc_context3(encoder);
        if (!encCtx) {
            setError("Failed to allocate encoder context");
            goto cleanup;
        }
        encCtx->sample_fmt = outSampleFmt;
        encCtx->sample_rate = outSampleRate;
        encCtx->bit_rate = outBitrate;
        
        AVChannelLayout outChLayout;
        av_channel_layout_default(&outChLayout, decCtx->ch_layout.nb_channels > 2 ? 2 : decCtx->ch_layout.nb_channels);
        av_channel_layout_copy(&encCtx->ch_layout, &outChLayout);

        if (outFmtCtx->oformat->flags & AVFMT_GLOBALHEADER) {
            encCtx->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
        }

        ret = avcodec_open2(encCtx, encoder, nullptr);
        if (ret < 0) {
            char errbuf[256];
            av_strerror(ret, errbuf, sizeof(errbuf));
            setError(std::string("Failed to open encoder: ") + errbuf);
            av_channel_layout_uninit(&outChLayout);
            goto cleanup;
        }

        avcodec_parameters_from_context(outStream->codecpar, encCtx);
        outStream->time_base = (AVRational){1, encCtx->sample_rate};

        // Setup resampler if needed
        AVChannelLayout inChLayout;
        av_channel_layout_copy(&inChLayout, &decCtx->ch_layout);
        
        ret = swr_alloc_set_opts2(&swrCtx,
            &outChLayout, outSampleFmt, outSampleRate,
            &inChLayout, decCtx->sample_fmt, decCtx->sample_rate,
            0, nullptr);
        
        av_channel_layout_uninit(&inChLayout);
        av_channel_layout_uninit(&outChLayout);
        
        if (ret < 0 || !swrCtx) {
            setError("Failed to create resampler");
            goto cleanup;
        }

        ret = swr_init(swrCtx);
        if (ret < 0) {
            setError("Failed to init resampler");
            goto cleanup;
        }

        // Open output file
        if (!(outFmtCtx->oformat->flags & AVFMT_NOFILE)) {
            ret = avio_open(&outFmtCtx->pb, outputPath.c_str(), AVIO_FLAG_WRITE);
            if (ret < 0) {
                setError("Failed to open output file");
                goto cleanup;
            }
        }

        ret = avformat_write_header(outFmtCtx, nullptr);
        if (ret < 0) {
            setError("Failed to write header");
            goto cleanup;
        }

        // Allocate frames and packets
        decFrame = av_frame_alloc();
        encFrame = av_frame_alloc();
        inPacket = av_packet_alloc();
        outPacket = av_packet_alloc();

        encFrame->format = encCtx->sample_fmt;
        av_channel_layout_copy(&encFrame->ch_layout, &encCtx->ch_layout);
        encFrame->sample_rate = encCtx->sample_rate;
        encFrame->nb_samples = encCtx->frame_size > 0 ? encCtx->frame_size : 1024;
        ret = av_frame_get_buffer(encFrame, 0);
        if (ret < 0) {
            setError("av_frame_get_buffer (enc) failed: " + avErr(ret));
            goto cleanup;
        }

        {
        int64_t pts = 0;
        int samplesInEncFrame = 0;

        // Single reusable resample scratch buffer, grown on demand.
        // The previous implementation did av_samples_alloc_array_and_samples /
        // av_freep INSIDE the decode loop, i.e. one malloc + free per frame
        // (thousands per file). That is now hoisted out completely.
        uint8_t** resampledData = nullptr;
        int       resampledCap  = 0;
        auto ensureResampleCapacity = [&](int needed) -> bool {
            if (needed <= resampledCap) return true;
            if (resampledData) {
                av_freep(&resampledData[0]);
                av_freep(&resampledData);
            }
            int r = av_samples_alloc_array_and_samples(
                &resampledData, nullptr,
                encCtx->ch_layout.nb_channels, needed, outSampleFmt, 0);
            if (r < 0) {
                resampledData = nullptr;
                resampledCap = 0;
                setError("av_samples_alloc_array_and_samples failed: " + avErr(r));
                return false;
            }
            resampledCap = needed;
            return true;
        };

        auto drainEncoder = [&]() -> int {
            while (true) {
                int r = avcodec_receive_packet(encCtx, outPacket);
                if (r == AVERROR(EAGAIN) || r == AVERROR_EOF) return 0;
                if (r < 0) {
                    setError("avcodec_receive_packet failed: " + avErr(r));
                    return r;
                }
                outPacket->stream_index = 0;
                av_packet_rescale_ts(outPacket, encCtx->time_base,
                                     outFmtCtx->streams[0]->time_base);
                int wr = av_interleaved_write_frame(outFmtCtx, outPacket);
                av_packet_unref(outPacket);
                if (wr < 0) {
                    setError("av_interleaved_write_frame failed: " + avErr(wr));
                    return wr;
                }
            }
        };

        auto freeResampled = [&]() {
            if (resampledData) { av_freep(&resampledData[0]); av_freep(&resampledData); }
        };

        // Copies already-resampled samples into encoder frames and flushes
        // full frames to the muxer. Returns 0 on success, negative on failure
        // (error already set).
        auto processResampled = [&](int convertedSamples) -> int {
            if (convertedSamples <= 0) return 0;
            int samplesToCopy = convertedSamples;
            int srcOffset = 0;
            const int bytesPerSample = av_get_bytes_per_sample(outSampleFmt);
            const bool planar = av_sample_fmt_is_planar(outSampleFmt);
            const int channels = encCtx->ch_layout.nb_channels;

            while (samplesToCopy > 0) {
                int spaceInFrame = encFrame->nb_samples - samplesInEncFrame;
                int toCopy = std::min(samplesToCopy, spaceInFrame);

                if (planar) {
                    for (int ch = 0; ch < channels; ch++) {
                        memcpy(encFrame->data[ch] + samplesInEncFrame * bytesPerSample,
                               resampledData[ch] + srcOffset * bytesPerSample,
                               toCopy * bytesPerSample);
                    }
                } else {
                    const int frameBytes = bytesPerSample * channels;
                    memcpy(encFrame->data[0] + samplesInEncFrame * frameBytes,
                           resampledData[0] + srcOffset * frameBytes,
                           toCopy * frameBytes);
                }

                samplesInEncFrame += toCopy;
                srcOffset += toCopy;
                samplesToCopy -= toCopy;

                if (samplesInEncFrame >= encFrame->nb_samples) {
                    encFrame->pts = pts;
                    pts += encFrame->nb_samples;

                    ret = avcodec_send_frame(encCtx, encFrame);
                    if (ret < 0) {
                        setError("avcodec_send_frame failed: " + avErr(ret));
                        return ret;
                    }
                    if (drainEncoder() < 0) {
                        return -1;
                    }
                    samplesInEncFrame = 0;
                }
            }
            return 0;
        };

        // Resamples one decoded frame and forwards it to the encoder.
        // Owns the decFrame unref on every path. Returns 0 on success.
        auto processDecodedFrame = [&]() -> int {
            const int outSamples = static_cast<int>(av_rescale_rnd(
                swr_get_delay(swrCtx, decCtx->sample_rate) + decFrame->nb_samples,
                outSampleRate, decCtx->sample_rate, AV_ROUND_UP));

            if (!ensureResampleCapacity(outSamples)) {
                av_frame_unref(decFrame);
                return -1;
            }

            const int convertedSamples = swr_convert(swrCtx,
                resampledData, resampledCap,
                (const uint8_t**)decFrame->data, decFrame->nb_samples);
            if (convertedSamples < 0) {
                setError("swr_convert failed: " + avErr(convertedSamples));
                av_frame_unref(decFrame);
                return convertedSamples;
            }

            const int processed = processResampled(convertedSamples);
            av_frame_unref(decFrame);
            return processed;
        };

        // Main transcoding loop
        while (av_read_frame(inFmtCtx, inPacket) >= 0) {
            if (inPacket->stream_index != audioStreamIdx) {
                av_packet_unref(inPacket);
                continue;
            }

            if (!progress.poll(inputReadProgress(inFmtCtx, inputSize))) {
                av_packet_unref(inPacket);
                setError("Audio extraction cancelled");
                freeResampled();
                goto cleanup;
            }

            ret = avcodec_send_packet(decCtx, inPacket);
            av_packet_unref(inPacket);
            if (ret < 0 && ret != AVERROR(EAGAIN)) {
                setError("avcodec_send_packet (dec) failed: " + avErr(ret));
                freeResampled();
                goto cleanup;
            }

            while (true) {
                ret = avcodec_receive_frame(decCtx, decFrame);
                if (ret == AVERROR(EAGAIN) || ret == AVERROR_EOF) break;
                if (ret < 0) {
                    setError("avcodec_receive_frame (dec) failed: " + avErr(ret));
                    freeResampled();
                    goto cleanup;
                }

                if (processDecodedFrame() < 0) {
                    freeResampled();
                    goto cleanup;
                }
            }
        }

        // Flush decoder. For MP3/AAC/FLAC (and most codecs with framing or
        // reordering) the drain returns the last REAL frames the decoder had
        // buffered — they must be encoded, or the output is truncated.
        ret = avcodec_send_packet(decCtx, nullptr);
        if (ret < 0 && ret != AVERROR_EOF && ret != AVERROR(EAGAIN)) {
            setError("avcodec_send_packet (drain) failed: " + avErr(ret));
            freeResampled();
            goto cleanup;
        }
        while (true) {
            ret = avcodec_receive_frame(decCtx, decFrame);
            if (ret == AVERROR(EAGAIN) || ret == AVERROR_EOF) break;
            if (ret < 0) {
                setError("avcodec_receive_frame (drain) failed: " + avErr(ret));
                freeResampled();
                goto cleanup;
            }
            if (processDecodedFrame() < 0) {
                freeResampled();
                goto cleanup;
            }
        }

        // Flush the resampler: swr_convert holds a filter delay whose samples
        // belong in the output. nullptr input drains them.
        while (true) {
            const int outSamples = static_cast<int>(av_rescale_rnd(
                swr_get_delay(swrCtx, decCtx->sample_rate),
                outSampleRate, decCtx->sample_rate, AV_ROUND_UP));
            if (outSamples <= 0) break;
            if (!ensureResampleCapacity(outSamples)) {
                freeResampled();
                goto cleanup;
            }
            const int converted = swr_convert(
                swrCtx, resampledData, resampledCap, nullptr, 0);
            if (converted < 0) {
                setError("swr_convert (flush) failed: " + avErr(converted));
                freeResampled();
                goto cleanup;
            }
            if (converted == 0) break;
            if (processResampled(converted) < 0) {
                freeResampled();
                goto cleanup;
            }
        }

        // Flush any remaining samples in encoder frame
        if (samplesInEncFrame > 0) {
            encFrame->nb_samples = samplesInEncFrame;
            encFrame->pts = pts;
            ret = avcodec_send_frame(encCtx, encFrame);
            if (ret < 0) {
                setError("avcodec_send_frame (tail) failed: " + avErr(ret));
                freeResampled();
                goto cleanup;
            }
            if (drainEncoder() < 0) {
                freeResampled();
                goto cleanup;
            }
        }

        // Flush encoder
        ret = avcodec_send_frame(encCtx, nullptr);
        if (ret < 0 && ret != AVERROR_EOF) {
            setError("avcodec_send_frame (EOF) failed: " + avErr(ret));
            freeResampled();
            goto cleanup;
        }
        if (drainEncoder() < 0) {
            freeResampled();
            goto cleanup;
        }

        if (resampledData) {
            av_freep(&resampledData[0]);
            av_freep(&resampledData);
        }

        ret = av_write_trailer(outFmtCtx);
        if (ret < 0) {
            setError("av_write_trailer failed: " + avErr(ret));
            goto cleanup;
        }
        if (!progress.finish()) {
            setError("Audio extraction cancelled");
            goto cleanup;
        }
        success = true;
        LOG_I(TAG_FFMPEG, "extractAudio: Success!");
        }
    }

cleanup:
    if (decFrame) av_frame_free(&decFrame);
    if (encFrame) av_frame_free(&encFrame);
    if (inPacket) av_packet_free(&inPacket);
    if (outPacket) av_packet_free(&outPacket);
    if (swrCtx) swr_free(&swrCtx);
    if (encCtx) avcodec_free_context(&encCtx);
    if (decCtx) avcodec_free_context(&decCtx);
    if (outFmtCtx) {
        if (!(outFmtCtx->oformat->flags & AVFMT_NOFILE) && outFmtCtx->pb) {
            avio_closep(&outFmtCtx->pb);
        }
        avformat_free_context(outFmtCtx);
    }
    if (inFmtCtx) avformat_close_input(&inFmtCtx);

    return success;
}

bool FfmpegPipeline::hasEncoder(const std::string& encoderName) {
    const AVCodec* codec = avcodec_find_encoder_by_name(encoderName.c_str());
    return codec != nullptr;
}

// =========================================================
// Stream-copy fast path (remux, no transcode).
// =========================================================
//
// Maps a (codec_id, targetFormat) pair to "is bitstream copy valid?". We only
// allow copy when the input audio codec already matches the container/encoder
// the caller asked for AND no sample-rate conversion is requested. When this
// holds we can remux packets directly (no decode, no resample, no re-encode),
// which is typically an order of magnitude faster than a full transcode.
static bool codecMatchesTargetFormat(AVCodecID codecId, const std::string& targetFormat) {
    if (targetFormat == "mp3")  return codecId == AV_CODEC_ID_MP3;
    if (targetFormat == "aac")  return codecId == AV_CODEC_ID_AAC;
    if (targetFormat == "m4a")  return codecId == AV_CODEC_ID_AAC;
    if (targetFormat == "opus") return codecId == AV_CODEC_ID_OPUS;
    if (targetFormat == "flac") return codecId == AV_CODEC_ID_FLAC;
    if (targetFormat == "ogg")  return codecId == AV_CODEC_ID_VORBIS || codecId == AV_CODEC_ID_OPUS;
    if (targetFormat == "wav")  return codecId == AV_CODEC_ID_PCM_S16LE
                                     || codecId == AV_CODEC_ID_PCM_S24LE
                                     || codecId == AV_CODEC_ID_PCM_S32LE
                                     || codecId == AV_CODEC_ID_PCM_F32LE;
    return false;
}

bool FfmpegPipeline::canStreamCopy(
    const std::string& inputPath,
    const std::string& targetFormat,
    int targetSampleRate
) {
    AVFormatContext* fmtCtx = nullptr;
    int ret = avformat_open_input(&fmtCtx, inputPath.c_str(), nullptr, nullptr);
    if (ret < 0) {
        setError("canStreamCopy open failed: " + avErr(ret));
        return false;
    }
    ret = avformat_find_stream_info(fmtCtx, nullptr);
    if (ret < 0) {
        avformat_close_input(&fmtCtx);
        setError("canStreamCopy find_stream_info failed: " + avErr(ret));
        return false;
    }

    bool ok = false;
    for (unsigned i = 0; i < fmtCtx->nb_streams; i++) {
        AVCodecParameters* p = fmtCtx->streams[i]->codecpar;
        if (p->codec_type != AVMEDIA_TYPE_AUDIO) continue;
        const bool fmtOk  = codecMatchesTargetFormat(p->codec_id, targetFormat);
        const bool srOk   = (targetSampleRate == 0) || (p->sample_rate == targetSampleRate);
        ok = fmtOk && srOk;
        break;
    }

    avformat_close_input(&fmtCtx);
    return ok;
}

bool FfmpegPipeline::extractAudioSmart(
    const std::string& inputPath,
    const std::string& outputPath,
    const std::string& targetFormat,
    int targetSampleRate,
    int targetBitrateKbps,
    const ProgressCallback& onProgress
) {
    float fallbackProgressFloor = 0.0F;
    // Fast path: stream copy (no decode/encode). This saves ~10-50× wall-clock
    // for the common case of "give me the audio track in its native format".
    if (canStreamCopy(inputPath, targetFormat, targetSampleRate)) {
        LOG_I(TAG_FFMPEG, "extractAudioSmart: stream-copy fast path");

        AVFormatContext* inFmt  = nullptr;
        AVFormatContext* outFmt = nullptr;
        AVPacket* pkt = nullptr;
        int audioIdx = -1;
        int outAudioIdx = -1;
        int64_t inputSize = -1;
        bool success = false;
        bool cancelled = false;
        int ret = 0;
        ProgressReporter progress(onProgress);

        if (!progress.start()) {
            setError("Audio extraction cancelled");
            return false;
        }

        ret = avformat_open_input(&inFmt, inputPath.c_str(), nullptr, nullptr);
        if (ret < 0) { setError("smart open input failed: " + avErr(ret)); goto smart_cleanup; }

        ret = avformat_find_stream_info(inFmt, nullptr);
        if (ret < 0) { setError("smart find_stream_info failed: " + avErr(ret)); goto smart_cleanup; }
        if (inFmt->pb) inputSize = avio_size(inFmt->pb);

        for (unsigned i = 0; i < inFmt->nb_streams; i++) {
            if (inFmt->streams[i]->codecpar->codec_type == AVMEDIA_TYPE_AUDIO) {
                audioIdx = static_cast<int>(i);
                break;
            }
        }
        if (audioIdx < 0) { setError("smart: no audio stream"); goto smart_cleanup; }

        ret = avformat_alloc_output_context2(&outFmt, nullptr, nullptr, outputPath.c_str());
        if (ret < 0 || !outFmt) { setError("smart alloc output failed: " + avErr(ret)); goto smart_cleanup; }

        {
            AVStream* inStream  = inFmt->streams[audioIdx];
            AVStream* outStream = avformat_new_stream(outFmt, nullptr);
            if (!outStream) { setError("smart new_stream failed"); goto smart_cleanup; }
            outAudioIdx = outStream->index;

            ret = avcodec_parameters_copy(outStream->codecpar, inStream->codecpar);
            if (ret < 0) { setError("smart params_copy failed: " + avErr(ret)); goto smart_cleanup; }
            outStream->codecpar->codec_tag = 0;
            outStream->time_base = inStream->time_base;
        }

        if (!(outFmt->oformat->flags & AVFMT_NOFILE)) {
            ret = avio_open(&outFmt->pb, outputPath.c_str(), AVIO_FLAG_WRITE);
            if (ret < 0) { setError("smart avio_open failed: " + avErr(ret)); goto smart_cleanup; }
        }

        ret = avformat_write_header(outFmt, nullptr);
        if (ret < 0) { setError("smart write_header failed: " + avErr(ret)); goto smart_cleanup; }

        pkt = av_packet_alloc();
        if (!pkt) { setError("smart packet_alloc failed"); goto smart_cleanup; }

        while (av_read_frame(inFmt, pkt) >= 0) {
            if (pkt->stream_index != audioIdx) {
                av_packet_unref(pkt);
                continue;
            }
            if (!progress.poll(inputReadProgress(inFmt, inputSize))) {
                av_packet_unref(pkt);
                cancelled = true;
                setError("Audio extraction cancelled");
                goto smart_cleanup;
            }
            AVStream* inS  = inFmt->streams[audioIdx];
            AVStream* outS = outFmt->streams[outAudioIdx];
            av_packet_rescale_ts(pkt, inS->time_base, outS->time_base);
            pkt->pos = -1;
            pkt->stream_index = outAudioIdx;
            int wr = av_interleaved_write_frame(outFmt, pkt);
            av_packet_unref(pkt);
            if (wr < 0) {
                setError("smart write_frame failed: " + avErr(wr));
                goto smart_cleanup;
            }
        }

        ret = av_write_trailer(outFmt);
        if (ret < 0) { setError("smart write_trailer failed: " + avErr(ret)); goto smart_cleanup; }
        if (!progress.finish()) {
            cancelled = true;
            setError("Audio extraction cancelled");
            goto smart_cleanup;
        }
        success = true;

    smart_cleanup:
        if (pkt) av_packet_free(&pkt);
        if (outFmt) {
            if (!(outFmt->oformat->flags & AVFMT_NOFILE) && outFmt->pb) {
                avio_closep(&outFmt->pb);
            }
            avformat_free_context(outFmt);
        }
        if (inFmt) avformat_close_input(&inFmt);
        if (success) return true;
        if (cancelled) return false;
        fallbackProgressFloor = progress.delivered();
        // Fall through to transcode as a safety net.
        LOG_W(TAG_FFMPEG, "extractAudioSmart: stream-copy path failed, falling back to transcode");
    }

    // Slow path: full decode + resample + encode.
    ProgressCallback transcodeProgress = onProgress;
    if (onProgress && fallbackProgressFloor > 0.0F) {
        transcodeProgress = [&onProgress, fallbackProgressFloor](float progress) {
            const float remaining = 1.0F - fallbackProgressFloor;
            return onProgress(fallbackProgressFloor + remaining * progress);
        };
    }
    return extractAudio(inputPath, outputPath, targetFormat, targetBitrateKbps, transcodeProgress);
}

#else // !FFMPEG_AVAILABLE

// Stub implementations for static methods
bool FfmpegPipeline::isAvailable() { return false; }
std::vector<int16_t> FfmpegPipeline::decodeFile(const std::string&, int) { return {}; }
int64_t FfmpegPipeline::getFileDuration(const std::string&) { return -1; }
AudioFileInfo FfmpegPipeline::getFileInfo(const std::string&) { return {}; }
bool FfmpegPipeline::extractAudio(const std::string&, const std::string&, const std::string&, int, const ProgressCallback&) { return false; }
bool FfmpegPipeline::extractAudioSmart(const std::string&, const std::string&, const std::string&, int, int, const ProgressCallback&) { return false; }
bool FfmpegPipeline::canStreamCopy(const std::string&, const std::string&, int) { return false; }
bool FfmpegPipeline::hasEncoder(const std::string&) { return false; }

#endif

// =========================================================
// PART 2: Stateful Stream Reader (The Fix for "Broken" Streaming)
// =========================================================

#if FFMPEG_AVAILABLE

FfmpegStreamReader::FfmpegStreamReader() 
    : formatCtx(nullptr)
    , codecCtx(nullptr)
    , swrCtx(nullptr)
    , frame(nullptr)
    , packet(nullptr)
    , audioStreamIndex(-1)
    , targetRate(16000)
    , eofReached(false)
    , decoderFlushed(false)
    , resamplerFlushed(false)
    , leftoverReadPos(0)
    , durationMs(0)
    , samplesRead(0)
{
    frame = av_frame_alloc();
    packet = av_packet_alloc();
    
    // Pre-allocate buffers (KEY OPTIMIZATION)
    resampleBuffer.reserve(8192);  // Typical max frame size after resample
    leftoverBuffer.reserve(16384); // 2x for safety
}

FfmpegStreamReader::~FfmpegStreamReader() {
    close();
    if (frame) {
        AVFrame* f = static_cast<AVFrame*>(frame);
        av_frame_free(&f);
    }
    if (packet) {
        AVPacket* p = static_cast<AVPacket*>(packet);
        av_packet_free(&p);
    }
}

void FfmpegStreamReader::setError(const std::string& msg) {
    lastError = msg;
    LOG_E(TAG_FFMPEG, "Stream Error: %s", msg.c_str());
}

bool FfmpegStreamReader::isEof() const {
    return resamplerFlushed && !hasLeftovers();
}

bool FfmpegStreamReader::hasError() const { return !lastError.empty(); }
std::string FfmpegStreamReader::getError() const { return lastError; }

int64_t FfmpegStreamReader::getPositionMs() const {
    if (targetRate == 0) return 0;
    return (samplesRead * 1000) / targetRate;
}

int64_t FfmpegStreamReader::getDurationMs() const {
    return durationMs;
}

bool FfmpegStreamReader::open(const std::string& filePath, int targetSampleRate) {
    close(); // Reset everything
    targetRate = targetSampleRate;
    lastError.clear();
    
    AVFormatContext* fCtx = nullptr;
    AVCodecContext* cCtx = nullptr;
    SwrContext* sCtx = nullptr;
    
    if (!setupDecoder(filePath, targetSampleRate, &fCtx, &cCtx, &sCtx, &audioStreamIndex)) {
        setError("Failed to open stream: " + filePath);
        return false;
    }
    
    formatCtx = fCtx;
    codecCtx = cCtx;
    swrCtx = sCtx;
    durationMs = fCtx->duration / 1000;
    
    LOG_I(TAG_FFMPEG, "Stream opened: %s, target=%dHz, duration=%ldms", 
          filePath.c_str(), targetRate, static_cast<long>(durationMs));
    return true;
}

// Efficient leftover management using swap technique
size_t FfmpegStreamReader::drainLeftovers(int16_t* dest, size_t maxCount) {
    size_t available = leftoverBuffer.size() - leftoverReadPos;
    size_t toCopy = std::min(available, maxCount);
    
    if (toCopy > 0 && dest) {
        std::memcpy(dest, &leftoverBuffer[leftoverReadPos], toCopy * sizeof(int16_t));
    }
    leftoverReadPos += toCopy;
    
    // Compact leftover buffer when mostly consumed
    if (leftoverReadPos > leftoverBuffer.size() / 2 && leftoverReadPos > 4096) {
        // Move remaining to front
        size_t remaining = leftoverBuffer.size() - leftoverReadPos;
        if (remaining > 0) {
            std::memmove(leftoverBuffer.data(), &leftoverBuffer[leftoverReadPos], 
                        remaining * sizeof(int16_t));
        }
        leftoverBuffer.resize(remaining);
        leftoverReadPos = 0;
    }
    
    return toCopy;
}

void FfmpegStreamReader::addToLeftovers(const int16_t* data, size_t count) {
    // Compact first if needed
    if (leftoverReadPos > 0) {
        size_t remaining = leftoverBuffer.size() - leftoverReadPos;
        if (remaining > 0) {
            std::memmove(leftoverBuffer.data(), &leftoverBuffer[leftoverReadPos],
                        remaining * sizeof(int16_t));
        }
        leftoverBuffer.resize(remaining);
        leftoverReadPos = 0;
    }
    
    // Append new data
    size_t oldSize = leftoverBuffer.size();
    leftoverBuffer.resize(oldSize + count);
    std::memcpy(&leftoverBuffer[oldSize], data, count * sizeof(int16_t));
}

bool FfmpegStreamReader::hasLeftovers() const {
    return leftoverReadPos < leftoverBuffer.size();
}

// Helper to process decoded frame - OPTIMIZED with pre-allocated buffer
void FfmpegStreamReader::processDecodedFrame(void* vFrame, int16_t* buffer, int maxSamples, int& written) {
    AVFrame* frm = static_cast<AVFrame*>(vFrame);
    SwrContext* swr = static_cast<SwrContext*>(swrCtx);
    AVCodecContext* ctx = static_cast<AVCodecContext*>(codecCtx);

    // Calculate output samples
    int64_t delay = swr_get_delay(swr, ctx->sample_rate);
    int outSamples = static_cast<int>(av_rescale_rnd(
        delay + frm->nb_samples, targetRate, ctx->sample_rate, AV_ROUND_UP
    ));
    
    if (outSamples <= 0) return;
    
    // Resize resample buffer if needed (rare after warmup)
    if (static_cast<size_t>(outSamples) > resampleBuffer.size()) {
        resampleBuffer.resize(outSamples);
    }
    
    uint8_t* outBuf = reinterpret_cast<uint8_t*>(resampleBuffer.data());
    int converted = swr_convert(swr, &outBuf, outSamples,
                               (const uint8_t**)frm->data, frm->nb_samples);
    
    if (converted <= 0) return;
    
    // How much can we write to result?
    int spaceLeft = maxSamples - written;
    int toWrite = std::min(converted, spaceLeft);
    
    if (toWrite > 0) {
        std::memcpy(&buffer[written], resampleBuffer.data(), toWrite * sizeof(int16_t));
        written += toWrite;
    }
    
    // Store overflow in leftovers
    if (converted > toWrite) {
        addToLeftovers(&resampleBuffer[toWrite], converted - toWrite);
    }
    
    samplesRead += converted;
}

int FfmpegStreamReader::readChunkInto(int16_t* buffer, int maxSamples) {
    if (!formatCtx || !buffer || maxSamples <= 0) {
        return resamplerFlushed ? 0 : -1;
    }
    
    int written = 0;
    
    AVFormatContext* fmtCtx = static_cast<AVFormatContext*>(formatCtx);
    AVCodecContext* cCtx = static_cast<AVCodecContext*>(codecCtx);
    AVPacket* pkt = static_cast<AVPacket*>(packet);
    AVFrame* frm = static_cast<AVFrame*>(frame);
    SwrContext* swr = static_cast<SwrContext*>(swrCtx);

    // 1. Drain leftovers first
    if (hasLeftovers()) {
        written += static_cast<int>(drainLeftovers(buffer, maxSamples));
        if (written >= maxSamples) {
            return written;
        }
    }

    // 2. State machine for reading
    while (written < maxSamples) {
        
        // STATE A: READING FILE
        if (!eofReached) {
            int ret = av_read_frame(fmtCtx, pkt);
            if (ret < 0) {
                eofReached = true;
                avcodec_send_packet(cCtx, nullptr); // Enter drain mode
                continue;
            }

            if (pkt->stream_index == audioStreamIndex) {
                if (avcodec_send_packet(cCtx, pkt) >= 0) {
                    while (avcodec_receive_frame(cCtx, frm) >= 0) {
                        processDecodedFrame(frm, buffer, maxSamples, written);
                        if (written >= maxSamples) {
                            av_packet_unref(pkt);
                            return written;
                        }
                    }
                }
            }
            av_packet_unref(pkt);
        } 
        // STATE B: FLUSHING DECODER
        else if (!decoderFlushed) {
            int ret = avcodec_receive_frame(cCtx, frm);
            if (ret == AVERROR_EOF) {
                decoderFlushed = true;
            } else if (ret >= 0) {
                processDecodedFrame(frm, buffer, maxSamples, written);
                if (written >= maxSamples) return written;
            } else {
                decoderFlushed = true;
            }
        }
        // STATE C: FLUSHING RESAMPLER
        else if (!resamplerFlushed) {
            // FIX: Get delay directly in output rate for final flush
            int flushSamples = swr_get_delay(swr, targetRate);
            
            if (flushSamples > 0) {
                if (static_cast<size_t>(flushSamples) > resampleBuffer.size()) {
                    resampleBuffer.resize(flushSamples);
                }
                
                uint8_t* outBuf = reinterpret_cast<uint8_t*>(resampleBuffer.data());
                int converted = swr_convert(swr, &outBuf, flushSamples, nullptr, 0);
                
                if (converted > 0) {
                    int spaceLeft = maxSamples - written;
                    int toWrite = std::min(converted, spaceLeft);
                    
                    std::memcpy(&buffer[written], resampleBuffer.data(), 
                               toWrite * sizeof(int16_t));
                    written += toWrite;
                    
                    if (converted > toWrite) {
                        addToLeftovers(&resampleBuffer[toWrite], converted - toWrite);
                    }
                }
            }
            resamplerFlushed = true;
            break;
        } else {
            break; // Completely done
        }
    }

    return written;
}

std::vector<int16_t> FfmpegStreamReader::readChunk(int maxSamples) {
    if (maxSamples <= 0) return {};
    std::vector<int16_t> result(static_cast<size_t>(maxSamples));
    int actual = readChunkInto(result.data(), maxSamples);
    if (actual <= 0) {
        return {};
    }
    result.resize(static_cast<size_t>(actual));
    return result;
}

void FfmpegStreamReader::close() {
    if (swrCtx) { SwrContext* s = static_cast<SwrContext*>(swrCtx); swr_free(&s); swrCtx = nullptr; }
    if (codecCtx) { AVCodecContext* c = static_cast<AVCodecContext*>(codecCtx); avcodec_free_context(&c); codecCtx = nullptr; }
    if (formatCtx) { AVFormatContext* f = static_cast<AVFormatContext*>(formatCtx); avformat_close_input(&f); formatCtx = nullptr; }
    
    // Clear leftovers efficiently
    leftoverBuffer.clear();
    leftoverReadPos = 0;
    audioStreamIndex = -1;
    eofReached = false;
    decoderFlushed = false;
    resamplerFlushed = false;
    samplesRead = 0;
    durationMs = 0;
}

#else // !FFMPEG_AVAILABLE

// Stubs
FfmpegStreamReader::FfmpegStreamReader() {}
FfmpegStreamReader::~FfmpegStreamReader() {}
FfmpegStreamReader::FfmpegStreamReader(FfmpegStreamReader&&) noexcept = default;
FfmpegStreamReader& FfmpegStreamReader::operator=(FfmpegStreamReader&&) noexcept = default;
bool FfmpegStreamReader::open(const std::string&, int) { lastError = "FFmpeg not available"; return false; }
std::vector<int16_t> FfmpegStreamReader::readChunk(int) { return {}; }
int FfmpegStreamReader::readChunkInto(int16_t*, int) { return -1; }
void FfmpegStreamReader::close() {}
bool FfmpegStreamReader::isEof() const { return true; }
bool FfmpegStreamReader::hasError() const { return true; }
std::string FfmpegStreamReader::getError() const { return "FFmpeg not available"; }
int64_t FfmpegStreamReader::getPositionMs() const { return 0; }
int64_t FfmpegStreamReader::getDurationMs() const { return 0; }

#endif

} // namespace stt

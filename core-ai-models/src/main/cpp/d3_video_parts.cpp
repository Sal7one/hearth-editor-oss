// Derived from the pinned llama.cpp mtmd interfaces (MIT); retain upstream LICENSE.
// Source-only JNI experiment behind the disabled video gate; not validated for D3 video inference.
#include "d3_video_parts.h"
#include "d3_image_limits.h"
#include "mtmd-helper.h"
#include <cmath>
#include <iomanip>
#include <locale>
#include <memory>
#include <sstream>
#include <stdexcept>

namespace {
struct BitmapFree { void operator()(mtmd_bitmap *p) const { if (p) mtmd_bitmap_free(p); } };
struct ChunksFree { void operator()(mtmd_input_chunks *p) const { if (p) mtmd_input_chunks_free(p); } };
using Bitmap = std::unique_ptr<mtmd_bitmap, BitmapFree>;
using Chunks = std::unique_ptr<mtmd_input_chunks, ChunksFree>;

Bitmap decode_bounded_frame(mtmd_context *ctx, const raw_buffer &raw, uint32_t width, uint32_t height) {
    if (raw.empty() || raw.size() > 2u * 1024 * 1024) throw std::runtime_error("D3 frame byte limit exceeded");
    d3_validate_encoded_image(raw.data(), raw.size(), 1024, 200704, width, height);
    const auto image = mtmd_helper_bitmap_init_from_buf(ctx, raw.data(), raw.size(), false, mtmd_helper_init_opt_default());
    if (image.video_ctx) {
        if (image.bitmap) mtmd_bitmap_free(image.bitmap);
        mtmd_helper_video_free(image.video_ctx);
        throw std::runtime_error("Nested video is not supported");
    }
    Bitmap result(image.bitmap);
    if (!result || mtmd_bitmap_is_audio(result.get()) || mtmd_bitmap_get_nx(result.get()) != width ||
        mtmd_bitmap_get_ny(result.get()) != height) throw std::runtime_error("Unexpected decoded frame");
    mtmd_bitmap_set_mergeable(result.get(), true);
    return result;
}
}

server_tokens d3_video_temporal_parts(
    mtmd_context *context, const std::vector<raw_buffer> &frames, const std::vector<int64_t> &source_indices,
    double source_fps, uint32_t width, uint32_t height, const std::atomic<bool> &cancelled) {
    if (!context || !mtmd_support_vision(context) || frames.empty() || frames.size() > 32 || frames.size() % 2 ||
        frames.size() != source_indices.size() || !std::isfinite(source_fps) || source_fps < .1 || source_fps > 1000 ||
        width == 0 || height == 0 || width % 32 || height % 32 ||
        static_cast<uint64_t>(width) * height < 4096 || static_cast<uint64_t>(width) * height > 200704)
        throw std::runtime_error("Invalid D3 video frame set");
    size_t total_bytes = 0;
    for (size_t i = 0; i < frames.size(); ++i) {
        if (source_indices[i] < 0 || (i > 0 && source_indices[i] <= source_indices[i - 1] &&
            !(i + 1 == frames.size() && source_indices[i] == source_indices[i - 1] && frames[i] == frames[i - 1])))
            throw std::runtime_error("D3 video frame indices must increase");
        if (frames[i].size() > 16u * 1024 * 1024 - total_bytes) throw std::runtime_error("D3 video byte limit exceeded");
        total_bytes += frames[i].size();
    }
    server_tokens result;
    result.has_mtmd = true;
    for (size_t i = 0; i < frames.size(); i += 2) {
        if (cancelled.load()) throw std::runtime_error("D3 video preparation cancelled");
        auto first = decode_bounded_frame(context, frames[i], width, height);
        auto second = decode_bounded_frame(context, frames[i + 1], width, height);
        if (cancelled.load()) throw std::runtime_error("D3 video preparation cancelled");
        // Qwen3VLProcessor averages the two source-index/FPS timestamps and formats one decimal.
        const double seconds = (source_indices[i] / source_fps + source_indices[i + 1] / source_fps) / 2.0;
        if (!std::isfinite(seconds) || seconds > 300.0) throw std::runtime_error("D3 video timestamp out of range");
        std::ostringstream text;
        text.imbue(std::locale::classic());
        text << '<' << std::fixed << std::setprecision(1) << seconds << " seconds>";
        const auto stamp = text.str();
        const mtmd_input_text text_part{stamp.data(), stamp.size(), false, true};
        const mtmd_input_part a{&text_part, nullptr};
        const mtmd_input_part b{nullptr, first.get()};
        const mtmd_input_part c{nullptr, second.get()};
        const mtmd_input_part *parts[] = {&a, &b, &c};
        Chunks chunks(mtmd_input_chunks_init());
        if (!chunks || mtmd_tokenize_from_parts(context, chunks.get(), parts, 3, false) != 0)
            throw std::runtime_error("Could not tokenize D3 temporal frame pair");
        size_t media_chunks = 0;
        for (size_t j = 0; j < mtmd_input_chunks_size(chunks.get()); ++j) {
            const auto *chunk = mtmd_input_chunks_get(chunks.get(), j);
            if (!chunk) throw std::runtime_error("Invalid D3 temporal chunk");
            const auto type = mtmd_input_chunk_get_type(chunk);
            if (type == MTMD_INPUT_CHUNK_TYPE_IMAGE) ++media_chunks;
            else if (type != MTMD_INPUT_CHUNK_TYPE_TEXT) throw std::runtime_error("Unexpected D3 temporal media");
            if (mtmd_input_chunk_get_n_tokens(chunk) > 4096 - result.size()) throw std::runtime_error("D3 video exceeds context limit");
            result.push_back(chunk);
        }
        // A pair represented as separate images is not valid video semantics.
        if (media_chunks != 1) throw std::runtime_error("The projector did not merge the temporal pair");
    }
    return result;
}

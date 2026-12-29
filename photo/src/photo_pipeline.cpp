#include "hearth/photo_pipeline.h"
#include "hearth/foundation_cpp.h"
#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <new>

// This file defines no pixel arithmetic except the integer layout conversion at
// the end: every step calls the entry point that owns its pixels, so a program
// is byte-identical to those calls made one after another.
namespace {
constexpr uint32_t kMaxDimension = 16384;
constexpr uint64_t kMaxPixels = 12000000u;
constexpr uint32_t kNoStep = 0xFFFFFFFFu;
constexpr const char* kUnusedParameter = "Unused step parameters must be zero";

HearthStatus fail(HearthStatus status, HearthBytes* error, const char* message) {
    try { hearth::foundation::copy_bytes(error, message); }
    catch (...) { return HEARTH_OUT_OF_MEMORY; }
    return status;
}

HearthStatus fail_step(HearthBytes* error, uint32_t index, const char* message) {
    char text[192];
    std::snprintf(text, sizeof(text), "Step %u: %s", index + 1, message);
    return fail(HEARTH_INVALID_ARGUMENT, error, text);
}

bool valid_layout(const void* data, size_t byte_length, uint32_t width, uint32_t height,
                  size_t row_stride, size_t bytes_per_pixel) {
    if (!data || width == 0 || height == 0 || width > kMaxDimension ||
        height > kMaxDimension || static_cast<uint64_t>(width) * height > kMaxPixels)
        return false;
    const size_t row_bytes = static_cast<size_t>(width) * bytes_per_pixel;
    if (row_stride < row_bytes || row_stride > byte_length) return false;
    return (static_cast<size_t>(height) - 1) <= (byte_length - row_bytes) / row_stride;
}

bool valid(const HearthPhotoView& view) {
    return view.struct_size >= sizeof(HearthPhotoView) &&
        valid_layout(view.pixels, view.byte_length, view.width, view.height, view.row_stride, 4);
}

bool valid(const HearthPhotoMutableView& view) {
    return view.struct_size >= sizeof(HearthPhotoMutableView) &&
        valid_layout(view.pixels, view.byte_length, view.width, view.height, view.row_stride, 4);
}

bool overlaps(const void* first, size_t first_length, const void* second, size_t second_length) {
    const auto a = reinterpret_cast<uintptr_t>(first);
    const auto b = reinterpret_cast<uintptr_t>(second);
    return a < b + second_length && b < a + first_length;
}

// ---------------------------------------------------------------------------
// Planning: the size chain and every step's own limits, without pixels.

struct Size {
    uint32_t width;
    uint32_t height;
};

bool size_ok(uint64_t width, uint64_t height) {
    return width >= 1 && height >= 1 && width <= kMaxDimension && height <= kMaxDimension &&
        width * height <= kMaxPixels;
}

bool filter_amount_ok(int32_t kind, int32_t amount) {
    if (amount == 0) return false;
    switch (kind) {
        case HEARTH_PHOTO_FILTER_EXPOSURE: return amount >= -200 && amount <= 200;
        case HEARTH_PHOTO_FILTER_CONTRAST:
        case HEARTH_PHOTO_FILTER_HIGHLIGHTS:
        case HEARTH_PHOTO_FILTER_SHADOWS:
        case HEARTH_PHOTO_FILTER_SATURATION: return amount >= -100 && amount <= 100;
        case HEARTH_PHOTO_FILTER_HUE: return amount >= -180 && amount <= 180;
        default: return amount >= 1 && amount <= 100;
    }
}

bool rest_zero(const HearthPhotoStep& step, int from) {
    for (int i = from; i < 6; ++i)
        if (step.p[i] != 0) return false;
    return true;
}

// Returns a message when the step is refused, else the size after the step.
const char* plan_step(const HearthPhotoStep& step, const Size in, Size& out) {
    const int32_t* p = step.p;
    out = in;
    switch (step.kind) {
        case HEARTH_PHOTO_STEP_ORIENT:
            if (p[0] < 1 || p[0] > 8) return "Orientation must be 1 to 8";
            if (!rest_zero(step, 1)) return kUnusedParameter;
            if (p[0] >= 5) out = {in.height, in.width};
            return nullptr;
        case HEARTH_PHOTO_STEP_CROP:
            if (!rest_zero(step, 4)) return kUnusedParameter;
            if (p[0] < 0 || p[1] < 0 || p[2] < 1 || p[3] < 1 ||
                static_cast<int64_t>(p[0]) + p[2] > in.width ||
                static_cast<int64_t>(p[1]) + p[3] > in.height)
                return "Crop is outside the image";
            out = {static_cast<uint32_t>(p[2]), static_cast<uint32_t>(p[3])};
            return nullptr;
        case HEARTH_PHOTO_STEP_ROTATE:
            if (p[0] < 1 || p[0] > 3) return "Rotate must be 1 to 3 quarter turns";
            if (!rest_zero(step, 1)) return kUnusedParameter;
            if (p[0] != 2) out = {in.height, in.width};
            return nullptr;
        case HEARTH_PHOTO_STEP_FLIP:
            if (p[0] != HEARTH_PHOTO_STEP_FLIP_HORIZONTAL && p[0] != HEARTH_PHOTO_STEP_FLIP_VERTICAL)
                return "Flip must be horizontal (1) or vertical (2)";
            return rest_zero(step, 1) ? nullptr : kUnusedParameter;
        case HEARTH_PHOTO_STEP_GRAYSCALE:
            return rest_zero(step, 0) ? nullptr : kUnusedParameter;
        case HEARTH_PHOTO_STEP_RESIZE:
            if (p[0] < 1 || p[1] < 1 || p[0] > static_cast<int32_t>(kMaxDimension) ||
                p[1] > static_cast<int32_t>(kMaxDimension))
                return "Resize must be 1 to 16,384 pixels per side";
            if (p[2] != static_cast<int32_t>(HEARTH_PHOTO_RESIZE_ABI) ||
                p[3] != static_cast<int32_t>(HEARTH_PHOTO_RESIZE_BILINEAR) ||
                p[4] != static_cast<int32_t>(HEARTH_PHOTO_EDGE_CLAMP) ||
                p[5] != static_cast<int32_t>(HEARTH_PHOTO_ALPHA_PREMULTIPLIED))
                return "Unsupported resize policy";
            out = {static_cast<uint32_t>(p[0]), static_cast<uint32_t>(p[1])};
            return nullptr;
        case HEARTH_PHOTO_STEP_SCALE:
            if (p[0] < 10 || p[0] > 400) return "Scale must be 10 to 400 percent";
            if (!rest_zero(step, 1)) return kUnusedParameter;
            out = {static_cast<uint32_t>(std::max<uint64_t>(
                       1, (static_cast<uint64_t>(in.width) * p[0] + 50) / 100)),
                   static_cast<uint32_t>(std::max<uint64_t>(
                       1, (static_cast<uint64_t>(in.height) * p[0] + 50) / 100))};
            return nullptr;
        case HEARTH_PHOTO_STEP_STRAIGHTEN:
            if (!rest_zero(step, 3)) return kUnusedParameter;
            if (p[0] == 0 || p[0] < -4500 || p[0] > 4500)
                return "Straighten angle must be nonzero within 45 degrees";
            if (p[1] < 1 || p[2] < 1 || static_cast<uint32_t>(p[1]) > in.width ||
                static_cast<uint32_t>(p[2]) > in.height)
                return "Straighten size must be 1 to the current size on each axis";
            out = {static_cast<uint32_t>(p[1]), static_cast<uint32_t>(p[2])};
            return nullptr;
        case HEARTH_PHOTO_STEP_FILTER:
            if (!rest_zero(step, 2)) return kUnusedParameter;
            if (p[0] < static_cast<int32_t>(HEARTH_PHOTO_FILTER_EXPOSURE) ||
                p[0] > static_cast<int32_t>(HEARTH_PHOTO_FILTER_SHARPEN))
                return "Unknown photo filter kind";
            return filter_amount_ok(p[0], p[1]) ? nullptr : "Filter amount is out of range";
        default:
            return "Unknown photo step kind";
    }
}

// Returns a message when a step (index in `bad`, or kNoStep) is refused.
const char* plan_program(const Size in, const HearthPhotoStep* steps, uint32_t count, Size& out,
                         uint32_t& bad) {
    out = in;
    bad = kNoStep;
    if (!size_ok(in.width, in.height))
        return "Image is outside 12,000,000 pixels or 16,384 pixels per side";
    for (uint32_t i = 0; i < count; ++i) {
        Size next{};
        if (const char* problem = plan_step(steps[i], out, next)) {
            bad = i;
            return problem;
        }
        if (!size_ok(next.width, next.height)) {
            bad = i;
            return "Result is outside 12,000,000 pixels or 16,384 pixels per side";
        }
        out = next;
    }
    return nullptr;
}

HearthStatus refuse(HearthBytes* error, const char* problem, uint32_t bad) {
    return bad == kNoStep ? fail(HEARTH_INVALID_ARGUMENT, error, problem)
                          : fail_step(error, bad, problem);
}

// ---------------------------------------------------------------------------
// Execution

struct Progress {
    HearthProgressCallback callback;
    void* context;
    bool report(double fraction) const { return !callback || callback(context, fraction) != 0; }
};

struct Segment {
    const Progress* progress;
    double low;
    double high;
};

int segment_progress(void* context, double fraction) {
    const auto* segment = static_cast<const Segment*>(context);
    return segment->progress->report(segment->low + (segment->high - segment->low) * fraction)
        ? 1 : 0;
}

// The current image: either the caller's borrowed pixels or an owned tight buffer.
class Working {
public:
    Working() = default;
    Working(const Working&) = delete;
    Working& operator=(const Working&) = delete;
    ~Working() { hearth_bytes_release(&bytes_); }

    void borrow(const HearthPhotoView& view) {
        borrowed_ = view;
        borrowing_ = true;
        width_ = view.width;
        height_ = view.height;
    }

    void blank(uint32_t width, uint32_t height) {
        hearth_bytes_release(&bytes_);
        hearth::foundation::allocate_bytes(&bytes_, static_cast<size_t>(width) * height * 4);
        std::memset(bytes_.data, 0, bytes_.length);
        borrowing_ = false;
        width_ = width;
        height_ = height;
    }

    uint32_t width() const { return width_; }
    uint32_t height() const { return height_; }

    HearthPhotoView view() const {
        if (borrowing_) return borrowed_;
        return HearthPhotoView{sizeof(HearthPhotoView), bytes_.data, bytes_.length, width_,
                               height_, static_cast<size_t>(width_) * 4};
    }

    // Requires owns().
    HearthPhotoMutableView mutable_view() {
        return HearthPhotoMutableView{sizeof(HearthPhotoMutableView), bytes_.data, bytes_.length,
                                      width_, height_, static_cast<size_t>(width_) * 4};
    }

    // Takes over the pixels of an entry point's result, dropping the current image.
    void adopt(HearthPhotoResult& result) {
        hearth_bytes_release(&bytes_);
        bytes_ = result.pixels;
        result.pixels = HearthBytes{};
        width_ = result.width;
        height_ = result.height;
        borrowing_ = false;
    }

    // Makes the image owned (a tight copy of the borrowed pixels); throws bad_alloc.
    void own() {
        if (!borrowing_) return;
        HearthBytes copy{};
        hearth::foundation::allocate_bytes(&copy, static_cast<size_t>(width_) * height_ * 4);
        const size_t row_bytes = static_cast<size_t>(width_) * 4;
        for (uint32_t y = 0; y < height_; ++y)
            std::memcpy(copy.data + y * row_bytes, borrowed_.pixels + y * borrowed_.row_stride,
                        row_bytes);
        hearth_bytes_release(&bytes_);
        bytes_ = copy;
        borrowing_ = false;
    }

    // Hands the owned pixels to the caller; leaves this image empty.
    HearthBytes release_bytes() {
        HearthBytes out = bytes_;
        bytes_ = HearthBytes{};
        return out;
    }

private:
    HearthPhotoView borrowed_{};
    bool borrowing_ = false;
    HearthBytes bytes_{};
    uint32_t width_ = 0;
    uint32_t height_ = 0;
};

struct OwnedBytes {
    HearthBytes bytes{};
    OwnedBytes() = default;
    OwnedBytes(const OwnedBytes&) = delete;
    OwnedBytes& operator=(const OwnedBytes&) = delete;
    ~OwnedBytes() { hearth_bytes_release(&bytes); }
};

HearthStatus apply_operation(Working& image, HearthPhotoOperationKind kind, uint32_t x,
                             uint32_t y, uint32_t width, uint32_t height, HearthBytes* error) {
    const HearthPhotoView view = image.view();
    const HearthPhotoOperation operation{sizeof(HearthPhotoOperation), kind, x, y, width, height};
    HearthPhotoResult result{};
    const HearthStatus status = hearth_photo_apply(&view, &operation, &result, error);
    if (status != HEARTH_OK) return status;
    image.adopt(result);
    return HEARTH_OK;
}

HearthStatus apply_simple(Working& image, HearthPhotoOperationKind kind, HearthBytes* error) {
    return apply_operation(image, kind, 0, 0, 0, 0, error);
}

HearthStatus orient(Working& image, int32_t orientation, HearthBytes* error) {
    HearthStatus status = HEARTH_OK;
    switch (orientation) {
        case 2: return apply_simple(image, HEARTH_PHOTO_FLIP_HORIZONTAL, error);
        case 3: return apply_simple(image, HEARTH_PHOTO_ROTATE_180, error);
        case 4: return apply_simple(image, HEARTH_PHOTO_FLIP_VERTICAL, error);
        case 5:
            status = apply_simple(image, HEARTH_PHOTO_ROTATE_90, error);
            return status != HEARTH_OK ? status
                                       : apply_simple(image, HEARTH_PHOTO_FLIP_HORIZONTAL, error);
        case 6: return apply_simple(image, HEARTH_PHOTO_ROTATE_90, error);
        case 7:
            status = apply_simple(image, HEARTH_PHOTO_ROTATE_270, error);
            return status != HEARTH_OK ? status
                                       : apply_simple(image, HEARTH_PHOTO_FLIP_HORIZONTAL, error);
        case 8: return apply_simple(image, HEARTH_PHOTO_ROTATE_270, error);
        default: return HEARTH_OK;
    }
}

HearthStatus resize_to(Working& image, uint32_t width, uint32_t height, const Progress& progress,
                       double low, double high, HearthBytes* error) {
    const HearthPhotoView view = image.view();
    const HearthPhotoResizeRequest request{
        sizeof(HearthPhotoResizeRequest), HEARTH_PHOTO_RESIZE_ABI, &view,
        HEARTH_PHOTO_RGBA8888_SRGB_STRAIGHT, width, height, HEARTH_PHOTO_RESIZE_BILINEAR,
        HEARTH_PHOTO_EDGE_CLAMP, HEARTH_PHOTO_ALPHA_PREMULTIPLIED};
    Segment segment{&progress, low, high};
    HearthPhotoResult result{};
    const HearthStatus status = hearth_photo_resize(
        &request, progress.callback ? segment_progress : nullptr, &segment, &result, error);
    if (status != HEARTH_OK) return status;
    image.adopt(result);
    return HEARTH_OK;
}

HearthStatus run_step(Working& image, const HearthPhotoStep& step, const Progress& progress,
                      double low, double high, HearthBytes* error) {
    const int32_t* p = step.p;
    switch (step.kind) {
        case HEARTH_PHOTO_STEP_ORIENT: return orient(image, p[0], error);
        case HEARTH_PHOTO_STEP_CROP:
            return apply_operation(image, HEARTH_PHOTO_CROP, static_cast<uint32_t>(p[0]),
                                   static_cast<uint32_t>(p[1]), static_cast<uint32_t>(p[2]),
                                   static_cast<uint32_t>(p[3]), error);
        case HEARTH_PHOTO_STEP_ROTATE:
            return apply_simple(image, p[0] == 1 ? HEARTH_PHOTO_ROTATE_90
                                    : p[0] == 2 ? HEARTH_PHOTO_ROTATE_180
                                                : HEARTH_PHOTO_ROTATE_270, error);
        case HEARTH_PHOTO_STEP_FLIP:
            return apply_simple(image, p[0] == HEARTH_PHOTO_STEP_FLIP_HORIZONTAL
                                    ? HEARTH_PHOTO_FLIP_HORIZONTAL : HEARTH_PHOTO_FLIP_VERTICAL,
                                error);
        case HEARTH_PHOTO_STEP_GRAYSCALE: return apply_simple(image, HEARTH_PHOTO_GRAYSCALE, error);
        case HEARTH_PHOTO_STEP_RESIZE:
            return resize_to(image, static_cast<uint32_t>(p[0]), static_cast<uint32_t>(p[1]),
                             progress, low, high, error);
        case HEARTH_PHOTO_STEP_SCALE: {
            if (p[0] == 100) return HEARTH_OK;
            const auto scaled = [&](uint32_t side) {
                return static_cast<uint32_t>(
                    std::max<uint64_t>(1, (static_cast<uint64_t>(side) * p[0] + 50) / 100));
            };
            return resize_to(image, scaled(image.width()), scaled(image.height()), progress, low,
                             high, error);
        }
        case HEARTH_PHOTO_STEP_STRAIGHTEN: {
            const HearthPhotoView view = image.view();
            const HearthPhotoStraightenRequest request{
                sizeof(HearthPhotoStraightenRequest), HEARTH_PHOTO_STRAIGHTEN_ABI, &view,
                HEARTH_PHOTO_RGBA8888_SRGB_STRAIGHT, p[0], static_cast<uint32_t>(p[1]),
                static_cast<uint32_t>(p[2])};
            HearthPhotoResult result{};
            const HearthStatus status = hearth_photo_straighten(&request, &result, error);
            if (status != HEARTH_OK) return status;
            image.adopt(result);
            return HEARTH_OK;
        }
        case HEARTH_PHOTO_STEP_FILTER: {
            image.own();
            const HearthPhotoMutableView view = image.mutable_view();
            const HearthPhotoFilterRequest request{sizeof(HearthPhotoFilterRequest),
                HEARTH_PHOTO_FILTER_ABI, static_cast<uint32_t>(p[0]), p[1]};
            return hearth_photo_filter(&view, &request, error);
        }
        default: return fail(HEARTH_INVALID_ARGUMENT, error, "Unknown photo step kind");
    }
}

HearthStatus run_steps(Working& image, const HearthPhotoStep* steps, uint32_t count,
                       const Progress& progress, double low, double high, HearthBytes* error) {
    for (uint32_t i = 0; i < count; ++i) {
        const double begin = low + (high - low) * i / count;
        const double end = low + (high - low) * (i + 1) / count;
        if (!progress.report(begin)) return fail(HEARTH_CANCELLED, error, "Photo edit cancelled");
        const HearthStatus status = run_step(image, steps[i], progress, begin, end, error);
        if (status != HEARTH_OK) return status;
    }
    if (!progress.report(high)) return fail(HEARTH_CANCELLED, error, "Photo edit cancelled");
    return HEARTH_OK;
}

bool steps_argument_ok(const HearthPhotoStep* steps, uint32_t count) {
    return count <= HEARTH_PHOTO_STEP_LIMIT && (count == 0 || steps != nullptr);
}

HearthStatus catch_all(HearthBytes* error) {
    try {
        throw;
    } catch (const std::bad_alloc&) {
        return fail(HEARTH_OUT_OF_MEMORY, error, "Photo pipeline allocation failed");
    } catch (const std::exception& exception) {
        return fail(HEARTH_INTERNAL_ERROR, error, exception.what());
    } catch (...) {
        return fail(HEARTH_INTERNAL_ERROR, error, "Unknown photo pipeline error");
    }
}
}  // namespace

extern "C" HearthStatus hearth_photo_plan(const HearthPhotoPlanRequest* request,
        HearthPhotoSize* size, HearthBytes* error) {
    if (size) *size = HearthPhotoSize{};
    hearth::foundation::clear_bytes(error);
    if (!error) return HEARTH_INVALID_ARGUMENT;
    if (!request || !size)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Missing photo plan input or output");
    if (request->struct_size < sizeof(HearthPhotoPlanRequest) ||
        request->abi_version != HEARTH_PHOTO_PIPELINE_ABI)
        return fail(HEARTH_ABI_MISMATCH, error, "Invalid photo plan ABI");
    if (!steps_argument_ok(request->steps, request->step_count))
        return fail(HEARTH_INVALID_ARGUMENT, error, "Invalid photo step list");
    Size out{};
    uint32_t bad = kNoStep;
    if (const char* problem = plan_program(Size{request->width, request->height}, request->steps,
                                           request->step_count, out, bad))
        return refuse(error, problem, bad);
    *size = HearthPhotoSize{sizeof(HearthPhotoSize), out.width, out.height};
    return HEARTH_OK;
}

extern "C" HearthStatus hearth_photo_run(const HearthPhotoRunRequest* request,
        HearthProgressCallback progress, void* progress_context, HearthPhotoResult* result,
        HearthBytes* error) {
    if (result) *result = HearthPhotoResult{};
    hearth::foundation::clear_bytes(error);
    if (!error) return HEARTH_INVALID_ARGUMENT;
    if (!request || !result)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Missing photo run input or output");
    if (request->struct_size < sizeof(HearthPhotoRunRequest) ||
        request->abi_version != HEARTH_PHOTO_PIPELINE_ABI)
        return fail(HEARTH_ABI_MISMATCH, error, "Invalid photo run ABI");
    const HearthPhotoView* source = request->source;
    if (!source || !valid(*source) ||
        request->pixel_format != HEARTH_PHOTO_RGBA8888_SRGB_STRAIGHT)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Unsupported photo run image or format");
    if (!steps_argument_ok(request->steps, request->step_count))
        return fail(HEARTH_INVALID_ARGUMENT, error, "Invalid photo step list");
    Size final_size{};
    uint32_t bad = kNoStep;
    if (const char* problem = plan_program(Size{source->width, source->height}, request->steps,
                                           request->step_count, final_size, bad))
        return refuse(error, problem, bad);

    const Progress report{progress, progress_context};
    try {
        if (!report.report(0.0)) return fail(HEARTH_CANCELLED, error, "Photo edit cancelled");
        Working image;
        image.borrow(*source);
        const HearthStatus status =
            run_steps(image, request->steps, request->step_count, report, 0.0, 1.0, error);
        if (status != HEARTH_OK) return status;
        image.own();
        const uint32_t width = image.width(), height = image.height();
        *result = HearthPhotoResult{sizeof(HearthPhotoResult), width, height,
                                    static_cast<size_t>(width) * 4, image.release_bytes()};
        return HEARTH_OK;
    } catch (...) {
        return catch_all(error);
    }
}

extern "C" HearthStatus hearth_photo_render_layer(const HearthPhotoMutableView* destination,
        const HearthPhotoLayerRequest* request, HearthProgressCallback progress,
        void* progress_context, HearthBytes* error) {
    hearth::foundation::clear_bytes(error);
    if (!error) return HEARTH_INVALID_ARGUMENT;
    if (!destination || !request)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Missing photo layer input");
    if (request->struct_size < sizeof(HearthPhotoLayerRequest) ||
        request->abi_version != HEARTH_PHOTO_PIPELINE_ABI)
        return fail(HEARTH_ABI_MISMATCH, error, "Invalid photo layer ABI");
    if (!valid(*destination))
        return fail(HEARTH_INVALID_ARGUMENT, error, "Invalid destination image for photo layer");

    const HearthPhotoView* source = request->source;
    Size content{};
    if (source) {
        if (!valid(*source))
            return fail(HEARTH_INVALID_ARGUMENT, error, "Invalid layer image");
        if (request->canvas_width != 0 || request->canvas_height != 0)
            return fail(HEARTH_INVALID_ARGUMENT, error,
                        "A layer with pixels has no canvas size");
        content = {source->width, source->height};
    } else {
        if (!size_ok(request->canvas_width, request->canvas_height))
            return fail(HEARTH_INVALID_ARGUMENT, error,
                        "Canvas is outside 12,000,000 pixels or 16,384 pixels per side");
        content = {request->canvas_width, request->canvas_height};
    }
    if (!steps_argument_ok(request->steps, request->step_count))
        return fail(HEARTH_INVALID_ARGUMENT, error, "Invalid photo step list");
    const auto strokes_ok = [](const HearthPhotoStrokeRequest* strokes, uint32_t count) {
        return count <= HEARTH_PHOTO_LAYER_STROKE_LIMIT && (count == 0 || strokes != nullptr);
    };
    if (!strokes_ok(request->paint_strokes, request->paint_stroke_count) ||
        !strokes_ok(request->mask_strokes, request->mask_stroke_count))
        return fail(HEARTH_INVALID_ARGUMENT, error, "Invalid photo layer stroke list");
    if (request->blend_mode < HEARTH_PHOTO_BLEND_NORMAL ||
        request->blend_mode > HEARTH_PHOTO_BLEND_LIGHTEN || request->opacity_percent > 100)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Unsupported blend mode or opacity");
    Size final_size{};
    uint32_t bad = kNoStep;
    if (const char* problem = plan_program(content, request->steps, request->step_count,
                                           final_size, bad))
        return refuse(error, problem, bad);

    const Progress report{progress, progress_context};
    const char* const cancelled = "Photo layer cancelled";
    try {
        if (!report.report(0.0)) return fail(HEARTH_CANCELLED, error, cancelled);
        Working layer;
        if (source) layer.borrow(*source);
        else layer.blank(content.width, content.height);
        if (request->paint_stroke_count > 0) {
            layer.own();
            const HearthPhotoMutableView paint = layer.mutable_view();
            for (uint32_t i = 0; i < request->paint_stroke_count; ++i) {
                if (!report.report(0.1 * i / request->paint_stroke_count))
                    return fail(HEARTH_CANCELLED, error, cancelled);
                const HearthStatus status =
                    hearth_photo_stroke_rgba(&paint, &request->paint_strokes[i], error);
                if (status != HEARTH_OK) return status;
            }
        }
        HearthStatus status = run_steps(layer, request->steps, request->step_count, report, 0.1,
                                        0.8, error);
        if (status != HEARTH_OK) return status;

        OwnedBytes mask;
        HearthPhotoMaskMutableView mask_target{};
        if (request->mask_stroke_count > 0) {
            hearth::foundation::allocate_bytes(&mask.bytes,
                static_cast<size_t>(layer.width()) * layer.height());
            std::memset(mask.bytes.data, 255, mask.bytes.length);
            mask_target = HearthPhotoMaskMutableView{sizeof(HearthPhotoMaskMutableView),
                mask.bytes.data, mask.bytes.length, layer.width(), layer.height(), layer.width()};
            for (uint32_t i = 0; i < request->mask_stroke_count; ++i) {
                if (!report.report(0.8 + 0.2 * i / request->mask_stroke_count))
                    return fail(HEARTH_CANCELLED, error, cancelled);
                status = hearth_photo_stroke_mask(&mask_target, &request->mask_strokes[i], error);
                if (status != HEARTH_OK) return status;
            }
        }
        if (!report.report(1.0)) return fail(HEARTH_CANCELLED, error, cancelled);

        const HearthPhotoView layer_view = layer.view();
        const HearthPhotoMaskView mask_view{sizeof(HearthPhotoMaskView), mask.bytes.data,
            mask.bytes.length, layer.width(), layer.height(), layer.width()};
        const HearthPhotoBlendRequest blend{sizeof(HearthPhotoBlendRequest),
            HEARTH_PHOTO_BLEND_ABI, &layer_view, request->mask_stroke_count > 0 ? &mask_view : nullptr,
            request->blend_mode, request->opacity_percent, request->x, request->y};
        return hearth_photo_blend(destination, &blend, error);
    } catch (...) {
        return catch_all(error);
    }
}

namespace {
// One instantiation per (source layout, target layout, flatten) so the hot loop has no branches
// on the layout.
template <bool kArgbSource, bool kArgbTarget, bool kFlatten>
void convert_pixels(const uint8_t* source, uint8_t* target, size_t pixels) {
    for (size_t i = 0; i < pixels; ++i, source += 4, target += 4) {
        uint32_t r, g, b, a;
        if (kArgbSource) {
            uint32_t packed;
            std::memcpy(&packed, source, 4);
            a = packed >> 24;
            r = (packed >> 16) & 0xffu;
            g = (packed >> 8) & 0xffu;
            b = packed & 0xffu;
        } else {
            r = source[0];
            g = source[1];
            b = source[2];
            a = source[3];
        }
        if (kFlatten && a != 255) {
            const uint32_t rest = 255 - a;
            r = (r * a + 255 * rest + 127) / 255;
            g = (g * a + 255 * rest + 127) / 255;
            b = (b * a + 255 * rest + 127) / 255;
            a = 255;
        }
        if (kArgbTarget) {
            const uint32_t packed = (a << 24) | (r << 16) | (g << 8) | b;
            std::memcpy(target, &packed, 4);
        } else {
            target[0] = static_cast<uint8_t>(r);
            target[1] = static_cast<uint8_t>(g);
            target[2] = static_cast<uint8_t>(b);
            target[3] = static_cast<uint8_t>(a);
        }
    }
}

using Converter = void (*)(const uint8_t*, uint8_t*, size_t);

Converter converter(bool argb_source, bool argb_target, bool flatten) {
    static const Converter table[8] = {
        convert_pixels<false, false, false>, convert_pixels<false, false, true>,
        convert_pixels<false, true, false>,  convert_pixels<false, true, true>,
        convert_pixels<true, false, false>,  convert_pixels<true, false, true>,
        convert_pixels<true, true, false>,   convert_pixels<true, true, true>};
    return table[(argb_source ? 4 : 0) | (argb_target ? 2 : 0) | (flatten ? 1 : 0)];
}
}  // namespace

extern "C" HearthStatus hearth_photo_convert(const HearthPhotoConvertRequest* request,
        HearthBytes* error) {
    hearth::foundation::clear_bytes(error);
    if (!error) return HEARTH_INVALID_ARGUMENT;
    if (!request) return fail(HEARTH_INVALID_ARGUMENT, error, "Missing photo convert input");
    if (request->struct_size < sizeof(HearthPhotoConvertRequest) ||
        request->abi_version != HEARTH_PHOTO_PIPELINE_ABI)
        return fail(HEARTH_ABI_MISMATCH, error, "Invalid photo convert ABI");
    if (!size_ok(request->width, request->height))
        return fail(HEARTH_INVALID_ARGUMENT, error,
                    "Convert size is outside 12,000,000 pixels or 16,384 pixels per side");
    const bool argb_source = request->source_format == HEARTH_PHOTO_PIXEL_ARGB32;
    const bool argb_target = request->target_format == HEARTH_PHOTO_PIXEL_ARGB32;
    if ((!argb_source && request->source_format != HEARTH_PHOTO_PIXEL_RGBA8888) ||
        (!argb_target && request->target_format != HEARTH_PHOTO_PIXEL_RGBA8888) ||
        (request->flags & ~HEARTH_PHOTO_CONVERT_FLATTEN_WHITE) != 0)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Unsupported pixel layout or convert flags");
    const size_t bytes = static_cast<size_t>(request->width) * request->height * 4;
    if (!request->source || !request->target || request->source_bytes < bytes ||
        request->target_bytes < bytes)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Convert buffers are missing or too small");
    if (overlaps(request->source, bytes, request->target, bytes))
        return fail(HEARTH_INVALID_ARGUMENT, error, "Convert source and target overlap");
    converter(argb_source, argb_target, (request->flags & HEARTH_PHOTO_CONVERT_FLATTEN_WHITE) != 0)(
        static_cast<const uint8_t*>(request->source), static_cast<uint8_t*>(request->target),
        static_cast<size_t>(request->width) * request->height);
    return HEARTH_OK;
}

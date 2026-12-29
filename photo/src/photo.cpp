#include "hearth/photo.h"
#include "hearth/foundation_cpp.h"
#include <algorithm>
#include <cmath>
#include <cstring>
#include <limits>
#include <new>
#include <stdexcept>
#include <string>

namespace {
constexpr uint32_t kMaxDimension = 16384;
constexpr size_t kMaxPixels = 64u * 1024u * 1024u;
constexpr size_t kResizeMaxPixels = 12000000u;
constexpr size_t kResizeMaxBytes = 128u * 1024u * 1024u;

HearthStatus fail(HearthStatus status, HearthBytes* error, const char* message) {
    try { hearth::foundation::copy_bytes(error, message); }
    catch (...) { return HEARTH_OUT_OF_MEMORY; }
    return status;
}

bool valid(const HearthPhotoView& source) {
    if (source.struct_size < sizeof(HearthPhotoView) || !source.pixels ||
        source.width == 0 || source.height == 0 ||
        source.width > kMaxDimension || source.height > kMaxDimension ||
        static_cast<size_t>(source.width) * source.height > kMaxPixels) return false;
    const size_t row_bytes = static_cast<size_t>(source.width) * 4;
    if (source.row_stride < row_bytes || source.row_stride > source.byte_length) return false;
    return (static_cast<size_t>(source.height) - 1) <=
        (source.byte_length - row_bytes) / source.row_stride;
}

void source_xy(HearthPhotoOperationKind kind, uint32_t width, uint32_t height,
               uint32_t x, uint32_t y, uint32_t& sx, uint32_t& sy) {
    switch (kind) {
        case HEARTH_PHOTO_ROTATE_90: sx = y; sy = height - 1 - x; break;
        case HEARTH_PHOTO_ROTATE_180: sx = width - 1 - x; sy = height - 1 - y; break;
        case HEARTH_PHOTO_ROTATE_270: sx = width - 1 - y; sy = x; break;
        case HEARTH_PHOTO_FLIP_HORIZONTAL: sx = width - 1 - x; sy = y; break;
        case HEARTH_PHOTO_FLIP_VERTICAL: sx = x; sy = height - 1 - y; break;
        default: sx = x; sy = y; break;
    }
}

struct SampleAxis {
    uint32_t first;
    uint32_t second;
    uint32_t fraction;
};

SampleAxis sample_axis(uint32_t position, uint32_t source_size, uint32_t target_size) {
    // 16.16 inverse sample-center mapping. Clamp before reading a border.
    const int64_t coordinate = static_cast<int64_t>(
        ((2ull * position + 1) * source_size * 32768ull) / target_size) - 32768;
    if (coordinate <= 0) return {0, 0, 0};
    const uint64_t last = static_cast<uint64_t>(source_size - 1) << 16;
    if (static_cast<uint64_t>(coordinate) >= last)
        return {source_size - 1, source_size - 1, 0};
    const auto first = static_cast<uint32_t>(coordinate >> 16);
    return {first, first + 1, static_cast<uint32_t>(coordinate & 65535)};
}

void interpolate(const HearthPhotoView& source, const SampleAxis& x,
                 const SampleAxis& y, uint8_t* target) {
    const uint64_t wx[2] = {65536u - x.fraction, x.fraction};
    const uint64_t wy[2] = {65536u - y.fraction, y.fraction};
    const uint32_t sx[2] = {x.first, x.second};
    const uint32_t sy[2] = {y.first, y.second};
    uint64_t alpha_sum = 0;
    uint64_t channel_sum[3] = {};
    for (uint32_t row = 0; row < 2; ++row) {
        for (uint32_t column = 0; column < 2; ++column) {
            const uint8_t* pixel = source.pixels +
                static_cast<size_t>(sy[row]) * source.row_stride +
                static_cast<size_t>(sx[column]) * 4;
            const uint64_t weighted_alpha = wx[column] * wy[row] * pixel[3];
            alpha_sum += weighted_alpha;
            for (uint32_t channel = 0; channel < 3; ++channel)
                channel_sum[channel] += weighted_alpha * pixel[channel];
        }
    }
    target[3] = static_cast<uint8_t>((alpha_sum + (1ull << 31)) >> 32);
    for (uint32_t channel = 0; channel < 3; ++channel) {
        target[channel] = target[3] == 0 ? 0 :
            static_cast<uint8_t>((channel_sum[channel] + alpha_sum / 2) / alpha_sum);
    }
}
}

extern "C" HearthStatus hearth_photo_apply(const HearthPhotoView* source,
        const HearthPhotoOperation* operation, HearthPhotoResult* result,
        HearthBytes* error) {
    if (result) *result = HearthPhotoResult{};
    hearth::foundation::clear_bytes(error);
    if (!source || !operation || !result || !error || !valid(*source) ||
        operation->struct_size < sizeof(HearthPhotoOperation))
        return fail(HEARTH_INVALID_ARGUMENT, error, "Invalid RGBA image, operation or output");

    uint32_t width = source->width, height = source->height;
    switch (operation->kind) {
        case HEARTH_PHOTO_CROP:
            if (!operation->width || !operation->height ||
                operation->x >= width || operation->y >= height ||
                operation->width > width - operation->x ||
                operation->height > height - operation->y)
                return fail(HEARTH_INVALID_ARGUMENT, error, "Crop is outside the source image");
            width = operation->width; height = operation->height; break;
        case HEARTH_PHOTO_ROTATE_90:
        case HEARTH_PHOTO_ROTATE_270: width = source->height; height = source->width; break;
        case HEARTH_PHOTO_ROTATE_180:
        case HEARTH_PHOTO_FLIP_HORIZONTAL:
        case HEARTH_PHOTO_FLIP_VERTICAL:
        case HEARTH_PHOTO_GRAYSCALE: break;
        default: return fail(HEARTH_UNAVAILABLE, error, "Photo operation is not implemented");
    }
    try {
        HearthBytes output{};
        hearth::foundation::allocate_bytes(&output, static_cast<size_t>(width) * height * 4);
        for (uint32_t y = 0; y < height; ++y) {
            for (uint32_t x = 0; x < width; ++x) {
                uint32_t sx = x, sy = y;
                if (operation->kind == HEARTH_PHOTO_CROP) {
                    sx += operation->x; sy += operation->y;
                } else {
                    source_xy(operation->kind, source->width, source->height,
                              x, y, sx, sy);
                }
                const auto* pixel = source->pixels + static_cast<size_t>(sy) * source->row_stride +
                                    static_cast<size_t>(sx) * 4;
                auto* target = output.data + (static_cast<size_t>(y) * width + x) * 4;
                std::memcpy(target, pixel, 4);
                if (operation->kind == HEARTH_PHOTO_GRAYSCALE) {
                    const auto gray = static_cast<uint8_t>((77u * target[0] +
                        150u * target[1] + 29u * target[2] + 128u) >> 8);
                    target[0] = target[1] = target[2] = gray;
                }
            }
        }
        *result = HearthPhotoResult{sizeof(HearthPhotoResult), width, height,
                                    static_cast<size_t>(width) * 4, output};
        return HEARTH_OK;
    } catch (const std::bad_alloc&) {
        return fail(HEARTH_OUT_OF_MEMORY, error, "Photo allocation failed");
    } catch (const std::exception& exception) {
        return fail(HEARTH_INTERNAL_ERROR, error, exception.what());
    } catch (...) {
        return fail(HEARTH_INTERNAL_ERROR, error, "Unknown photo processing error");
    }
}

extern "C" HearthStatus hearth_photo_resize(const HearthPhotoResizeRequest* request,
        HearthProgressCallback progress, void* progress_context,
        HearthPhotoResult* result, HearthBytes* error) {
    if (result) *result = HearthPhotoResult{};
    hearth::foundation::clear_bytes(error);
    if (!request || !result || !error)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Missing photo resize input or output");
    if (request->struct_size < sizeof(HearthPhotoResizeRequest) ||
        request->abi_version != HEARTH_PHOTO_RESIZE_ABI)
        return fail(HEARTH_ABI_MISMATCH, error, "Invalid photo resize ABI");
    const HearthPhotoView* source = request->source;
    if (!source || !valid(*source) ||
        request->pixel_format != HEARTH_PHOTO_RGBA8888_SRGB_STRAIGHT ||
        request->filter != HEARTH_PHOTO_RESIZE_BILINEAR ||
        request->edge != HEARTH_PHOTO_EDGE_CLAMP ||
        request->alpha != HEARTH_PHOTO_ALPHA_PREMULTIPLIED ||
        request->target_width == 0 || request->target_height == 0 ||
        request->target_width > kMaxDimension || request->target_height > kMaxDimension)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Unsupported resize input or policy");
    const uint64_t source_area = static_cast<uint64_t>(source->width) * source->height;
    const uint64_t target_area = static_cast<uint64_t>(request->target_width) *
                                 request->target_height;
    const uint64_t output_bytes = target_area * 4;
    if (source_area > kResizeMaxPixels || target_area > kResizeMaxPixels ||
        source->byte_length > kResizeMaxBytes ||
        output_bytes > kResizeMaxBytes - source->byte_length)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Resize exceeds pixel or 128 MiB budget");
    if (progress && !progress(progress_context, 0.0))
        return fail(HEARTH_CANCELLED, error, "Photo resize cancelled");

    HearthBytes output{};
    try {
        hearth::foundation::allocate_bytes(&output, static_cast<size_t>(output_bytes));
        for (uint32_t y = 0; y < request->target_height; ++y) {
            const SampleAxis sy = sample_axis(y, source->height, request->target_height);
            for (uint32_t x = 0; x < request->target_width; ++x) {
                const SampleAxis sx = sample_axis(x, source->width, request->target_width);
                interpolate(*source, sx, sy,
                    output.data + (static_cast<size_t>(y) * request->target_width + x) * 4);
            }
            if (progress && !progress(progress_context,
                    static_cast<double>(y + 1) / request->target_height)) {
                hearth_bytes_release(&output);
                return fail(HEARTH_CANCELLED, error, "Photo resize cancelled");
            }
        }
        *result = HearthPhotoResult{sizeof(HearthPhotoResult), request->target_width,
            request->target_height, static_cast<size_t>(request->target_width) * 4, output};
        return HEARTH_OK;
    } catch (const std::bad_alloc&) {
        hearth_bytes_release(&output);
        return fail(HEARTH_OUT_OF_MEMORY, error, "Photo resize allocation failed");
    } catch (const std::exception& exception) {
        hearth_bytes_release(&output);
        return fail(HEARTH_INTERNAL_ERROR, error, exception.what());
    } catch (...) {
        hearth_bytes_release(&output);
        return fail(HEARTH_INTERNAL_ERROR, error, "Unknown photo resize error");
    }
}

namespace {
constexpr uint32_t kCompositeOpacityScale = 100u;
constexpr uint64_t kCompositeFullAlpha = 255u * kCompositeOpacityScale;  // 25500

bool overlaps(const uint8_t* first, size_t first_length,
              const uint8_t* second, size_t second_length) {
    const auto a = reinterpret_cast<uintptr_t>(first);
    const auto b = reinterpret_cast<uintptr_t>(second);
    return a < b + second_length && b < a + first_length;
}

// Source-over of one straight RGBA8888 pixel onto another: premultiplied math,
// exact integers and one round-half-up. See photo.h for the formula.
void source_over(const uint8_t* layer, uint32_t opacity_percent, uint8_t* target) {
    const uint64_t source = static_cast<uint64_t>(layer[3]) * opacity_percent;
    const uint64_t destination = target[3];
    const uint64_t remaining = kCompositeFullAlpha - source;
    const uint64_t alpha_numerator = 255u * source + destination * remaining;
    const uint64_t alpha = (alpha_numerator + kCompositeFullAlpha / 2) / kCompositeFullAlpha;
    if (alpha == 0) return;  // Stays fully transparent; keep the destination bytes.
    for (uint32_t channel = 0; channel < 3; ++channel) {
        const uint64_t colour_numerator = 255u * layer[channel] * source +
            static_cast<uint64_t>(target[channel]) * destination * remaining;
        target[channel] = static_cast<uint8_t>(
            (2 * colour_numerator + alpha_numerator) / (2 * alpha_numerator));
    }
    target[3] = static_cast<uint8_t>(alpha);
}
}

extern "C" HearthStatus hearth_photo_composite(HearthPhotoMutableView* destination,
        const HearthPhotoCompositeRequest* request, HearthBytes* error) {
    hearth::foundation::clear_bytes(error);
    if (!error) return HEARTH_INVALID_ARGUMENT;
    if (!destination || !request)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Missing photo composite input");
    if (request->struct_size < sizeof(HearthPhotoCompositeRequest) ||
        request->abi_version != HEARTH_PHOTO_COMPOSITE_ABI)
        return fail(HEARTH_ABI_MISMATCH, error, "Invalid photo composite ABI");
    const HearthPhotoView* layer = request->layer;
    const HearthPhotoView target{sizeof(HearthPhotoView), destination->pixels,
        destination->byte_length, destination->width, destination->height,
        destination->row_stride};
    if (destination->struct_size < sizeof(HearthPhotoMutableView) || !layer ||
        !valid(target) || !valid(*layer) ||
        request->pixel_format != HEARTH_PHOTO_RGBA8888_SRGB_STRAIGHT ||
        request->mode != HEARTH_PHOTO_COMPOSITE_SOURCE_OVER ||
        request->alpha != HEARTH_PHOTO_ALPHA_PREMULTIPLIED ||
        request->opacity_percent > kCompositeOpacityScale)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Unsupported composite input or policy");
    if (static_cast<uint64_t>(target.width) * target.height > kResizeMaxPixels ||
        static_cast<uint64_t>(layer->width) * layer->height > kResizeMaxPixels)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Composite exceeds the 12 MP image limit");
    if (overlaps(target.pixels, target.byte_length, layer->pixels, layer->byte_length))
        return fail(HEARTH_INVALID_ARGUMENT, error, "Composite images must not share memory");

    if (request->opacity_percent == 0) return HEARTH_OK;
    const int64_t left = std::max<int64_t>(0, request->x);
    const int64_t top = std::max<int64_t>(0, request->y);
    const int64_t right = std::min<int64_t>(target.width,
        static_cast<int64_t>(request->x) + layer->width);
    const int64_t bottom = std::min<int64_t>(target.height,
        static_cast<int64_t>(request->y) + layer->height);
    for (int64_t y = top; y < bottom; ++y) {
        uint8_t* row = destination->pixels + static_cast<size_t>(y) * target.row_stride;
        const uint8_t* source_row = layer->pixels +
            static_cast<size_t>(y - request->y) * layer->row_stride;
        for (int64_t x = left; x < right; ++x) {
            source_over(source_row + static_cast<size_t>(x - request->x) * 4,
                        request->opacity_percent, row + static_cast<size_t>(x) * 4);
        }
    }
    return HEARTH_OK;
}

namespace {
constexpr int32_t kExposureLimit = 200;  // Hundredths of a stop.
constexpr int32_t kToneLimit = 100;      // Percent.
constexpr int64_t kToneScale = 100 * 127 * 127;
// Exact .5 ties in the exposure table (photo.h) must round up despite double
// noise; the nearest non-tie is several orders of magnitude further away.
constexpr double kExposureTieTolerance = 1e-9;

uint8_t clamp_code(int64_t value) {
    return static_cast<uint8_t>(std::clamp<int64_t>(value, 0, 255));
}

// round(numerator / denominator), half up, with floor division; denominator > 0.
int64_t round_half_up(int64_t numerator, int64_t denominator) {
    const int64_t dividend = 2 * numerator + denominator;
    const int64_t divisor = 2 * denominator;
    int64_t quotient = dividend / divisor;
    if (dividend % divisor != 0 && dividend < 0) --quotient;
    return quotient;
}

// Must stay identical to HEARTH_PHOTO_GRAYSCALE in hearth_photo_apply; the
// contract test compares the two through the public ABI.
int64_t grayscale_luma(const uint8_t* pixel) {
    return (77u * pixel[0] + 150u * pixel[1] + 29u * pixel[2] + 128u) >> 8;
}

uint8_t exposure_code(uint32_t value, double gain) {
    const double code = value / 255.0;
    const double linear = code <= 0.04045 ? code / 12.92 :
        std::pow((code + 0.055) / 1.055, 2.4);
    const double exposed = std::min(1.0, linear * gain);
    const double encoded = exposed <= 0.0031308 ? 12.92 * exposed :
        1.055 * std::pow(exposed, 1.0 / 2.4) - 0.055;
    const double scaled = encoded * 255.0;
    return clamp_code(static_cast<int64_t>(std::floor(scaled + 0.5 + kExposureTieTolerance)));
}

void tone_table(uint32_t kind, int32_t amount, uint8_t (&table)[256]) {
    const double gain = std::exp2(amount / 100.0);
    const int64_t contrast = static_cast<int64_t>(100 + amount) * (100 + amount);
    for (int64_t value = 0; value < 256; ++value) {
        int64_t out = value;
        switch (kind) {
            case HEARTH_PHOTO_ADJUST_EXPOSURE:
                out = exposure_code(static_cast<uint32_t>(value), gain);
                break;
            case HEARTH_PHOTO_ADJUST_CONTRAST: {
                const int64_t n = 2550000 + (2 * value - 255) * contrast + 10000;
                out = n <= 0 ? 0 : std::min<int64_t>(255, n / 20000);
                break;
            }
            case HEARTH_PHOTO_ADJUST_HIGHLIGHTS:
                if (value > 128) {
                    const int64_t t = value - 128;
                    const int64_t room = amount > 0 ? 255 - value : value - 128;
                    out = value + round_half_up(amount * t * t * room, kToneScale);
                }
                break;
            case HEARTH_PHOTO_ADJUST_SHADOWS:
                if (value < 127) {
                    const int64_t t = 127 - value;
                    const int64_t room = amount > 0 ? 128 - value : value;
                    out = value + round_half_up(amount * t * t * room, kToneScale);
                }
                break;
            default: break;
        }
        table[value] = clamp_code(out);
    }
}
}

extern "C" HearthStatus hearth_photo_adjust(const HearthPhotoMutableView* image,
        const HearthPhotoAdjustRequest* request, HearthBytes* error) {
    hearth::foundation::clear_bytes(error);
    if (!error) return HEARTH_INVALID_ARGUMENT;
    if (!image || !request)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Missing photo adjust input");
    if (request->struct_size < sizeof(HearthPhotoAdjustRequest) ||
        request->abi_version != HEARTH_PHOTO_ADJUST_ABI)
        return fail(HEARTH_ABI_MISMATCH, error, "Invalid photo adjust ABI");
    const HearthPhotoView view{sizeof(HearthPhotoView), image->pixels, image->byte_length,
        image->width, image->height, image->row_stride};
    if (image->struct_size < sizeof(HearthPhotoMutableView) || !valid(view))
        return fail(HEARTH_INVALID_ARGUMENT, error, "Invalid RGBA image for photo adjust");
    const uint32_t kind = request->kind;
    if (kind < HEARTH_PHOTO_ADJUST_EXPOSURE || kind > HEARTH_PHOTO_ADJUST_SATURATION)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Unknown photo adjust kind");
    const int32_t limit = kind == HEARTH_PHOTO_ADJUST_EXPOSURE ? kExposureLimit : kToneLimit;
    const int32_t amount = request->amount;
    if (amount == 0 || amount < -limit || amount > limit)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Photo adjust amount is zero or out of range");

    uint8_t table[256] = {};
    if (kind != HEARTH_PHOTO_ADJUST_SATURATION) tone_table(kind, amount, table);
    const int64_t scale = 100 + amount;
    for (uint32_t y = 0; y < image->height; ++y) {
        uint8_t* pixel = image->pixels + static_cast<size_t>(y) * image->row_stride;
        for (uint32_t x = 0; x < image->width; ++x, pixel += 4) {
            if (kind == HEARTH_PHOTO_ADJUST_SATURATION) {
                const int64_t luma = grayscale_luma(pixel);
                for (uint32_t channel = 0; channel < 3; ++channel)
                    pixel[channel] = clamp_code(luma +
                        round_half_up((pixel[channel] - luma) * scale, 100));
            } else {
                for (uint32_t channel = 0; channel < 3; ++channel)
                    pixel[channel] = table[pixel[channel]];
            }
        }
    }
    return HEARTH_OK;
}

namespace {
constexpr int32_t kStraightenMaxCentidegrees = 4500;
constexpr double kPi = 3.14159265358979323846;

struct LinearAxis {
    uint32_t first;
    uint32_t second;
    double fraction;
};

// Resize v1's sample-centre clamp in double precision; `position` is in
// pixel-index units (continuous coordinate minus 0.5).
LinearAxis linear_axis(double position, uint32_t size) {
    if (!(position > 0.0)) return {0, 0, 0.0};
    const double last = static_cast<double>(size - 1);
    if (position >= last) return {size - 1, size - 1, 0.0};
    const auto first = static_cast<uint32_t>(position);
    return {first, first + 1, position - first};
}

// Resize v1's premultiplied bilinear weighting and round-half-up, in double.
void interpolate_linear(const HearthPhotoView& source, const LinearAxis& x,
                        const LinearAxis& y, uint8_t* target) {
    const double wx[2] = {1.0 - x.fraction, x.fraction};
    const double wy[2] = {1.0 - y.fraction, y.fraction};
    const uint32_t sx[2] = {x.first, x.second};
    const uint32_t sy[2] = {y.first, y.second};
    double alpha_sum = 0.0;
    double channel_sum[3] = {};
    for (uint32_t row = 0; row < 2; ++row) {
        for (uint32_t column = 0; column < 2; ++column) {
            const uint8_t* pixel = source.pixels +
                static_cast<size_t>(sy[row]) * source.row_stride +
                static_cast<size_t>(sx[column]) * 4;
            const double weighted_alpha = wx[column] * wy[row] * pixel[3];
            alpha_sum += weighted_alpha;
            for (uint32_t channel = 0; channel < 3; ++channel)
                channel_sum[channel] += weighted_alpha * pixel[channel];
        }
    }
    target[3] = clamp_code(static_cast<int64_t>(std::floor(alpha_sum + 0.5)));
    for (uint32_t channel = 0; channel < 3; ++channel) {
        target[channel] = target[3] == 0 ? 0 : clamp_code(static_cast<int64_t>(
            std::floor(channel_sum[channel] / alpha_sum + 0.5)));
    }
}
}

extern "C" HearthStatus hearth_photo_straighten(const HearthPhotoStraightenRequest* request,
        HearthPhotoResult* result, HearthBytes* error) {
    if (result) *result = HearthPhotoResult{};
    hearth::foundation::clear_bytes(error);
    if (!error) return HEARTH_INVALID_ARGUMENT;
    if (!request || !result)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Missing photo straighten input or output");
    if (request->struct_size < sizeof(HearthPhotoStraightenRequest) ||
        request->abi_version != HEARTH_PHOTO_STRAIGHTEN_ABI)
        return fail(HEARTH_ABI_MISMATCH, error, "Invalid photo straighten ABI");
    const HearthPhotoView* source = request->source;
    if (!source || !valid(*source) ||
        request->pixel_format != HEARTH_PHOTO_RGBA8888_SRGB_STRAIGHT)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Unsupported straighten image or format");
    const int32_t angle = request->angle_centidegrees;
    if (angle == 0 || angle < -kStraightenMaxCentidegrees || angle > kStraightenMaxCentidegrees)
        return fail(HEARTH_INVALID_ARGUMENT, error,
                    "Straighten angle must be nonzero and within 45 degrees");
    const uint32_t target_width = request->target_width;
    const uint32_t target_height = request->target_height;
    if (target_width == 0 || target_height == 0 ||
        target_width > source->width || target_height > source->height)
        return fail(HEARTH_INVALID_ARGUMENT, error,
                    "Straighten size must be 1 to the source size on each axis");
    const uint64_t source_area = static_cast<uint64_t>(source->width) * source->height;
    const uint64_t output_bytes = static_cast<uint64_t>(target_width) * target_height * 4;
    if (source_area > kResizeMaxPixels || source->byte_length > kResizeMaxBytes ||
        output_bytes > kResizeMaxBytes - source->byte_length)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Straighten exceeds pixel or 128 MiB budget");

    HearthBytes output{};
    try {
        hearth::foundation::allocate_bytes(&output, static_cast<size_t>(output_bytes));
        const double radians = angle * (kPi / 18000.0);
        const double cosine = std::cos(radians);
        const double sine = std::sin(radians);
        const double centre_x = source->width / 2.0;
        const double centre_y = source->height / 2.0;
        uint8_t* target = output.data;
        for (uint32_t j = 0; j < target_height; ++j) {
            const double v = j + 0.5 - target_height / 2.0;
            for (uint32_t i = 0; i < target_width; ++i, target += 4) {
                const double u = i + 0.5 - target_width / 2.0;
                const double x = centre_x + u * cosine + v * sine;
                const double y = centre_y - u * sine + v * cosine;
                interpolate_linear(*source, linear_axis(x - 0.5, source->width),
                                   linear_axis(y - 0.5, source->height), target);
            }
        }
        *result = HearthPhotoResult{sizeof(HearthPhotoResult), target_width, target_height,
                                    static_cast<size_t>(target_width) * 4, output};
        return HEARTH_OK;
    } catch (const std::bad_alloc&) {
        hearth_bytes_release(&output);
        return fail(HEARTH_OUT_OF_MEMORY, error, "Photo straighten allocation failed");
    } catch (const std::exception& exception) {
        hearth_bytes_release(&output);
        return fail(HEARTH_INTERNAL_ERROR, error, exception.what());
    } catch (...) {
        hearth_bytes_release(&output);
        return fail(HEARTH_INTERNAL_ERROR, error, "Unknown photo straighten error");
    }
}

#include "hearth/photo_layers.h"
#include "hearth/foundation_cpp.h"
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>

// Floating-point results must not depend on whether the compiler fuses a*b+c
// (clang contracts by default on arm64, x86-64 without FMA cannot). CMake also
// passes -ffp-contract=off for this file; the pragma keeps the source honest.
#if defined(__clang__)
#pragma clang fp contract(off)
#endif

namespace {
constexpr uint32_t kMaxDimension = 16384;
constexpr uint64_t kMaxPixels = 12000000u;
constexpr uint64_t kFullCoverage = 25500u;  // 255 alpha * 100 percent
constexpr uint32_t kMaxStrokePoints = 4096;
constexpr uint32_t kMinRadiusPx16 = 8;
constexpr uint32_t kMaxRadiusPx16 = 8192;

HearthStatus fail(HearthStatus status, HearthBytes* error, const char* message) {
    try { hearth::foundation::copy_bytes(error, message); }
    catch (...) { return HEARTH_OUT_OF_MEMORY; }
    return status;
}

// Shared geometry check for RGBA (4 bytes per pixel) and mask (1 byte) views.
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

bool valid(const HearthPhotoMaskView& view) {
    return view.struct_size >= sizeof(HearthPhotoMaskView) &&
        valid_layout(view.values, view.byte_length, view.width, view.height, view.row_stride, 1);
}

bool valid(const HearthPhotoMaskMutableView& view) {
    return view.struct_size >= sizeof(HearthPhotoMaskMutableView) &&
        valid_layout(view.values, view.byte_length, view.width, view.height, view.row_stride, 1);
}

bool overlaps(const void* first, size_t first_length, const void* second, size_t second_length) {
    const auto a = reinterpret_cast<uintptr_t>(first);
    const auto b = reinterpret_cast<uintptr_t>(second);
    return a < b + second_length && b < a + first_length;
}

// Integer source-over of a straight colour with premultiplied-equivalent
// coverage `source` (0..25500) onto one straight RGBA8888 pixel. This is the
// hearth_photo_composite formula; `source` there is layer_alpha * opacity.
void source_over(const uint8_t* colour, uint64_t source, uint8_t* target) {
    const uint64_t destination = target[3];
    const uint64_t remaining = kFullCoverage - source;
    const uint64_t alpha_numerator = 255u * source + destination * remaining;
    const uint64_t alpha = (alpha_numerator + kFullCoverage / 2) / kFullCoverage;
    if (alpha == 0) return;  // Stays fully transparent; keep the destination bytes.
    for (uint32_t channel = 0; channel < 3; ++channel) {
        const uint64_t colour_numerator = 255u * colour[channel] * source +
            static_cast<uint64_t>(target[channel]) * destination * remaining;
        target[channel] = static_cast<uint8_t>(
            (2 * colour_numerator + alpha_numerator) / (2 * alpha_numerator));
    }
    target[3] = static_cast<uint8_t>(alpha);
}

// W3C Compositing and Blending Level 1 separable blend functions on [0,1].
double blend_function(uint32_t mode, double backdrop, double source) {
    switch (mode) {
        case HEARTH_PHOTO_BLEND_MULTIPLY: return backdrop * source;
        case HEARTH_PHOTO_BLEND_SCREEN: return backdrop + source - backdrop * source;
        case HEARTH_PHOTO_BLEND_OVERLAY:
            return backdrop <= 0.5 ? 2.0 * source * backdrop
                                   : 1.0 - 2.0 * (1.0 - source) * (1.0 - backdrop);
        case HEARTH_PHOTO_BLEND_SOFT_LIGHT: {
            if (source <= 0.5)
                return backdrop - (1.0 - 2.0 * source) * backdrop * (1.0 - backdrop);
            const double d = backdrop <= 0.25
                ? ((16.0 * backdrop - 12.0) * backdrop + 4.0) * backdrop
                : std::sqrt(backdrop);
            return backdrop + (2.0 * source - 1.0) * (d - backdrop);
        }
        case HEARTH_PHOTO_BLEND_DARKEN: return std::min(backdrop, source);
        case HEARTH_PHOTO_BLEND_LIGHTEN: return std::max(backdrop, source);
        default: return source;  // Unreachable: modes are validated first.
    }
}

// One layer pixel onto one destination pixel with mask value `mask`.
void blend_pixel(uint32_t mode, const uint8_t* layer, uint32_t opacity_percent,
                 uint32_t mask, uint8_t* target) {
    const uint64_t source =
        (static_cast<uint64_t>(layer[3]) * opacity_percent * mask + 127u) / 255u;
    // S == 0 is an exact identity of the formula (alpha_out == D and every
    // colour_out == Cd), so skipping it cannot change a byte.
    if (source == 0) return;
    if (mode == HEARTH_PHOTO_BLEND_NORMAL) {
        source_over(layer, source, target);
        return;
    }
    const uint64_t destination = target[3];
    const uint64_t remaining = kFullCoverage - source;
    const uint64_t alpha_numerator = 255u * source + destination * remaining;
    const uint64_t alpha = (alpha_numerator + kFullCoverage / 2) / kFullCoverage;
    if (alpha == 0) return;
    const double backdrop_alpha = static_cast<double>(destination) / 255.0;
    const double source_weight = 255.0 * static_cast<double>(source);
    const double denominator = static_cast<double>(alpha_numerator);
    for (uint32_t channel = 0; channel < 3; ++channel) {
        const double cs = static_cast<double>(layer[channel]) / 255.0;
        const double cb = static_cast<double>(target[channel]) / 255.0;
        const double mixed = (1.0 - backdrop_alpha) * cs +
            backdrop_alpha * blend_function(mode, cb, cs);
        const double backdrop_part =
            static_cast<double>(static_cast<uint64_t>(target[channel]) * destination * remaining);
        const double value = std::floor(
            (source_weight * (255.0 * mixed) + backdrop_part) / denominator + 0.5);
        target[channel] = static_cast<uint8_t>(std::min(255.0, std::max(0.0, value)));
    }
    target[3] = static_cast<uint8_t>(alpha);
}

int64_t floor_div(int64_t numerator, int64_t denominator) {
    int64_t quotient = numerator / denominator;
    if ((numerator % denominator != 0) && ((numerator < 0) != (denominator < 0))) --quotient;
    return quotient;
}

// Validated stroke parameters and the column/row box of pixels it can touch.
struct StrokePlan {
    int64_t left = 0, right = -1, top = 0, bottom = -1;  // Inclusive; empty when right < left.
    double radius = 0;      // In 1/16 px.
    double hard = 0;        // In 1/16 px.
    uint8_t full = 0;       // Coverage at f == 1.
};

uint8_t coverage_at(double distance, const StrokePlan& plan, uint32_t opacity_percent) {
    double falloff;
    if (distance <= plan.hard) falloff = 1.0;
    else if (distance >= plan.radius) falloff = 0.0;
    else falloff = (plan.radius - distance) / (plan.radius - plan.hard);
    const double scaled = 255.0 * falloff * static_cast<double>(opacity_percent) / 100.0;
    return static_cast<uint8_t>(std::floor(scaled + 0.5));
}

bool stroke_abi(const HearthPhotoStrokeRequest& request) {
    return request.struct_size >= sizeof(HearthPhotoStrokeRequest) &&
        request.abi_version == HEARTH_PHOTO_STROKE_ABI;
}

// Everything but the ABI and the target view, which the callers check first.
HearthStatus check_stroke(const HearthPhotoStrokeRequest* request, const void* target,
                          size_t target_length, HearthBytes* error) {
    if (request->mode != HEARTH_PHOTO_STROKE_PAINT && request->mode != HEARTH_PHOTO_STROKE_ERASE)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Unknown stroke mode");
    if (!request->points || request->point_count == 0 ||
        request->point_count > kMaxStrokePoints)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Stroke needs 1..4096 x,y points");
    if (request->radius_px16 < kMinRadiusPx16 || request->radius_px16 > kMaxRadiusPx16)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Stroke radius must be 8..8192 (1/16 px)");
    if (request->hardness_percent > 100)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Stroke hardness must be 0..100");
    if (request->opacity_percent < 1 || request->opacity_percent > 100)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Stroke opacity must be 1..100");
    if (overlaps(target, target_length, request->points,
                 static_cast<size_t>(request->point_count) * 2 * sizeof(int32_t)))
        return fail(HEARTH_INVALID_ARGUMENT, error, "Stroke points must not share memory with the target");
    return HEARTH_OK;
}

StrokePlan plan_stroke(const HearthPhotoStrokeRequest& request, uint32_t width, uint32_t height) {
    StrokePlan plan;
    const int64_t radius = request.radius_px16;
    plan.radius = static_cast<double>(request.radius_px16);
    plan.hard = plan.radius * static_cast<double>(request.hardness_percent) / 100.0;
    plan.full = coverage_at(0.0, plan, request.opacity_percent);
    int64_t min_x = INT64_MAX, max_x = INT64_MIN, min_y = INT64_MAX, max_y = INT64_MIN;
    for (uint32_t i = 0; i < request.point_count; ++i) {
        const int64_t x = request.points[2 * i], y = request.points[2 * i + 1];
        min_x = std::min(min_x, x); max_x = std::max(max_x, x);
        min_y = std::min(min_y, y); max_y = std::max(max_y, y);
    }
    // Pixel p has centre 16p + 8; it can be covered only when that centre lies
    // within r of the points' box (d == r still counts at hardness 100).
    plan.left = std::max<int64_t>(0, -floor_div(-(min_x - radius - 8), 16));
    plan.right = std::min<int64_t>(width - 1, floor_div(max_x + radius - 8, 16));
    plan.top = std::max<int64_t>(0, -floor_div(-(min_y - radius - 8), 16));
    plan.bottom = std::min<int64_t>(height - 1, floor_div(max_y + radius - 8, 16));
    return plan;
}

// Fills coverage[x - plan.left] for one target row with the maximum coverage of
// every segment (equivalently, the coverage of the nearest segment, because
// coverage never increases with distance). Returns the touched column range.
bool rasterize_row(const HearthPhotoStrokeRequest& request, const StrokePlan& plan,
                   int64_t row, uint8_t* coverage, int64_t& first, int64_t& last) {
    const int64_t centre_y = 16 * row + 8;
    const int64_t radius = request.radius_px16;
    const double reject = (plan.radius + 1.0) * (plan.radius + 1.0);
    const uint32_t segments = request.point_count == 1 ? 1 : request.point_count - 1;
    first = plan.right + 1;
    last = plan.left - 1;
    for (uint32_t s = 0; s < segments; ++s) {
        const uint32_t next = request.point_count == 1 ? s : s + 1;
        const int64_t ax = request.points[2 * s], ay = request.points[2 * s + 1];
        const int64_t bx = request.points[2 * next], by = request.points[2 * next + 1];
        if (centre_y < std::min(ay, by) - radius || centre_y > std::max(ay, by) + radius) continue;
        const double dx = static_cast<double>(bx - ax);
        const double dy = static_cast<double>(by - ay);
        // The nearest point of the segment to any covered pixel of this row
        // lies within r vertically, so clip the segment to that band first.
        double t_low = 0.0, t_high = 1.0;
        if (ay != by) {
            const double t1 = static_cast<double>(centre_y - radius - ay) / dy;
            const double t2 = static_cast<double>(centre_y + radius - ay) / dy;
            t_low = std::max(0.0, std::min(t1, t2));
            t_high = std::min(1.0, std::max(t1, t2));
            if (t_low > t_high) { t_low = 0.0; t_high = 1.0; }
        }
        const double xa = static_cast<double>(ax) + t_low * dx;
        const double xb = static_cast<double>(ax) + t_high * dx;
        // One extra pixel each side absorbs rounding; the distance test below
        // is what decides coverage.
        const double low = std::floor((std::min(xa, xb) - plan.radius - 8.0) / 16.0) - 1.0;
        const double high = std::ceil((std::max(xa, xb) + plan.radius - 8.0) / 16.0) + 1.0;
        const int64_t column_low = static_cast<int64_t>(std::max(
            static_cast<double>(plan.left), std::min(static_cast<double>(plan.right) + 1.0, low)));
        const int64_t column_high = static_cast<int64_t>(std::min(
            static_cast<double>(plan.right), std::max(static_cast<double>(plan.left) - 1.0, high)));
        const double length_squared = dx * dx + dy * dy;
        const double py = static_cast<double>(centre_y - ay);
        for (int64_t column = column_low; column <= column_high; ++column) {
            uint8_t& cell = coverage[column - plan.left];
            if (cell == plan.full) continue;  // Already at the stroke's maximum.
            const double px = static_cast<double>(16 * column + 8 - ax);
            double ex = px, ey = py;
            if (length_squared > 0.0) {
                const double t = std::min(1.0, std::max(0.0, (px * dx + py * dy) / length_squared));
                ex = px - t * dx;
                ey = py - t * dy;
            }
            const double distance_squared = ex * ex + ey * ey;
            if (distance_squared > reject) continue;
            const uint8_t value = coverage_at(std::sqrt(distance_squared), plan,
                                              request.opacity_percent);
            if (value > cell) {
                cell = value;
                first = std::min(first, column);
                last = std::max(last, column);
            }
        }
    }
    return first <= last;
}

// Runs one validated stroke over rows of `pixels`; `apply(pixel, a)` writes one
// pixel with coverage a > 0.
template <size_t BytesPerPixel, typename Apply>
void run_stroke(const HearthPhotoStrokeRequest& request, uint8_t* pixels, size_t row_stride,
                uint32_t width, uint32_t height, Apply apply) {
    const StrokePlan plan = plan_stroke(request, width, height);
    if (plan.right < plan.left || plan.bottom < plan.top || plan.full == 0) return;
    uint8_t coverage[kMaxDimension];
    const size_t span = static_cast<size_t>(plan.right - plan.left + 1);
    std::memset(coverage, 0, span);
    for (int64_t row = plan.top; row <= plan.bottom; ++row) {
        int64_t first = 0, last = -1;
        if (!rasterize_row(request, plan, row, coverage, first, last)) continue;
        uint8_t* line = pixels + static_cast<size_t>(row) * row_stride;
        for (int64_t column = first; column <= last; ++column) {
            uint8_t& cell = coverage[column - plan.left];
            if (cell != 0) apply(line + static_cast<size_t>(column) * BytesPerPixel, cell);
            cell = 0;
        }
    }
}
}

extern "C" HearthStatus hearth_photo_blend(const HearthPhotoMutableView* destination,
        const HearthPhotoBlendRequest* request, HearthBytes* error) {
    hearth::foundation::clear_bytes(error);
    if (!error) return HEARTH_INVALID_ARGUMENT;
    if (!destination || !request)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Missing photo blend input");
    if (request->struct_size < sizeof(HearthPhotoBlendRequest) ||
        request->abi_version != HEARTH_PHOTO_BLEND_ABI)
        return fail(HEARTH_ABI_MISMATCH, error, "Invalid photo blend ABI");
    const HearthPhotoView* layer = request->layer;
    if (!layer || !valid(*destination) || !valid(*layer))
        return fail(HEARTH_INVALID_ARGUMENT, error,
                    "Blend needs valid RGBA images of at most 12 MP and 16,384 px per side");
    if (request->mode < HEARTH_PHOTO_BLEND_NORMAL || request->mode > HEARTH_PHOTO_BLEND_LIGHTEN)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Unknown blend mode");
    if (request->opacity_percent > 100)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Blend opacity must be 0..100");
    const HearthPhotoMaskView* mask = request->mask;
    if (mask && (!valid(*mask) || mask->width != layer->width || mask->height != layer->height))
        return fail(HEARTH_INVALID_ARGUMENT, error, "Blend mask must be a valid layer-sized mask");
    if (overlaps(destination->pixels, destination->byte_length, layer->pixels, layer->byte_length) ||
        (mask && overlaps(destination->pixels, destination->byte_length, mask->values,
                          mask->byte_length)))
        return fail(HEARTH_INVALID_ARGUMENT, error, "Blend inputs must not share memory with the destination");

    if (request->opacity_percent == 0) return HEARTH_OK;
    const int64_t left = std::max<int64_t>(0, request->x);
    const int64_t top = std::max<int64_t>(0, request->y);
    const int64_t right = std::min<int64_t>(destination->width,
        static_cast<int64_t>(request->x) + layer->width);
    const int64_t bottom = std::min<int64_t>(destination->height,
        static_cast<int64_t>(request->y) + layer->height);
    for (int64_t y = top; y < bottom; ++y) {
        uint8_t* row = destination->pixels + static_cast<size_t>(y) * destination->row_stride;
        const size_t layer_y = static_cast<size_t>(y - request->y);
        const uint8_t* source_row = layer->pixels + layer_y * layer->row_stride;
        const uint8_t* mask_row = mask ? mask->values + layer_y * mask->row_stride : nullptr;
        for (int64_t x = left; x < right; ++x) {
            const size_t layer_x = static_cast<size_t>(x - request->x);
            blend_pixel(request->mode, source_row + layer_x * 4, request->opacity_percent,
                        mask_row ? mask_row[layer_x] : 255u, row + static_cast<size_t>(x) * 4);
        }
    }
    return HEARTH_OK;
}

extern "C" HearthStatus hearth_photo_stroke_rgba(const HearthPhotoMutableView* target,
        const HearthPhotoStrokeRequest* request, HearthBytes* error) {
    hearth::foundation::clear_bytes(error);
    if (!error) return HEARTH_INVALID_ARGUMENT;
    if (!target || !request)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Missing photo stroke input");
    if (!stroke_abi(*request))
        return fail(HEARTH_ABI_MISMATCH, error, "Invalid photo stroke ABI");
    if (!valid(*target))
        return fail(HEARTH_INVALID_ARGUMENT, error,
                    "Stroke needs a valid RGBA image of at most 12 MP and 16,384 px per side");
    const HearthStatus checked = check_stroke(request, target->pixels, target->byte_length, error);
    if (checked != HEARTH_OK) return checked;

    if (request->mode == HEARTH_PHOTO_STROKE_PAINT) {
        const uint8_t colour[4] = {request->rgba[0], request->rgba[1], request->rgba[2],
                                   request->rgba[3]};
        run_stroke<4>(*request, target->pixels, target->row_stride, target->width,
                      target->height, [&colour](uint8_t* pixel, uint8_t a) {
            const uint64_t brush_alpha = (static_cast<uint64_t>(colour[3]) * a + 127u) / 255u;
            if (brush_alpha != 0) source_over(colour, brush_alpha * 100u, pixel);
        });
    } else {
        run_stroke<4>(*request, target->pixels, target->row_stride, target->width,
                      target->height, [](uint8_t* pixel, uint8_t a) {
            const auto alpha = static_cast<uint8_t>((static_cast<uint32_t>(pixel[3]) *
                (255u - a) + 127u) / 255u);
            if (alpha == 0) std::memset(pixel, 0, 4);
            else pixel[3] = alpha;
        });
    }
    return HEARTH_OK;
}

extern "C" HearthStatus hearth_photo_stroke_mask(const HearthPhotoMaskMutableView* target,
        const HearthPhotoStrokeRequest* request, HearthBytes* error) {
    hearth::foundation::clear_bytes(error);
    if (!error) return HEARTH_INVALID_ARGUMENT;
    if (!target || !request)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Missing photo stroke input");
    if (!stroke_abi(*request))
        return fail(HEARTH_ABI_MISMATCH, error, "Invalid photo stroke ABI");
    if (!valid(*target))
        return fail(HEARTH_INVALID_ARGUMENT, error,
                    "Stroke needs a valid mask of at most 12 MP and 16,384 px per side");
    const HearthStatus checked = check_stroke(request, target->values, target->byte_length, error);
    if (checked != HEARTH_OK) return checked;

    if (request->mode == HEARTH_PHOTO_STROKE_PAINT) {
        run_stroke<1>(*request, target->values, target->row_stride, target->width,
                      target->height, [](uint8_t* value, uint8_t a) {
            *value = static_cast<uint8_t>(*value + ((255u - *value) * a + 127u) / 255u);
        });
    } else {
        run_stroke<1>(*request, target->values, target->row_stride, target->width,
                      target->height, [](uint8_t* value, uint8_t a) {
            *value = static_cast<uint8_t>((static_cast<uint32_t>(*value) * (255u - a) + 127u) / 255u);
        });
    }
    return HEARTH_OK;
}

#include "hearth/photo_layers.h"
#include <climits>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <vector>

#define CHECK(expression) do { if (!(expression)) { std::fprintf(stderr, \
    "CHECK failed: %s at %s:%d\n", #expression, __FILE__, __LINE__); std::abort(); \
} } while (0)

namespace {
// Deterministic 32-bit LCG so every run exercises the same "random" cases.
struct Random {
    uint32_t state;
    uint32_t next() { state = state * 1664525u + 1013904223u; return state >> 8; }
    uint32_t below(uint32_t limit) { return next() % limit; }
    uint8_t byte() {
        // Bias toward the alpha/colour edges where rounding rules matter.
        switch (below(8)) { case 0: return 0; case 1: return 255; default: return static_cast<uint8_t>(below(256)); }
    }
};

struct Image {
    uint32_t width, height;
    size_t stride;
    std::vector<uint8_t> bytes;
    Image(uint32_t w, uint32_t h, size_t padding, Random& random)
        : width(w), height(h), stride(static_cast<size_t>(w) * 4 + padding),
          bytes(stride * h) { for (auto& b : bytes) b = random.byte(); }
    Image(uint32_t w, uint32_t h, const uint8_t (&pixel)[4])
        : width(w), height(h), stride(static_cast<size_t>(w) * 4), bytes(stride * h) {
        for (size_t i = 0; i < bytes.size(); ++i) bytes[i] = pixel[i % 4];
    }
    HearthPhotoView view() const {
        return HearthPhotoView{sizeof(HearthPhotoView), bytes.data(), bytes.size(), width, height, stride};
    }
    HearthPhotoMutableView mutable_view() {
        return HearthPhotoMutableView{sizeof(HearthPhotoMutableView), bytes.data(), bytes.size(),
                                      width, height, stride};
    }
    uint8_t* at(uint32_t x, uint32_t y) { return bytes.data() + y * stride + x * 4; }
};

struct Mask {
    uint32_t width, height;
    size_t stride;
    std::vector<uint8_t> values;
    Mask(uint32_t w, uint32_t h, size_t padding, uint8_t fill)
        : width(w), height(h), stride(w + padding), values(stride * h, fill) {}
    HearthPhotoMaskView view() const {
        return HearthPhotoMaskView{sizeof(HearthPhotoMaskView), values.data(), values.size(),
                                   width, height, stride};
    }
    HearthPhotoMaskMutableView mutable_view() {
        return HearthPhotoMaskMutableView{sizeof(HearthPhotoMaskMutableView), values.data(),
                                          values.size(), width, height, stride};
    }
    uint8_t at(uint32_t x, uint32_t y) const { return values[y * stride + x]; }
};

HearthPhotoBlendRequest blend_request(const HearthPhotoView* layer, const HearthPhotoMaskView* mask,
                                      uint32_t mode, uint32_t opacity, int32_t x, int32_t y) {
    return HearthPhotoBlendRequest{sizeof(HearthPhotoBlendRequest), HEARTH_PHOTO_BLEND_ABI,
                                   layer, mask, mode, opacity, x, y};
}

// Expected pixels below were derived independently of this library with an
// exact-rational (Python fractions) evaluation of the W3C Compositing Level 1
// separable formulas plus the integer source-over alpha documented in
// photo_layers.h; none lies within 0.006 of a rounding tie.
void check_blend(uint32_t mode, const uint8_t (&source)[4], const uint8_t (&start)[4],
                 uint32_t opacity, const uint8_t (&expected)[4], uint32_t mask_value = 256) {
    uint8_t target[4];
    std::memcpy(target, start, 4);
    const HearthPhotoView layer{sizeof(HearthPhotoView), source, 4, 1, 1, 4};
    const uint8_t mask_byte = static_cast<uint8_t>(mask_value);
    const HearthPhotoMaskView mask{sizeof(HearthPhotoMaskView), &mask_byte, 1, 1, 1, 1};
    const HearthPhotoMutableView destination{sizeof(HearthPhotoMutableView), target, 4, 1, 1, 4};
    const auto request = blend_request(&layer, mask_value > 255 ? nullptr : &mask, mode, opacity, 0, 0);
    HearthBytes error{};
    CHECK(hearth_photo_blend(&destination, &request, &error) == HEARTH_OK);
    CHECK(error.data == nullptr);
    if (std::memcmp(target, expected, 4) != 0) {
        std::fprintf(stderr, "mode %u got %u,%u,%u,%u expected %u,%u,%u,%u\n", mode, target[0],
                     target[1], target[2], target[3], expected[0], expected[1], expected[2],
                     expected[3]);
    }
    CHECK(std::memcmp(target, expected, 4) == 0);
}

void check_blend_spot_values() {
    const uint8_t s[4] = {200, 100, 30, 255};
    const uint8_t b[4] = {120, 60, 220, 255};
    // Opaque layer over opaque backdrop, opacity 100: colour = round(255 * B(cb, cs)).
    // MULTIPLY R: 200*120/255 = 94.12; G: 100*60/255 = 23.53; B: 30*220/255 = 25.88.
    check_blend(HEARTH_PHOTO_BLEND_MULTIPLY, s, b, 100, {94, 24, 26, 255});
    // SCREEN R: 200 + 120 - 94.12 = 225.88.
    check_blend(HEARTH_PHOTO_BLEND_SCREEN, s, b, 100, {226, 136, 224, 255});
    // OVERLAY R, G: cb <= 0.5 -> 2*cs*cb (188.24, 47.06); B: cb > 0.5 ->
    // 255 - 2*225*35/255 = 193.24.
    check_blend(HEARTH_PHOTO_BLEND_OVERLAY, s, b, 100, {188, 47, 193, 255});
    // SOFT_LIGHT R: cs > 0.5, cb > 0.25 -> cb + (2cs-1)(sqrt(cb)-cb) = 151.23;
    // G: cs <= 0.5 -> cb - (1-2cs)cb(1-cb) = 50.10; B: 196.90.
    check_blend(HEARTH_PHOTO_BLEND_SOFT_LIGHT, s, b, 100, {151, 50, 197, 255});
    check_blend(HEARTH_PHOTO_BLEND_DARKEN, s, b, 100, {120, 60, 30, 255});
    check_blend(HEARTH_PHOTO_BLEND_LIGHTEN, s, b, 100, {200, 100, 220, 255});
    // The other branches: SOFT_LIGHT cb = 40/255 <= 0.25 uses
    // ((16cb-12)cb+4)cb (R = 74.42); OVERLAY G cb = 200/255 > 0.5 screens.
    const uint8_t b2[4] = {40, 200, 100, 255};
    check_blend(HEARTH_PHOTO_BLEND_SOFT_LIGHT, s, b2, 100, {74, 191, 54, 255});
    check_blend(HEARTH_PHOTO_BLEND_OVERLAY, s, b2, 100, {63, 188, 24, 255});
    const uint8_t s3[4] = {60, 180, 240, 255};
    const uint8_t b3[4] = {120, 40, 200, 255};
    check_blend(HEARTH_PHOTO_BLEND_MULTIPLY, s3, b3, 100, {28, 28, 188, 255});
    check_blend(HEARTH_PHOTO_BLEND_SCREEN, s3, b3, 100, {152, 192, 252, 255});
    check_blend(HEARTH_PHOTO_BLEND_OVERLAY, s3, b3, 100, {56, 56, 249, 255});
    check_blend(HEARTH_PHOTO_BLEND_SOFT_LIGHT, s3, b3, 100, {86, 65, 223, 255});
    check_blend(HEARTH_PHOTO_BLEND_DARKEN, s3, b3, 100, {60, 40, 200, 255});
    check_blend(HEARTH_PHOTO_BLEND_LIGHTEN, s3, b3, 100, {120, 180, 240, 255});

    // Opacity 40 over an opaque backdrop: (B*S + Cb*T)/25500 with S = 10200.
    check_blend(HEARTH_PHOTO_BLEND_MULTIPLY, s, b, 40, {110, 45, 142, 255});
    check_blend(HEARTH_PHOTO_BLEND_SCREEN, s, b, 40, {162, 91, 222, 255});
    check_blend(HEARTH_PHOTO_BLEND_OVERLAY, s, b, 40, {147, 55, 209, 255});
    check_blend(HEARTH_PHOTO_BLEND_SOFT_LIGHT, s, b, 40, {132, 56, 211, 255});
    check_blend(HEARTH_PHOTO_BLEND_DARKEN, s, b, 40, {120, 60, 144, 255});
    check_blend(HEARTH_PHOTO_BLEND_LIGHTEN, s, b, 40, {152, 76, 220, 255});

    // Translucent backdrop (alpha 128): cs' = (1-ab)cs + ab*B mixes the raw
    // source back in, then ordinary source-over.
    const uint8_t half[4] = {120, 60, 220, 128};
    check_blend(HEARTH_PHOTO_BLEND_MULTIPLY, s, half, 100, {147, 62, 28, 255});
    check_blend(HEARTH_PHOTO_BLEND_SCREEN, s, half, 100, {213, 118, 127, 255});
    check_blend(HEARTH_PHOTO_BLEND_OVERLAY, s, half, 100, {194, 73, 112, 255});
    check_blend(HEARTH_PHOTO_BLEND_SOFT_LIGHT, s, half, 100, {176, 75, 114, 255});
    check_blend(HEARTH_PHOTO_BLEND_DARKEN, s, half, 100, {160, 80, 30, 255});
    check_blend(HEARTH_PHOTO_BLEND_LIGHTEN, s, half, 100, {200, 100, 125, 255});
    // Everything partial: layer alpha 200, opacity 70, backdrop alpha 90.
    const uint8_t s4[4] = {200, 100, 30, 200};
    const uint8_t b4[4] = {120, 60, 220, 90};
    check_blend(HEARTH_PHOTO_BLEND_MULTIPLY, s4, b4, 70, {153, 70, 72, 181});
    check_blend(HEARTH_PHOTO_BLEND_SCREEN, s4, b4, 70, {189, 101, 126, 181});
    check_blend(HEARTH_PHOTO_BLEND_OVERLAY, s4, b4, 70, {179, 77, 117, 181});
    check_blend(HEARTH_PHOTO_BLEND_SOFT_LIGHT, s4, b4, 70, {169, 77, 118, 181});
    check_blend(HEARTH_PHOTO_BLEND_DARKEN, s4, b4, 70, {160, 80, 73, 181});
    check_blend(HEARTH_PHOTO_BLEND_LIGHTEN, s4, b4, 70, {182, 91, 125, 181});

    // Mask 128 on an opaque backdrop: S = (255*100*128 + 127)/255 = 12800,
    // exactly half coverage. NORMAL red over blue gives (128, 0, 127).
    check_blend(HEARTH_PHOTO_BLEND_NORMAL, {255, 0, 0, 255}, {0, 0, 255, 255}, 100,
                {128, 0, 127, 255}, 128);
    check_blend(HEARTH_PHOTO_BLEND_MULTIPLY, s, b, 100, {107, 42, 123, 255}, 128);
    check_blend(HEARTH_PHOTO_BLEND_SCREEN, s, b, 100, {173, 98, 222, 255}, 128);
    check_blend(HEARTH_PHOTO_BLEND_OVERLAY, s, b, 100, {154, 54, 207, 255}, 128);
    check_blend(HEARTH_PHOTO_BLEND_SOFT_LIGHT, s, b, 100, {136, 55, 208, 255}, 128);
    check_blend(HEARTH_PHOTO_BLEND_DARKEN, s, b, 100, {120, 60, 125, 255}, 128);
    check_blend(HEARTH_PHOTO_BLEND_LIGHTEN, s, b, 100, {160, 80, 220, 255}, 128);
    // The mask term rounds: S = (200*70*66 + 127)/255 = 924127/255 -> 3624
    // (a floor would give 3623 and alpha 173 instead of 174).
    check_blend(HEARTH_PHOTO_BLEND_NORMAL, s4, {120, 60, 220, 160}, 70, {137, 68, 180, 174}, 66);
    check_blend(HEARTH_PHOTO_BLEND_MULTIPLY, s4, {120, 60, 220, 160}, 70, {123, 58, 180, 174}, 66);
    // Mask 0 and a clear backdrop: nothing / plain source colour for every mode.
    for (uint32_t mode = HEARTH_PHOTO_BLEND_NORMAL; mode <= HEARTH_PHOTO_BLEND_LIGHTEN; ++mode) {
        check_blend(mode, s, b, 100, {120, 60, 220, 255}, 0);
        check_blend(mode, s, {9, 9, 9, 0}, 100, {200, 100, 30, 255});
        check_blend(mode, {255, 255, 255, 0}, {1, 2, 3, 77}, 100, {1, 2, 3, 77});
    }
}

bool blend_equals_composite(Random& random) {
    const uint32_t width = 1 + random.below(9), height = 1 + random.below(9);
    const uint32_t layer_width = 1 + random.below(9), layer_height = 1 + random.below(9);
    Image destination(width, height, random.below(3) * 4 + random.below(4), random);
    const Image layer(layer_width, layer_height, random.below(3) * 3, random);
    const uint32_t opacity_choice = random.below(10);
    const uint32_t opacity = opacity_choice == 0 ? 0 : opacity_choice == 1 ? 100 : random.below(101);
    const auto x = static_cast<int32_t>(random.below(21)) - 10;
    const auto y = static_cast<int32_t>(random.below(21)) - 10;
    Image copy = destination;
    const HearthPhotoView layer_view = layer.view();

    HearthPhotoMutableView composite_view = copy.mutable_view();
    const HearthPhotoCompositeRequest composite{sizeof(HearthPhotoCompositeRequest),
        HEARTH_PHOTO_COMPOSITE_ABI, &layer_view, HEARTH_PHOTO_RGBA8888_SRGB_STRAIGHT,
        HEARTH_PHOTO_COMPOSITE_SOURCE_OVER, HEARTH_PHOTO_ALPHA_PREMULTIPLIED, opacity, x, y};
    HearthBytes error{};
    CHECK(hearth_photo_composite(&composite_view, &composite, &error) == HEARTH_OK);

    const HearthPhotoMutableView blend_view = destination.mutable_view();
    Mask opaque(layer_width, layer_height, random.below(3), 255);
    const HearthPhotoMaskView opaque_view = opaque.view();
    Image masked = destination;
    const auto request = blend_request(&layer_view, nullptr, HEARTH_PHOTO_BLEND_NORMAL, opacity, x, y);
    CHECK(hearth_photo_blend(&blend_view, &request, &error) == HEARTH_OK);
    const HearthPhotoMutableView masked_view = masked.mutable_view();
    const auto masked_request = blend_request(&layer_view, &opaque_view, HEARTH_PHOTO_BLEND_NORMAL,
                                              opacity, x, y);
    CHECK(hearth_photo_blend(&masked_view, &masked_request, &error) == HEARTH_OK);
    CHECK(masked.bytes == copy.bytes);
    return destination.bytes == copy.bytes;
}

void check_mask_identities(Random& random) {
    for (int round = 0; round < 300; ++round) {
        const uint32_t mode = 1 + random.below(7);
        const uint32_t width = 1 + random.below(6), height = 1 + random.below(6);
        const Image start(width, height, random.below(2) * 4, random);
        const Image layer(width, height, 0, random);
        const HearthPhotoView layer_view = layer.view();
        const uint32_t opacity = random.below(101);
        const auto x = static_cast<int32_t>(random.below(5)) - 2;
        const auto y = static_cast<int32_t>(random.below(5)) - 2;
        HearthBytes error{};
        // Mask 255 equals no mask, for every mode.
        Image unmasked = start, full = start;
        const Mask all(width, height, random.below(3), 255);
        const HearthPhotoMaskView all_view = all.view();
        const HearthPhotoMutableView unmasked_view = unmasked.mutable_view();
        const HearthPhotoMutableView full_view = full.mutable_view();
        auto request = blend_request(&layer_view, nullptr, mode, opacity, x, y);
        CHECK(hearth_photo_blend(&unmasked_view, &request, &error) == HEARTH_OK);
        request.mask = &all_view;
        CHECK(hearth_photo_blend(&full_view, &request, &error) == HEARTH_OK);
        CHECK(unmasked.bytes == full.bytes);
        // Mask 0 changes nothing, for every mode.
        Image hidden = start;
        const Mask none(width, height, 1, 0);
        const HearthPhotoMaskView none_view = none.view();
        const HearthPhotoMutableView hidden_view = hidden.mutable_view();
        request.mask = &none_view;
        CHECK(hearth_photo_blend(&hidden_view, &request, &error) == HEARTH_OK);
        CHECK(hidden.bytes == start.bytes);
    }
}

void check_blend_clipping_and_rejections() {
    // A 2x2 layer at (-1, 1) over a padded 3x2 destination covers only (0, 1).
    uint8_t canvas[] = {
        1, 1, 1, 255,  2, 2, 2, 255,  3, 3, 3, 255,  77, 77, 77, 77,
        4, 4, 4, 255,  5, 5, 5, 255,  6, 6, 6, 255,  88, 88, 88, 88,
    };
    uint8_t before[sizeof(canvas)];
    std::memcpy(before, canvas, sizeof(canvas));
    const uint8_t patch[] = {
        10, 10, 10, 255,  20, 20, 20, 255,  99, 99, 99, 99,
        30, 30, 30, 255,  40, 40, 40, 255,  99, 99, 99, 99,
    };
    const HearthPhotoView layer{sizeof(HearthPhotoView), patch, sizeof(patch), 2, 2, 12};
    HearthPhotoMutableView destination{sizeof(HearthPhotoMutableView), canvas, sizeof(canvas), 3, 2, 16};
    const uint8_t mask_bytes[] = {255, 255, 7, 255, 255, 7};  // stride 3, one padding byte
    const HearthPhotoMaskView mask{sizeof(HearthPhotoMaskView), mask_bytes, sizeof(mask_bytes), 2, 2, 3};
    auto request = blend_request(&layer, &mask, HEARTH_PHOTO_BLEND_MULTIPLY, 100, -1, 1);
    HearthBytes error{};
    CHECK(hearth_photo_blend(&destination, &request, &error) == HEARTH_OK);
    // Multiply of layer pixel (1,0) = 20 over 4: 20*4/255 = 0.31 -> 0.
    CHECK(canvas[16] == 0 && canvas[17] == 0 && canvas[18] == 0 && canvas[19] == 255);
    canvas[16] = before[16]; canvas[17] = before[17]; canvas[18] = before[18];
    CHECK(std::memcmp(canvas, before, sizeof(canvas)) == 0);
    const int32_t outside[][2] = {{3, 0}, {0, 2}, {-2, 0}, {0, -2},
                                  {INT32_MAX, INT32_MAX}, {INT32_MIN, INT32_MIN}};
    for (const auto& offset : outside) {
        request = blend_request(&layer, &mask, HEARTH_PHOTO_BLEND_SCREEN, 100, offset[0], offset[1]);
        CHECK(hearth_photo_blend(&destination, &request, &error) == HEARTH_OK);
        CHECK(std::memcmp(canvas, before, sizeof(canvas)) == 0);
    }

    // Every refusal leaves the destination untouched and explains itself.
    struct Refusal { HearthPhotoBlendRequest request; HearthStatus status; const char* text; };
    const HearthPhotoMaskView wrong_size{sizeof(HearthPhotoMaskView), mask_bytes, sizeof(mask_bytes), 2, 1, 3};
    const HearthPhotoMaskView short_struct{sizeof(HearthPhotoMaskView) - 1, mask_bytes, sizeof(mask_bytes), 2, 2, 3};
    const HearthPhotoMaskView short_bytes{sizeof(HearthPhotoMaskView), mask_bytes, 4, 2, 2, 3};
    const HearthPhotoMaskView aliased_mask{sizeof(HearthPhotoMaskView), canvas + 1, 6, 2, 2, 3};
    const HearthPhotoView aliased_layer{sizeof(HearthPhotoView), canvas + 16, 16, 2, 2, 8};
    const HearthPhotoView huge{sizeof(HearthPhotoView), patch, 16384u * 4u * 800u, 16384, 800, 16384u * 4u};
    const HearthPhotoView too_wide{sizeof(HearthPhotoView), patch, 16385u * 4u, 16385, 1, 16385u * 4u};
    Refusal refusals[] = {
        {blend_request(&layer, nullptr, 0, 50, 0, 0), HEARTH_INVALID_ARGUMENT, "Unknown blend mode"},
        {blend_request(&layer, nullptr, 8, 50, 0, 0), HEARTH_INVALID_ARGUMENT, "Unknown blend mode"},
        {blend_request(&layer, nullptr, 1, 101, 0, 0), HEARTH_INVALID_ARGUMENT, "opacity"},
        {blend_request(&layer, &wrong_size, 1, 50, 0, 0), HEARTH_INVALID_ARGUMENT, "layer-sized mask"},
        {blend_request(&layer, &short_struct, 1, 50, 0, 0), HEARTH_INVALID_ARGUMENT, "layer-sized mask"},
        {blend_request(&layer, &short_bytes, 1, 50, 0, 0), HEARTH_INVALID_ARGUMENT, "layer-sized mask"},
        {blend_request(&layer, &aliased_mask, 1, 50, 0, 0), HEARTH_INVALID_ARGUMENT, "share memory"},
        {blend_request(&aliased_layer, nullptr, 1, 50, 0, 0), HEARTH_INVALID_ARGUMENT, "share memory"},
        {blend_request(nullptr, nullptr, 1, 50, 0, 0), HEARTH_INVALID_ARGUMENT, "12 MP"},
        {blend_request(&huge, nullptr, 1, 50, 0, 0), HEARTH_INVALID_ARGUMENT, "12 MP"},
        {blend_request(&too_wide, nullptr, 1, 50, 0, 0), HEARTH_INVALID_ARGUMENT, "16,384"},
    };
    for (auto& refusal : refusals) {
        CHECK(hearth_photo_blend(&destination, &refusal.request, &error) == refusal.status);
        CHECK(error.data && std::strstr(reinterpret_cast<char*>(error.data), refusal.text));
        hearth_bytes_release(&error);
        CHECK(std::memcmp(canvas, before, sizeof(canvas)) == 0);
    }
    request = blend_request(&layer, nullptr, 1, 50, 0, 0);
    request.abi_version = 2;
    CHECK(hearth_photo_blend(&destination, &request, &error) == HEARTH_ABI_MISMATCH);
    hearth_bytes_release(&error);
    request.abi_version = HEARTH_PHOTO_BLEND_ABI;
    request.struct_size = sizeof(HearthPhotoBlendRequest) - 1;
    CHECK(hearth_photo_blend(&destination, &request, &error) == HEARTH_ABI_MISMATCH);
    hearth_bytes_release(&error);
    request.struct_size = sizeof(HearthPhotoBlendRequest);
    CHECK(hearth_photo_blend(nullptr, &request, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    CHECK(hearth_photo_blend(&destination, nullptr, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    CHECK(hearth_photo_blend(&destination, &request, nullptr) == HEARTH_INVALID_ARGUMENT);
    destination.byte_length = 27;  // Two 16-byte-stride rows need 16 + 12 bytes.
    CHECK(hearth_photo_blend(&destination, &request, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    destination.byte_length = sizeof(canvas);
    destination.struct_size = sizeof(HearthPhotoMutableView) - 1;
    CHECK(hearth_photo_blend(&destination, &request, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    CHECK(std::memcmp(canvas, before, sizeof(canvas)) == 0);
}

// ---------------------------------------------------------------------------
// Stroke

HearthPhotoStrokeRequest stroke_request(uint32_t mode, const std::vector<int32_t>& points,
        uint32_t radius_px16, uint32_t hardness, uint32_t opacity,
        uint8_t r = 0, uint8_t g = 0, uint8_t b = 0, uint8_t a = 0) {
    HearthPhotoStrokeRequest request{sizeof(HearthPhotoStrokeRequest), HEARTH_PHOTO_STROKE_ABI,
        mode, points.data(), static_cast<uint32_t>(points.size() / 2), radius_px16, hardness,
        opacity, {r, g, b, a}};
    return request;
}

int32_t centre(int32_t pixel) { return 16 * pixel + 8; }

Mask stroke_mask(uint32_t width, uint32_t height, const HearthPhotoStrokeRequest& request,
                 uint8_t fill = 0, size_t padding = 0) {
    Mask mask(width, height, padding, fill);
    const HearthPhotoMaskMutableView view = mask.mutable_view();
    HearthBytes error{};
    CHECK(hearth_photo_stroke_mask(&view, &request, &error) == HEARTH_OK);
    CHECK(error.data == nullptr);
    return mask;
}

void check_disc_coverage() {
    // A disc of radius 4 px at the centre of pixel (10, 10) on a clear mask;
    // MASK PAINT from 0 stores the coverage itself: 0 + (255*a + 127)/255 = a.
    const std::vector<int32_t> point = {centre(10), centre(10)};
    struct Spot { uint32_t x, y; uint8_t hardness0, hardness50, hardness100; };
    // d = 0, 2, 3, 4 (= r), 5, sqrt(8) = 2.83, sqrt(18) = 4.24 px.
    // Hardness 0:  f = (4-d)/4 -> 255, 127.5+.5 -> 128, 63.75+.5 -> 64, 0, 0, 74.69+.5 -> 75, 0.
    // Hardness 50: h = 2 -> 255, 255, (4-3)/2 -> 128, 0, 0, 149.37+.5 -> 149, 0.
    // Hardness 100: h = r, and d <= h wins at d == r -> 255 through d = 4.
    const Spot spots[] = {
        {10, 10, 255, 255, 255}, {12, 10, 128, 255, 255}, {10, 13, 64, 128, 255},
        {14, 10, 0, 0, 255}, {6, 10, 0, 0, 255}, {15, 10, 0, 0, 0}, {12, 12, 75, 149, 255},
        {8, 8, 75, 149, 255}, {13, 13, 0, 0, 0}, {0, 0, 0, 0, 0},
    };
    const Mask soft = stroke_mask(21, 21, stroke_request(HEARTH_PHOTO_STROKE_PAINT, point, 64, 0, 100));
    const Mask medium = stroke_mask(21, 21, stroke_request(HEARTH_PHOTO_STROKE_PAINT, point, 64, 50, 100));
    const Mask hard = stroke_mask(21, 21, stroke_request(HEARTH_PHOTO_STROKE_PAINT, point, 64, 100, 100));
    for (const auto& spot : spots) {
        CHECK(soft.at(spot.x, spot.y) == spot.hardness0);
        CHECK(medium.at(spot.x, spot.y) == spot.hardness50);
        CHECK(hard.at(spot.x, spot.y) == spot.hardness100);
    }
    // Hardness 100 covers exactly the pixel centres within 4 px: 49 of them.
    size_t covered = 0;
    for (uint8_t value : hard.values) covered += value != 0;
    CHECK(covered == 49);
    // Opacity scales the maximum: 255*0.5 = 127.5 rounds half up to 128.
    const Mask half = stroke_mask(21, 21, stroke_request(HEARTH_PHOTO_STROKE_PAINT, point, 64, 100, 50));
    CHECK(half.at(10, 10) == 128 && half.at(14, 10) == 128 && half.at(15, 10) == 0);
    // A radius of half a pixel off a pixel centre still reaches that centre
    // only when d <= r: the point sits 0.5 px left of (3,3)'s centre.
    const std::vector<int32_t> offset = {centre(3) - 8, centre(3)};
    const Mask tiny = stroke_mask(8, 8, stroke_request(HEARTH_PHOTO_STROKE_PAINT, offset, 8, 100, 100));
    CHECK(tiny.at(3, 3) == 255 && tiny.at(2, 3) == 255 && tiny.at(4, 3) == 0 && tiny.at(3, 2) == 0);
}

// Exact integer capsule membership: is squared distance (1/16 px units) from
// pixel centre p to segment a-b <= r^2? Compares L2*|p-a|^2 - dot^2 <= r^2*L2.
int capsule_side(int64_t px, int64_t py, int64_t ax, int64_t ay, int64_t bx, int64_t by, int64_t r) {
    const int64_t dx = bx - ax, dy = by - ay, qx = px - ax, qy = py - ay;
    const int64_t length = dx * dx + dy * dy;
    const int64_t dot = qx * dx + qy * dy;
    __int128 lhs, rhs;
    if (length == 0 || dot <= 0) {
        lhs = static_cast<__int128>(qx) * qx + static_cast<__int128>(qy) * qy;
        rhs = static_cast<__int128>(r) * r;
    } else if (dot >= length) {
        const int64_t ex = px - bx, ey = py - by;
        lhs = static_cast<__int128>(ex) * ex + static_cast<__int128>(ey) * ey;
        rhs = static_cast<__int128>(r) * r;
    } else {
        lhs = static_cast<__int128>(length) * (qx * qx + qy * qy) - static_cast<__int128>(dot) * dot;
        rhs = static_cast<__int128>(r) * r * length;
    }
    return lhs < rhs ? -1 : lhs > rhs ? 1 : 0;
}

void check_line_capsule() {
    const uint32_t width = 40, height = 30;
    struct Line { std::vector<int32_t> points; uint32_t radius; };
    const Line lines[] = {
        {{centre(5), centre(10), centre(15), centre(10)}, 32},             // horizontal, r = 2
        {{3 * 16 + 5, 4 * 16 + 11, 33 * 16 + 2, 22 * 16 + 13}, 45},      // diagonal, r = 2.8125
        {{20 * 16, -5 * 16, 21 * 16 + 3, 40 * 16}, 20},                   // leaves the target
    };
    for (const auto& line : lines) {
        const auto request = stroke_request(HEARTH_PHOTO_STROKE_PAINT, line.points, line.radius, 100, 100);
        const Mask mask = stroke_mask(width, height, request, 0, 3);
        size_t inside = 0;
        for (uint32_t y = 0; y < height; ++y) {
            for (uint32_t x = 0; x < width; ++x) {
                const int side = capsule_side(centre(x), centre(y), line.points[0], line.points[1],
                                              line.points[2], line.points[3], line.radius);
                if (side < 0) { CHECK(mask.at(x, y) == 255); ++inside; }
                if (side > 0) CHECK(mask.at(x, y) == 0);
            }
            for (size_t pad = width; pad < mask.stride; ++pad) CHECK(mask.values[y * mask.stride + pad] == 0);
        }
        CHECK(inside > 20);
    }
    // The horizontal capsule, by hand: rows 8..12 for columns 5..15 (d <= 2
    // vertically; d == r counts at hardness 100), plus round caps.
    const Mask hand = stroke_mask(width, height, stroke_request(HEARTH_PHOTO_STROKE_PAINT,
        lines[0].points, 32, 100, 100));
    CHECK(hand.at(5, 8) == 255 && hand.at(15, 12) == 255 && hand.at(10, 7) == 0);
    CHECK(hand.at(3, 10) == 255 && hand.at(17, 10) == 255 && hand.at(2, 10) == 0);
    CHECK(hand.at(3, 9) == 0 && hand.at(4, 9) == 255 && hand.at(18, 10) == 0);
}

// Brute force over the whole target: nearest-segment distance for every pixel
// with the same double arithmetic the header specifies.
std::vector<uint8_t> brute_force(uint32_t width, uint32_t height, const std::vector<int32_t>& points,
                                 uint32_t radius_px16, uint32_t hardness, uint32_t opacity) {
    std::vector<uint8_t> coverage(static_cast<size_t>(width) * height, 0);
    const double r = radius_px16, h = r * hardness / 100.0;
    const size_t count = points.size() / 2;
    for (uint32_t y = 0; y < height; ++y) {
        for (uint32_t x = 0; x < width; ++x) {
            double best = INFINITY;
            for (size_t s = 0; s < (count == 1 ? 1 : count - 1); ++s) {
                const size_t n = count == 1 ? s : s + 1;
                const double dx = static_cast<double>(static_cast<int64_t>(points[2 * n]) - points[2 * s]);
                const double dy = static_cast<double>(static_cast<int64_t>(points[2 * n + 1]) - points[2 * s + 1]);
                const double px = static_cast<double>(centre(x) - static_cast<int64_t>(points[2 * s]));
                const double py = static_cast<double>(centre(y) - static_cast<int64_t>(points[2 * s + 1]));
                const double length = dx * dx + dy * dy;
                double ex = px, ey = py;
                if (length > 0.0) {
                    const double t = std::fmin(1.0, std::fmax(0.0, (px * dx + py * dy) / length));
                    ex = px - t * dx;
                    ey = py - t * dy;
                }
                best = std::fmin(best, std::sqrt(ex * ex + ey * ey));
            }
            const double f = best <= h ? 1.0 : best >= r ? 0.0 : (r - best) / (r - h);
            coverage[static_cast<size_t>(y) * width + x] =
                static_cast<uint8_t>(std::floor(255.0 * f * opacity / 100.0 + 0.5));
        }
    }
    return coverage;
}

void check_stroke_against_brute_force(Random& random) {
    for (int round = 0; round < 150; ++round) {
        const uint32_t width = 1 + random.below(48), height = 1 + random.below(48);
        std::vector<int32_t> points;
        const uint32_t count = 1 + random.below(12);
        for (uint32_t i = 0; i < count; ++i) {
            points.push_back(static_cast<int32_t>(random.below((width + 16) * 16)) - 128);
            points.push_back(static_cast<int32_t>(random.below((height + 16) * 16)) - 128);
        }
        const uint32_t radius = 8 + random.below(200);
        const uint32_t hardness = random.below(3) == 0 ? 100 : random.below(101);
        const uint32_t opacity = 1 + random.below(100);
        const auto request = stroke_request(HEARTH_PHOTO_STROKE_PAINT, points, radius, hardness, opacity);
        const Mask mask = stroke_mask(width, height, request, 0, random.below(3));
        const auto expected = brute_force(width, height, points, radius, hardness, opacity);
        for (uint32_t y = 0; y < height; ++y)
            for (uint32_t x = 0; x < width; ++x)
                CHECK(mask.at(x, y) == expected[static_cast<size_t>(y) * width + x]);
    }
}

void check_no_self_accumulation() {
    const std::vector<int32_t> simple = {centre(4), centre(6), centre(20), centre(9), centre(12), centre(18)};
    const std::vector<int32_t> doubled = {centre(4), centre(6), centre(20), centre(9), centre(12), centre(18),
                                          centre(20), centre(9), centre(4), centre(6), centre(4), centre(6),
                                          centre(20), centre(9), centre(12), centre(18)};
    for (uint32_t hardness : {0u, 35u, 100u}) {
        const Mask once = stroke_mask(26, 24, stroke_request(HEARTH_PHOTO_STROKE_PAINT, simple, 70, hardness, 60), 40);
        const Mask again = stroke_mask(26, 24, stroke_request(HEARTH_PHOTO_STROKE_PAINT, doubled, 70, hardness, 60), 40);
        CHECK(once.values == again.values);
        // Dense repeated dabs on one spot equal a single dab.
        const std::vector<int32_t> dab = {centre(9), centre(9)};
        const std::vector<int32_t> dabs = {centre(9), centre(9), centre(9), centre(9), centre(9), centre(9)};
        const Mask one = stroke_mask(20, 20, stroke_request(HEARTH_PHOTO_STROKE_ERASE, dab, 60, hardness, 70), 200);
        const Mask many = stroke_mask(20, 20, stroke_request(HEARTH_PHOTO_STROKE_ERASE, dabs, 60, hardness, 70), 200);
        CHECK(one.values == many.values);
    }
    // The same on RGBA with a translucent brush colour.
    const uint8_t base[4] = {10, 200, 30, 180};
    Image first(26, 24, base), second(26, 24, base);
    HearthBytes error{};
    auto request = stroke_request(HEARTH_PHOTO_STROKE_PAINT, simple, 70, 20, 80, 250, 20, 90, 160);
    const HearthPhotoMutableView first_view = first.mutable_view();
    CHECK(hearth_photo_stroke_rgba(&first_view, &request, &error) == HEARTH_OK);
    request = stroke_request(HEARTH_PHOTO_STROKE_PAINT, doubled, 70, 20, 80, 250, 20, 90, 160);
    const HearthPhotoMutableView second_view = second.mutable_view();
    CHECK(hearth_photo_stroke_rgba(&second_view, &request, &error) == HEARTH_OK);
    CHECK(first.bytes == second.bytes);
}

void check_stroke_pixel_rules() {
    const std::vector<int32_t> point = {centre(2), centre(2)};
    HearthBytes error{};
    // RGBA PAINT at coverage 128 (hardness 100, opacity 50): alpha' =
    // (255*128 + 127)/255 = 128 -> S = 12800, the mask-128 NORMAL case.
    const uint8_t blue[4] = {0, 0, 255, 255};
    Image paint(5, 5, blue);
    auto request = stroke_request(HEARTH_PHOTO_STROKE_PAINT, point, 8, 100, 50, 255, 0, 0, 255);
    HearthPhotoMutableView view = paint.mutable_view();
    CHECK(hearth_photo_stroke_rgba(&view, &request, &error) == HEARTH_OK);
    CHECK(paint.at(2, 2)[0] == 128 && paint.at(2, 2)[1] == 0 && paint.at(2, 2)[2] == 127 &&
          paint.at(2, 2)[3] == 255);
    CHECK(std::memcmp(paint.at(1, 2), blue, 4) == 0 && std::memcmp(paint.at(3, 2), blue, 4) == 0);
    // Onto clear pixels the brush colour arrives straight: alpha' = (128*255+127)/255 = 128.
    const uint8_t clear[4] = {0, 0, 0, 0};
    Image fresh(5, 5, clear);
    request = stroke_request(HEARTH_PHOTO_STROKE_PAINT, point, 8, 100, 100, 30, 60, 90, 128);
    view = fresh.mutable_view();
    CHECK(hearth_photo_stroke_rgba(&view, &request, &error) == HEARTH_OK);
    CHECK(fresh.at(2, 2)[0] == 30 && fresh.at(2, 2)[1] == 60 && fresh.at(2, 2)[2] == 90 &&
          fresh.at(2, 2)[3] == 128);
    // A fully transparent brush colour changes nothing.
    Image unchanged(5, 5, blue);
    request = stroke_request(HEARTH_PHOTO_STROKE_PAINT, point, 64, 0, 100, 255, 255, 255, 0);
    view = unchanged.mutable_view();
    CHECK(hearth_photo_stroke_rgba(&view, &request, &error) == HEARTH_OK);
    CHECK(unchanged.bytes == Image(5, 5, blue).bytes);

    // RGBA ERASE: a = 128 -> alpha (200*127 + 127)/255 = 100, colour kept;
    // a = 255 -> alpha 0 and canonical 0,0,0,0.
    const uint8_t tan[4] = {10, 20, 30, 200};
    Image erase(5, 5, tan);
    request = stroke_request(HEARTH_PHOTO_STROKE_ERASE, point, 8, 100, 50, 1, 2, 3, 4);
    view = erase.mutable_view();
    CHECK(hearth_photo_stroke_rgba(&view, &request, &error) == HEARTH_OK);
    CHECK(erase.at(2, 2)[0] == 10 && erase.at(2, 2)[1] == 20 && erase.at(2, 2)[2] == 30 &&
          erase.at(2, 2)[3] == 100);
    request = stroke_request(HEARTH_PHOTO_STROKE_ERASE, point, 8, 100, 100);
    CHECK(hearth_photo_stroke_rgba(&view, &request, &error) == HEARTH_OK);
    const uint8_t zero[4] = {0, 0, 0, 0};
    CHECK(std::memcmp(erase.at(2, 2), zero, 4) == 0);
    CHECK(std::memcmp(erase.at(2, 1), tan, 4) == 0);

    // MASK PAINT from 100 at a = 128: 100 + (155*128 + 127)/255 = 178.
    // MASK ERASE from 200 at a = 128: (200*127 + 127)/255 = 100.
    const auto half = stroke_request(HEARTH_PHOTO_STROKE_PAINT, point, 8, 100, 50);
    CHECK(stroke_mask(5, 5, half, 100).at(2, 2) == 178);
    const auto hide = stroke_request(HEARTH_PHOTO_STROKE_ERASE, point, 8, 100, 50);
    CHECK(stroke_mask(5, 5, hide, 200).at(2, 2) == 100);
    const auto full_hide = stroke_request(HEARTH_PHOTO_STROKE_ERASE, point, 8, 100, 100);
    CHECK(stroke_mask(5, 5, full_hide, 200).at(2, 2) == 0);
    const auto full_show = stroke_request(HEARTH_PHOTO_STROKE_PAINT, point, 8, 100, 100);
    CHECK(stroke_mask(5, 5, full_show, 3).at(2, 2) == 255);
}

void check_bounded_writes(Random& random) {
    // Padded RGBA target filled with noise; a small soft stroke must change
    // only pixels whose coverage is non-zero, all inside its bounding box.
    Image target(64, 48, 12, random);
    const Image before = target;
    const std::vector<int32_t> points = {centre(20) + 3, centre(20) - 5, centre(31), centre(26) + 7};
    const uint32_t radius = 52;  // 3.25 px
    const auto request = stroke_request(HEARTH_PHOTO_STROKE_ERASE, points, radius, 0, 100);
    const HearthPhotoMutableView view = target.mutable_view();
    HearthBytes error{};
    CHECK(hearth_photo_stroke_rgba(&view, &request, &error) == HEARTH_OK);
    const auto coverage = brute_force(64, 48, points, radius, 0, 100);
    size_t changed = 0;
    for (uint32_t y = 0; y < 48; ++y) {
        for (size_t byte = 0; byte < target.stride; ++byte) {
            const size_t index = y * target.stride + byte;
            const uint32_t x = static_cast<uint32_t>(byte / 4);
            const bool pixel = byte < 64 * 4;
            if (!pixel || coverage[y * 64 + x] == 0) {
                CHECK(target.bytes[index] == before.bytes[index]);
            } else {
                // Inside the box: centres within 3.25 px of the points' extent
                // x 20.69..31.5, y 20.19..26.94 -> columns 17..34, rows 17..29.
                CHECK(x >= 17 && x <= 34 && y >= 17 && y <= 29);
            }
            changed += target.bytes[index] != before.bytes[index];
        }
    }
    CHECK(changed > 0);

    // Clipped and far-away strokes: a disc hanging off the top-left corner
    // touches only the corner pixels; strokes wholly outside, including at
    // int32 extremes, succeed without writing.
    Mask corner(6, 6, 2, 0);
    const std::vector<int32_t> off = {-8, -8};
    const auto corner_request = stroke_request(HEARTH_PHOTO_STROKE_PAINT, off, 40, 100, 100);
    const HearthPhotoMaskMutableView corner_view = corner.mutable_view();
    CHECK(hearth_photo_stroke_mask(&corner_view, &corner_request, &error) == HEARTH_OK);
    // Centres within 2.5 px of (-0.5, -0.5): (0,0) 1.41, (1,0) 2.24, (1,1) 2.83.
    CHECK(corner.at(0, 0) == 255 && corner.at(1, 0) == 255 && corner.at(0, 1) == 255);
    CHECK(corner.at(1, 1) == 0 && corner.at(2, 0) == 0);
    const Mask empty(6, 6, 2, 0);
    Mask far = empty;
    struct Outside { std::vector<int32_t> points; uint32_t radius; };
    const Outside outside[] = {
        {{-200, -200}, 64},                                  // 18 px away, r = 4 px
        {{INT32_MAX, INT32_MAX}, 8192},
        {{INT32_MIN, INT32_MIN}, 8192},
        {{INT32_MIN, INT32_MIN, INT32_MIN, INT32_MAX}, 8192},  // x = -2^27 px, full height
        {{INT32_MIN, -20000, INT32_MAX, -20000}, 8192},        // y = -1250 px, full width
    };
    for (const auto& item : outside) {
        const auto far_request = stroke_request(HEARTH_PHOTO_STROKE_PAINT, item.points, item.radius, 0, 100);
        const HearthPhotoMaskMutableView far_view = far.mutable_view();
        CHECK(hearth_photo_stroke_mask(&far_view, &far_request, &error) == HEARTH_OK);
        CHECK(far.values == empty.values);
    }
    // A huge line through the target still covers the row it passes.
    const std::vector<int32_t> through = {INT32_MIN, centre(3), INT32_MAX, centre(3)};
    const auto through_request = stroke_request(HEARTH_PHOTO_STROKE_PAINT, through, 8, 100, 100);
    const HearthPhotoMaskMutableView through_view = far.mutable_view();
    CHECK(hearth_photo_stroke_mask(&through_view, &through_request, &error) == HEARTH_OK);
    for (uint32_t x = 0; x < 6; ++x)
        CHECK(far.at(x, 3) == 255 && far.at(x, 2) == 0 && far.at(x, 4) == 0);
    // The anti-diagonal x + y = -1 (1/16 px) from int32 corner to corner:
    // pixel (0,0)'s centre (8,8) is 17/sqrt(2) = 12.02 units away (inside
    // r = 16), (1,0) and (0,1) are 33/sqrt(2) = 23.3 away (outside).
    Mask diagonal = empty;
    const std::vector<int32_t> corner_to_corner = {INT32_MIN, INT32_MAX, INT32_MAX, INT32_MIN};
    const auto diagonal_request = stroke_request(HEARTH_PHOTO_STROKE_PAINT, corner_to_corner, 16, 100, 100);
    const HearthPhotoMaskMutableView diagonal_view = diagonal.mutable_view();
    CHECK(hearth_photo_stroke_mask(&diagonal_view, &diagonal_request, &error) == HEARTH_OK);
    size_t lit = 0;
    for (uint8_t value : diagonal.values) lit += value != 0;
    CHECK(diagonal.at(0, 0) == 255 && lit == 1);
}

void check_stroke_rejections() {
    const uint8_t fill[4] = {5, 6, 7, 8};
    Image target(4, 4, fill);
    const Image before = target;
    Mask mask(4, 4, 1, 9);
    const Mask mask_before = mask;
    HearthPhotoMutableView view = target.mutable_view();
    HearthPhotoMaskMutableView mask_view = mask.mutable_view();
    const std::vector<int32_t> point = {centre(1), centre(1)};
    const std::vector<int32_t> too_many(2 * 4097, 16);
    HearthBytes error{};
    struct Refusal { HearthPhotoStrokeRequest request; HearthStatus status; const char* text; };
    auto base = stroke_request(HEARTH_PHOTO_STROKE_PAINT, point, 16, 50, 50, 1, 2, 3, 4);
    std::vector<Refusal> refusals;
    auto add = [&](HearthStatus status, const char* text, auto change) {
        HearthPhotoStrokeRequest request = base;
        change(request);
        refusals.push_back({request, status, text});
    };
    add(HEARTH_ABI_MISMATCH, "ABI", [](auto& r) { r.abi_version = 2; });
    add(HEARTH_ABI_MISMATCH, "ABI", [](auto& r) { r.struct_size = sizeof(HearthPhotoStrokeRequest) - 1; });
    add(HEARTH_INVALID_ARGUMENT, "mode", [](auto& r) { r.mode = 0; });
    add(HEARTH_INVALID_ARGUMENT, "mode", [](auto& r) { r.mode = 3; });
    add(HEARTH_INVALID_ARGUMENT, "points", [](auto& r) { r.points = nullptr; });
    add(HEARTH_INVALID_ARGUMENT, "points", [](auto& r) { r.point_count = 0; });
    add(HEARTH_INVALID_ARGUMENT, "points", [&](auto& r) { r.points = too_many.data(); r.point_count = 4097; });
    add(HEARTH_INVALID_ARGUMENT, "radius", [](auto& r) { r.radius_px16 = 7; });
    add(HEARTH_INVALID_ARGUMENT, "radius", [](auto& r) { r.radius_px16 = 8193; });
    add(HEARTH_INVALID_ARGUMENT, "hardness", [](auto& r) { r.hardness_percent = 101; });
    add(HEARTH_INVALID_ARGUMENT, "opacity", [](auto& r) { r.opacity_percent = 0; });
    add(HEARTH_INVALID_ARGUMENT, "opacity", [](auto& r) { r.opacity_percent = 101; });
    for (const auto& refusal : refusals) {
        CHECK(hearth_photo_stroke_rgba(&view, &refusal.request, &error) == refusal.status);
        CHECK(error.data && std::strstr(reinterpret_cast<char*>(error.data), refusal.text));
        hearth_bytes_release(&error);
        CHECK(hearth_photo_stroke_mask(&mask_view, &refusal.request, &error) == refusal.status);
        CHECK(error.data && std::strstr(reinterpret_cast<char*>(error.data), refusal.text));
        hearth_bytes_release(&error);
    }
    // Upper bounds are accepted: 4096 points, radius 8192, hardness 100.
    auto edge = base;
    edge.points = too_many.data();
    edge.point_count = 4096;
    edge.radius_px16 = 8192;
    edge.hardness_percent = 100;
    edge.opacity_percent = 100;
    Image big(4, 4, fill);
    HearthPhotoMutableView big_view = big.mutable_view();
    CHECK(hearth_photo_stroke_rgba(&big_view, &edge, &error) == HEARTH_OK);
    // Brush (1,2,3,4) at a = 255: S = 400 over (5,6,7,8): alpha 12.37 -> 12,
    // R = (255*1*400 + 5*8*25100)/302800 = 3.65 -> 4, G 4.65 -> 5, B 5.65 -> 6.
    for (uint32_t y = 0; y < 4; ++y)
        for (uint32_t x = 0; x < 4; ++x)
            CHECK(big.at(x, y)[0] == 4 && big.at(x, y)[1] == 5 && big.at(x, y)[2] == 6 &&
                  big.at(x, y)[3] == 12);

    // Points inside the target's own bytes are refused.
    auto aliased = base;
    aliased.points = reinterpret_cast<const int32_t*>(target.bytes.data());
    aliased.point_count = 1;
    CHECK(hearth_photo_stroke_rgba(&view, &aliased, &error) == HEARTH_INVALID_ARGUMENT);
    CHECK(std::strstr(reinterpret_cast<char*>(error.data), "share memory"));
    hearth_bytes_release(&error);
    auto aliased_mask = base;
    aliased_mask.points = reinterpret_cast<const int32_t*>(mask.values.data());
    aliased_mask.point_count = 1;
    CHECK(hearth_photo_stroke_mask(&mask_view, &aliased_mask, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    // Invalid targets, missing arguments and a NULL error slot.
    view.byte_length = 63;
    CHECK(hearth_photo_stroke_rgba(&view, &base, &error) == HEARTH_INVALID_ARGUMENT);
    CHECK(std::strstr(reinterpret_cast<char*>(error.data), "RGBA image"));
    hearth_bytes_release(&error);
    view.byte_length = target.bytes.size();
    mask_view.row_stride = 3;
    CHECK(hearth_photo_stroke_mask(&mask_view, &base, &error) == HEARTH_INVALID_ARGUMENT);
    CHECK(std::strstr(reinterpret_cast<char*>(error.data), "valid mask"));
    hearth_bytes_release(&error);
    mask_view.row_stride = 5;
    mask_view.struct_size = sizeof(HearthPhotoMaskMutableView) - 1;
    CHECK(hearth_photo_stroke_mask(&mask_view, &base, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    mask_view.struct_size = sizeof(HearthPhotoMaskMutableView);
    HearthPhotoMaskMutableView huge_mask{sizeof(HearthPhotoMaskMutableView), mask.values.data(),
        16384u * 800u, 16384, 800, 16384};
    CHECK(hearth_photo_stroke_mask(&huge_mask, &base, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    CHECK(hearth_photo_stroke_rgba(nullptr, &base, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    CHECK(hearth_photo_stroke_rgba(&view, nullptr, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    CHECK(hearth_photo_stroke_mask(nullptr, &base, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    CHECK(hearth_photo_stroke_rgba(&view, &base, nullptr) == HEARTH_INVALID_ARGUMENT);
    CHECK(hearth_photo_stroke_mask(&mask_view, &base, nullptr) == HEARTH_INVALID_ARGUMENT);
    CHECK(target.bytes == before.bytes);
    CHECK(mask.values == mask_before.values);
}
}

int main() {
    Random random{20260929u};
    check_blend_spot_values();
    int equal = 0;
    for (int round = 0; round < 3000; ++round) equal += blend_equals_composite(random);
    CHECK(equal == 3000);
    check_mask_identities(random);
    check_blend_clipping_and_rejections();

    check_disc_coverage();
    check_line_capsule();
    check_stroke_against_brute_force(random);
    check_no_self_accumulation();
    check_stroke_pixel_rules();
    check_bounded_writes(random);
    check_stroke_rejections();
    std::puts("photo_layers_contract: ok");
}

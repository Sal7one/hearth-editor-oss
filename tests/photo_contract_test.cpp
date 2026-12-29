#include "hearth/photo.h"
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
HearthPhotoCompositeRequest composite_request(const HearthPhotoView* layer,
        uint32_t opacity, int32_t x, int32_t y) {
    return HearthPhotoCompositeRequest{sizeof(HearthPhotoCompositeRequest),
        HEARTH_PHOTO_COMPOSITE_ABI, layer, HEARTH_PHOTO_RGBA8888_SRGB_STRAIGHT,
        HEARTH_PHOTO_COMPOSITE_SOURCE_OVER, HEARTH_PHOTO_ALPHA_PREMULTIPLIED,
        opacity, x, y};
}

// One layer pixel over one destination pixel; expected values come from an
// independent exact-fraction implementation of the OpenJDK AlphaComposite
// SRC_OVER equations (see the layers source gate), not from this formula.
void check_pixel(const uint8_t (&source)[4], const uint8_t (&start)[4],
                 uint32_t opacity, const uint8_t (&expected)[4]) {
    uint8_t target[4];
    std::memcpy(target, start, 4);
    HearthPhotoView layer{sizeof(HearthPhotoView), source, 4, 1, 1, 4};
    HearthPhotoMutableView destination{sizeof(HearthPhotoMutableView), target, 4, 1, 1, 4};
    const auto request = composite_request(&layer, opacity, 0, 0);
    HearthBytes error{};
    CHECK(hearth_photo_composite(&destination, &request, &error) == HEARTH_OK);
    CHECK(error.data == nullptr);
    CHECK(std::memcmp(target, expected, 4) == 0);
}

void check_layer_composite() {
    // Opacity 0 / partial / 100 over an opaque destination.
    check_pixel({200, 100, 0, 255}, {100, 200, 50, 255}, 0, {100, 200, 50, 255});
    check_pixel({200, 100, 0, 255}, {100, 200, 50, 255}, 50, {150, 150, 25, 255});
    check_pixel({200, 100, 0, 255}, {100, 200, 50, 255}, 100, {200, 100, 0, 255});
    check_pixel({255, 255, 255, 255}, {0, 0, 0, 255}, 1, {3, 3, 3, 255});
    // Alpha edges: half-transparent layer over opaque, over clear, and both
    // translucent; the straight colour of a clear destination never bleeds in.
    check_pixel({255, 0, 0, 128}, {0, 0, 255, 255}, 100, {128, 0, 127, 255});
    check_pixel({255, 0, 0, 128}, {0, 0, 0, 0}, 100, {255, 0, 0, 128});
    check_pixel({255, 0, 0, 128}, {9, 9, 9, 0}, 40, {255, 0, 0, 51});
    check_pixel({10, 250, 60, 200}, {240, 30, 90, 100}, 70, {66, 196, 67, 185});
    check_pixel({0, 128, 255, 255}, {255, 255, 255, 64}, 33, {86, 171, 255, 127});
    // A fully transparent layer pixel, or a result that rounds to alpha 0,
    // keeps the destination bytes exactly.
    check_pixel({255, 255, 255, 0}, {1, 2, 3, 77}, 100, {1, 2, 3, 77});
    check_pixel({255, 255, 255, 1}, {7, 8, 9, 0}, 1, {7, 8, 9, 0});

    // Clipping with padded rows: a 2x2 opaque layer at (-1, 1) over a 3x2
    // destination covers only destination pixel (0, 1). Padding is untouched.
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
    HearthPhotoView layer{sizeof(HearthPhotoView), patch, sizeof(patch), 2, 2, 12};
    HearthPhotoMutableView destination{sizeof(HearthPhotoMutableView), canvas,
        sizeof(canvas), 3, 2, 16};
    auto request = composite_request(&layer, 100, -1, 1);
    HearthBytes error{};
    CHECK(hearth_photo_composite(&destination, &request, &error) == HEARTH_OK);
    CHECK(canvas[16] == 20 && canvas[17] == 20 && canvas[18] == 20 && canvas[19] == 255);
    canvas[16] = before[16]; canvas[17] = before[17]; canvas[18] = before[18];
    CHECK(std::memcmp(canvas, before, sizeof(canvas)) == 0);

    // Bottom-right overhang covers only (2, 1); a layer entirely outside is a
    // successful no-op, including extreme offsets that must not overflow.
    request = composite_request(&layer, 100, 2, 1);
    CHECK(hearth_photo_composite(&destination, &request, &error) == HEARTH_OK);
    CHECK(canvas[24] == 10 && canvas[27] == 255);
    CHECK(canvas[28] == 88);
    std::memcpy(canvas, before, sizeof(canvas));
    const int32_t outside[][2] = {{3, 0}, {0, 2}, {-2, 0}, {0, -2},
                                  {INT32_MAX, INT32_MAX}, {INT32_MIN, INT32_MIN}};
    for (const auto& offset : outside) {
        request = composite_request(&layer, 100, offset[0], offset[1]);
        CHECK(hearth_photo_composite(&destination, &request, &error) == HEARTH_OK);
        CHECK(std::memcmp(canvas, before, sizeof(canvas)) == 0);
    }

    // Invalid input changes nothing and reports why.
    request = composite_request(&layer, 101, 0, 0);
    CHECK(hearth_photo_composite(&destination, &request, &error) == HEARTH_INVALID_ARGUMENT);
    CHECK(std::strstr(reinterpret_cast<char*>(error.data), "Unsupported composite"));
    hearth_bytes_release(&error);
    uint32_t HearthPhotoCompositeRequest::* const policy[] = {
        &HearthPhotoCompositeRequest::pixel_format,
        &HearthPhotoCompositeRequest::mode,
        &HearthPhotoCompositeRequest::alpha,
    };
    for (auto field : policy) {
        request = composite_request(&layer, 50, 0, 0);
        request.*field = 99;
        CHECK(hearth_photo_composite(&destination, &request, &error) ==
              HEARTH_INVALID_ARGUMENT);
        hearth_bytes_release(&error);
    }
    request = composite_request(&layer, 50, 0, 0);
    request.abi_version = 2;
    CHECK(hearth_photo_composite(&destination, &request, &error) == HEARTH_ABI_MISMATCH);
    hearth_bytes_release(&error);
    request = composite_request(&layer, 50, 0, 0);
    request.struct_size = sizeof(HearthPhotoCompositeRequest) - 1;
    CHECK(hearth_photo_composite(&destination, &request, &error) == HEARTH_ABI_MISMATCH);
    hearth_bytes_release(&error);
    request = composite_request(nullptr, 50, 0, 0);
    CHECK(hearth_photo_composite(&destination, &request, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    request = composite_request(&layer, 50, 0, 0);
    CHECK(hearth_photo_composite(nullptr, &request, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    CHECK(hearth_photo_composite(&destination, &request, nullptr) == HEARTH_INVALID_ARGUMENT);
    // A short destination buffer, a layer aliasing the destination, and an
    // image over the 12 MP limit are all refused before any write.
    destination.byte_length = 27;  // Two 16-byte-stride rows need 16 + 12 bytes.
    CHECK(hearth_photo_composite(&destination, &request, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    destination.byte_length = sizeof(canvas);
    HearthPhotoView alias{sizeof(HearthPhotoView), canvas + 16, 16, 3, 1, 16};
    request = composite_request(&alias, 50, 0, 0);
    CHECK(hearth_photo_composite(&destination, &request, &error) == HEARTH_INVALID_ARGUMENT);
    CHECK(std::strstr(reinterpret_cast<char*>(error.data), "share memory"));
    hearth_bytes_release(&error);
    HearthPhotoView huge{sizeof(HearthPhotoView), patch, 16384u * 4u * 800u, 16384, 800,
                         16384u * 4u};
    request = composite_request(&huge, 50, 0, 0);
    CHECK(hearth_photo_composite(&destination, &request, &error) == HEARTH_INVALID_ARGUMENT);
    CHECK(std::strstr(reinterpret_cast<char*>(error.data), "12 MP"));
    hearth_bytes_release(&error);
    CHECK(std::memcmp(canvas, before, sizeof(canvas)) == 0);
}

// ---- hearth_photo_adjust ------------------------------------------------------
// Spot values come from an independent 60-digit Decimal (exposure) or exact
// Fraction (all other kinds) evaluation of the photo.h definitions, not from
// this implementation's integer/double code.

HearthPhotoAdjustRequest adjust_request(uint32_t kind, int32_t amount) {
    return HearthPhotoAdjustRequest{sizeof(HearthPhotoAdjustRequest),
        HEARTH_PHOTO_ADJUST_ABI, kind, amount};
}

// Runs one LUT kind over every code: R = v, G = 255 - v and B = 7v mod 256 must
// all pass through the same table; alpha = v ^ 0x5a must never change.
std::vector<int> adjust_table(uint32_t kind, int32_t amount) {
    uint8_t ramp[256 * 4];
    for (uint32_t v = 0; v < 256; ++v) {
        ramp[4 * v] = static_cast<uint8_t>(v);
        ramp[4 * v + 1] = static_cast<uint8_t>(255 - v);
        ramp[4 * v + 2] = static_cast<uint8_t>((7 * v) & 255);
        ramp[4 * v + 3] = static_cast<uint8_t>(v ^ 0x5a);
    }
    HearthPhotoMutableView image{sizeof(HearthPhotoMutableView), ramp, sizeof(ramp), 256, 1,
                                 sizeof(ramp)};
    const auto request = adjust_request(kind, amount);
    HearthBytes error{};
    CHECK(hearth_photo_adjust(&image, &request, &error) == HEARTH_OK);
    CHECK(error.data == nullptr);
    std::vector<int> table(256);
    for (uint32_t v = 0; v < 256; ++v) table[v] = ramp[4 * v];
    for (uint32_t v = 0; v < 256; ++v) {
        CHECK(ramp[4 * v + 1] == table[255 - v]);
        CHECK(ramp[4 * v + 2] == table[(7 * v) & 255]);
        CHECK(ramp[4 * v + 3] == (v ^ 0x5a));
    }
    return table;
}

void check_spots(uint32_t kind, int32_t amount, const std::vector<int>& codes,
                 const std::vector<int>& expected) {
    CHECK(codes.size() == expected.size());
    const auto table = adjust_table(kind, amount);
    for (size_t i = 0; i < codes.size(); ++i) {
        if (table[codes[i]] != expected[i]) {
            std::fprintf(stderr, "adjust kind %u amount %d code %d: got %d, want %d\n",
                         kind, amount, codes[i], table[codes[i]], expected[i]);
            std::abort();
        }
    }
}

bool monotonic(const std::vector<int>& table) {
    for (size_t v = 1; v < table.size(); ++v)
        if (table[v] < table[v - 1]) return false;
    return true;
}

bool identity(const std::vector<int>& table) {
    for (size_t v = 0; v < table.size(); ++v)
        if (table[v] != static_cast<int>(v)) return false;
    return true;
}

void check_exposure() {
    const std::vector<int> codes = {0, 1, 7, 64, 128, 200, 254, 255};
    check_spots(HEARTH_PHOTO_ADJUST_EXPOSURE, 100, codes, {0, 2, 14, 90, 176, 255, 255, 255});
    check_spots(HEARTH_PHOTO_ADJUST_EXPOSURE, -100, codes, {0, 1, 4, 44, 92, 146, 187, 188});
    check_spots(HEARTH_PHOTO_ADJUST_EXPOSURE, 200, codes, {0, 4, 23, 125, 239, 255, 255, 255});
    check_spots(HEARTH_PHOTO_ADJUST_EXPOSURE, -200, codes, {0, 0, 2, 30, 66, 106, 136, 137});
    check_spots(HEARTH_PHOTO_ADJUST_EXPOSURE, 37, codes, {0, 1, 9, 73, 144, 224, 255, 255});

    // In the linear toe (v <= 10) the two 12.92 factors cancel, so the exact
    // result is v * 2^(amount/100) * ... = v*gain; -100 and -200 hit exact .5
    // ties that photo.h requires to round up.
    const auto half = adjust_table(HEARTH_PHOTO_ADJUST_EXPOSURE, -100);
    const auto quarter = adjust_table(HEARTH_PHOTO_ADJUST_EXPOSURE, -200);
    const auto twice = adjust_table(HEARTH_PHOTO_ADJUST_EXPOSURE, 100);
    for (int v = 0; v <= 10; ++v) {
        CHECK(half[v] == (v + 1) / 2);
        CHECK(quarter[v] == (v + 2) / 4);
        if (v <= 5) CHECK(twice[v] == 2 * v);
    }

    // Every legal amount: monotonic, never the identity, one-signed, black kept.
    for (int32_t amount = -200; amount <= 200; ++amount) {
        if (amount == 0) continue;
        const auto table = adjust_table(HEARTH_PHOTO_ADJUST_EXPOSURE, amount);
        CHECK(monotonic(table));
        CHECK(!identity(table));
        CHECK(table[0] == 0);
        for (int v = 0; v < 256; ++v) CHECK(amount > 0 ? table[v] >= v : table[v] <= v);
        CHECK(amount > 0 ? table[255] == 255 : table[255] < 255);
    }
}

void check_contrast() {
    const std::vector<int> codes = {0, 1, 64, 100, 127, 128, 155, 200, 254, 255};
    // 127.5 is the pivot, so 127 and 128 move apart symmetrically (128 -> 129 at +50).
    check_spots(HEARTH_PHOTO_ADJUST_CONTRAST, 50, codes, {0, 0, 0, 66, 126, 129, 189, 255, 255, 255});
    check_spots(HEARTH_PHOTO_ADJUST_CONTRAST, -50, codes,
                {96, 96, 112, 121, 127, 128, 134, 146, 159, 159});
    check_spots(HEARTH_PHOTO_ADJUST_CONTRAST, 20, codes,
                {0, 0, 36, 88, 127, 128, 167, 232, 255, 255});
    check_spots(HEARTH_PHOTO_ADJUST_CONTRAST, 100, codes,
                {0, 0, 0, 18, 126, 130, 238, 255, 255, 255});
    // (100 - 100)^2 = 0: n = 2,560,000 for every code, i.e. flat 128.
    for (int code : adjust_table(HEARTH_PHOTO_ADJUST_CONTRAST, -100)) CHECK(code == 128);
    for (int32_t amount = -100; amount <= 100; ++amount) {
        if (amount == 0) continue;
        const auto table = adjust_table(HEARTH_PHOTO_ADJUST_CONTRAST, amount);
        CHECK(monotonic(table));
        CHECK(!identity(table));
    }
}

void check_highlights_and_shadows() {
    const std::vector<int> high = {0, 127, 128, 129, 160, 200, 230, 254, 255};
    check_spots(HEARTH_PHOTO_ADJUST_HIGHLIGHTS, 100, high,
                {0, 127, 128, 129, 166, 218, 246, 255, 255});
    check_spots(HEARTH_PHOTO_ADJUST_HIGHLIGHTS, -100, high,
                {0, 127, 128, 129, 158, 177, 164, 130, 128});
    check_spots(HEARTH_PHOTO_ADJUST_HIGHLIGHTS, 50, high,
                {0, 127, 128, 129, 163, 209, 238, 254, 255});
    check_spots(HEARTH_PHOTO_ADJUST_HIGHLIGHTS, -37, high,
                {0, 127, 128, 129, 159, 191, 206, 208, 208});
    const std::vector<int> low = {0, 1, 30, 64, 100, 126, 127, 128, 255};
    check_spots(HEARTH_PHOTO_ADJUST_SHADOWS, 100, low, {128, 126, 87, 80, 101, 126, 127, 128, 255});
    check_spots(HEARTH_PHOTO_ADJUST_SHADOWS, -100, low, {0, 0, 12, 48, 95, 126, 127, 128, 255});
    check_spots(HEARTH_PHOTO_ADJUST_SHADOWS, 50, low, {64, 64, 59, 72, 101, 126, 127, 128, 255});
    check_spots(HEARTH_PHOTO_ADJUST_SHADOWS, -37, low, {0, 1, 24, 58, 98, 126, 127, 128, 255});
    // Each kind leaves its other half of the range untouched for every amount.
    for (int32_t amount = -100; amount <= 100; ++amount) {
        if (amount == 0) continue;
        const auto highlights = adjust_table(HEARTH_PHOTO_ADJUST_HIGHLIGHTS, amount);
        const auto shadows = adjust_table(HEARTH_PHOTO_ADJUST_SHADOWS, amount);
        for (int v = 0; v <= 128; ++v) CHECK(highlights[v] == v);
        for (int v = 127; v < 256; ++v) CHECK(shadows[v] == v);
        for (int v = 129; v < 256; ++v) CHECK(amount > 0 ? highlights[v] >= v : highlights[v] <= v);
        for (int v = 0; v < 127; ++v) CHECK(amount > 0 ? shadows[v] >= v : shadows[v] <= v);
    }
}

void check_saturation() {
    uint8_t pixels[] = {
        200, 100, 50, 255,  10, 250, 60, 0,  255, 0, 0, 128,
        0, 0, 255, 7,  90, 90, 90, 200,  1, 2, 3, 1,
    };
    const uint8_t start[sizeof(pixels)] = {
        200, 100, 50, 255,  10, 250, 60, 0,  255, 0, 0, 128,
        0, 0, 255, 7,  90, 90, 90, 200,  1, 2, 3, 1,
    };
    struct Case { int32_t amount; uint8_t rgb[6][3]; };
    const Case cases[] = {
        {-100, {{124, 124, 124}, {156, 156, 156}, {77, 77, 77}, {29, 29, 29}, {90, 90, 90},
                {2, 2, 2}}},
        {-50, {{162, 112, 87}, {83, 203, 108}, {166, 39, 39}, {15, 15, 142}, {90, 90, 90},
               {2, 2, 3}}},
        {50, {{238, 88, 13}, {0, 255, 12}, {255, 0, 0}, {0, 0, 255}, {90, 90, 90}, {1, 2, 4}}},
        {100, {{255, 76, 0}, {0, 255, 0}, {255, 0, 0}, {0, 0, 255}, {90, 90, 90}, {0, 2, 4}}},
        {37, {{228, 91, 23}, {0, 255, 24}, {255, 0, 0}, {0, 0, 255}, {90, 90, 90}, {1, 2, 3}}},
        {-1, {{199, 100, 51}, {11, 249, 61}, {253, 1, 1}, {0, 0, 253}, {90, 90, 90},
              {1, 2, 3}}},
    };
    for (const auto& item : cases) {
        std::memcpy(pixels, start, sizeof(pixels));
        HearthPhotoMutableView image{sizeof(HearthPhotoMutableView), pixels, sizeof(pixels), 3, 2,
                                     12};
        const auto request = adjust_request(HEARTH_PHOTO_ADJUST_SATURATION, item.amount);
        HearthBytes error{};
        CHECK(hearth_photo_adjust(&image, &request, &error) == HEARTH_OK);
        for (int p = 0; p < 6; ++p) {
            CHECK(pixels[4 * p] == item.rgb[p][0]);
            CHECK(pixels[4 * p + 1] == item.rgb[p][1]);
            CHECK(pixels[4 * p + 2] == item.rgb[p][2]);
            CHECK(pixels[4 * p + 3] == start[4 * p + 3]);
        }
    }

    // -100 is byte-identical to HEARTH_PHOTO_GRAYSCALE over a 16^3 colour cube.
    std::vector<uint8_t> cube(16 * 16 * 16 * 4);
    for (uint32_t i = 0; i < 16 * 16 * 16; ++i) {
        cube[4 * i] = static_cast<uint8_t>(17 * (i % 16));
        cube[4 * i + 1] = static_cast<uint8_t>(17 * ((i / 16) % 16));
        cube[4 * i + 2] = static_cast<uint8_t>(17 * (i / 256));
        cube[4 * i + 3] = static_cast<uint8_t>(i * 31);
    }
    const HearthPhotoView view{sizeof(HearthPhotoView), cube.data(), cube.size(), 64, 64, 256};
    const HearthPhotoOperation grayscale{sizeof(HearthPhotoOperation), HEARTH_PHOTO_GRAYSCALE,
                                         0, 0, 0, 0};
    HearthPhotoResult gray{};
    HearthBytes error{};
    CHECK(hearth_photo_apply(&view, &grayscale, &gray, &error) == HEARTH_OK);
    HearthPhotoMutableView image{sizeof(HearthPhotoMutableView), cube.data(), cube.size(), 64, 64,
                                 256};
    const auto request = adjust_request(HEARTH_PHOTO_ADJUST_SATURATION, -100);
    CHECK(hearth_photo_adjust(&image, &request, &error) == HEARTH_OK);
    CHECK(gray.pixels.length == cube.size());
    CHECK(std::memcmp(gray.pixels.data, cube.data(), cube.size()) == 0);
    hearth_bytes_release(&gray.pixels);
}

void check_adjust_stride_and_refusals() {
    // Two padded rows; padding bytes and alpha never change (contrast +50).
    uint8_t padded[] = {
        0, 64, 128, 10,  200, 255, 1, 0,  0xa5, 0xa5, 0xa5, 0xa5,
        100, 127, 155, 255,  254, 0, 64, 77,  0xa5, 0xa5, 0xa5, 0xa5,
    };
    const uint8_t expected[] = {
        0, 0, 129, 10,  255, 255, 0, 0,  0xa5, 0xa5, 0xa5, 0xa5,
        66, 126, 189, 255,  255, 0, 0, 77,  0xa5, 0xa5, 0xa5, 0xa5,
    };
    HearthPhotoMutableView image{sizeof(HearthPhotoMutableView), padded, sizeof(padded), 2, 2, 12};
    auto request = adjust_request(HEARTH_PHOTO_ADJUST_CONTRAST, 50);
    HearthBytes error{};
    CHECK(hearth_photo_adjust(&image, &request, &error) == HEARTH_OK);
    CHECK(std::memcmp(padded, expected, sizeof(padded)) == 0);
    // The final row needs only width*4 bytes after its stride offset.
    image.byte_length = 20;
    request = adjust_request(HEARTH_PHOTO_ADJUST_SATURATION, -100);
    CHECK(hearth_photo_adjust(&image, &request, &error) == HEARTH_OK);
    const uint8_t grey[] = {
        15, 15, 15, 10,  226, 226, 226, 0,  0xa5, 0xa5, 0xa5, 0xa5,
        115, 115, 115, 255,  77, 77, 77, 77,  0xa5, 0xa5, 0xa5, 0xa5,
    };
    CHECK(std::memcmp(padded, grey, sizeof(padded)) == 0);

    uint8_t pixel[] = {10, 20, 30, 40};
    const uint8_t before[] = {10, 20, 30, 40};
    HearthPhotoMutableView one{sizeof(HearthPhotoMutableView), pixel, 4, 1, 1, 4};
    auto refuse = [&](const HearthPhotoMutableView* target, const HearthPhotoAdjustRequest* req,
                      HearthStatus status, const char* text) {
        HearthBytes message{};
        CHECK(hearth_photo_adjust(target, req, &message) == status);
        CHECK(message.data != nullptr);
        if (text) CHECK(std::strstr(reinterpret_cast<char*>(message.data), text));
        hearth_bytes_release(&message);
        CHECK(std::memcmp(pixel, before, 4) == 0);
    };
    const int32_t limits[] = {0, 200, 100, 100, 100, 100};
    for (uint32_t kind = HEARTH_PHOTO_ADJUST_EXPOSURE; kind <= HEARTH_PHOTO_ADJUST_SATURATION;
         ++kind) {
        const int32_t limit = limits[kind];
        for (int32_t amount : {0, limit + 1, -limit - 1, INT32_MIN, INT32_MAX}) {
            request = adjust_request(kind, amount);
            refuse(&one, &request, HEARTH_INVALID_ARGUMENT, "zero or out of range");
        }
        for (int32_t amount : {limit, -limit}) {
            uint8_t scratch[] = {10, 20, 30, 40};
            HearthPhotoMutableView edge{sizeof(HearthPhotoMutableView), scratch, 4, 1, 1, 4};
            request = adjust_request(kind, amount);
            CHECK(hearth_photo_adjust(&edge, &request, &error) == HEARTH_OK);
            CHECK(scratch[3] == 40);
        }
    }
    for (uint32_t kind : {0u, 6u, 0xffffffffu}) {
        request = adjust_request(kind, 10);
        refuse(&one, &request, HEARTH_INVALID_ARGUMENT, "Unknown photo adjust kind");
    }
    request = adjust_request(HEARTH_PHOTO_ADJUST_CONTRAST, 10);
    request.abi_version = 2;
    refuse(&one, &request, HEARTH_ABI_MISMATCH, "ABI");
    request.abi_version = 0;
    refuse(&one, &request, HEARTH_ABI_MISMATCH, "ABI");
    request = adjust_request(HEARTH_PHOTO_ADJUST_CONTRAST, 10);
    request.struct_size = sizeof(HearthPhotoAdjustRequest) - 1;
    refuse(&one, &request, HEARTH_ABI_MISMATCH, "ABI");
    request = adjust_request(HEARTH_PHOTO_ADJUST_CONTRAST, 10);
    refuse(nullptr, &request, HEARTH_INVALID_ARGUMENT, "Missing");
    refuse(&one, nullptr, HEARTH_INVALID_ARGUMENT, "Missing");
    CHECK(hearth_photo_adjust(&one, &request, nullptr) == HEARTH_INVALID_ARGUMENT);
    CHECK(std::memcmp(pixel, before, 4) == 0);
    HearthPhotoMutableView bad = one;
    bad.struct_size = sizeof(HearthPhotoMutableView) - 1;
    refuse(&bad, &request, HEARTH_INVALID_ARGUMENT, "Invalid RGBA image");
    bad = one;
    bad.byte_length = 3;
    refuse(&bad, &request, HEARTH_INVALID_ARGUMENT, "Invalid RGBA image");
    bad = one;
    bad.width = 0;
    refuse(&bad, &request, HEARTH_INVALID_ARGUMENT, "Invalid RGBA image");
    bad = one;
    bad.pixels = nullptr;
    refuse(&bad, &request, HEARTH_INVALID_ARGUMENT, "Invalid RGBA image");
    bad = one;
    bad.row_stride = 3;
    refuse(&bad, &request, HEARTH_INVALID_ARGUMENT, "Invalid RGBA image");
}

// ---- hearth_photo_straighten ---------------------------------------------------
constexpr double kPi = 3.14159265358979323846;

HearthPhotoStraightenRequest straighten_request(const HearthPhotoView* source, int32_t angle,
                                                uint32_t width, uint32_t height) {
    return HearthPhotoStraightenRequest{sizeof(HearthPhotoStraightenRequest),
        HEARTH_PHOTO_STRAIGHTEN_ABI, source, HEARTH_PHOTO_RGBA8888_SRGB_STRAIGHT, angle,
        width, height};
}

std::vector<uint8_t> straighten(const HearthPhotoView& source, int32_t angle, uint32_t width,
                                uint32_t height) {
    const auto request = straighten_request(&source, angle, width, height);
    HearthPhotoResult result{};
    HearthBytes error{};
    CHECK(hearth_photo_straighten(&request, &result, &error) == HEARTH_OK);
    CHECK(error.data == nullptr);
    CHECK(result.struct_size == sizeof(HearthPhotoResult));
    CHECK(result.width == width && result.height == height && result.row_stride == width * 4);
    CHECK(result.pixels.length == static_cast<size_t>(width) * height * 4);
    std::vector<uint8_t> out(result.pixels.data, result.pixels.data + result.pixels.length);
    hearth_bytes_release(&result.pixels);
    return out;
}

HearthPhotoView view_of(const std::vector<uint8_t>& pixels, uint32_t width, uint32_t height) {
    return HearthPhotoView{sizeof(HearthPhotoView), pixels.data(), pixels.size(), width, height,
                           static_cast<size_t>(width) * 4};
}

// Largest centred window with the source aspect ratio whose corners stay inside
// the source after a turn by `angle`: its turned bounding box must fit W x H.
void no_corner_size(uint32_t width, uint32_t height, int32_t angle, uint32_t& out_width,
                    uint32_t& out_height) {
    const double t = std::fabs(angle * kPi / 18000.0);
    const double c = std::cos(t), s = std::sin(t);
    const double scale = std::min(width / (width * c + height * s),
                                  height / (width * s + height * c));
    out_width = static_cast<uint32_t>(std::floor(width * scale));
    out_height = static_cast<uint32_t>(std::floor(height * scale));
}

// R = 2x + 20 and G = 4y + 8: bilinear interpolation reproduces an affine ramp
// exactly, so any output pixel predicts its own sample point unless clamped.
std::vector<uint8_t> ramp_image(uint32_t width, uint32_t height, size_t stride, uint8_t padding) {
    std::vector<uint8_t> pixels(stride * height, padding);
    for (uint32_t y = 0; y < height; ++y) {
        for (uint32_t x = 0; x < width; ++x) {
            uint8_t* p = pixels.data() + y * stride + x * 4;
            p[0] = static_cast<uint8_t>(2 * x + 20);
            p[1] = static_cast<uint8_t>(4 * y + 8);
            p[2] = 100;
            p[3] = 255;
        }
    }
    return pixels;
}

void check_straighten_mapping() {
    const uint32_t W = 90, H = 60;
    const auto ramp = ramp_image(W, H, W * 4, 0);
    const auto view = view_of(ramp, W, H);
    uint32_t width = 0, height = 0;
    no_corner_size(W, H, 1000, width, height);
    CHECK(width == 72 && height == 48);
    const auto out = straighten(view, 1000, width, height);
    // Clockwise by t on a y-down screen: the output offset (u, v) comes from the
    // source offset obtained by turning it back anticlockwise by t.
    const double t = 1000 * kPi / 18000.0;
    const double c = std::cos(t), s = std::sin(t);
    for (uint32_t j = 0; j < height; ++j) {
        for (uint32_t i = 0; i < width; ++i) {
            const double u = i + 0.5 - width / 2.0, v = j + 0.5 - height / 2.0;
            const double x = W / 2.0 + u * c + v * s - 0.5;
            const double y = H / 2.0 - u * s + v * c - 0.5;
            CHECK(x >= 0 && x <= W - 1 && y >= 0 && y <= H - 1);
            const uint8_t* p = out.data() + (static_cast<size_t>(j) * width + i) * 4;
            CHECK(std::fabs(p[0] - (2 * x + 20)) <= 0.5 + 1e-9);
            CHECK(std::fabs(p[1] - (4 * y + 8)) <= 0.5 + 1e-9);
            CHECK(p[2] == 100 && p[3] == 255);
        }
    }
    // A full-size window has corners outside the turned source: clamp-edge
    // smears row 0 there (G = 8, far from the unclamped prediction), still opaque.
    const auto full = straighten(view, 1000, W, H);
    const uint8_t* top_right = full.data() + (W - 1) * 4;
    const double y = H / 2.0 - (W / 2.0 - 0.5) * s + (0.5 - H / 2.0) * c - 0.5;
    CHECK(y < -5 && top_right[1] == 8 && top_right[3] == 255);
    // A 1x1 window is the source centre sample at any angle.
    for (int32_t angle : {1, -1, 1000, -4500, 4500}) {
        const auto centre = straighten(view, angle, 1, 1);
        CHECK(centre[0] == 109 && centre[1] == 126 && centre[2] == 100 && centre[3] == 255);
    }
    // Padded source rows are honoured and padding is never sampled.
    const auto padded = ramp_image(W, H, W * 4 + 8, 0xee);
    const HearthPhotoView padded_view{sizeof(HearthPhotoView), padded.data(), padded.size(), W, H,
                                      W * 4 + 8};
    CHECK(straighten(padded_view, 1000, width, height) == out);
    CHECK(straighten(padded_view, -4500, W, H) == straighten(view, -4500, W, H));
}

void check_straighten_two_colour() {
    const uint32_t W = 90, H = 60;
    const uint8_t background[4] = {30, 60, 200, 255};
    const uint8_t block[4] = {220, 180, 40, 255};
    std::vector<uint8_t> source(W * H * 4);
    for (uint32_t y = 0; y < H; ++y)
        for (uint32_t x = 0; x < W; ++x)
            std::memcpy(source.data() + (y * W + x) * 4,
                        x >= 30 && x < 60 && y >= 20 && y < 40 ? block : background, 4);
    const auto view = view_of(source, W, H);
    const auto out = straighten(view, 1000, 72, 48);
    auto at = [](const std::vector<uint8_t>& image, uint32_t width, uint32_t x, uint32_t y) {
        return image.data() + (static_cast<size_t>(y) * width + x) * 4;
    };
    CHECK(std::memcmp(at(out, 72, 36, 24), at(source, W, 45, 30), 4) == 0);
    CHECK(std::memcmp(at(out, 72, 36, 24), block, 4) == 0);
    for (uint32_t corner = 0; corner < 4; ++corner)
        CHECK(std::memcmp(at(out, 72, (corner & 1) ? 71 : 0, (corner & 2) ? 47 : 0),
                          background, 4) == 0);
    int block_pixels = 0;
    for (size_t p = 0; p < out.size(); p += 4) {
        CHECK(out[p + 3] == 255);
        block_pixels += out[p] >= 125;
    }
    CHECK(block_pixels >= 570 && block_pixels <= 630);  // 30 x 20 block, turned.

    // +10 then -10 degrees restores the centre: block interior and nearby
    // background exactly, and an affine ramp within one code value.
    const auto once = straighten(view, 1000, W, H);
    const auto back = straighten(view_of(once, W, H), -1000, W, H);
    for (uint32_t y = 24; y < 36; ++y)
        for (uint32_t x = 34; x < 56; ++x) CHECK(std::memcmp(at(back, W, x, y), block, 4) == 0);
    for (uint32_t y = 22; y < 38; ++y)
        for (uint32_t x = 12; x < 26; ++x)
            CHECK(std::memcmp(at(back, W, x, y), background, 4) == 0);
    const auto ramp = ramp_image(W, H, W * 4, 0);
    const auto ramp_once = straighten(view_of(ramp, W, H), 1000, W, H);
    const auto ramp_back = straighten(view_of(ramp_once, W, H), -1000, W, H);
    for (uint32_t y = 15; y < 45; ++y) {
        for (uint32_t x = 25; x < 65; ++x) {
            const uint8_t* a = at(ramp_back, W, x, y);
            const uint8_t* b = at(ramp, W, x, y);
            for (int channel = 0; channel < 4; ++channel) CHECK(std::abs(a[channel] - b[channel]) <= 1);
        }
    }
}

void check_straighten_clockwise() {
    // A 3x3 red dot 11 px right of the centre of a 41x41 black image.
    const uint32_t size = 41;
    std::vector<uint8_t> source(size * size * 4, 0);
    for (size_t p = 3; p < source.size(); p += 4) source[p] = 255;
    for (uint32_t y = 19; y < 22; ++y)
        for (uint32_t x = 30; x < 33; ++x) source[(y * size + x) * 4] = 255;
    const auto view = view_of(source, size, size);
    for (int32_t angle : {1000, -1000, 4500, -4500}) {
        const auto out = straighten(view, angle, size, size);
        double weight = 0, cx = 0, cy = 0;
        for (uint32_t y = 0; y < size; ++y) {
            for (uint32_t x = 0; x < size; ++x) {
                const uint8_t* p = out.data() + (y * size + x) * 4;
                CHECK(p[1] == 0 && p[2] == 0 && p[3] == 255);
                weight += p[0];
                cx += p[0] * (x + 0.5);
                cy += p[0] * (y + 0.5);
            }
        }
        cx /= weight;
        cy /= weight;
        // On screen (y down) a clockwise turn by t takes (11, 0) to (11 cos t, 11 sin t).
        const double t = angle * kPi / 18000.0;
        CHECK(std::fabs(cx - (20.5 + 11 * std::cos(t))) < 0.25);
        CHECK(std::fabs(cy - (20.5 + 11 * std::sin(t))) < 0.25);
        CHECK(angle > 0 ? cy > 21.5 : cy < 19.5);  // Positive moves the dot DOWN.
    }
}

void check_straighten_refusals() {
    const std::vector<uint8_t> pixels(4 * 3 * 4, 128);
    const auto view = view_of(pixels, 4, 3);
    auto refuse = [](const HearthPhotoStraightenRequest* request, HearthStatus status,
                     const char* text) {
        HearthPhotoResult result{};
        result.width = 77;
        HearthBytes error{};
        CHECK(hearth_photo_straighten(request, &result, &error) == status);
        CHECK(result.pixels.data == nullptr && result.pixels.length == 0 && result.width == 0);
        CHECK(error.data != nullptr);
        CHECK(std::strstr(reinterpret_cast<char*>(error.data), text));
        hearth_bytes_release(&error);
    };
    const uint32_t sizes[][2] = {{0, 3}, {4, 0}, {5, 3}, {4, 4}, {0xffffffffu, 1}};
    for (const auto& size : sizes) {
        const auto request = straighten_request(&view, 1000, size[0], size[1]);
        refuse(&request, HEARTH_INVALID_ARGUMENT, "Straighten size");
    }
    for (int32_t angle : {0, 4501, -4501, INT32_MIN, INT32_MAX}) {
        const auto request = straighten_request(&view, angle, 4, 3);
        refuse(&request, HEARTH_INVALID_ARGUMENT, "Straighten angle");
    }
    auto request = straighten_request(&view, 1000, 4, 3);
    request.pixel_format = 2;
    refuse(&request, HEARTH_INVALID_ARGUMENT, "Unsupported straighten");
    request = straighten_request(nullptr, 1000, 4, 3);
    refuse(&request, HEARTH_INVALID_ARGUMENT, "Unsupported straighten");
    HearthPhotoView short_view = view;
    short_view.byte_length = 47;
    request = straighten_request(&short_view, 1000, 4, 3);
    refuse(&request, HEARTH_INVALID_ARGUMENT, "Unsupported straighten");
    request = straighten_request(&view, 1000, 4, 3);
    request.abi_version = 2;
    refuse(&request, HEARTH_ABI_MISMATCH, "ABI");
    request = straighten_request(&view, 1000, 4, 3);
    request.struct_size = sizeof(HearthPhotoStraightenRequest) - 1;
    refuse(&request, HEARTH_ABI_MISMATCH, "ABI");
    refuse(nullptr, HEARTH_INVALID_ARGUMENT, "Missing");
    request = straighten_request(&view, 1000, 4, 3);
    HearthBytes error{};
    CHECK(hearth_photo_straighten(&request, nullptr, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    HearthPhotoResult result{};
    CHECK(hearth_photo_straighten(&request, &result, nullptr) == HEARTH_INVALID_ARGUMENT);
    CHECK(result.pixels.data == nullptr);
    // Over 12 MP (never read), and over the 128 MiB source + output budget.
    const HearthPhotoView huge{sizeof(HearthPhotoView), pixels.data(), 16384u * 4u * 800u, 16384,
                               800, 16384u * 4u};
    request = straighten_request(&huge, 1000, 1, 1);
    refuse(&request, HEARTH_INVALID_ARGUMENT, "budget");
    HearthPhotoView heavy = view;
    heavy.byte_length = 129u * 1024u * 1024u;
    request = straighten_request(&heavy, 1000, 4, 3);
    refuse(&request, HEARTH_INVALID_ARGUMENT, "budget");
    // The +-45 degree boundaries are accepted.
    CHECK(straighten(view, 4500, 4, 3).size() == 48);
    CHECK(straighten(view, -4500, 1, 1).size() == 4);
}
}

int main() {
    // Two rows, three pixels each. Padding must never be read as image data.
    const uint8_t pixels[] = {
        1, 2, 3, 255,  4, 5, 6, 254,  7, 8, 9, 253,  99, 99, 99, 99,
        10, 20, 30, 252,  40, 50, 60, 251,  70, 80, 90, 250,  99, 99, 99, 99,
    };
    HearthPhotoView view{sizeof(HearthPhotoView), pixels, sizeof(pixels), 3, 2, 16};
    HearthPhotoOperation op{sizeof(HearthPhotoOperation), HEARTH_PHOTO_CROP, 1, 0, 2, 2};
    HearthPhotoResult result{};
    HearthBytes error{};
    CHECK(hearth_photo_apply(&view, &op, &result, &error) == HEARTH_OK);
    CHECK(result.width == 2 && result.height == 2 && result.row_stride == 8);
    CHECK(result.pixels.length == 16);
    CHECK(result.pixels.data[0] == 4 && result.pixels.data[7] == 253);
    CHECK(result.pixels.data[8] == 40 && result.pixels.data[15] == 250);
    hearth_bytes_release(&result.pixels);

    op = HearthPhotoOperation{sizeof(HearthPhotoOperation), HEARTH_PHOTO_ROTATE_90, 0, 0, 0, 0};
    CHECK(hearth_photo_apply(&view, &op, &result, &error) == HEARTH_OK);
    CHECK(result.width == 2 && result.height == 3);
    CHECK(result.pixels.data[0] == 10 && result.pixels.data[4] == 1);
    CHECK(result.pixels.data[16] == 70 && result.pixels.data[20] == 7);
    hearth_bytes_release(&result.pixels);

    op.kind = HEARTH_PHOTO_FLIP_HORIZONTAL;
    CHECK(hearth_photo_apply(&view, &op, &result, &error) == HEARTH_OK);
    CHECK(result.pixels.data[0] == 7 && result.pixels.data[8] == 1);
    hearth_bytes_release(&result.pixels);

    op.kind = HEARTH_PHOTO_GRAYSCALE;
    CHECK(hearth_photo_apply(&view, &op, &result, &error) == HEARTH_OK);
    CHECK(result.pixels.data[0] == result.pixels.data[1]);
    CHECK(result.pixels.data[1] == result.pixels.data[2]);
    CHECK(result.pixels.data[3] == 255 && result.pixels.data[7] == 254);
    hearth_bytes_release(&result.pixels);

    op = HearthPhotoOperation{sizeof(HearthPhotoOperation), HEARTH_PHOTO_CROP, 2, 0, 2, 2};
    CHECK(hearth_photo_apply(&view, &op, &result, &error) == HEARTH_INVALID_ARGUMENT);
    CHECK(result.pixels.data == nullptr && result.pixels.length == 0);
    CHECK(std::strstr(reinterpret_cast<char*>(error.data), "Crop is outside"));
    hearth_bytes_release(&error);

    op.kind = static_cast<HearthPhotoOperationKind>(99);
    CHECK(hearth_photo_apply(&view, &op, &result, &error) == HEARTH_UNAVAILABLE);
    CHECK(std::strstr(reinterpret_cast<char*>(error.data), "not implemented"));
    hearth_bytes_release(&error);

    op.kind = HEARTH_PHOTO_GRAYSCALE;
    view.byte_length = 20;
    CHECK(hearth_photo_apply(&view, &op, &result, &error) == HEARTH_INVALID_ARGUMENT);
    CHECK(result.pixels.data == nullptr);
    hearth_bytes_release(&error);

    // Resize uses the padded source correctly and keeps sample-center identity.
    view.byte_length = sizeof(pixels);
    HearthPhotoResizeRequest resize{sizeof(HearthPhotoResizeRequest),
        HEARTH_PHOTO_RESIZE_ABI, &view, HEARTH_PHOTO_RGBA8888_SRGB_STRAIGHT,
        3, 2, HEARTH_PHOTO_RESIZE_BILINEAR, HEARTH_PHOTO_EDGE_CLAMP,
        HEARTH_PHOTO_ALPHA_PREMULTIPLIED};
    CHECK(hearth_photo_resize(&resize, nullptr, nullptr, &result, &error) == HEARTH_OK);
    CHECK(result.width == 3 && result.height == 2 && result.row_stride == 12);
    CHECK(result.pixels.length == 24);
    CHECK(std::memcmp(result.pixels.data, pixels, 12) == 0);
    CHECK(std::memcmp(result.pixels.data + 12, pixels + 16, 12) == 0);
    hearth_bytes_release(&result.pixels);

    // Interpolating straight-alpha red transparent next to blue opaque must
    // not create a red fringe; one-dimensional upscaling clamps both edges.
    const uint8_t transparent_edge[] = {255, 0, 0, 0, 0, 0, 255, 255};
    HearthPhotoView edge_view{sizeof(HearthPhotoView), transparent_edge,
        sizeof(transparent_edge), 2, 1, 8};
    resize.source = &edge_view;
    resize.target_width = 3;
    resize.target_height = 1;
    CHECK(hearth_photo_resize(&resize, nullptr, nullptr, &result, &error) == HEARTH_OK);
    CHECK(result.pixels.data[0] == 0 && result.pixels.data[3] == 0);
    CHECK(result.pixels.data[4] == 0 && result.pixels.data[5] == 0);
    CHECK(result.pixels.data[6] == 255 && result.pixels.data[7] == 128);
    CHECK(result.pixels.data[8] == 0 && result.pixels.data[10] == 255 &&
          result.pixels.data[11] == 255);
    hearth_bytes_release(&result.pixels);

    const uint8_t vertical[] = {0, 0, 0, 255, 255, 255, 255, 255};
    HearthPhotoView vertical_view{sizeof(HearthPhotoView), vertical,
        sizeof(vertical), 1, 2, 4};
    resize.source = &vertical_view;
    resize.target_width = 1;
    resize.target_height = 3;
    CHECK(hearth_photo_resize(&resize, nullptr, nullptr, &result, &error) == HEARTH_OK);
    CHECK(result.pixels.length == 12);
    CHECK(result.pixels.data[0] == 0 && result.pixels.data[4] == 128 &&
          result.pixels.data[8] == 255);
    hearth_bytes_release(&result.pixels);
    resize.source = &edge_view;

    // Invalid policy, ABI, geometry and budget leave no output to release.
    resize.filter = 99;
    CHECK(hearth_photo_resize(&resize, nullptr, nullptr, &result, &error) ==
          HEARTH_INVALID_ARGUMENT);
    CHECK(result.pixels.data == nullptr);
    hearth_bytes_release(&error);
    resize.filter = HEARTH_PHOTO_RESIZE_BILINEAR;
    resize.abi_version = 99;
    CHECK(hearth_photo_resize(&resize, nullptr, nullptr, &result, &error) ==
          HEARTH_ABI_MISMATCH);
    hearth_bytes_release(&error);
    resize.abi_version = HEARTH_PHOTO_RESIZE_ABI;
    CHECK(hearth_photo_resize(nullptr, nullptr, nullptr, &result, &error) ==
          HEARTH_INVALID_ARGUMENT);
    CHECK(result.pixels.data == nullptr);
    hearth_bytes_release(&error);
    resize.target_width = 16384;
    resize.target_height = 16384;
    CHECK(hearth_photo_resize(&resize, nullptr, nullptr, &result, &error) ==
          HEARTH_INVALID_ARGUMENT);
    CHECK(result.pixels.data == nullptr);
    hearth_bytes_release(&error);
    resize.target_width = 3;
    resize.target_height = 1;
    edge_view.byte_length = 7;
    CHECK(hearth_photo_resize(&resize, nullptr, nullptr, &result, &error) ==
          HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    edge_view.byte_length = sizeof(transparent_edge);
    edge_view.byte_length = 129u * 1024u * 1024u;
    CHECK(hearth_photo_resize(&resize, nullptr, nullptr, &result, &error) ==
          HEARTH_INVALID_ARGUMENT);
    CHECK(result.pixels.data == nullptr);
    hearth_bytes_release(&error);
    edge_view.byte_length = sizeof(transparent_edge);

    // Cancellation before and after allocation never returns partial pixels.
    auto cancel_at_start = [](void*, double) -> int { return 0; };
    CHECK(hearth_photo_resize(&resize, cancel_at_start, nullptr, &result, &error) ==
          HEARTH_CANCELLED);
    CHECK(result.pixels.data == nullptr);
    hearth_bytes_release(&error);
    resize.target_height = 3;
    auto cancel_after_row = [](void*, double fraction) -> int { return fraction < 0.3; };
    CHECK(hearth_photo_resize(&resize, cancel_after_row, nullptr, &result, &error) ==
          HEARTH_CANCELLED);
    CHECK(result.pixels.data == nullptr);
    hearth_bytes_release(&error);

    check_layer_composite();
    check_exposure();
    check_contrast();
    check_highlights_and_shadows();
    check_saturation();
    check_adjust_stride_and_refusals();
    check_straighten_mapping();
    check_straighten_two_colour();
    check_straighten_clockwise();
    check_straighten_refusals();
}

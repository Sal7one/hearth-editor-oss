#include "hearth/photo_filters.h"
#include <algorithm>
#include <climits>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

#define CHECK(expression) do { if (!(expression)) { std::fprintf(stderr, \
    "CHECK failed: %s at %s:%d\n", #expression, __FILE__, __LINE__); std::abort(); \
} } while (0)

namespace {
// Deterministic 32-bit LCG; scratchpad/photo_filters_ref.py (the independent
// reference that produced the golden hashes below) implements the same one.
struct Random {
    uint32_t state;
    uint32_t next() { state = state * 1664525u + 1013904223u; return state >> 8; }
    uint32_t below(uint32_t limit) { return next() % limit; }
    uint8_t byte() {
        switch (below(8)) { case 0: return 0; case 1: return 255; default: return static_cast<uint8_t>(below(256)); }
    }
};

struct Image {
    uint32_t width, height;
    size_t stride;
    std::vector<uint8_t> bytes;
    Image(uint32_t w, uint32_t h, size_t padding, uint32_t seed)
        : width(w), height(h), stride(static_cast<size_t>(w) * 4 + padding), bytes(stride * h) {
        Random random{seed};
        for (auto& b : bytes) b = random.byte();
    }
    Image(uint32_t w, uint32_t h, const uint8_t (&pixel)[4])
        : width(w), height(h), stride(static_cast<size_t>(w) * 4), bytes(stride * h) {
        for (size_t i = 0; i < bytes.size(); ++i) bytes[i] = pixel[i % 4];
    }
    HearthPhotoMutableView view() {
        return HearthPhotoMutableView{sizeof(HearthPhotoMutableView), bytes.data(), bytes.size(),
                                      width, height, stride};
    }
    uint8_t* at(uint32_t x, uint32_t y) { return bytes.data() + y * stride + x * 4; }
};

uint64_t fnv1a64(const std::vector<uint8_t>& bytes) {
    uint64_t hash = 0xCBF29CE484222325ull;
    for (uint8_t byte : bytes) hash = (hash ^ byte) * 0x100000001B3ull;
    return hash;
}

HearthStatus filter(Image& image, uint32_t kind, int32_t amount, std::string* message = nullptr) {
    const HearthPhotoMutableView view = image.view();
    const HearthPhotoFilterRequest request{sizeof(HearthPhotoFilterRequest),
                                           HEARTH_PHOTO_FILTER_ABI, kind, amount};
    HearthBytes error{};
    const HearthStatus status = hearth_photo_filter(&view, &request, &error);
    if (message) *message = error.data ? std::string(reinterpret_cast<char*>(error.data), error.length)
                                       : std::string();
    hearth_bytes_release(&error);
    return status;
}

HearthStatus adjust(Image& image, uint32_t kind, int32_t amount) {
    const HearthPhotoMutableView view = image.view();
    const HearthPhotoAdjustRequest request{sizeof(HearthPhotoAdjustRequest), HEARTH_PHOTO_ADJUST_ABI,
                                           kind, amount};
    HearthBytes error{};
    const HearthStatus status = hearth_photo_adjust(&view, &request, &error);
    hearth_bytes_release(&error);
    return status;
}

void expect_pixel(uint32_t kind, int32_t amount, const uint8_t (&in)[4], const uint8_t (&out)[4]) {
    Image image(1, 1, in);
    CHECK(filter(image, kind, amount) == HEARTH_OK);
    CHECK(std::memcmp(image.bytes.data(), out, 4) == 0);
}

void refusals() {
    const Image original(6, 4, 8, 7);
    const auto refused = [&](HearthStatus expected, uint32_t kind, int32_t amount) {
        Image image = original;
        std::string message;
        CHECK(filter(image, kind, amount, &message) == expected);
        CHECK(!message.empty());
        CHECK(image.bytes == original.bytes);
    };
    for (uint32_t kind : {0u, 12u, 13u, 0xFFFFFFFFu}) refused(HEARTH_INVALID_ARGUMENT, kind, 10);
    for (int32_t amount : {0, -181, 181, INT_MIN, INT_MAX}) refused(HEARTH_INVALID_ARGUMENT, HEARTH_PHOTO_FILTER_HUE, amount);
    for (uint32_t kind = HEARTH_PHOTO_FILTER_SEPIA; kind <= HEARTH_PHOTO_FILTER_SHARPEN; ++kind)
        for (int32_t amount : {0, -1, -100, 101, 1000, INT_MIN, INT_MAX})
            refused(HEARTH_INVALID_ARGUMENT, kind, amount);
    // Kinds 1..5 keep hearth_photo_adjust's ranges and its zero refusal.
    for (uint32_t kind = HEARTH_PHOTO_FILTER_EXPOSURE; kind <= HEARTH_PHOTO_FILTER_SATURATION; ++kind) {
        refused(HEARTH_INVALID_ARGUMENT, kind, 0);
        refused(HEARTH_INVALID_ARGUMENT, kind, kind == 1 ? 201 : 101);
        refused(HEARTH_INVALID_ARGUMENT, kind, kind == 1 ? -201 : -101);
    }

    Image image = original;
    const HearthPhotoMutableView view = image.view();
    HearthPhotoFilterRequest request{sizeof(HearthPhotoFilterRequest), HEARTH_PHOTO_FILTER_ABI,
                                     HEARTH_PHOTO_FILTER_INVERT, 50};
    HearthBytes error{};
    // A missing error out-parameter cannot report anything and must not crash.
    CHECK(hearth_photo_filter(&view, &request, nullptr) == HEARTH_INVALID_ARGUMENT);
    CHECK(hearth_photo_filter(nullptr, &request, &error) == HEARTH_INVALID_ARGUMENT);
    CHECK(error.data != nullptr);
    hearth_bytes_release(&error);
    CHECK(hearth_photo_filter(&view, nullptr, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    request.struct_size = sizeof(HearthPhotoFilterRequest) - 1;
    CHECK(hearth_photo_filter(&view, &request, &error) == HEARTH_ABI_MISMATCH);
    hearth_bytes_release(&error);
    request.struct_size = sizeof(HearthPhotoFilterRequest);
    for (uint32_t abi : {0u, 2u}) {
        request.abi_version = abi;
        CHECK(hearth_photo_filter(&view, &request, &error) == HEARTH_ABI_MISMATCH);
        hearth_bytes_release(&error);
    }
    request.abi_version = HEARTH_PHOTO_FILTER_ABI;
    CHECK(image.bytes == original.bytes);

    // View validation applies to the new kinds; nothing is written on refusal.
    const auto bad_view = [&](HearthPhotoMutableView bad) {
        CHECK(hearth_photo_filter(&bad, &request, &error) == HEARTH_INVALID_ARGUMENT);
        CHECK(error.data != nullptr);
        hearth_bytes_release(&error);
        CHECK(image.bytes == original.bytes);
    };
    HearthPhotoMutableView bad = view;
    bad.pixels = nullptr; bad_view(bad);
    bad = view; bad.width = 0; bad_view(bad);
    bad = view; bad.height = 0; bad_view(bad);
    bad = view; bad.row_stride = bad.width * 4 - 1; bad_view(bad);
    bad = view; bad.byte_length = (view.height - 1) * view.row_stride + view.width * 4 - 1;
    bad_view(bad);
    bad = view; bad.struct_size = sizeof(HearthPhotoMutableView) - 1; bad_view(bad);
    bad = view; bad.width = 16385; bad_view(bad);

    Image too_wide(16385, 1, 0, 3);
    CHECK(filter(too_wide, HEARTH_PHOTO_FILTER_INVERT, 50) == HEARTH_INVALID_ARGUMENT);
    Image over_limit(4001, 3001, 0, 4);  // 12,004,001 pixels > 12,000,000
    const std::vector<uint8_t> over_limit_bytes = over_limit.bytes;
    CHECK(filter(over_limit, HEARTH_PHOTO_FILTER_BLUR, 50) == HEARTH_INVALID_ARGUMENT);
    CHECK(over_limit.bytes == over_limit_bytes);
    const uint8_t mid[4] = {10, 200, 30, 255};
    Image at_limit(4000, 3000, mid);  // exactly 12,000,000 pixels is accepted
    CHECK(filter(at_limit, HEARTH_PHOTO_FILTER_INVERT, 100) == HEARTH_OK);
    CHECK(at_limit.at(3999, 2999)[0] == 245 && at_limit.at(3999, 2999)[1] == 55);
}

void adjust_kinds_match_adjust() {
    for (uint32_t kind = HEARTH_PHOTO_FILTER_EXPOSURE; kind <= HEARTH_PHOTO_FILTER_SATURATION; ++kind) {
        for (int32_t amount : {-100, -37, -1, 1, 42, 100}) {
            Image expected(13, 7, 4, 100 + kind * 10 + static_cast<uint32_t>(amount + 100));
            Image actual = expected;
            CHECK(adjust(expected, kind, amount) == HEARTH_OK);
            CHECK(filter(actual, kind, amount) == HEARTH_OK);
            CHECK(actual.bytes == expected.bytes);
        }
    }
}

// Expected pixels below are from the independent Python reference
// (scratchpad/photo_filters_ref.py) built from the W3C Filter Effects Level 1
// matrices and the integer rules in photo_filters.h.
void pointwise_pixels() {
    // Hue: red turns toward green for positive degrees; alpha is untouched.
    expect_pixel(HEARTH_PHOTO_FILTER_HUE, 120, {255, 0, 0, 200}, {0, 113, 0, 200});
    expect_pixel(HEARTH_PHOTO_FILTER_HUE, 120, {0, 255, 0, 200}, {116, 177, 255, 200});
    expect_pixel(HEARTH_PHOTO_FILTER_HUE, 120, {0, 0, 255, 200}, {232, 0, 0, 200});
    expect_pixel(HEARTH_PHOTO_FILTER_HUE, -120, {255, 0, 0, 200}, {1, 50, 255, 200});
    expect_pixel(HEARTH_PHOTO_FILTER_HUE, 90, {0, 255, 0, 200}, {0, 218, 255, 200});
    expect_pixel(HEARTH_PHOTO_FILTER_HUE, -90, {255, 0, 0, 200}, {109, 18, 255, 200});
    expect_pixel(HEARTH_PHOTO_FILTER_HUE, 180, {255, 0, 0, 200}, {0, 109, 109, 200});
    expect_pixel(HEARTH_PHOTO_FILTER_HUE, 180, {0, 0, 255, 200}, {37, 37, 0, 200});
    // Greys and black/white stay put at any angle.
    for (int32_t degrees : {-180, -45, 1, 45, 179, 180}) {
        expect_pixel(HEARTH_PHOTO_FILTER_HUE, degrees, {128, 128, 128, 255}, {128, 128, 128, 255});
        expect_pixel(HEARTH_PHOTO_FILTER_HUE, degrees, {7, 7, 7, 255}, {7, 7, 7, 255});
        expect_pixel(HEARTH_PHOTO_FILTER_HUE, degrees, {255, 255, 255, 255}, {255, 255, 255, 255});
        expect_pixel(HEARTH_PHOTO_FILTER_HUE, degrees, {0, 0, 0, 255}, {0, 0, 0, 255});
    }
    expect_pixel(HEARTH_PHOTO_FILTER_SEPIA, 100, {255, 255, 255, 255}, {255, 255, 239, 255});
    expect_pixel(HEARTH_PHOTO_FILTER_SEPIA, 100, {0, 0, 0, 255}, {0, 0, 0, 255});
    expect_pixel(HEARTH_PHOTO_FILTER_SEPIA, 100, {100, 150, 200, 77}, {192, 171, 133, 77});
    expect_pixel(HEARTH_PHOTO_FILTER_SEPIA, 100, {255, 0, 0, 255}, {100, 89, 69, 255});
    expect_pixel(HEARTH_PHOTO_FILTER_SEPIA, 50, {255, 255, 255, 255}, {255, 255, 247, 255});
    expect_pixel(HEARTH_PHOTO_FILTER_SEPIA, 50, {100, 150, 200, 77}, {146, 161, 167, 77});
    expect_pixel(HEARTH_PHOTO_FILTER_SEPIA, 1, {100, 150, 200, 77}, {101, 150, 199, 77});
    expect_pixel(HEARTH_PHOTO_FILTER_INVERT, 100, {0, 10, 255, 9}, {255, 245, 0, 9});
    expect_pixel(HEARTH_PHOTO_FILTER_INVERT, 50, {0, 10, 255, 9}, {128, 128, 128, 9});
    expect_pixel(HEARTH_PHOTO_FILTER_INVERT, 1, {0, 10, 255, 9}, {3, 12, 252, 9});
    expect_pixel(HEARTH_PHOTO_FILTER_GRAYSCALE, 100, {255, 0, 0, 9}, {77, 77, 77, 9});
    expect_pixel(HEARTH_PHOTO_FILTER_GRAYSCALE, 100, {0, 255, 0, 9}, {149, 149, 149, 9});
    expect_pixel(HEARTH_PHOTO_FILTER_GRAYSCALE, 100, {0, 0, 255, 9}, {29, 29, 29, 9});
    expect_pixel(HEARTH_PHOTO_FILTER_GRAYSCALE, 100, {200, 100, 50, 9}, {124, 124, 124, 9});
    expect_pixel(HEARTH_PHOTO_FILTER_GRAYSCALE, 50, {255, 0, 0, 9}, {166, 39, 39, 9});
    expect_pixel(HEARTH_PHOTO_FILTER_GRAYSCALE, 50, {200, 100, 50, 9}, {162, 112, 87, 9});
}

void grayscale_matches_photo_apply() {
    Image image(11, 6, 8, 900);
    Image expected_input = image;
    const HearthPhotoView source{sizeof(HearthPhotoView), expected_input.bytes.data(),
                                 expected_input.bytes.size(), expected_input.width,
                                 expected_input.height, expected_input.stride};
    const HearthPhotoOperation operation{sizeof(HearthPhotoOperation), HEARTH_PHOTO_GRAYSCALE, 0, 0, 0, 0};
    HearthPhotoResult result{};
    result.struct_size = sizeof(HearthPhotoResult);
    HearthBytes error{};
    CHECK(hearth_photo_apply(&source, &operation, &result, &error) == HEARTH_OK);
    CHECK(filter(image, HEARTH_PHOTO_FILTER_GRAYSCALE, 100) == HEARTH_OK);
    for (uint32_t y = 0; y < image.height; ++y)
        CHECK(std::memcmp(image.at(0, y), result.pixels.data + y * result.row_stride,
                          static_cast<size_t>(image.width) * 4) == 0);
    hearth_bytes_release(&result.pixels);
    hearth_bytes_release(&error);
}

struct Golden {
    uint32_t kind;
    int32_t amount;
    uint32_t width, height;
    uint32_t padding, seed;
    uint64_t hash;
};

// Hash of the whole output buffer (padding included) from the independent Python
// reference. Kernel-identity case: {10, 50, 7, 5}: sigma 0.04 px leaves the image alone.
const Golden kGolden[] = {
    {6, -180, 16, 9, 8, 11, 0x39DCCDB6F4F0A10CULL},
    {6, -90, 16, 9, 8, 12, 0x3D8E85EB7EF1725EULL},
    {6, -30, 16, 9, 0, 13, 0x1D01235AFB9C9BFCULL},
    {6, 1, 16, 9, 8, 14, 0xDC56CBC789C291DAULL},
    {6, 45, 16, 9, 0, 15, 0x811AD01D3B8E679EULL},
    {6, 90, 16, 9, 8, 16, 0xDD814759D4C714A1ULL},
    {6, 120, 16, 9, 8, 17, 0x8D4982E7464AF6D5ULL},
    {6, 180, 16, 9, 0, 18, 0x087A3449461B69FFULL},
    {7, 1, 16, 9, 8, 21, 0x58037705B4FECD13ULL},
    {7, 37, 16, 9, 0, 22, 0xBEE6942651C0DE62ULL},
    {7, 100, 16, 9, 8, 23, 0x5B8363368B704D17ULL},
    {8, 1, 16, 9, 8, 31, 0xC2B1906338226DB8ULL},
    {8, 50, 16, 9, 0, 32, 0x0E55D86A9FECFEB2ULL},
    {8, 100, 16, 9, 8, 33, 0x198C1D3E9B07B4AAULL},
    {9, 1, 16, 9, 8, 41, 0x006866352C00ECBBULL},
    {9, 33, 16, 9, 0, 42, 0xF617904BED3C414BULL},
    {9, 100, 16, 9, 8, 43, 0xAC19F212DB106432ULL},
    {10, 50, 7, 5, 0, 51, 0x1F5FDDF55E2AC058ULL},
    {10, 100, 19, 100, 12, 52, 0x48E82CF3285A592FULL},
    {10, 100, 3, 21, 0, 53, 0x5F0AF48CD9F1B54BULL},
    {10, 100, 33, 150, 0, 67, 0xEE3023D9665029DDULL},
    {10, 100, 40, 200, 4, 66, 0xA157D59707C981B7ULL},
    {10, 60, 40, 33, 8, 54, 0xD908B8462C20B01FULL},
    {10, 50, 100, 20, 4, 55, 0xACFA096AEEC5D733ULL},
    {10, 100, 190, 4, 0, 56, 0xE3A57DA03F3C332AULL},
    {10, 100, 5, 190, 8, 57, 0x2F707431AACAD623ULL},
    {10, 100, 201, 4, 0, 61, 0x06926FE573B492B0ULL},
    {10, 100, 300, 2, 8, 62, 0xED2144B8AC6F6CA4ULL},
    {10, 100, 260, 3, 0, 63, 0xD141D2711F30D5B0ULL},
    {10, 100, 5, 260, 12, 64, 0x3C12752F1FB120F4ULL},
    {10, 80, 17, 320, 0, 65, 0x7BE5F4027EB1424DULL},
    {11, 1, 7, 5, 0, 71, 0x5EEB3370217E91A2ULL},
    {11, 50, 19, 3, 12, 72, 0x05D28FE63A4B87A1ULL},
    {11, 100, 3, 21, 0, 73, 0x6B3D60EBAC5A1FB9ULL},
    {11, 100, 40, 33, 8, 74, 0x08451D8145CEFE4DULL},
    {11, 25, 33, 17, 0, 75, 0xD0A3882F493A74F1ULL},
};

void golden_hashes() {
    for (const Golden& golden : kGolden) {
        Image image(golden.width, golden.height, golden.padding, golden.seed);
        CHECK(filter(image, golden.kind, golden.amount) == HEARTH_OK);
        if (fnv1a64(image.bytes) != golden.hash) {
            std::fprintf(stderr, "golden mismatch kind=%u amount=%d %ux%u pad=%u seed=%u got=%016llX\n",
                         golden.kind, golden.amount, golden.width, golden.height, golden.padding,
                         golden.seed, static_cast<unsigned long long>(fnv1a64(image.bytes)));
            std::abort();
        }
    }
}

void blur_properties() {
    // A flat opaque field is reproduced exactly at every strength and size.
    const uint8_t flat[4] = {12, 200, 77, 255};
    for (int32_t amount : {1, 25, 100}) {
        Image image(300, 40, flat);
        const std::vector<uint8_t> before = image.bytes;
        CHECK(filter(image, HEARTH_PHOTO_FILTER_BLUR, amount) == HEARTH_OK);
        CHECK(image.bytes == before);
    }
    // A hard black|white step becomes monotonic (no ringing) and stays inside 0..255.
    {
        Image image(260, 3, 0, 1);
        for (uint32_t y = 0; y < image.height; ++y)
            for (uint32_t x = 0; x < image.width; ++x) {
                const uint8_t value = x < 130 ? 0 : 255;
                uint8_t* p = image.at(x, y);
                p[0] = p[1] = p[2] = value; p[3] = 255;
            }
        CHECK(filter(image, HEARTH_PHOTO_FILTER_BLUR, 100) == HEARTH_OK);
        for (uint32_t y = 0; y < image.height; ++y) {
            CHECK(image.at(0, y)[0] == 0 && image.at(259, y)[0] == 255);
            for (uint32_t x = 1; x < image.width; ++x) {
                CHECK(image.at(x, y)[0] >= image.at(x - 1, y)[0]);
                CHECK(image.at(x, y)[3] == 255);
            }
            // Symmetric about the step: value(129 - k) + value(130 + k) == 255 within 1.
            for (uint32_t k = 0; k < 10; ++k) {
                const int sum = image.at(129 - k, y)[0] + image.at(130 + k, y)[0];
                CHECK(sum >= 254 && sum <= 256);
            }
        }
    }
    // A single white pixel spreads symmetrically and never gains brightness. 261 px
    // gives sigma 2.61 and an odd three-box size (d = 5), so every window is centred
    // and mirrored positions round identically; x/y transposition differs by rounding.
    {
        const uint8_t black[4] = {0, 0, 0, 255};
        Image image(261, 261, black);
        uint8_t* centre = image.at(130, 130);
        centre[0] = centre[1] = centre[2] = 255;
        CHECK(filter(image, HEARTH_PHOTO_FILTER_BLUR, 100) == HEARTH_OK);
        CHECK(image.at(130, 130)[0] < 255 && image.at(130, 130)[0] > 0);
        CHECK(image.at(130, 130)[0] >= image.at(131, 130)[0]);
        for (uint32_t k = 1; k <= 12; ++k) {
            CHECK(image.at(130 - k, 130)[0] == image.at(130 + k, 130)[0]);
            CHECK(image.at(130, 130 - k)[0] == image.at(130, 130 + k)[0]);
            CHECK(std::abs(image.at(130 - k, 130)[0] - image.at(130, 130 - k)[0]) <= 1);
        }
    }
    // Transparent pixels do not bleed their (hidden) colour into opaque neighbours.
    {
        Image image(200, 4, 0, 5);
        for (uint32_t y = 0; y < image.height; ++y)
            for (uint32_t x = 0; x < image.width; ++x) {
                uint8_t* p = image.at(x, y);
                if (x < 100) { p[0] = 255; p[1] = 0; p[2] = 0; p[3] = 255; }
                else { p[0] = 0; p[1] = 255; p[2] = 255; p[3] = 0; }
            }
        CHECK(filter(image, HEARTH_PHOTO_FILTER_BLUR, 100) == HEARTH_OK);
        bool saw_partial_alpha = false;
        for (uint32_t y = 0; y < image.height; ++y)
            for (uint32_t x = 0; x < image.width; ++x) {
                const uint8_t* p = image.at(x, y);
                if (p[3] == 0) CHECK(p[0] == 0 && p[1] == 0 && p[2] == 0);
                else CHECK(p[0] == 255 && p[1] == 0 && p[2] == 0);
                if (p[3] > 0 && p[3] < 255) saw_partial_alpha = true;
            }
        CHECK(saw_partial_alpha);
    }
    // Rows beyond the visible width (padding) are never written.
    {
        Image image(60, 30, 16, 6);
        const std::vector<uint8_t> before = image.bytes;
        CHECK(filter(image, HEARTH_PHOTO_FILTER_BLUR, 100) == HEARTH_OK);
        for (uint32_t y = 0; y < image.height; ++y)
            CHECK(std::memcmp(image.at(0, y) + image.width * 4, before.data() + y * image.stride + image.width * 4, 16) == 0);
    }
}

void sharpen_properties() {
    const uint8_t flat[4] = {90, 91, 92, 200};
    Image flat_image(40, 30, flat);
    const std::vector<uint8_t> flat_before = flat_image.bytes;
    CHECK(filter(flat_image, HEARTH_PHOTO_FILTER_SHARPEN, 100) == HEARTH_OK);
    CHECK(flat_image.bytes == flat_before);

    Image image(50, 40, 0, 8);
    const std::vector<uint8_t> before = image.bytes;
    CHECK(filter(image, HEARTH_PHOTO_FILTER_SHARPEN, 60) == HEARTH_OK);
    bool changed = false;
    for (size_t i = 0; i < image.bytes.size(); i += 4) {
        CHECK(image.bytes[i + 3] == before[i + 3]);          // alpha never changes
        if (before[i + 3] == 0)                              // transparent bytes are kept verbatim
            CHECK(std::memcmp(&image.bytes[i], &before[i], 4) == 0);
        else
            for (int c = 0; c < 3; ++c) {
                changed = changed || image.bytes[i + c] != before[i + c];
                // Premultiplied colour is clamped to 0..alpha, so straight colour stays 0..255.
            }
    }
    CHECK(changed);

    // A dark line on a light opaque field gets darker in its centre and halos stay in range.
    const uint8_t light[4] = {200, 200, 200, 255};
    Image line(41, 41, light);
    for (uint32_t y = 0; y < line.height; ++y) {
        uint8_t* p = line.at(20, y);
        p[0] = p[1] = p[2] = 100;
    }
    CHECK(filter(line, HEARTH_PHOTO_FILTER_SHARPEN, 100) == HEARTH_OK);
    CHECK(line.at(20, 20)[0] < 100);
    CHECK(line.at(19, 20)[0] > 200);
    CHECK(line.at(0, 20)[0] == 200 && line.at(40, 20)[0] == 200);
}

void amount_monotonic_and_idempotence() {
    // The same request on the same bytes always gives the same bytes.
    for (uint32_t kind = HEARTH_PHOTO_FILTER_HUE; kind <= HEARTH_PHOTO_FILTER_SHARPEN; ++kind) {
        Image a(70, 40, 4, 500 + kind);
        Image b = a;
        CHECK(filter(a, kind, 40) == HEARTH_OK);
        CHECK(filter(b, kind, 40) == HEARTH_OK);
        CHECK(a.bytes == b.bytes);
    }
    // Stronger blur never leaves more contrast than weaker blur on a step edge.
    int previous = 256;
    for (int32_t amount : {5, 20, 60, 100}) {
        Image image(200, 3, 0, 1);
        for (uint32_t y = 0; y < 3; ++y)
            for (uint32_t x = 0; x < 200; ++x) {
                uint8_t* p = image.at(x, y);
                p[0] = p[1] = p[2] = x < 100 ? 0 : 255; p[3] = 255;
            }
        CHECK(filter(image, HEARTH_PHOTO_FILTER_BLUR, amount) == HEARTH_OK);
        const int contrast = image.at(101, 1)[0] - image.at(98, 1)[0];
        CHECK(contrast <= previous);
        previous = contrast;
    }
}
}  // namespace

int main() {
    refusals();
    adjust_kinds_match_adjust();
    pointwise_pixels();
    grayscale_matches_photo_apply();
    golden_hashes();
    blur_properties();
    sharpen_properties();
    amount_monotonic_and_idempotence();
    std::puts("photo filters contract passed");
    return 0;
}

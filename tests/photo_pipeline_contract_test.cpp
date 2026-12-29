#include "hearth/photo_pipeline.h"
#include <algorithm>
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
    Image(uint32_t w, uint32_t h, size_t padding, Random& random)
        : width(w), height(h), stride(static_cast<size_t>(w) * 4 + padding),
          bytes(stride * h) { for (auto& b : bytes) b = random.byte(); }
    HearthPhotoView view() const {
        return HearthPhotoView{sizeof(HearthPhotoView), bytes.data(), bytes.size(), width, height, stride};
    }
    HearthPhotoMutableView mutable_view() {
        return HearthPhotoMutableView{sizeof(HearthPhotoMutableView), bytes.data(), bytes.size(),
                                      width, height, stride};
    }
};

HearthPhotoStep step(uint32_t kind, int32_t p0 = 0, int32_t p1 = 0, int32_t p2 = 0, int32_t p3 = 0,
                     int32_t p4 = 0, int32_t p5 = 0) {
    return HearthPhotoStep{kind, {p0, p1, p2, p3, p4, p5}};
}
HearthPhotoStep resize_step(int32_t w, int32_t h) {
    return step(HEARTH_PHOTO_STEP_RESIZE, w, h, HEARTH_PHOTO_RESIZE_ABI, HEARTH_PHOTO_RESIZE_BILINEAR,
                HEARTH_PHOTO_EDGE_CLAMP, HEARTH_PHOTO_ALPHA_PREMULTIPLIED);
}

std::string text_of(HearthBytes& error) {
    std::string text = error.data ? std::string(reinterpret_cast<const char*>(error.data), error.length) : "";
    hearth_bytes_release(&error);
    return text;
}

HearthStatus plan(uint32_t width, uint32_t height, const std::vector<HearthPhotoStep>& steps,
                  HearthPhotoSize& size, std::string& message) {
    const HearthPhotoPlanRequest request{sizeof(HearthPhotoPlanRequest), HEARTH_PHOTO_PIPELINE_ABI,
        width, height, steps.empty() ? nullptr : steps.data(), static_cast<uint32_t>(steps.size())};
    HearthBytes error{};
    const HearthStatus status = hearth_photo_plan(&request, &size, &error);
    message = text_of(error);
    return status;
}

void check_plan(uint32_t width, uint32_t height, const std::vector<HearthPhotoStep>& steps,
                uint32_t expected_width, uint32_t expected_height) {
    HearthPhotoSize size{};
    std::string message;
    CHECK(plan(width, height, steps, size, message) == HEARTH_OK);
    CHECK(message.empty());
    CHECK(size.struct_size == sizeof(HearthPhotoSize));
    if (size.width != expected_width || size.height != expected_height)
        std::fprintf(stderr, "plan got %ux%u expected %ux%u\n", size.width, size.height,
                     expected_width, expected_height);
    CHECK(size.width == expected_width && size.height == expected_height);
}

void check_plan_refused(uint32_t width, uint32_t height, const std::vector<HearthPhotoStep>& steps,
                        const std::string& expected_message) {
    HearthPhotoSize size{9, 9, 9};
    std::string message;
    CHECK(plan(width, height, steps, size, message) == HEARTH_INVALID_ARGUMENT);
    if (message != expected_message)
        std::fprintf(stderr, "plan message \"%s\" expected \"%s\"\n", message.c_str(),
                     expected_message.c_str());
    CHECK(message == expected_message);
    CHECK(size.struct_size == 0 && size.width == 0 && size.height == 0);
}

void check_plan_sizes() {
    check_plan(6, 4, {}, 6, 4);
    for (int32_t orientation = 1; orientation <= 8; ++orientation)
        check_plan(6, 4, {step(HEARTH_PHOTO_STEP_ORIENT, orientation)},
                   orientation >= 5 ? 4 : 6, orientation >= 5 ? 6 : 4);
    check_plan(6, 4, {step(HEARTH_PHOTO_STEP_CROP, 1, 1, 3, 2)}, 3, 2);
    check_plan(6, 4, {step(HEARTH_PHOTO_STEP_CROP, 0, 0, 6, 4)}, 6, 4);
    check_plan(6, 4, {step(HEARTH_PHOTO_STEP_ROTATE, 1)}, 4, 6);
    check_plan(6, 4, {step(HEARTH_PHOTO_STEP_ROTATE, 2)}, 6, 4);
    check_plan(6, 4, {step(HEARTH_PHOTO_STEP_ROTATE, 3)}, 4, 6);
    check_plan(6, 4, {step(HEARTH_PHOTO_STEP_FLIP, HEARTH_PHOTO_STEP_FLIP_HORIZONTAL),
                      step(HEARTH_PHOTO_STEP_FLIP, HEARTH_PHOTO_STEP_FLIP_VERTICAL),
                      step(HEARTH_PHOTO_STEP_GRAYSCALE),
                      step(HEARTH_PHOTO_STEP_FILTER, HEARTH_PHOTO_FILTER_BLUR, 10)}, 6, 4);
    check_plan(6, 4, {resize_step(12, 3)}, 12, 3);
    // SCALE: each side max(1, (side * percent + 50) / 100) in 64-bit integers.
    check_plan(5, 5, {step(HEARTH_PHOTO_STEP_SCALE, 150)}, 8, 8);
    check_plan(1, 1, {step(HEARTH_PHOTO_STEP_SCALE, 10)}, 1, 1);
    check_plan(3, 2, {step(HEARTH_PHOTO_STEP_SCALE, 250)}, 8, 5);
    check_plan(6, 4, {step(HEARTH_PHOTO_STEP_SCALE, 100)}, 6, 4);
    check_plan(4000, 3000, {step(HEARTH_PHOTO_STEP_SCALE, 10)}, 400, 300);
    check_plan(3000, 4000, {step(HEARTH_PHOTO_STEP_ORIENT, 6)}, 4000, 3000);
    check_plan(6, 4, {step(HEARTH_PHOTO_STEP_STRAIGHTEN, 250, 5, 3)}, 5, 3);
    check_plan(6, 4, {step(HEARTH_PHOTO_STEP_STRAIGHTEN, -4500, 6, 4)}, 6, 4);
    // The running size feeds the next step: rotate, crop the rotated image, scale, straighten.
    check_plan(6, 4, {step(HEARTH_PHOTO_STEP_ROTATE, 1), step(HEARTH_PHOTO_STEP_CROP, 1, 2, 3, 4),
                      step(HEARTH_PHOTO_STEP_SCALE, 200), step(HEARTH_PHOTO_STEP_STRAIGHTEN, 100, 6, 8)},
               6, 8);
    check_plan(16384, 1, {}, 16384, 1);
    check_plan(4000, 3000, {}, 4000, 3000);
}

void check_plan_refusals() {
    check_plan_refused(6, 4, {step(HEARTH_PHOTO_STEP_ORIENT, 0)}, "Step 1: Orientation must be 1 to 8");
    check_plan_refused(6, 4, {step(HEARTH_PHOTO_STEP_ORIENT, 9)}, "Step 1: Orientation must be 1 to 8");
    check_plan_refused(6, 4, {step(HEARTH_PHOTO_STEP_GRAYSCALE), step(HEARTH_PHOTO_STEP_ROTATE, 0)},
                       "Step 2: Rotate must be 1 to 3 quarter turns");
    check_plan_refused(6, 4, {step(HEARTH_PHOTO_STEP_ROTATE, 4)},
                       "Step 1: Rotate must be 1 to 3 quarter turns");
    check_plan_refused(6, 4, {step(HEARTH_PHOTO_STEP_FLIP, 0)},
                       "Step 1: Flip must be horizontal (1) or vertical (2)");
    check_plan_refused(6, 4, {step(HEARTH_PHOTO_STEP_FLIP, 3)},
                       "Step 1: Flip must be horizontal (1) or vertical (2)");
    check_plan_refused(6, 4, {step(HEARTH_PHOTO_STEP_CROP, 3, 0, 4, 2)}, "Step 1: Crop is outside the image");
    check_plan_refused(6, 4, {step(HEARTH_PHOTO_STEP_CROP, 0, 0, 0, 2)}, "Step 1: Crop is outside the image");
    check_plan_refused(6, 4, {step(HEARTH_PHOTO_STEP_CROP, -1, 0, 2, 2)}, "Step 1: Crop is outside the image");
    check_plan_refused(6, 4, {step(HEARTH_PHOTO_STEP_CROP, 0, 0, INT32_MAX, 2)}, "Step 1: Crop is outside the image");
    check_plan_refused(6, 4, {step(HEARTH_PHOTO_STEP_GRAYSCALE, 1)},
                       "Step 1: Unused step parameters must be zero");
    check_plan_refused(6, 4, {step(HEARTH_PHOTO_STEP_ORIENT, 1, 0, 0, 0, 0, 1)},
                       "Step 1: Unused step parameters must be zero");
    check_plan_refused(6, 4, {step(HEARTH_PHOTO_STEP_FILTER, HEARTH_PHOTO_FILTER_SEPIA, 5, 1)},
                       "Step 1: Unused step parameters must be zero");
    check_plan_refused(6, 4, {step(HEARTH_PHOTO_STEP_SCALE, 9)}, "Step 1: Scale must be 10 to 400 percent");
    check_plan_refused(6, 4, {step(HEARTH_PHOTO_STEP_SCALE, 401)}, "Step 1: Scale must be 10 to 400 percent");
    check_plan_refused(6, 4, {step(HEARTH_PHOTO_STEP_STRAIGHTEN, 0, 6, 4)},
                       "Step 1: Straighten angle must be nonzero within 45 degrees");
    check_plan_refused(6, 4, {step(HEARTH_PHOTO_STEP_STRAIGHTEN, 4501, 6, 4)},
                       "Step 1: Straighten angle must be nonzero within 45 degrees");
    check_plan_refused(6, 4, {step(HEARTH_PHOTO_STEP_STRAIGHTEN, 100, 7, 4)},
                       "Step 1: Straighten size must be 1 to the current size on each axis");
    check_plan_refused(6, 4, {step(HEARTH_PHOTO_STEP_STRAIGHTEN, 100, 6, 0)},
                       "Step 1: Straighten size must be 1 to the current size on each axis");
    check_plan_refused(6, 4, {resize_step(0, 4)}, "Step 1: Resize must be 1 to 16,384 pixels per side");
    check_plan_refused(6, 4, {resize_step(16385, 1)}, "Step 1: Resize must be 1 to 16,384 pixels per side");
    check_plan_refused(6, 4, {step(HEARTH_PHOTO_STEP_RESIZE, 6, 4, 2, 1, 1, 1)}, "Step 1: Unsupported resize policy");
    check_plan_refused(6, 4, {step(HEARTH_PHOTO_STEP_RESIZE, 6, 4, 1, 2, 1, 1)}, "Step 1: Unsupported resize policy");
    check_plan_refused(6, 4, {step(HEARTH_PHOTO_STEP_RESIZE, 6, 4)}, "Step 1: Unsupported resize policy");
    check_plan_refused(6, 4, {step(0)}, "Step 1: Unknown photo step kind");
    check_plan_refused(6, 4, {step(HEARTH_PHOTO_STEP_FILTER + 1)}, "Step 1: Unknown photo step kind");
    // 4000 x 3000 is exactly 12,000,000 pixels; one more pixel or 400 percent is over the limit.
    check_plan_refused(4000, 3000, {step(HEARTH_PHOTO_STEP_SCALE, 101)},
                       "Step 1: Result is outside 12,000,000 pixels or 16,384 pixels per side");
    check_plan_refused(4000, 3000, {step(HEARTH_PHOTO_STEP_ORIENT, 6), step(HEARTH_PHOTO_STEP_SCALE, 400)},
                       "Step 2: Result is outside 12,000,000 pixels or 16,384 pixels per side");
    check_plan_refused(16384, 1, {step(HEARTH_PHOTO_STEP_SCALE, 101)},
                       "Step 1: Result is outside 12,000,000 pixels or 16,384 pixels per side");
    check_plan_refused(4001, 3000, {}, "Image is outside 12,000,000 pixels or 16,384 pixels per side");
    check_plan_refused(16385, 1, {}, "Image is outside 12,000,000 pixels or 16,384 pixels per side");
    check_plan_refused(0, 4, {}, "Image is outside 12,000,000 pixels or 16,384 pixels per side");
    check_plan_refused(4, 0, {}, "Image is outside 12,000,000 pixels or 16,384 pixels per side");
    // Filter amounts follow each kind's range; zero and out-of-range are refused.
    struct Case { uint32_t kind; int32_t amount; bool ok; };
    const Case cases[] = {
        {HEARTH_PHOTO_FILTER_EXPOSURE, 200, true}, {HEARTH_PHOTO_FILTER_EXPOSURE, -200, true},
        {HEARTH_PHOTO_FILTER_EXPOSURE, 201, false}, {HEARTH_PHOTO_FILTER_EXPOSURE, 0, false},
        {HEARTH_PHOTO_FILTER_CONTRAST, 100, true}, {HEARTH_PHOTO_FILTER_CONTRAST, -101, false},
        {HEARTH_PHOTO_FILTER_HIGHLIGHTS, -100, true}, {HEARTH_PHOTO_FILTER_SHADOWS, 101, false},
        {HEARTH_PHOTO_FILTER_SATURATION, -100, true}, {HEARTH_PHOTO_FILTER_SATURATION, 0, false},
        {HEARTH_PHOTO_FILTER_HUE, 180, true}, {HEARTH_PHOTO_FILTER_HUE, -180, true},
        {HEARTH_PHOTO_FILTER_HUE, 181, false}, {HEARTH_PHOTO_FILTER_HUE, 0, false},
        {HEARTH_PHOTO_FILTER_SEPIA, 1, true}, {HEARTH_PHOTO_FILTER_SEPIA, 100, true},
        {HEARTH_PHOTO_FILTER_SEPIA, 101, false}, {HEARTH_PHOTO_FILTER_SEPIA, -1, false},
        {HEARTH_PHOTO_FILTER_INVERT, 0, false}, {HEARTH_PHOTO_FILTER_INVERT, 100, true},
        {HEARTH_PHOTO_FILTER_GRAYSCALE, 100, true}, {HEARTH_PHOTO_FILTER_GRAYSCALE, 101, false},
        {HEARTH_PHOTO_FILTER_BLUR, 1, true}, {HEARTH_PHOTO_FILTER_BLUR, 101, false},
        {HEARTH_PHOTO_FILTER_SHARPEN, 100, true}, {HEARTH_PHOTO_FILTER_SHARPEN, -5, false},
        {0, 5, false}, {12, 5, false}};
    for (const Case& c : cases) {
        HearthPhotoSize size{};
        std::string message;
        const auto steps = std::vector<HearthPhotoStep>{step(HEARTH_PHOTO_STEP_FILTER,
                                                              static_cast<int32_t>(c.kind), c.amount)};
        const HearthStatus status = plan(6, 4, steps, size, message);
        CHECK((status == HEARTH_OK) == c.ok);
        if (!c.ok) CHECK(message.rfind("Step 1: ", 0) == 0);
    }
}

void check_plan_arguments() {
    const HearthPhotoStep one = step(HEARTH_PHOTO_STEP_GRAYSCALE);
    HearthPhotoSize size{};
    HearthBytes error{};
    HearthPhotoPlanRequest request{sizeof(HearthPhotoPlanRequest), HEARTH_PHOTO_PIPELINE_ABI, 6, 4, &one, 1};
    CHECK(hearth_photo_plan(&request, &size, &error) == HEARTH_OK);
    CHECK(size.width == 6 && size.height == 4);
    CHECK(hearth_photo_plan(&request, &size, nullptr) == HEARTH_INVALID_ARGUMENT);
    CHECK(size.width == 0);
    CHECK(hearth_photo_plan(nullptr, &size, &error) == HEARTH_INVALID_ARGUMENT);
    CHECK(error.data != nullptr && error.length > 0);
    hearth_bytes_release(&error);
    CHECK(hearth_photo_plan(&request, nullptr, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    HearthPhotoPlanRequest bad = request;
    bad.abi_version = 2;
    CHECK(hearth_photo_plan(&bad, &size, &error) == HEARTH_ABI_MISMATCH);
    CHECK(size.width == 0);
    hearth_bytes_release(&error);
    bad = request;
    bad.struct_size = sizeof(HearthPhotoPlanRequest) - 1;
    CHECK(hearth_photo_plan(&bad, &size, &error) == HEARTH_ABI_MISMATCH);
    hearth_bytes_release(&error);
    bad = request;
    bad.steps = nullptr;
    CHECK(hearth_photo_plan(&bad, &size, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    bad = request;
    bad.step_count = HEARTH_PHOTO_STEP_LIMIT + 1;
    CHECK(hearth_photo_plan(&bad, &size, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    // The limit itself is allowed: 2048 grayscale steps keep the size.
    const std::vector<HearthPhotoStep> many(HEARTH_PHOTO_STEP_LIMIT, one);
    bad = request;
    bad.steps = many.data();
    bad.step_count = HEARTH_PHOTO_STEP_LIMIT;
    CHECK(hearth_photo_plan(&bad, &size, &error) == HEARTH_OK);
    CHECK(size.width == 6 && size.height == 4);
    bad.step_count = 0;
    bad.steps = nullptr;
    CHECK(hearth_photo_plan(&bad, &size, &error) == HEARTH_OK);
}

// ---------------------------------------------------------------------------
// Convert

HearthStatus convert(uint32_t width, uint32_t height, uint32_t from, uint32_t to, uint32_t flags,
                     const void* source, size_t source_bytes, void* target, size_t target_bytes,
                     std::string* message = nullptr) {
    const HearthPhotoConvertRequest request{sizeof(HearthPhotoConvertRequest), HEARTH_PHOTO_PIPELINE_ABI,
        width, height, from, to, flags, source, source_bytes, target, target_bytes};
    HearthBytes error{};
    const HearthStatus status = hearth_photo_convert(&request, &error);
    const std::string text = text_of(error);
    if (message) *message = text;
    return status;
}

void check_convert_literals() {
    const uint8_t rgba[8] = {10, 20, 30, 40, 250, 5, 0, 255};
    uint32_t packed[2] = {};
    CHECK(convert(2, 1, HEARTH_PHOTO_PIXEL_RGBA8888, HEARTH_PHOTO_PIXEL_ARGB32, 0, rgba, 8, packed, 8) == HEARTH_OK);
    CHECK(packed[0] == 0x280A141Eu);
    CHECK(packed[1] == 0xFFFA0500u);
    uint8_t back[8] = {};
    CHECK(convert(2, 1, HEARTH_PHOTO_PIXEL_ARGB32, HEARTH_PHOTO_PIXEL_RGBA8888, 0, packed, 8, back, 8) == HEARTH_OK);
    CHECK(std::memcmp(back, rgba, 8) == 0);

    // Flatten over white: channel = (c * a + 255 * (255 - a) + 127) / 255, alpha 255.
    const uint8_t translucent[4] = {200, 100, 0, 128};
    uint8_t flat[4] = {};
    CHECK(convert(1, 1, HEARTH_PHOTO_PIXEL_RGBA8888, HEARTH_PHOTO_PIXEL_RGBA8888,
                  HEARTH_PHOTO_CONVERT_FLATTEN_WHITE, translucent, 4, flat, 4) == HEARTH_OK);
    CHECK(flat[0] == 227 && flat[1] == 177 && flat[2] == 127 && flat[3] == 255);
    const uint8_t clear[4] = {0, 0, 0, 0};
    CHECK(convert(1, 1, HEARTH_PHOTO_PIXEL_RGBA8888, HEARTH_PHOTO_PIXEL_RGBA8888,
                  HEARTH_PHOTO_CONVERT_FLATTEN_WHITE, clear, 4, flat, 4) == HEARTH_OK);
    CHECK(flat[0] == 255 && flat[1] == 255 && flat[2] == 255 && flat[3] == 255);
    uint32_t argb_flat = 0;
    const uint32_t argb_clear = 0;
    CHECK(convert(1, 1, HEARTH_PHOTO_PIXEL_ARGB32, HEARTH_PHOTO_PIXEL_ARGB32,
                  HEARTH_PHOTO_CONVERT_FLATTEN_WHITE, &argb_clear, 4, &argb_flat, 4) == HEARTH_OK);
    CHECK(argb_flat == 0xFFFFFFFFu);
    // Same layout without flags is a plain copy.
    CHECK(convert(1, 1, HEARTH_PHOTO_PIXEL_RGBA8888, HEARTH_PHOTO_PIXEL_RGBA8888, 0, translucent, 4, flat, 4) == HEARTH_OK);
    CHECK(std::memcmp(flat, translucent, 4) == 0);
}

// Every (channel, alpha) pair against an independent evaluation of the documented formula.
void check_convert_exhaustive() {
    std::vector<uint8_t> source(256 * 256 * 4);
    for (uint32_t a = 0; a < 256; ++a)
        for (uint32_t c = 0; c < 256; ++c) {
            uint8_t* pixel = &source[(a * 256 + c) * 4];
            pixel[0] = static_cast<uint8_t>(c);
            pixel[1] = static_cast<uint8_t>(255 - c);
            pixel[2] = static_cast<uint8_t>((c * 37 + a) & 255);
            pixel[3] = static_cast<uint8_t>(a);
        }
    std::vector<uint8_t> flat(source.size());
    CHECK(convert(256, 256, HEARTH_PHOTO_PIXEL_RGBA8888, HEARTH_PHOTO_PIXEL_RGBA8888,
                  HEARTH_PHOTO_CONVERT_FLATTEN_WHITE, source.data(), source.size(), flat.data(),
                  flat.size()) == HEARTH_OK);
    for (size_t i = 0; i < source.size(); i += 4) {
        const uint32_t a = source[i + 3];
        for (int channel = 0; channel < 3; ++channel) {
            const uint32_t expected = (source[i + channel] * a + 255 * (255 - a) + 127) / 255;
            CHECK(flat[i + channel] == expected);
        }
        CHECK(flat[i + 3] == 255);
    }
    // All eight layout / flatten combinations agree with the two-step composition.
    std::vector<uint32_t> packed(256 * 256), packed_flat(256 * 256);
    CHECK(convert(256, 256, HEARTH_PHOTO_PIXEL_RGBA8888, HEARTH_PHOTO_PIXEL_ARGB32, 0, source.data(),
                  source.size(), packed.data(), packed.size() * 4) == HEARTH_OK);
    CHECK(convert(256, 256, HEARTH_PHOTO_PIXEL_ARGB32, HEARTH_PHOTO_PIXEL_ARGB32,
                  HEARTH_PHOTO_CONVERT_FLATTEN_WHITE, packed.data(), packed.size() * 4,
                  packed_flat.data(), packed_flat.size() * 4) == HEARTH_OK);
    std::vector<uint8_t> from_packed(source.size());
    CHECK(convert(256, 256, HEARTH_PHOTO_PIXEL_ARGB32, HEARTH_PHOTO_PIXEL_RGBA8888,
                  HEARTH_PHOTO_CONVERT_FLATTEN_WHITE, packed.data(), packed.size() * 4,
                  from_packed.data(), from_packed.size()) == HEARTH_OK);
    CHECK(from_packed == flat);
    for (size_t i = 0; i < packed_flat.size(); ++i)
        CHECK(packed_flat[i] == ((0xFFu << 24) | (uint32_t(flat[i * 4]) << 16) |
                                 (uint32_t(flat[i * 4 + 1]) << 8) | flat[i * 4 + 2]));
    std::vector<uint8_t> round(source.size());
    CHECK(convert(256, 256, HEARTH_PHOTO_PIXEL_ARGB32, HEARTH_PHOTO_PIXEL_RGBA8888, 0, packed.data(),
                  packed.size() * 4, round.data(), round.size()) == HEARTH_OK);
    CHECK(round == source);
}

void check_convert_refusals() {
    const uint8_t source[16] = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16};
    uint8_t target[16];
    std::memset(target, 0xEE, sizeof(target));
    const auto untouched = [&] {
        for (uint8_t byte : target) CHECK(byte == 0xEE);
    };
    std::string message;
    CHECK(convert(2, 2, 3, HEARTH_PHOTO_PIXEL_RGBA8888, 0, source, 16, target, 16, &message) == HEARTH_INVALID_ARGUMENT);
    CHECK(message == "Unsupported pixel layout or convert flags");
    untouched();
    CHECK(convert(2, 2, HEARTH_PHOTO_PIXEL_RGBA8888, 0, 0, source, 16, target, 16) == HEARTH_INVALID_ARGUMENT);
    CHECK(convert(2, 2, HEARTH_PHOTO_PIXEL_RGBA8888, HEARTH_PHOTO_PIXEL_ARGB32, 2, source, 16, target, 16) == HEARTH_INVALID_ARGUMENT);
    untouched();
    CHECK(convert(2, 2, HEARTH_PHOTO_PIXEL_RGBA8888, HEARTH_PHOTO_PIXEL_ARGB32, 0, source, 15, target, 16, &message) == HEARTH_INVALID_ARGUMENT);
    CHECK(message == "Convert buffers are missing or too small");
    CHECK(convert(2, 2, HEARTH_PHOTO_PIXEL_RGBA8888, HEARTH_PHOTO_PIXEL_ARGB32, 0, source, 16, target, 15) == HEARTH_INVALID_ARGUMENT);
    CHECK(convert(2, 2, HEARTH_PHOTO_PIXEL_RGBA8888, HEARTH_PHOTO_PIXEL_ARGB32, 0, nullptr, 16, target, 16) == HEARTH_INVALID_ARGUMENT);
    CHECK(convert(2, 2, HEARTH_PHOTO_PIXEL_RGBA8888, HEARTH_PHOTO_PIXEL_ARGB32, 0, source, 16, nullptr, 16) == HEARTH_INVALID_ARGUMENT);
    untouched();
    CHECK(convert(0, 2, HEARTH_PHOTO_PIXEL_RGBA8888, HEARTH_PHOTO_PIXEL_ARGB32, 0, source, 16, target, 16, &message) == HEARTH_INVALID_ARGUMENT);
    CHECK(message == "Convert size is outside 12,000,000 pixels or 16,384 pixels per side");
    CHECK(convert(4001, 3000, HEARTH_PHOTO_PIXEL_RGBA8888, HEARTH_PHOTO_PIXEL_ARGB32, 0, source,
                  static_cast<size_t>(4001) * 3000 * 4, target, static_cast<size_t>(4001) * 3000 * 4) == HEARTH_INVALID_ARGUMENT);
    untouched();
    // Overlap, including in-place, is refused; adjacent ranges are fine.
    uint8_t shared[32];
    std::memset(shared, 1, sizeof(shared));
    CHECK(convert(2, 2, HEARTH_PHOTO_PIXEL_RGBA8888, HEARTH_PHOTO_PIXEL_ARGB32, 0, shared, 32, shared, 32, &message) == HEARTH_INVALID_ARGUMENT);
    CHECK(message == "Convert source and target overlap");
    CHECK(convert(2, 2, HEARTH_PHOTO_PIXEL_RGBA8888, HEARTH_PHOTO_PIXEL_ARGB32, 0, shared, 16, shared + 8, 16) == HEARTH_INVALID_ARGUMENT);
    CHECK(convert(2, 2, HEARTH_PHOTO_PIXEL_RGBA8888, HEARTH_PHOTO_PIXEL_ARGB32, 0, shared, 16, shared + 16, 16) == HEARTH_OK);
    // Only the first width * height * 4 bytes of a larger target are written.
    uint8_t big[24];
    std::memset(big, 0xEE, sizeof(big));
    CHECK(convert(2, 2, HEARTH_PHOTO_PIXEL_RGBA8888, HEARTH_PHOTO_PIXEL_RGBA8888, 0, source, 16, big, 24) == HEARTH_OK);
    CHECK(std::memcmp(big, source, 16) == 0);
    for (int i = 16; i < 24; ++i) CHECK(big[i] == 0xEE);
    // ABI and argument checks.
    HearthPhotoConvertRequest request{sizeof(HearthPhotoConvertRequest), HEARTH_PHOTO_PIPELINE_ABI, 2, 2,
        HEARTH_PHOTO_PIXEL_RGBA8888, HEARTH_PHOTO_PIXEL_ARGB32, 0, source, 16, target, 16};
    HearthBytes error{};
    CHECK(hearth_photo_convert(&request, nullptr) == HEARTH_INVALID_ARGUMENT);
    CHECK(hearth_photo_convert(nullptr, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    request.abi_version = 0;
    CHECK(hearth_photo_convert(&request, &error) == HEARTH_ABI_MISMATCH);
    hearth_bytes_release(&error);
    request.abi_version = HEARTH_PHOTO_PIPELINE_ABI;
    request.struct_size = sizeof(HearthPhotoConvertRequest) - 1;
    CHECK(hearth_photo_convert(&request, &error) == HEARTH_ABI_MISMATCH);
    hearth_bytes_release(&error);
    untouched();
}

// ---------------------------------------------------------------------------
// Run

struct Tight {
    uint32_t width = 0, height = 0;
    std::vector<uint8_t> bytes;
    HearthPhotoView view() const {
        return HearthPhotoView{sizeof(HearthPhotoView), bytes.data(), bytes.size(), width, height,
                               static_cast<size_t>(width) * 4};
    }
    HearthPhotoMutableView mutable_view() {
        return HearthPhotoMutableView{sizeof(HearthPhotoMutableView), bytes.data(), bytes.size(),
                                      width, height, static_cast<size_t>(width) * 4};
    }
};

Tight take(HearthPhotoResult& result) {
    CHECK(result.struct_size == sizeof(HearthPhotoResult));
    CHECK(result.row_stride == static_cast<size_t>(result.width) * 4);
    CHECK(result.pixels.length == static_cast<size_t>(result.width) * result.height * 4);
    Tight out;
    out.width = result.width;
    out.height = result.height;
    out.bytes.assign(result.pixels.data, result.pixels.data + result.pixels.length);
    hearth_bytes_release(&result.pixels);
    return out;
}

Tight tight_of(const Image& image) {
    Tight out;
    out.width = image.width;
    out.height = image.height;
    for (uint32_t y = 0; y < image.height; ++y)
        out.bytes.insert(out.bytes.end(), image.bytes.begin() + y * image.stride,
                         image.bytes.begin() + y * image.stride + static_cast<size_t>(image.width) * 4);
    return out;
}

HearthStatus run(const HearthPhotoView& source, const std::vector<HearthPhotoStep>& steps,
                 Tight& out, std::string& message, HearthProgressCallback progress = nullptr,
                 void* context = nullptr) {
    const HearthPhotoRunRequest request{sizeof(HearthPhotoRunRequest), HEARTH_PHOTO_PIPELINE_ABI, &source,
        HEARTH_PHOTO_RGBA8888_SRGB_STRAIGHT, steps.empty() ? nullptr : steps.data(),
        static_cast<uint32_t>(steps.size())};
    HearthPhotoResult result{};
    HearthBytes error{};
    const HearthStatus status = hearth_photo_run(&request, progress, context, &result, &error);
    message = text_of(error);
    if (status == HEARTH_OK) {
        out = take(result);
    } else {
        CHECK(result.pixels.data == nullptr && result.width == 0 && result.height == 0);
    }
    return status;
}

// The same program executed as separate calls of the public entry points on tight buffers.
Tight reference_run(Tight image, const std::vector<HearthPhotoStep>& steps) {
    const auto apply = [&](uint32_t kind, uint32_t x = 0, uint32_t y = 0, uint32_t w = 0, uint32_t h = 0) {
        const HearthPhotoView view = image.view();
        const HearthPhotoOperation operation{sizeof(HearthPhotoOperation),
            static_cast<HearthPhotoOperationKind>(kind), x, y, w, h};
        HearthPhotoResult result{};
        HearthBytes error{};
        CHECK(hearth_photo_apply(&view, &operation, &result, &error) == HEARTH_OK);
        image = take(result);
    };
    const auto resize = [&](uint32_t w, uint32_t h) {
        const HearthPhotoView view = image.view();
        const HearthPhotoResizeRequest request{sizeof(HearthPhotoResizeRequest), HEARTH_PHOTO_RESIZE_ABI,
            &view, HEARTH_PHOTO_RGBA8888_SRGB_STRAIGHT, w, h, HEARTH_PHOTO_RESIZE_BILINEAR,
            HEARTH_PHOTO_EDGE_CLAMP, HEARTH_PHOTO_ALPHA_PREMULTIPLIED};
        HearthPhotoResult result{};
        HearthBytes error{};
        CHECK(hearth_photo_resize(&request, nullptr, nullptr, &result, &error) == HEARTH_OK);
        image = take(result);
    };
    for (const HearthPhotoStep& s : steps) {
        const int32_t* p = s.p;
        switch (s.kind) {
            case HEARTH_PHOTO_STEP_ORIENT:
                switch (p[0]) {
                    case 2: apply(HEARTH_PHOTO_FLIP_HORIZONTAL); break;
                    case 3: apply(HEARTH_PHOTO_ROTATE_180); break;
                    case 4: apply(HEARTH_PHOTO_FLIP_VERTICAL); break;
                    case 5: apply(HEARTH_PHOTO_ROTATE_90); apply(HEARTH_PHOTO_FLIP_HORIZONTAL); break;
                    case 6: apply(HEARTH_PHOTO_ROTATE_90); break;
                    case 7: apply(HEARTH_PHOTO_ROTATE_270); apply(HEARTH_PHOTO_FLIP_HORIZONTAL); break;
                    case 8: apply(HEARTH_PHOTO_ROTATE_270); break;
                    default: break;
                }
                break;
            case HEARTH_PHOTO_STEP_CROP: apply(HEARTH_PHOTO_CROP, p[0], p[1], p[2], p[3]); break;
            case HEARTH_PHOTO_STEP_ROTATE:
                apply(p[0] == 1 ? HEARTH_PHOTO_ROTATE_90 : p[0] == 2 ? HEARTH_PHOTO_ROTATE_180
                                                                     : HEARTH_PHOTO_ROTATE_270);
                break;
            case HEARTH_PHOTO_STEP_FLIP:
                apply(p[0] == 1 ? HEARTH_PHOTO_FLIP_HORIZONTAL : HEARTH_PHOTO_FLIP_VERTICAL);
                break;
            case HEARTH_PHOTO_STEP_GRAYSCALE: apply(HEARTH_PHOTO_GRAYSCALE); break;
            case HEARTH_PHOTO_STEP_RESIZE: resize(p[0], p[1]); break;
            case HEARTH_PHOTO_STEP_SCALE:
                if (p[0] != 100)
                    resize(static_cast<uint32_t>(std::max<uint64_t>(1, (uint64_t(image.width) * p[0] + 50) / 100)),
                           static_cast<uint32_t>(std::max<uint64_t>(1, (uint64_t(image.height) * p[0] + 50) / 100)));
                break;
            case HEARTH_PHOTO_STEP_STRAIGHTEN: {
                const HearthPhotoView view = image.view();
                const HearthPhotoStraightenRequest request{sizeof(HearthPhotoStraightenRequest),
                    HEARTH_PHOTO_STRAIGHTEN_ABI, &view, HEARTH_PHOTO_RGBA8888_SRGB_STRAIGHT, p[0],
                    static_cast<uint32_t>(p[1]), static_cast<uint32_t>(p[2])};
                HearthPhotoResult result{};
                HearthBytes error{};
                CHECK(hearth_photo_straighten(&request, &result, &error) == HEARTH_OK);
                image = take(result);
                break;
            }
            case HEARTH_PHOTO_STEP_FILTER: {
                const HearthPhotoMutableView view = image.mutable_view();
                const HearthPhotoFilterRequest request{sizeof(HearthPhotoFilterRequest),
                    HEARTH_PHOTO_FILTER_ABI, static_cast<uint32_t>(p[0]), p[1]};
                HearthBytes error{};
                CHECK(hearth_photo_filter(&view, &request, &error) == HEARTH_OK);
                break;
            }
            default: CHECK(false);
        }
    }
    return image;
}

// A 3 x 2 image whose pixels are labelled 1..6 in reading order (R = label, G = 2 * label,
// B = 3 * label, A = 255), so every output pixel can be checked against a literal layout.
void check_orientation_literals() {
    Tight source;
    source.width = 3;
    source.height = 2;
    for (uint8_t label = 1; label <= 6; ++label)
        for (uint8_t value : {label, static_cast<uint8_t>(label * 2), static_cast<uint8_t>(label * 3), uint8_t{255}})
            source.bytes.push_back(value);
    struct Expected { int32_t orientation; uint32_t width, height; uint8_t labels[6]; };
    const Expected cases[] = {
        {1, 3, 2, {1, 2, 3, 4, 5, 6}},  // none
        {2, 3, 2, {3, 2, 1, 6, 5, 4}},  // mirror left-right
        {3, 3, 2, {6, 5, 4, 3, 2, 1}},  // rotate 180
        {4, 3, 2, {4, 5, 6, 1, 2, 3}},  // mirror top-bottom
        {5, 2, 3, {1, 4, 2, 5, 3, 6}},  // transpose
        {6, 2, 3, {4, 1, 5, 2, 6, 3}},  // rotate 90 clockwise
        {7, 2, 3, {6, 3, 5, 2, 4, 1}},  // transverse
        {8, 2, 3, {3, 6, 2, 5, 1, 4}},  // rotate 270 clockwise
    };
    for (const Expected& expected : cases) {
        Tight out;
        std::string message;
        CHECK(run(source.view(), {step(HEARTH_PHOTO_STEP_ORIENT, expected.orientation)}, out, message) == HEARTH_OK);
        CHECK(message.empty());
        CHECK(out.width == expected.width && out.height == expected.height);
        for (uint32_t i = 0; i < 6; ++i) {
            const uint8_t label = expected.labels[i];
            const uint8_t* pixel = &out.bytes[i * 4];
            if (pixel[0] != label || pixel[1] != label * 2 || pixel[2] != label * 3 || pixel[3] != 255)
                std::fprintf(stderr, "orientation %d pixel %u got %u expected label %u\n",
                             expected.orientation, i, pixel[0], label);
            CHECK(pixel[0] == label && pixel[1] == label * 2 && pixel[2] == label * 3 && pixel[3] == 255);
        }
    }
}

void check_tight_equal(const Tight& got, const Tight& expected) {
    CHECK(got.width == expected.width && got.height == expected.height);
    CHECK(got.bytes == expected.bytes);
}

void check_run_matches_reference() {
    Random random{12345};
    Image source(23, 17, 12, random);
    const std::vector<uint8_t> before = source.bytes;
    const std::vector<HearthPhotoStep> program = {
        step(HEARTH_PHOTO_STEP_ORIENT, 6),
        step(HEARTH_PHOTO_STEP_CROP, 1, 2, 12, 15),
        step(HEARTH_PHOTO_STEP_FILTER, HEARTH_PHOTO_FILTER_EXPOSURE, 30),
        step(HEARTH_PHOTO_STEP_FILTER, HEARTH_PHOTO_FILTER_BLUR, 25),
        step(HEARTH_PHOTO_STEP_SCALE, 150),
        step(HEARTH_PHOTO_STEP_GRAYSCALE),
        step(HEARTH_PHOTO_STEP_STRAIGHTEN, 300, 15, 20),
        step(HEARTH_PHOTO_STEP_FLIP, HEARTH_PHOTO_STEP_FLIP_VERTICAL),
        step(HEARTH_PHOTO_STEP_FILTER, HEARTH_PHOTO_FILTER_HUE, -40),
        step(HEARTH_PHOTO_STEP_FILTER, HEARTH_PHOTO_FILTER_SHARPEN, 60),
        resize_step(9, 11),
        step(HEARTH_PHOTO_STEP_ROTATE, 3),
        step(HEARTH_PHOTO_STEP_FLIP, HEARTH_PHOTO_STEP_FLIP_HORIZONTAL),
        step(HEARTH_PHOTO_STEP_FILTER, HEARTH_PHOTO_FILTER_SEPIA, 70),
        step(HEARTH_PHOTO_STEP_FILTER, HEARTH_PHOTO_FILTER_INVERT, 100),
    };
    // Every prefix, including the empty program (a tight copy), matches the separate calls.
    for (size_t count = 0; count <= program.size(); ++count) {
        const std::vector<HearthPhotoStep> prefix(program.begin(), program.begin() + count);
        Tight out;
        std::string message;
        CHECK(run(source.view(), prefix, out, message) == HEARTH_OK);
        CHECK(message.empty());
        check_tight_equal(out, reference_run(tight_of(source), prefix));
        HearthPhotoSize size{};
        CHECK(plan(source.width, source.height, prefix, size, message) == HEARTH_OK);
        CHECK(size.width == out.width && size.height == out.height);
    }
    CHECK(source.bytes == before);
    Tight first, second;
    std::string message;
    CHECK(run(source.view(), program, first, message) == HEARTH_OK);
    CHECK(run(source.view(), program, second, message) == HEARTH_OK);
    check_tight_equal(first, second);
    // Every kind as the FIRST step reads the borrowed padded source without modifying it.
    for (const HearthPhotoStep& one : program) {
        Image padded(23, 17, 12, random);
        const std::vector<uint8_t> untouched = padded.bytes;
        HearthPhotoSize size{};
        if (plan(23, 17, {one}, size, message) != HEARTH_OK) continue;
        Tight out;
        CHECK(run(padded.view(), {one}, out, message) == HEARTH_OK);
        check_tight_equal(out, reference_run(tight_of(padded), {one}));
        CHECK(padded.bytes == untouched);
    }
    // The last padded row may be shorter than the stride.
    Image trimmed(5, 4, 9, random);
    HearthPhotoView view = trimmed.view();
    view.byte_length = trimmed.stride * 3 + 20;
    Tight out;
    CHECK(run(view, {step(HEARTH_PHOTO_STEP_FILTER, HEARTH_PHOTO_FILTER_CONTRAST, 20)}, out, message) == HEARTH_OK);
    check_tight_equal(out, reference_run(tight_of(trimmed), {step(HEARTH_PHOTO_STEP_FILTER, HEARTH_PHOTO_FILTER_CONTRAST, 20)}));
    // The maximum program length runs.
    Image tiny(2, 2, 0, random);
    const std::vector<HearthPhotoStep> many(HEARTH_PHOTO_STEP_LIMIT, step(HEARTH_PHOTO_STEP_ROTATE, 1));
    CHECK(run(tiny.view(), many, out, message) == HEARTH_OK);
    check_tight_equal(out, tight_of(tiny));  // 2048 quarter turns is a whole number of turns
}

HearthPhotoStep random_step(Random& random, uint32_t width, uint32_t height) {
    switch (random.below(9)) {
        case 0: return step(HEARTH_PHOTO_STEP_ORIENT, 1 + random.below(8));
        case 1: {
            const uint32_t x = random.below(width), y = random.below(height);
            return step(HEARTH_PHOTO_STEP_CROP, x, y, 1 + random.below(width - x), 1 + random.below(height - y));
        }
        case 2: return step(HEARTH_PHOTO_STEP_ROTATE, 1 + random.below(3));
        case 3: return step(HEARTH_PHOTO_STEP_FLIP, 1 + random.below(2));
        case 4: return step(HEARTH_PHOTO_STEP_GRAYSCALE);
        case 5: return resize_step(1 + random.below(40), 1 + random.below(40));
        case 6: {
            const uint32_t largest = width > height ? width : height;
            const uint32_t cap = largest > 48 ? 100 : 400;
            return step(HEARTH_PHOTO_STEP_SCALE, 10 + random.below(cap - 9));
        }
        case 7: {
            const int32_t angle = 1 + static_cast<int32_t>(random.below(4500));
            return step(HEARTH_PHOTO_STEP_STRAIGHTEN, random.below(2) ? angle : -angle,
                        1 + random.below(width), 1 + random.below(height));
        }
        default: {
            const uint32_t kind = 1 + random.below(11);
            int32_t limit = 100;
            if (kind == HEARTH_PHOTO_FILTER_EXPOSURE) limit = 200;
            if (kind == HEARTH_PHOTO_FILTER_HUE) limit = 180;
            int32_t amount = 1 + static_cast<int32_t>(random.below(limit));
            if (kind <= HEARTH_PHOTO_FILTER_HUE && random.below(2)) amount = -amount;
            return step(HEARTH_PHOTO_STEP_FILTER, kind, amount);
        }
    }
}

void check_random_programs() {
    Random random{987654321};
    for (int round = 0; round < 80; ++round) {
        const uint32_t width = 1 + random.below(30), height = 1 + random.below(30);
        Image source(width, height, random.below(3) * 4, random);
        std::vector<HearthPhotoStep> program;
        uint32_t w = width, h = height;
        const uint32_t length = 1 + random.below(6);
        for (uint32_t i = 0; i < length; ++i) {
            const HearthPhotoStep candidate = random_step(random, w, h);
            HearthPhotoSize size{};
            std::string message;
            if (plan(w, h, {candidate}, size, message) != HEARTH_OK) {
                std::fprintf(stderr, "generator produced an invalid step (kind %u): %s\n",
                             candidate.kind, message.c_str());
                CHECK(false);
            }
            program.push_back(candidate);
            w = size.width;
            h = size.height;
        }
        Tight out;
        std::string message;
        CHECK(run(source.view(), program, out, message) == HEARTH_OK);
        CHECK(out.width == w && out.height == h);
        check_tight_equal(out, reference_run(tight_of(source), program));
        HearthPhotoSize size{};
        CHECK(plan(width, height, program, size, message) == HEARTH_OK);
        CHECK(size.width == w && size.height == h);
    }
}

struct ProgressLog {
    std::vector<double> fractions;
    int cancel_after = -1;  // the callback with this index (0-based) returns 0
};

int record_progress(void* context, double fraction) {
    auto* log = static_cast<ProgressLog*>(context);
    const int index = static_cast<int>(log->fractions.size());
    log->fractions.push_back(fraction);
    return index == log->cancel_after ? 0 : 1;
}

void check_progress_and_cancellation() {
    Random random{4242};
    Image source(20, 15, 4, random);
    const std::vector<HearthPhotoStep> program = {
        resize_step(40, 30), step(HEARTH_PHOTO_STEP_FILTER, HEARTH_PHOTO_FILTER_EXPOSURE, 10),
        step(HEARTH_PHOTO_STEP_GRAYSCALE), step(HEARTH_PHOTO_STEP_SCALE, 50)};
    ProgressLog log;
    Tight expected;
    std::string message;
    CHECK(run(source.view(), program, expected, message, record_progress, &log) == HEARTH_OK);
    CHECK(log.fractions.size() > program.size());
    CHECK(log.fractions.front() == 0.0);
    CHECK(log.fractions.back() == 1.0);
    for (size_t i = 0; i < log.fractions.size(); ++i) {
        CHECK(log.fractions[i] >= 0.0 && log.fractions[i] <= 1.0);
        if (i > 0) CHECK(log.fractions[i] >= log.fractions[i - 1]);
    }
    const size_t total = log.fractions.size();
    for (size_t cancel_at = 0; cancel_at < total; ++cancel_at) {
        ProgressLog cancelling;
        cancelling.cancel_after = static_cast<int>(cancel_at);
        Tight out;
        CHECK(run(source.view(), program, out, message, record_progress, &cancelling) == HEARTH_CANCELLED);
        CHECK(!message.empty());
        CHECK(cancelling.fractions.size() == cancel_at + 1);
    }
    ProgressLog never;
    never.cancel_after = static_cast<int>(total);
    Tight out;
    CHECK(run(source.view(), program, out, message, record_progress, &never) == HEARTH_OK);
    check_tight_equal(out, expected);
    // A refused program never starts: the callback is not called at all.
    ProgressLog refused;
    CHECK(run(source.view(), {step(HEARTH_PHOTO_STEP_GRAYSCALE), step(HEARTH_PHOTO_STEP_SCALE, 5)}, out,
              message, record_progress, &refused) == HEARTH_INVALID_ARGUMENT);
    CHECK(message == "Step 2: Scale must be 10 to 400 percent");
    CHECK(refused.fractions.empty());
}

void check_run_arguments() {
    Random random{7};
    Image source(6, 4, 0, random);
    const HearthPhotoView view = source.view();
    const HearthPhotoStep one = step(HEARTH_PHOTO_STEP_GRAYSCALE);
    HearthPhotoRunRequest request{sizeof(HearthPhotoRunRequest), HEARTH_PHOTO_PIPELINE_ABI, &view,
        HEARTH_PHOTO_RGBA8888_SRGB_STRAIGHT, &one, 1};
    HearthPhotoResult result{};
    HearthBytes error{};
    CHECK(hearth_photo_run(&request, nullptr, nullptr, &result, &error) == HEARTH_OK);
    hearth_bytes_release(&result.pixels);
    CHECK(hearth_photo_run(&request, nullptr, nullptr, &result, nullptr) == HEARTH_INVALID_ARGUMENT);
    CHECK(result.pixels.data == nullptr);
    CHECK(hearth_photo_run(nullptr, nullptr, nullptr, &result, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    CHECK(hearth_photo_run(&request, nullptr, nullptr, nullptr, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    HearthPhotoRunRequest bad = request;
    bad.abi_version = 2;
    CHECK(hearth_photo_run(&bad, nullptr, nullptr, &result, &error) == HEARTH_ABI_MISMATCH);
    hearth_bytes_release(&error);
    bad = request;
    bad.struct_size = sizeof(HearthPhotoRunRequest) - 1;
    CHECK(hearth_photo_run(&bad, nullptr, nullptr, &result, &error) == HEARTH_ABI_MISMATCH);
    hearth_bytes_release(&error);
    bad = request;
    bad.pixel_format = 2;
    CHECK(hearth_photo_run(&bad, nullptr, nullptr, &result, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    bad = request;
    bad.source = nullptr;
    CHECK(hearth_photo_run(&bad, nullptr, nullptr, &result, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    bad = request;
    bad.steps = nullptr;
    CHECK(hearth_photo_run(&bad, nullptr, nullptr, &result, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    bad = request;
    bad.step_count = HEARTH_PHOTO_STEP_LIMIT + 1;
    CHECK(hearth_photo_run(&bad, nullptr, nullptr, &result, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    // Invalid source views: short buffer, short stride, zero size, too many pixels, NULL pixels.
    const auto refused_view = [&](HearthPhotoView candidate) {
        HearthPhotoRunRequest r = request;
        r.source = &candidate;
        CHECK(hearth_photo_run(&r, nullptr, nullptr, &result, &error) == HEARTH_INVALID_ARGUMENT);
        CHECK(result.pixels.data == nullptr);
        hearth_bytes_release(&error);
    };
    HearthPhotoView candidate = view;
    candidate.byte_length -= 1;
    refused_view(candidate);
    candidate = view;
    candidate.row_stride = 23;
    refused_view(candidate);
    candidate = view;
    candidate.width = 0;
    refused_view(candidate);
    candidate = view;
    candidate.pixels = nullptr;
    refused_view(candidate);
    candidate = view;
    candidate.struct_size = 8;
    refused_view(candidate);
    candidate = HearthPhotoView{sizeof(HearthPhotoView), view.pixels, static_cast<size_t>(4001) * 3000 * 4,
                                4001, 3000, static_cast<size_t>(4001) * 4};
    refused_view(candidate);
    candidate = HearthPhotoView{sizeof(HearthPhotoView), view.pixels, static_cast<size_t>(16385) * 4, 16385, 1,
                                static_cast<size_t>(16385) * 4};
    refused_view(candidate);
}

// ---------------------------------------------------------------------------
// Render layer

struct LayerSpec {
    const HearthPhotoView* source = nullptr;
    uint32_t canvas_width = 0, canvas_height = 0;
    std::vector<HearthPhotoStrokeRequest> paint, mask;
    std::vector<HearthPhotoStep> steps;
    uint32_t mode = HEARTH_PHOTO_BLEND_NORMAL, opacity = 100;
    int32_t x = 0, y = 0;
};

template <size_t N>
HearthPhotoStrokeRequest stroke(uint32_t mode, const int32_t (&points)[N], uint32_t radius_px16,
                                uint32_t hardness, uint32_t opacity, uint8_t r = 0, uint8_t g = 0,
                                uint8_t b = 0, uint8_t a = 255) {
    return HearthPhotoStrokeRequest{sizeof(HearthPhotoStrokeRequest), HEARTH_PHOTO_STROKE_ABI, mode,
                                    points, static_cast<uint32_t>(N / 2), radius_px16, hardness,
                                    opacity, {r, g, b, a}};
}

HearthPhotoLayerRequest request_of(const LayerSpec& s) {
    return HearthPhotoLayerRequest{sizeof(HearthPhotoLayerRequest), HEARTH_PHOTO_PIPELINE_ABI, s.source,
        s.canvas_width, s.canvas_height, s.paint.empty() ? nullptr : s.paint.data(),
        static_cast<uint32_t>(s.paint.size()), s.steps.empty() ? nullptr : s.steps.data(),
        static_cast<uint32_t>(s.steps.size()), s.mask.empty() ? nullptr : s.mask.data(),
        static_cast<uint32_t>(s.mask.size()), s.mode, s.opacity, s.x, s.y};
}

HearthStatus render(Image& destination, const LayerSpec& spec, std::string& message,
                    HearthProgressCallback progress = nullptr, void* context = nullptr) {
    const HearthPhotoMutableView view = destination.mutable_view();
    const HearthPhotoLayerRequest request = request_of(spec);
    HearthBytes error{};
    const HearthStatus status = hearth_photo_render_layer(&view, &request, progress, context, &error);
    message = text_of(error);
    return status;
}

Tight tight_of_view(const HearthPhotoView& view) {
    Tight out;
    out.width = view.width;
    out.height = view.height;
    for (uint32_t y = 0; y < view.height; ++y)
        out.bytes.insert(out.bytes.end(), view.pixels + y * view.row_stride,
                         view.pixels + y * view.row_stride + static_cast<size_t>(view.width) * 4);
    return out;
}

// The layer rendered as separate calls of the public entry points on tight buffers.
void reference_render(Image& destination, const LayerSpec& spec) {
    Tight layer;
    if (spec.source) {
        layer = tight_of_view(*spec.source);
    } else {
        layer.width = spec.canvas_width;
        layer.height = spec.canvas_height;
        layer.bytes.assign(static_cast<size_t>(layer.width) * layer.height * 4, 0);
    }
    HearthBytes error{};
    for (const HearthPhotoStrokeRequest& s : spec.paint) {
        const HearthPhotoMutableView view = layer.mutable_view();
        CHECK(hearth_photo_stroke_rgba(&view, &s, &error) == HEARTH_OK);
    }
    layer = reference_run(layer, spec.steps);
    std::vector<uint8_t> mask(static_cast<size_t>(layer.width) * layer.height, 255);
    for (const HearthPhotoStrokeRequest& s : spec.mask) {
        const HearthPhotoMaskMutableView view{sizeof(HearthPhotoMaskMutableView), mask.data(), mask.size(),
                                              layer.width, layer.height, layer.width};
        CHECK(hearth_photo_stroke_mask(&view, &s, &error) == HEARTH_OK);
    }
    const HearthPhotoView layer_view = layer.view();
    const HearthPhotoMaskView mask_view{sizeof(HearthPhotoMaskView), mask.data(), mask.size(), layer.width,
                                        layer.height, layer.width};
    const HearthPhotoBlendRequest blend{sizeof(HearthPhotoBlendRequest), HEARTH_PHOTO_BLEND_ABI, &layer_view,
                                        spec.mask.empty() ? nullptr : &mask_view, spec.mode, spec.opacity,
                                        spec.x, spec.y};
    const HearthPhotoMutableView target = destination.mutable_view();
    CHECK(hearth_photo_blend(&target, &blend, &error) == HEARTH_OK);
}

void check_render_matches_reference() {
    Random random{2024};
    static const int32_t paint_a[] = {24, 24, 120, 90, 200, 40};
    static const int32_t paint_b[] = {60, 150, 60, 30};
    static const int32_t mask_a[] = {40, 40, 100, 80};
    static const int32_t mask_b[] = {8, 8};
    static const int32_t mask_c[] = {120, 100, 30, 20, 110, 40};
    Image source(9, 7, 8, random);
    const std::vector<uint8_t> source_before = source.bytes;
    const HearthPhotoView source_view = source.view();
    const std::vector<HearthPhotoStep> reshape = {step(HEARTH_PHOTO_STEP_ORIENT, 6),
        step(HEARTH_PHOTO_STEP_FILTER, HEARTH_PHOTO_FILTER_SEPIA, 60), step(HEARTH_PHOTO_STEP_SCALE, 150)};
    for (uint32_t mode = HEARTH_PHOTO_BLEND_NORMAL; mode <= HEARTH_PHOTO_BLEND_LIGHTEN; ++mode) {
        for (int variant = 0; variant < 6; ++variant) {
            LayerSpec spec;
            spec.mode = mode;
            spec.opacity = (mode * 17) % 101;
            spec.x = static_cast<int32_t>((mode * 3) % 11) - 4;
            spec.y = static_cast<int32_t>((mode * 5) % 9) - 3;
            if (variant != 4) spec.source = &source_view;
            switch (variant) {
                case 0: break;  // source pixels used directly
                case 1: spec.steps = reshape; break;
                case 2: spec.mask = {stroke(HEARTH_PHOTO_STROKE_ERASE, mask_a, 48, 60, 100)}; break;
                case 3:
                    spec.paint = {stroke(HEARTH_PHOTO_STROKE_PAINT, paint_a, 40, 100, 100, 200, 30, 90, 255),
                                  stroke(HEARTH_PHOTO_STROKE_ERASE, paint_b, 24, 50, 80)};
                    spec.steps = {step(HEARTH_PHOTO_STEP_STRAIGHTEN, 250, 8, 6),
                                  step(HEARTH_PHOTO_STEP_FLIP, HEARTH_PHOTO_STEP_FLIP_HORIZONTAL),
                                  step(HEARTH_PHOTO_STEP_FILTER, HEARTH_PHOTO_FILTER_SATURATION, -35)};
                    spec.mask = {stroke(HEARTH_PHOTO_STROKE_ERASE, mask_a, 32, 100, 100),
                                 stroke(HEARTH_PHOTO_STROKE_PAINT, mask_b, 16, 100, 50)};
                    break;
                case 4:
                    spec.canvas_width = 14;
                    spec.canvas_height = 9;
                    spec.paint = {stroke(HEARTH_PHOTO_STROKE_PAINT, paint_a, 56, 40, 90, 10, 200, 120, 220)};
                    spec.steps = {step(HEARTH_PHOTO_STEP_FILTER, HEARTH_PHOTO_FILTER_HUE, 30)};
                    spec.mask = {stroke(HEARTH_PHOTO_STROKE_ERASE, mask_c, 40, 30, 90)};
                    break;
                default:
                    spec.steps = {step(HEARTH_PHOTO_STEP_ROTATE, 2), step(HEARTH_PHOTO_STEP_GRAYSCALE),
                                  step(HEARTH_PHOTO_STEP_FILTER, HEARTH_PHOTO_FILTER_BLUR, 30)};
                    spec.mask = {stroke(HEARTH_PHOTO_STROKE_ERASE, mask_b, 60, 100, 100)};
                    break;
            }
            Image destination(16, 12, 8, random);
            Image expected = destination;
            std::string message;
            CHECK(render(destination, spec, message) == HEARTH_OK);
            CHECK(message.empty());
            reference_render(expected, spec);
            CHECK(destination.bytes == expected.bytes);
        }
    }
    CHECK(source.bytes == source_before);
}

// The mask lives in the layer's FINAL pixel space: after a quarter turn a 6 x 2 layer is 2 x 6,
// and a stroke at pixel (0, 5) - outside the original 6 x 2 space - hides exactly that pixel.
void check_mask_in_final_space() {
    std::vector<uint8_t> red(6 * 2 * 4);
    for (size_t i = 0; i < red.size(); i += 4) { red[i] = 255; red[i + 1] = 0; red[i + 2] = 0; red[i + 3] = 255; }
    const HearthPhotoView layer{sizeof(HearthPhotoView), red.data(), red.size(), 6, 2, 24};
    Random random{1};
    Image destination(2, 6, 0, random);
    for (size_t i = 0; i < destination.bytes.size(); i += 4) {
        destination.bytes[i] = 0; destination.bytes[i + 1] = 0;
        destination.bytes[i + 2] = 255; destination.bytes[i + 3] = 255;
    }
    static const int32_t centre[] = {8, 88};  // centre of pixel (0, 5)
    LayerSpec spec;
    spec.source = &layer;
    spec.steps = {step(HEARTH_PHOTO_STEP_ROTATE, 1)};
    spec.mask = {stroke(HEARTH_PHOTO_STROKE_ERASE, centre, 8, 100, 100)};
    std::string message;
    CHECK(render(destination, spec, message) == HEARTH_OK);
    for (uint32_t y = 0; y < 6; ++y)
        for (uint32_t x = 0; x < 2; ++x) {
            const uint8_t* pixel = &destination.bytes[(y * 2 + x) * 4];
            const bool hidden = x == 0 && y == 5;
            CHECK(pixel[0] == (hidden ? 0 : 255));
            CHECK(pixel[1] == 0);
            CHECK(pixel[2] == (hidden ? 255 : 0));
            CHECK(pixel[3] == 255);
        }
}

void check_render_refused(const LayerSpec& spec, HearthStatus status, const std::string& message_or_empty) {
    Random random{99};
    Image destination(16, 12, 8, random);
    const std::vector<uint8_t> before = destination.bytes;
    std::string message;
    if (render(destination, spec, message) != status) {
        std::fprintf(stderr, "render status mismatch for message \"%s\"\n", message.c_str());
        CHECK(false);
    }
    if (message_or_empty.empty()) {
        CHECK(!message.empty());
    } else if (message != message_or_empty) {
        std::fprintf(stderr, "render message \"%s\" expected \"%s\"\n", message.c_str(), message_or_empty.c_str());
        CHECK(false);
    }
    CHECK(destination.bytes == before);
}

void check_render_refusals() {
    Random random{5};
    Image source(9, 7, 0, random);
    const HearthPhotoView source_view = source.view();
    static const int32_t points[] = {40, 40, 100, 80};
    LayerSpec base;
    base.source = &source_view;

    LayerSpec spec = base;
    spec.mode = 0;
    check_render_refused(spec, HEARTH_INVALID_ARGUMENT, "Unsupported blend mode or opacity");
    spec = base;
    spec.mode = HEARTH_PHOTO_BLEND_LIGHTEN + 1;
    check_render_refused(spec, HEARTH_INVALID_ARGUMENT, "Unsupported blend mode or opacity");
    spec = base;
    spec.opacity = 101;
    check_render_refused(spec, HEARTH_INVALID_ARGUMENT, "Unsupported blend mode or opacity");
    spec = base;
    spec.canvas_width = 4;
    spec.canvas_height = 4;
    check_render_refused(spec, HEARTH_INVALID_ARGUMENT, "A layer with pixels has no canvas size");
    spec = LayerSpec{};
    check_render_refused(spec, HEARTH_INVALID_ARGUMENT,
                         "Canvas is outside 12,000,000 pixels or 16,384 pixels per side");
    spec.canvas_width = 4001;
    spec.canvas_height = 3000;
    check_render_refused(spec, HEARTH_INVALID_ARGUMENT,
                         "Canvas is outside 12,000,000 pixels or 16,384 pixels per side");
    spec = base;
    spec.steps = {step(HEARTH_PHOTO_STEP_GRAYSCALE), step(HEARTH_PHOTO_STEP_SCALE, 500)};
    check_render_refused(spec, HEARTH_INVALID_ARGUMENT, "Step 2: Scale must be 10 to 400 percent");
    spec = base;
    spec.steps = {step(HEARTH_PHOTO_STEP_CROP, 5, 0, 9, 7)};
    check_render_refused(spec, HEARTH_INVALID_ARGUMENT, "Step 1: Crop is outside the image");

    // Stroke and step lists: a NULL array with a count, and counts above the limits.
    HearthPhotoLayerRequest request = request_of(base);
    Random random2{6};
    Image destination(16, 12, 0, random2);
    const std::vector<uint8_t> before = destination.bytes;
    const HearthPhotoMutableView target = destination.mutable_view();
    const auto refuse = [&](const HearthPhotoLayerRequest& r, HearthStatus expected) {
        HearthBytes error{};
        CHECK(hearth_photo_render_layer(&target, &r, nullptr, nullptr, &error) == expected);
        CHECK(error.data != nullptr && error.length > 0);
        hearth_bytes_release(&error);
        CHECK(destination.bytes == before);
    };
    HearthPhotoLayerRequest bad = request;
    bad.paint_stroke_count = 1;
    refuse(bad, HEARTH_INVALID_ARGUMENT);
    bad = request;
    bad.mask_stroke_count = 1;
    refuse(bad, HEARTH_INVALID_ARGUMENT);
    bad = request;
    bad.step_count = 1;
    refuse(bad, HEARTH_INVALID_ARGUMENT);
    const HearthPhotoStrokeRequest one_stroke = stroke(HEARTH_PHOTO_STROKE_ERASE, points, 32, 100, 100);
    bad = request;
    bad.paint_strokes = &one_stroke;
    bad.paint_stroke_count = HEARTH_PHOTO_LAYER_STROKE_LIMIT + 1;
    refuse(bad, HEARTH_INVALID_ARGUMENT);
    bad = request;
    bad.mask_strokes = &one_stroke;
    bad.mask_stroke_count = HEARTH_PHOTO_LAYER_STROKE_LIMIT + 1;
    refuse(bad, HEARTH_INVALID_ARGUMENT);
    const HearthPhotoStep grayscale = step(HEARTH_PHOTO_STEP_GRAYSCALE);
    bad = request;
    bad.steps = &grayscale;
    bad.step_count = HEARTH_PHOTO_STEP_LIMIT + 1;
    refuse(bad, HEARTH_INVALID_ARGUMENT);
    bad = request;
    bad.abi_version = 2;
    refuse(bad, HEARTH_ABI_MISMATCH);
    bad = request;
    bad.struct_size = sizeof(HearthPhotoLayerRequest) - 1;
    refuse(bad, HEARTH_ABI_MISMATCH);
    HearthBytes error{};
    CHECK(hearth_photo_render_layer(&target, &request, nullptr, nullptr, nullptr) == HEARTH_INVALID_ARGUMENT);
    CHECK(hearth_photo_render_layer(nullptr, &request, nullptr, nullptr, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    CHECK(hearth_photo_render_layer(&target, nullptr, nullptr, nullptr, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    HearthPhotoMutableView bad_target = target;
    bad_target.byte_length -= 1;
    CHECK(hearth_photo_render_layer(&bad_target, &request, nullptr, nullptr, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    HearthPhotoView bad_source = source_view;
    bad_source.row_stride = 3;
    request = request_of(base);
    request.source = &bad_source;
    refuse(request, HEARTH_INVALID_ARGUMENT);
    CHECK(destination.bytes == before);

    // Failures found only while executing an entry point still leave the destination untouched:
    // a stroke radius the stroke entry points refuse comes after paint strokes and steps ran.
    spec = base;
    spec.steps = {step(HEARTH_PHOTO_STEP_FILTER, HEARTH_PHOTO_FILTER_BLUR, 40)};
    spec.mask = {stroke(HEARTH_PHOTO_STROKE_ERASE, points, 32, 100, 100),
                 stroke(HEARTH_PHOTO_STROKE_ERASE, points, 1, 100, 100)};
    check_render_refused(spec, HEARTH_INVALID_ARGUMENT, "");
    spec = base;
    spec.paint = {stroke(HEARTH_PHOTO_STROKE_PAINT, points, 32, 100, 100, 1, 2, 3, 255),
                  stroke(HEARTH_PHOTO_STROKE_PAINT, points, 32, 101, 100)};
    check_render_refused(spec, HEARTH_INVALID_ARGUMENT, "");

    // A layer that shares memory with the destination is refused when its pixels are blended in
    // place, but a program works on a copy so the same request succeeds.
    Random random3{8};
    Image shared(8, 8, 0, random3);
    const HearthPhotoView shared_view = shared.view();
    const HearthPhotoMutableView shared_target = shared.mutable_view();
    const std::vector<uint8_t> shared_before = shared.bytes;
    LayerSpec aliasing;
    aliasing.source = &shared_view;
    HearthPhotoLayerRequest direct = request_of(aliasing);
    CHECK(hearth_photo_render_layer(&shared_target, &direct, nullptr, nullptr, &error) == HEARTH_INVALID_ARGUMENT);
    hearth_bytes_release(&error);
    CHECK(shared.bytes == shared_before);
    aliasing.steps = {step(HEARTH_PHOTO_STEP_FLIP, HEARTH_PHOTO_STEP_FLIP_HORIZONTAL)};
    direct = request_of(aliasing);
    CHECK(hearth_photo_render_layer(&shared_target, &direct, nullptr, nullptr, &error) == HEARTH_OK);
    CHECK(shared.bytes != shared_before);
}

void check_render_progress_and_cancellation() {
    Random random{31};
    Image source(20, 15, 4, random);
    const HearthPhotoView source_view = source.view();
    static const int32_t points[] = {40, 40, 200, 160};
    LayerSpec spec;
    spec.source = &source_view;
    spec.steps = {step(HEARTH_PHOTO_STEP_SCALE, 200), step(HEARTH_PHOTO_STEP_FILTER, HEARTH_PHOTO_FILTER_EXPOSURE, 25)};
    spec.paint = {stroke(HEARTH_PHOTO_STROKE_PAINT, points, 24, 100, 90, 200, 30, 30, 255),
                  stroke(HEARTH_PHOTO_STROKE_PAINT, points, 40, 50, 60, 30, 30, 200, 255)};
    spec.mask = {stroke(HEARTH_PHOTO_STROKE_ERASE, points, 48, 50, 100),
                 stroke(HEARTH_PHOTO_STROKE_PAINT, points, 20, 100, 100)};
    spec.mode = HEARTH_PHOTO_BLEND_SCREEN;
    spec.opacity = 80;
    const Image original(30, 30, 0, random);
    Image destination = original;
    Image expected = original;
    ProgressLog log;
    std::string message;
    CHECK(render(destination, spec, message, record_progress, &log) == HEARTH_OK);
    CHECK(log.fractions.front() == 0.0 && log.fractions.back() == 1.0);
    // 1 opening + 2 paint strokes + 2 steps (>= 1 each) + 2 mask strokes + 1 closing.
    CHECK(log.fractions.size() >= 8);
    for (size_t i = 0; i < log.fractions.size(); ++i) {
        CHECK(log.fractions[i] >= 0.0 && log.fractions[i] <= 1.0);
        if (i > 0) CHECK(log.fractions[i] >= log.fractions[i - 1]);
    }
    reference_render(expected, spec);
    CHECK(destination.bytes == expected.bytes);
    CHECK(destination.bytes != original.bytes);
    const size_t total = log.fractions.size();
    for (size_t cancel_at = 0; cancel_at < total; ++cancel_at) {
        Image cancelled = original;
        ProgressLog cancelling;
        cancelling.cancel_after = static_cast<int>(cancel_at);
        CHECK(render(cancelled, spec, message, record_progress, &cancelling) == HEARTH_CANCELLED);
        CHECK(cancelled.bytes == original.bytes);
        CHECK(cancelling.fractions.size() == cancel_at + 1);
    }
    ProgressLog never;
    never.cancel_after = static_cast<int>(total);
    Image finished = original;
    CHECK(render(finished, spec, message, record_progress, &never) == HEARTH_OK);
    CHECK(finished.bytes == expected.bytes);
}

// PART6_MARKER
}  // namespace

int main() {
    check_plan_sizes();
    check_plan_refusals();
    check_plan_arguments();
    check_convert_literals();
    check_convert_exhaustive();
    check_convert_refusals();
    check_orientation_literals();
    check_run_matches_reference();
    check_random_programs();
    check_progress_and_cancellation();
    check_run_arguments();
    check_render_matches_reference();
    check_mask_in_final_space();
    check_render_refusals();
    check_render_progress_and_cancellation();
    // MAIN_MARKER
    std::puts("photo pipeline contract passed");
    return 0;
}

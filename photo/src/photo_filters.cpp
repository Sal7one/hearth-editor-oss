#include "hearth/photo_filters.h"
#include "hearth/foundation_cpp.h"
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <exception>
#include <iterator>
#include <new>
#include <vector>

// Coefficients and kernels are built in double precision and rounded to
// integers once; the pixel loops are integer only. The pragma and CMake's
// -ffp-contract=off keep the coefficient rounding independent of FMA fusion.
#if defined(__clang__)
#pragma clang fp contract(off)
#endif

namespace {
constexpr uint32_t kMaxDimension = 16384;
constexpr uint64_t kMaxPixels = 12000000u;
constexpr double kPi = 3.14159265358979323846;
constexpr int32_t kHueLimit = 180;
constexpr int32_t kPercentLimit = 100;
// 3 * sqrt(2 * pi) / 4, the W3C box-blur size factor.
constexpr double kBoxSizeFactor = 1.8799712059732503;

HearthStatus fail(HearthStatus status, HearthBytes* error, const char* message) {
    try { hearth::foundation::copy_bytes(error, message); }
    catch (...) { return HEARTH_OUT_OF_MEMORY; }
    return status;
}

bool valid_image(const HearthPhotoMutableView& view) {
    if (view.struct_size < sizeof(HearthPhotoMutableView) || !view.pixels || view.width == 0 ||
        view.height == 0 || view.width > kMaxDimension || view.height > kMaxDimension ||
        static_cast<uint64_t>(view.width) * view.height > kMaxPixels) return false;
    const size_t row_bytes = static_cast<size_t>(view.width) * 4;
    if (view.row_stride < row_bytes || view.row_stride > view.byte_length) return false;
    return (static_cast<size_t>(view.height) - 1) <=
        (view.byte_length - row_bytes) / view.row_stride;
}

// ---- Pointwise colour filters -------------------------------------------------

using Matrix = int32_t[3][3];

uint8_t clamp_q16(int64_t sum) {
    const int64_t value = sum + 32768;  // round half up; negatives clamp to 0.
    if (value <= 0) return 0;
    return static_cast<uint8_t>(std::min<int64_t>(255, value >> 16));
}

void apply_matrix(const HearthPhotoMutableView& image, const Matrix& m) {
    for (uint32_t y = 0; y < image.height; ++y) {
        uint8_t* pixel = image.pixels + static_cast<size_t>(y) * image.row_stride;
        for (uint32_t x = 0; x < image.width; ++x, pixel += 4) {
            const int64_t r = pixel[0], g = pixel[1], b = pixel[2];
            pixel[0] = clamp_q16(m[0][0] * r + m[0][1] * g + m[0][2] * b);
            pixel[1] = clamp_q16(m[1][0] * r + m[1][1] * g + m[1][2] * b);
            pixel[2] = clamp_q16(m[2][0] * r + m[2][1] * g + m[2][2] * b);
        }
    }
}

// W3C Filter Effects Level 1, feColorMatrix type="hueRotate".
void hue_matrix(int32_t degrees, Matrix& m) {
    const double radians = degrees * (kPi / 180.0);
    const double c = std::cos(radians);
    const double s = std::sin(radians);
    const double a[3][3] = {
        {0.213 + c * 0.787 - s * 0.213, 0.715 - c * 0.715 - s * 0.715,
         0.072 - c * 0.072 + s * 0.928},
        {0.213 - c * 0.213 + s * 0.143, 0.715 + c * 0.285 + s * 0.140,
         0.072 - c * 0.072 - s * 0.283},
        {0.213 - c * 0.213 - s * 0.787, 0.715 - c * 0.715 + s * 0.715,
         0.072 + c * 0.928 + s * 0.072}};
    for (int i = 0; i < 3; ++i)
        for (int j = 0; j < 3; ++j)
            m[i][j] = static_cast<int32_t>(std::floor(a[i][j] * 65536.0 + 0.5));
}

// W3C Filter Effects Level 1 sepia() matrix (thousandths), mixed with the
// identity by `percent` in Q16 integers.
void sepia_matrix(int32_t percent, Matrix& m) {
    static constexpr int32_t kThousandths[3][3] = {
        {393, 769, 189}, {349, 686, 168}, {272, 534, 131}};
    for (int i = 0; i < 3; ++i) {
        for (int j = 0; j < 3; ++j) {
            const int32_t full = (kThousandths[i][j] * 65536 + 500) / 1000;
            const int32_t identity = i == j ? 65536 : 0;
            m[i][j] = (full * percent + identity * (kPercentLimit - percent) + 50) / 100;
        }
    }
}

void invert(const HearthPhotoMutableView& image, int32_t percent) {
    uint8_t table[256];
    for (int32_t value = 0; value < 256; ++value)
        table[value] = static_cast<uint8_t>(
            (value * (kPercentLimit - percent) + (255 - value) * percent + 50) / 100);
    for (uint32_t y = 0; y < image.height; ++y) {
        uint8_t* pixel = image.pixels + static_cast<size_t>(y) * image.row_stride;
        for (uint32_t x = 0; x < image.width; ++x, pixel += 4) {
            pixel[0] = table[pixel[0]];
            pixel[1] = table[pixel[1]];
            pixel[2] = table[pixel[2]];
        }
    }
}

void grayscale(const HearthPhotoMutableView& image, int32_t percent) {
    for (uint32_t y = 0; y < image.height; ++y) {
        uint8_t* pixel = image.pixels + static_cast<size_t>(y) * image.row_stride;
        for (uint32_t x = 0; x < image.width; ++x, pixel += 4) {
            // Same luma as HEARTH_PHOTO_GRAYSCALE and the saturation tone.
            const int32_t luma = (77 * pixel[0] + 150 * pixel[1] + 29 * pixel[2] + 128) >> 8;
            for (int channel = 0; channel < 3; ++channel)
                pixel[channel] = static_cast<uint8_t>(
                    (pixel[channel] * (kPercentLimit - percent) + luma * percent + 50) / 100);
        }
    }
}

// ---- Separable blur and unsharp mask -------------------------------------------
//
// Lanes are premultiplied 8.8 fixed point: colour lane = round(c * a * 256 /
// 255), alpha lane = a * 256, so every lane is <= 65280 and a flat opaque
// image is reproduced exactly.

constexpr size_t kStripColumns = 16;
constexpr size_t kStripLanes = kStripColumns * 4;
constexpr uint32_t kMaxGaussRadius = 6;

struct Kernel {
    bool gaussian = false;
    uint32_t radius = 0;
    int32_t taps[2 * kMaxGaussRadius + 1] = {};
    uint32_t before[3] = {};
    uint32_t after[3] = {};
};

Kernel gaussian_kernel(double sigma) {
    Kernel kernel;
    kernel.gaussian = true;
    kernel.radius = std::max<uint32_t>(1, static_cast<uint32_t>(std::ceil(3.0 * sigma)));
    kernel.radius = std::min(kernel.radius, kMaxGaussRadius);
    const int radius = static_cast<int>(kernel.radius);
    double weights[2 * kMaxGaussRadius + 1] = {};
    double total = 0.0;
    for (int j = -radius; j <= radius; ++j) {
        weights[j + radius] = std::exp(-(static_cast<double>(j) * j) / (2.0 * sigma * sigma));
        total += weights[j + radius];
    }
    int64_t sum = 0;
    for (int j = -radius; j <= radius; ++j) {
        kernel.taps[j + radius] =
            static_cast<int32_t>(std::floor(weights[j + radius] / total * 65536.0 + 0.5));
        sum += kernel.taps[j + radius];
    }
    kernel.taps[radius] += static_cast<int32_t>(65536 - sum);
    return kernel;
}

// W3C Filter Effects Level 1, feGaussianBlur: three box blurs for sigma >= 2.
Kernel blur_kernel(uint32_t sigma100) {
    const double sigma = sigma100 / 100.0;
    if (sigma < 2.0) return gaussian_kernel(sigma);
    Kernel kernel;
    const auto d = static_cast<uint32_t>(std::floor(sigma * kBoxSizeFactor + 0.5));
    if (d % 2 == 1) {
        for (int i = 0; i < 3; ++i) kernel.before[i] = kernel.after[i] = (d - 1) / 2;
    } else {
        kernel.before[0] = d / 2;     kernel.after[0] = d / 2 - 1;
        kernel.before[1] = d / 2 - 1; kernel.after[1] = d / 2;
        kernel.before[2] = d / 2;     kernel.after[2] = d / 2;
    }
    return kernel;
}

// sigma = 1.0, radius 3: the normalised Q16 taps sum to exactly 65536.
Kernel sharpen_kernel() {
    Kernel kernel;
    kernel.gaussian = true;
    kernel.radius = 3;
    static constexpr int32_t kTaps[7] = {291, 3539, 15862, 26152, 15862, 3539, 291};
    std::copy(std::begin(kTaps), std::end(kTaps), kernel.taps);
    return kernel;
}

size_t clamp_index(int64_t index, size_t count) {
    if (index < 0) return 0;
    return index >= static_cast<int64_t>(count) ? count - 1 : static_cast<size_t>(index);
}

// One clamped box pass over `count` samples that are `stride` lanes apart; the
// first `lanes` lanes of each sample move together.
void box_pass(const uint16_t* in, uint16_t* out, size_t count, size_t stride, size_t lanes,
              uint32_t before, uint32_t after) {
    const uint32_t size = before + after + 1;
    const uint64_t reciprocal = ((1ull << 32) + size / 2) / size;
    uint32_t sums[kStripLanes] = {};
    for (int64_t k = -static_cast<int64_t>(before); k <= static_cast<int64_t>(after); ++k) {
        const uint16_t* sample = in + clamp_index(k, count) * stride;
        for (size_t lane = 0; lane < lanes; ++lane) sums[lane] += sample[lane];
    }
    for (size_t i = 0; i < count; ++i) {
        uint16_t* target = out + i * stride;
        for (size_t lane = 0; lane < lanes; ++lane)
            target[lane] = static_cast<uint16_t>((sums[lane] * reciprocal + (1ull << 31)) >> 32);
        const uint16_t* leaving = in + clamp_index(static_cast<int64_t>(i) - before, count) * stride;
        const uint16_t* entering =
            in + clamp_index(static_cast<int64_t>(i) + after + 1, count) * stride;
        for (size_t lane = 0; lane < lanes; ++lane) sums[lane] += entering[lane] - leaving[lane];
    }
}

void gauss_pass(const uint16_t* in, uint16_t* out, size_t count, size_t stride, size_t lanes,
                const Kernel& kernel) {
    const int radius = static_cast<int>(kernel.radius);
    uint64_t sums[kStripLanes];
    for (size_t i = 0; i < count; ++i) {
        std::fill_n(sums, lanes, uint64_t{0});
        for (int j = -radius; j <= radius; ++j) {
            const uint16_t* sample = in + clamp_index(static_cast<int64_t>(i) + j, count) * stride;
            const uint64_t weight = static_cast<uint64_t>(kernel.taps[j + radius]);
            for (size_t lane = 0; lane < lanes; ++lane) sums[lane] += weight * sample[lane];
        }
        uint16_t* target = out + i * stride;
        for (size_t lane = 0; lane < lanes; ++lane)
            target[lane] = static_cast<uint16_t>((sums[lane] + 32768) >> 16);
    }
}

// Filters one line held in `first`; the result is in the returned buffer
// (always `second`), and `first` is clobbered.
uint16_t* filter_line(const Kernel& kernel, uint16_t* first, uint16_t* second, size_t count,
                      size_t stride, size_t lanes) {
    if (kernel.gaussian) {
        gauss_pass(first, second, count, stride, lanes, kernel);
        return second;
    }
    box_pass(first, second, count, stride, lanes, kernel.before[0], kernel.after[0]);
    box_pass(second, first, count, stride, lanes, kernel.before[1], kernel.after[1]);
    box_pass(first, second, count, stride, lanes, kernel.before[2], kernel.after[2]);
    return second;
}

void row_to_lanes(const uint8_t* row, size_t count, uint16_t* lanes) {
    for (size_t i = 0; i < count; ++i, row += 4, lanes += 4) {
        const uint32_t alpha = row[3];
        lanes[3] = static_cast<uint16_t>(alpha * 256u);
        for (int channel = 0; channel < 3; ++channel)
            lanes[channel] = static_cast<uint16_t>((row[channel] * alpha * 256u + 127u) / 255u);
    }
}

// Premultiplied 8.8 lanes back to one straight pixel with one round-half-up.
void lanes_to_straight(const uint16_t* lane, uint8_t* pixel) {
    const uint32_t alpha_q8 = lane[3];
    const uint32_t alpha = (alpha_q8 + 128u) >> 8;
    if (alpha == 0) {
        pixel[0] = pixel[1] = pixel[2] = pixel[3] = 0;
        return;
    }
    for (int channel = 0; channel < 3; ++channel)
        pixel[channel] = static_cast<uint8_t>(
            std::min<uint32_t>(255u, (lane[channel] * 255u + alpha_q8 / 2u) / alpha_q8));
    pixel[3] = static_cast<uint8_t>(alpha);
}

// floor((value + 32768) / 65536) for any sign.
int64_t round_q16(int64_t value) {
    const int64_t shifted = value + 32768;
    return shifted >= 0 ? shifted >> 16 : -((-shifted + 65535) >> 16);
}

void sharpen_pixel(const uint16_t* blurred, uint8_t* pixel, int64_t gain_q16) {
    const int64_t alpha = pixel[3];
    if (alpha == 0) return;  // Fully transparent pixels keep their bytes.
    const int64_t alpha_q8 = alpha * 256;
    for (int channel = 0; channel < 3; ++channel) {
        const int64_t original = (static_cast<int64_t>(pixel[channel]) * alpha * 256 + 127) / 255;
        const int64_t detail = original - blurred[channel];
        const int64_t sharpened =
            std::clamp<int64_t>(original + round_q16(detail * gain_q16), 0, alpha_q8);
        pixel[channel] = static_cast<uint8_t>(
            std::min<int64_t>(255, (sharpened * 255 + alpha_q8 / 2) / alpha_q8));
    }
}

// Blurs the image, or (gain_q16 > 0) unsharp-masks it. Every buffer is
// allocated before the first write to the image.
void separable(const HearthPhotoMutableView& image, const Kernel& kernel, int64_t gain_q16) {
    const size_t width = image.width;
    const size_t height = image.height;
    std::vector<uint16_t> middle(width * height * 4);
    std::vector<uint16_t> row_first(width * 4), row_second(width * 4);
    std::vector<uint16_t> strip_first(height * kStripLanes), strip_second(height * kStripLanes);

    for (size_t y = 0; y < height; ++y) {
        row_to_lanes(image.pixels + y * image.row_stride, width, row_first.data());
        const uint16_t* result =
            filter_line(kernel, row_first.data(), row_second.data(), width, 4, 4);
        std::copy(result, result + width * 4, middle.data() + y * width * 4);
    }
    for (size_t x0 = 0; x0 < width; x0 += kStripColumns) {
        const size_t columns = std::min(kStripColumns, width - x0);
        for (size_t y = 0; y < height; ++y) {
            const uint16_t* source = middle.data() + (y * width + x0) * 4;
            std::copy(source, source + columns * 4, strip_first.data() + y * kStripLanes);
        }
        const uint16_t* result = filter_line(kernel, strip_first.data(), strip_second.data(),
                                             height, kStripLanes, columns * 4);
        for (size_t y = 0; y < height; ++y) {
            uint8_t* row = image.pixels + y * image.row_stride + x0 * 4;
            const uint16_t* lanes = result + y * kStripLanes;
            for (size_t k = 0; k < columns; ++k) {
                if (gain_q16 > 0) sharpen_pixel(lanes + k * 4, row + k * 4, gain_q16);
                else lanes_to_straight(lanes + k * 4, row + k * 4);
            }
        }
    }
}
}  // namespace

extern "C" HearthStatus hearth_photo_filter(const HearthPhotoMutableView* image,
        const HearthPhotoFilterRequest* request, HearthBytes* error) {
    hearth::foundation::clear_bytes(error);
    if (!error) return HEARTH_INVALID_ARGUMENT;
    if (!image || !request)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Missing photo filter input");
    if (request->struct_size < sizeof(HearthPhotoFilterRequest) ||
        request->abi_version != HEARTH_PHOTO_FILTER_ABI)
        return fail(HEARTH_ABI_MISMATCH, error, "Invalid photo filter ABI");
    const uint32_t kind = request->kind;
    if (kind < HEARTH_PHOTO_FILTER_EXPOSURE || kind > HEARTH_PHOTO_FILTER_SHARPEN)
        return fail(HEARTH_INVALID_ARGUMENT, error, "Unknown photo filter kind");
    if (kind <= HEARTH_PHOTO_FILTER_SATURATION) {
        const HearthPhotoAdjustRequest adjust{sizeof(HearthPhotoAdjustRequest),
            HEARTH_PHOTO_ADJUST_ABI, kind, request->amount};
        return hearth_photo_adjust(image, &adjust, error);
    }
    if (!valid_image(*image))
        return fail(HEARTH_INVALID_ARGUMENT, error, "Invalid RGBA image for photo filter");
    const int32_t amount = request->amount;
    if (kind == HEARTH_PHOTO_FILTER_HUE) {
        if (amount == 0 || amount < -kHueLimit || amount > kHueLimit)
            return fail(HEARTH_INVALID_ARGUMENT, error, "Hue must be nonzero within 180 degrees");
    } else if (amount < 1 || amount > kPercentLimit) {
        return fail(HEARTH_INVALID_ARGUMENT, error, "Filter amount must be 1 to 100");
    }

    try {
        Matrix matrix;
        switch (kind) {
            case HEARTH_PHOTO_FILTER_HUE:
                hue_matrix(amount, matrix);
                apply_matrix(*image, matrix);
                break;
            case HEARTH_PHOTO_FILTER_SEPIA:
                sepia_matrix(amount, matrix);
                apply_matrix(*image, matrix);
                break;
            case HEARTH_PHOTO_FILTER_INVERT: invert(*image, amount); break;
            case HEARTH_PHOTO_FILTER_GRAYSCALE: grayscale(*image, amount); break;
            case HEARTH_PHOTO_FILTER_BLUR: {
                const int64_t longest = std::max(image->width, image->height);
                const auto sigma100 = static_cast<uint32_t>(
                    std::max<int64_t>(1, (static_cast<int64_t>(amount) * longest + 50) / 100));
                const Kernel kernel = blur_kernel(sigma100);
                // A kernel that rounds to the identity leaves the pixels alone.
                if (kernel.gaussian && kernel.taps[kernel.radius] == 65536) break;
                separable(*image, kernel, 0);
                break;
            }
            default: {  // HEARTH_PHOTO_FILTER_SHARPEN
                const int64_t gain_q16 = (static_cast<int64_t>(amount) * 65536 + 25) / 50;
                separable(*image, sharpen_kernel(), gain_q16);
                break;
            }
        }
        return HEARTH_OK;
    } catch (const std::bad_alloc&) {
        return fail(HEARTH_OUT_OF_MEMORY, error, "Photo filter allocation failed");
    } catch (const std::exception& exception) {
        return fail(HEARTH_INTERNAL_ERROR, error, exception.what());
    } catch (...) {
        return fail(HEARTH_INTERNAL_ERROR, error, "Unknown photo filter error");
    }
}

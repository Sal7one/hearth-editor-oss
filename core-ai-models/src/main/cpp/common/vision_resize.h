// Anti-aliased separable area/box-filter RGB downsampler with ARM64 NEON SIMD acceleration.
// Eliminates thin-line and Arabic calligraphy aliasing when downscaling Rust's 2048x2048
// padded letterbox PNGs down to 640x640 (single overview) or 1280x1280 (2x2 tiles) before
// libmtmd deepseekocr preprocessing, preserving exact aspect and padding ratios.
#pragma once

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <vector>

#if defined(__ARM_NEON) || defined(__aarch64__)
#include <arm_neon.h>
#endif

namespace hearth::ai {

struct AreaTapRange {
    int start = 0;
    int end = 0;
    float w_first = 1.0f;
    float w_last = 1.0f;
    float inv_total = 1.0f;
};

inline std::vector<AreaTapRange> build_area_taps(int src_len, int dst_len) {
    std::vector<AreaTapRange> taps(static_cast<size_t>(dst_len));
    const double scale = static_cast<double>(src_len) / static_cast<double>(dst_len);
    for (int i = 0; i < dst_len; ++i) {
        const double f0 = static_cast<double>(i) * scale;
        const double f1 = std::min(static_cast<double>(src_len), static_cast<double>(i + 1) * scale);
        int s = static_cast<int>(std::floor(f0));
        int e = static_cast<int>(std::ceil(f1));
        if (s < 0) s = 0;
        if (e > src_len) e = src_len;
        if (e <= s) e = std::min(src_len, s + 1);

        AreaTapRange r;
        r.start = s;
        r.end = e;
        if (e - s == 1) {
            r.w_first = static_cast<float>(f1 - f0);
            r.w_last = r.w_first;
        } else {
            r.w_first = static_cast<float>((static_cast<double>(s + 1)) - f0);
            r.w_last = static_cast<float>(f1 - static_cast<double>(e - 1));
        }
        const double span = std::max(1e-6, f1 - f0);
        r.inv_total = static_cast<float>(1.0 / span);
        taps[static_cast<size_t>(i)] = r;
    }
    return taps;
}

// Separable 2-pass area-averaging downscaler (horizontal pass into float32 scratch, vertical pass
// with ARM64 NEON vector accumulation into uint8 RGB). When upscaling or 1:1, falls back to exact
// bilinear/copy.
inline std::vector<unsigned char> downsample_rgb_area(const unsigned char *src,
                                                      int src_w,
                                                      int src_h,
                                                      int dst_w,
                                                      int dst_h) {
    if (!src || src_w <= 0 || src_h <= 0 || dst_w <= 0 || dst_h <= 0) {
        return {};
    }
    const size_t dst_bytes = static_cast<size_t>(dst_w) * static_cast<size_t>(dst_h) * 3u;
    if (src_w == dst_w && src_h == dst_h) {
        return std::vector<unsigned char>(src, src + dst_bytes);
    }

    // Pass 1: Horizontal area integration -> [src_h, dst_w * 3] float32.
    const auto x_taps = build_area_taps(src_w, dst_w);
    const size_t row_floats = static_cast<size_t>(dst_w) * 3u;
    std::vector<float> tmp(static_cast<size_t>(src_h) * row_floats);

    for (int y = 0; y < src_h; ++y) {
        const unsigned char *srow = src + static_cast<size_t>(y) * static_cast<size_t>(src_w) * 3u;
        float *drow = tmp.data() + static_cast<size_t>(y) * row_floats;

        for (int dx = 0; dx < dst_w; ++dx) {
            const auto &tap = x_taps[static_cast<size_t>(dx)];
            float r = 0.0f, g = 0.0f, b = 0.0f;
            if (tap.end - tap.start == 1) {
                const size_t p = static_cast<size_t>(tap.start) * 3u;
                r = static_cast<float>(srow[p]);
                g = static_cast<float>(srow[p + 1]);
                b = static_cast<float>(srow[p + 2]);
            } else {
                const size_t p0 = static_cast<size_t>(tap.start) * 3u;
                r += static_cast<float>(srow[p0]) * tap.w_first;
                g += static_cast<float>(srow[p0 + 1]) * tap.w_first;
                b += static_cast<float>(srow[p0 + 2]) * tap.w_first;

                for (int sx = tap.start + 1; sx < tap.end - 1; ++sx) {
                    const size_t p = static_cast<size_t>(sx) * 3u;
                    r += static_cast<float>(srow[p]);
                    g += static_cast<float>(srow[p + 1]);
                    b += static_cast<float>(srow[p + 2]);
                }

                const size_t p1 = static_cast<size_t>(tap.end - 1) * 3u;
                r += static_cast<float>(srow[p1]) * tap.w_last;
                g += static_cast<float>(srow[p1 + 1]) * tap.w_last;
                b += static_cast<float>(srow[p1 + 2]) * tap.w_last;

                r *= tap.inv_total;
                g *= tap.inv_total;
                b *= tap.inv_total;
            }
            const size_t di = static_cast<size_t>(dx) * 3u;
            drow[di] = r;
            drow[di + 1] = g;
            drow[di + 2] = b;
        }
    }

    // Pass 2: Vertical area integration -> uint8 RGB, vectorized 4 floats at a time on ARM64 NEON.
    const auto y_taps = build_area_taps(src_h, dst_h);
    std::vector<unsigned char> out(dst_bytes);
    std::vector<float> accum(row_floats);

    for (int dy = 0; dy < dst_h; ++dy) {
        const auto &tap = y_taps[static_cast<size_t>(dy)];
        unsigned char *drow = out.data() + static_cast<size_t>(dy) * row_floats;

        if (tap.end - tap.start == 1) {
            const float *srow = tmp.data() + static_cast<size_t>(tap.start) * row_floats;
            for (size_t i = 0; i < row_floats; ++i) {
                drow[i] = static_cast<unsigned char>(std::clamp(std::lround(srow[i]), 0L, 255L));
            }
            continue;
        }

        const float *r0 = tmp.data() + static_cast<size_t>(tap.start) * row_floats;
        const float *r_last = tmp.data() + static_cast<size_t>(tap.end - 1) * row_floats;

        size_t i = 0;
#if defined(__ARM_NEON) || defined(__aarch64__)
        const float32x4_t vw0 = vdupq_n_f32(tap.w_first);
        const float32x4_t vw1 = vdupq_n_f32(tap.w_last);
        const float32x4_t vinv = vdupq_n_f32(tap.inv_total);
        const float32x4_t vzero = vdupq_n_f32(0.0f);
        const float32x4_t v255 = vdupq_n_f32(255.0f);
        const float32x4_t vhalf = vdupq_n_f32(0.5f);

        for (; i + 4 <= row_floats; i += 4) {
            float32x4_t acc = vmulq_f32(vld1q_f32(r0 + i), vw0);
            for (int sy = tap.start + 1; sy < tap.end - 1; ++sy) {
                const float *rm = tmp.data() + static_cast<size_t>(sy) * row_floats;
                acc = vaddq_f32(acc, vld1q_f32(rm + i));
            }
            acc = vmlaq_f32(acc, vld1q_f32(r_last + i), vw1);
            acc = vmulq_f32(acc, vinv);
            acc = vminq_f32(v255, vmaxq_f32(vzero, vaddq_f32(acc, vhalf)));
            uint32x4_t u32 = vcvtq_u32_f32(acc);
            drow[i] = static_cast<unsigned char>(vgetq_lane_u32(u32, 0));
            drow[i + 1] = static_cast<unsigned char>(vgetq_lane_u32(u32, 1));
            drow[i + 2] = static_cast<unsigned char>(vgetq_lane_u32(u32, 2));
            drow[i + 3] = static_cast<unsigned char>(vgetq_lane_u32(u32, 3));
        }
#endif
        for (; i < row_floats; ++i) {
            float acc = r0[i] * tap.w_first;
            for (int sy = tap.start + 1; sy < tap.end - 1; ++sy) {
                const float *rm = tmp.data() + static_cast<size_t>(sy) * row_floats;
                acc += rm[i];
            }
            acc += r_last[i] * tap.w_last;
            acc *= tap.inv_total;
            drow[i] = static_cast<unsigned char>(std::clamp(std::lround(acc), 0L, 255L));
        }
    }
    return out;
}

} // namespace hearth::ai

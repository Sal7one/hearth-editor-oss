// Hand-unrolled ARM64 NEON SIMD vector math kernels for EmbeddingGemma 2 (768-dim F32):
// - 4-accumulator vfmaq_f32 pipeline (16 floats/iter) hides FMA latency on Cortex-X/A7xx/Oryon
// - Finite & zero-norm safety checks matching Hearth's EmbeddingSimilarity contract
// - Batched query x pre-normalized-candidates matrix scoring in one L1-cache-hot pass
#pragma once

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <stdexcept>

#if defined(__aarch64__) || defined(_M_ARM64)
#include <arm_neon.h>
#define HEARTH_HAVE_NEON 1
#else
#define HEARTH_HAVE_NEON 0
#endif

namespace hearth::ai {

inline bool all_finite_f32(const float *data, int dim) {
    for (int i = 0; i < dim; ++i) {
        if (!std::isfinite(data[i])) return false;
    }
    return true;
}

// Computes exact L2 norm squared using 4-way NEON FMA accumulation (fp64 final reduction).
inline double norm_sq_f32(const float *v, int dim) {
    if (!v || dim <= 0) return 0.0;
#if HEARTH_HAVE_NEON
    float32x4_t acc0 = vdupq_n_f32(0.0f);
    float32x4_t acc1 = vdupq_n_f32(0.0f);
    float32x4_t acc2 = vdupq_n_f32(0.0f);
    float32x4_t acc3 = vdupq_n_f32(0.0f);
    int i = 0;
    for (; i + 16 <= dim; i += 16) {
        const float32x4_t x0 = vld1q_f32(v + i);
        const float32x4_t x1 = vld1q_f32(v + i + 4);
        const float32x4_t x2 = vld1q_f32(v + i + 8);
        const float32x4_t x3 = vld1q_f32(v + i + 12);
        acc0 = vfmaq_f32(acc0, x0, x0);
        acc1 = vfmaq_f32(acc1, x1, x1);
        acc2 = vfmaq_f32(acc2, x2, x2);
        acc3 = vfmaq_f32(acc3, x3, x3);
    }
    const float32x4_t sum = vaddq_f32(vaddq_f32(acc0, acc1), vaddq_f32(acc2, acc3));
    double total = static_cast<double>(vaddvq_f32(sum));
    for (; i < dim; ++i) {
        const double x = static_cast<double>(v[i]);
        total += x * x;
    }
    return total;
#else
    double s0 = 0.0, s1 = 0.0, s2 = 0.0, s3 = 0.0;
    int i = 0;
    for (; i + 4 <= dim; i += 4) {
        const double x0 = v[i], x1 = v[i + 1], x2 = v[i + 2], x3 = v[i + 3];
        s0 += x0 * x0; s1 += x1 * x1; s2 += x2 * x2; s3 += x3 * x3;
    }
    double total = (s0 + s1) + (s2 + s3);
    for (; i < dim; ++i) {
        const double x = v[i];
        total += x * x;
    }
    return total;
#endif
}

// Computes dot product of two F32 vectors using 4-way ARM64 NEON vfmaq_f32.
inline double dot_f32(const float *a, const float *b, int dim) {
    if (!a || !b || dim <= 0) return 0.0;
#if HEARTH_HAVE_NEON
    float32x4_t acc0 = vdupq_n_f32(0.0f);
    float32x4_t acc1 = vdupq_n_f32(0.0f);
    float32x4_t acc2 = vdupq_n_f32(0.0f);
    float32x4_t acc3 = vdupq_n_f32(0.0f);
    int i = 0;
    for (; i + 16 <= dim; i += 16) {
        acc0 = vfmaq_f32(acc0, vld1q_f32(a + i),      vld1q_f32(b + i));
        acc1 = vfmaq_f32(acc1, vld1q_f32(a + i + 4),  vld1q_f32(b + i + 4));
        acc2 = vfmaq_f32(acc2, vld1q_f32(a + i + 8),  vld1q_f32(b + i + 8));
        acc3 = vfmaq_f32(acc3, vld1q_f32(a + i + 12), vld1q_f32(b + i + 12));
    }
    const float32x4_t sum = vaddq_f32(vaddq_f32(acc0, acc1), vaddq_f32(acc2, acc3));
    double total = static_cast<double>(vaddvq_f32(sum));
    for (; i < dim; ++i) {
        total += static_cast<double>(a[i]) * static_cast<double>(b[i]);
    }
    return total;
#else
    double s0 = 0.0, s1 = 0.0, s2 = 0.0, s3 = 0.0;
    int i = 0;
    for (; i + 4 <= dim; i += 4) {
        s0 += static_cast<double>(a[i]) * static_cast<double>(b[i]);
        s1 += static_cast<double>(a[i + 1]) * static_cast<double>(b[i + 1]);
        s2 += static_cast<double>(a[i + 2]) * static_cast<double>(b[i + 2]);
        s3 += static_cast<double>(a[i + 3]) * static_cast<double>(b[i + 3]);
    }
    double total = (s0 + s1) + (s2 + s3);
    for (; i < dim; ++i) {
        total += static_cast<double>(a[i]) * static_cast<double>(b[i]);
    }
    return total;
#endif
}

// L2-normalizes a vector in-place (ARM64 NEON vectorized scaling). Returns false on non-finite/zero norm.
inline bool l2_normalize_f32(float *v, int dim) {
    if (!v || dim <= 0 || !all_finite_f32(v, dim)) return false;
    const double nsq = norm_sq_f32(v, dim);
    if (!std::isfinite(nsq) || nsq <= 0.0) return false;
    const float inv = static_cast<float>(1.0 / std::sqrt(nsq));
    if (!std::isfinite(inv)) return false;
#if HEARTH_HAVE_NEON
    const float32x4_t scale = vdupq_n_f32(inv);
    int i = 0;
    for (; i + 16 <= dim; i += 16) {
        vst1q_f32(v + i,      vmulq_f32(vld1q_f32(v + i),      scale));
        vst1q_f32(v + i + 4,  vmulq_f32(vld1q_f32(v + i + 4),  scale));
        vst1q_f32(v + i + 8,  vmulq_f32(vld1q_f32(v + i + 8),  scale));
        vst1q_f32(v + i + 12, vmulq_f32(vld1q_f32(v + i + 12), scale));
    }
    for (; i < dim; ++i) v[i] *= inv;
#else
    for (int i = 0; i < dim; ++i) v[i] *= inv;
#endif
    return true;
}

// Full validated cosine similarity (handles arbitrary unnormalized inputs).
inline double cosine_similarity_f32(const float *a, const float *b, int dim) {
    if (!a || !b || dim <= 0) {
        throw std::invalid_argument("Invalid embedding dimensions");
    }
    if (!all_finite_f32(a, dim) || !all_finite_f32(b, dim)) {
        throw std::invalid_argument("Embedding contains nonfinite values");
    }
    const double na = norm_sq_f32(a, dim);
    const double nb = norm_sq_f32(b, dim);
    if (!(na > 0.0) || !(nb > 0.0) || !std::isfinite(na) || !std::isfinite(nb)) {
        throw std::invalid_argument("Embedding has zero norm");
    }
    const double d = dot_f32(a, b, dim);
    const double sim = d / std::sqrt(na * nb);
    return std::clamp(sim, -1.0, 1.0);
}

// Batched cosine similarity between one query vector and `count` rows stored contiguously in `matrix`.
// Normalizes query once; when `rows_are_unit == true`, each candidate score is a single NEON dot pass.
inline void batch_cosine_f32(
    const float *query,
    const float *matrix,
    int count,
    int dim,
    bool rows_are_unit,
    double *out_scores) {
    if (!query || !matrix || !out_scores || count < 0 || dim <= 0) {
        throw std::invalid_argument("Invalid batch cosine inputs");
    }
    if (!all_finite_f32(query, dim)) {
        throw std::invalid_argument("Query embedding contains nonfinite values");
    }
    const double q_norm_sq = norm_sq_f32(query, dim);
    if (!(q_norm_sq > 0.0) || !std::isfinite(q_norm_sq)) {
        throw std::invalid_argument("Query embedding has zero norm");
    }
    const double inv_q_norm = 1.0 / std::sqrt(q_norm_sq);

    for (int r = 0; r < count; ++r) {
        const float *row = matrix + static_cast<size_t>(r) * static_cast<size_t>(dim);
        if (!all_finite_f32(row, dim)) {
            throw std::invalid_argument("Candidate embedding contains nonfinite values");
        }
        const double d = dot_f32(query, row, dim);
        double sim = 0.0;
        if (rows_are_unit) {
            sim = d * inv_q_norm;
        } else {
            const double r_norm_sq = norm_sq_f32(row, dim);
            if (!(r_norm_sq > 0.0) || !std::isfinite(r_norm_sq)) {
                throw std::invalid_argument("Candidate embedding has zero norm");
            }
            sim = (d * inv_q_norm) / std::sqrt(r_norm_sq);
        }
        out_scores[r] = std::clamp(sim, -1.0, 1.0);
    }
}

} // namespace hearth::ai

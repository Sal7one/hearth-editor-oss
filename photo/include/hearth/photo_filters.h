#ifndef HEARTH_PHOTO_FILTERS_H
#define HEARTH_PHOTO_FILTERS_H

#include "hearth/photo.h"

#ifdef __cplusplus
extern "C" {
#endif

/* Additive filter ABI (docs/research/photo-layer-filters-native-source-gate-2026-09-29.md).
 * One call applies one filter IN PLACE to a caller-owned straight-alpha sRGB
 * RGBA8888 image (HearthPhotoMutableView). The same entry point serves a saved
 * base-photo edit and a per-layer filter, so both evaluate identical pixels.
 *
 * Kinds 1..5 are exactly hearth_photo_adjust (same IDs, ranges and pixels;
 * see photo.h). Kinds 6..11 are new. Alpha bytes are never changed except by
 * BLUR (premultiplied), and a bad struct_size or abi_version is
 * HEARTH_ABI_MISMATCH; every other refusal is HEARTH_INVALID_ARGUMENT. Every
 * argument is validated and every scratch buffer is allocated before the
 * first write, so on any non-OK status the image is unchanged. Not
 * cancellable: work is bounded by the 12,000,000-pixel limit.
 *
 * HUE   amount = degrees, -180..180, nonzero. W3C Filter Effects Level 1
 *       feColorMatrix hueRotate matrix at that angle, each coefficient rounded
 *       to Q16 (round-half-up), applied to straight R, G, B with integers and
 *       clamped: out = clamp((c0*R + c1*G + c2*B + 32768) >> 16). Positive
 *       angles turn red toward green. Grey stays grey.
 * SEPIA amount = percent, 1..100. The W3C sepia matrix mixed with the identity
 *       by `amount` percent in Q16 integers; 100 is the full matrix.
 * INVERT amount = percent, 1..100. out = (c*(100-p) + (255-c)*p + 50) / 100;
 *       100 is 255 - c exactly, 50 is a flat 128.
 * GRAYSCALE amount = percent, 1..100. L = (77R + 150G + 29B + 128) >> 8 (the
 *       luma of HEARTH_PHOTO_GRAYSCALE), out = (c*(100-p) + L*p + 50) / 100;
 *       100 is exactly HEARTH_PHOTO_GRAYSCALE.
 * BLUR  amount = 1..100. Gaussian standard deviation
 *       sigma = amount * max(width, height) / 10000 pixels, taken in hundredths
 *       (sigma100 = max(1, (amount * max(width, height) + 50) / 100)). All
 *       arithmetic is on premultiplied values in 8.8 fixed point with clamped
 *       edges, so a layer never grows and transparent pixels do not bleed
 *       colour. sigma < 2: a true separable Gaussian, radius ceil(3*sigma)
 *       (at most 6), Q16 taps normalised to sum 65536. sigma >= 2: the W3C
 *       three-box approximation with d = floor(sigma * 3*sqrt(2*pi)/4 + 0.5):
 *       odd d is three centred boxes of d; even d is two boxes of d centred on
 *       the pixel boundaries either side and one box of d+1 centred on the
 *       pixel. Each box is a running sum with one fixed-point reciprocal
 *       rounding. A pixel whose blurred alpha rounds to 0 becomes (0, 0, 0, 0).
 *       The image is blurred horizontally first (into a 16-bit 8.8 premultiplied
 *       intermediate, so a flat area of any alpha is reproduced exactly) and then
 *       vertically.
 * SHARPEN amount = 1..100. Unsharp mask on premultiplied colour with a fixed
 *       Gaussian of sigma 1.0 (radius 3, Q16 taps 26152 at the centre then
 *       15862, 3539, 291 outward, sum 65536, clamped edges): P' = P +
 *       gain*(P - blur(P)), gain = amount/50,
 *       clamped to 0..alpha, then un-premultiplied with one round-half-up.
 *       Alpha is unchanged and fully transparent pixels keep their bytes.
 *
 * The view follows hearth_photo_apply's rules (padded rows allowed, only
 * bytes [0, width*4) of each row are touched) with kinds 6..11 limited to
 * <=12,000,000 pixels and <=16,384 per axis. Error bytes are released with
 * hearth_bytes_release. */
#define HEARTH_PHOTO_FILTER_ABI 1u
#define HEARTH_PHOTO_FILTER_EXPOSURE 1u
#define HEARTH_PHOTO_FILTER_CONTRAST 2u
#define HEARTH_PHOTO_FILTER_HIGHLIGHTS 3u
#define HEARTH_PHOTO_FILTER_SHADOWS 4u
#define HEARTH_PHOTO_FILTER_SATURATION 5u
#define HEARTH_PHOTO_FILTER_HUE 6u
#define HEARTH_PHOTO_FILTER_SEPIA 7u
#define HEARTH_PHOTO_FILTER_INVERT 8u
#define HEARTH_PHOTO_FILTER_GRAYSCALE 9u
#define HEARTH_PHOTO_FILTER_BLUR 10u
#define HEARTH_PHOTO_FILTER_SHARPEN 11u

typedef struct HearthPhotoFilterRequest {
    uint32_t struct_size;
    uint32_t abi_version;
    uint32_t kind;
    int32_t amount;
} HearthPhotoFilterRequest;

HearthStatus hearth_photo_filter(const HearthPhotoMutableView* image,
                                 const HearthPhotoFilterRequest* request,
                                 HearthBytes* error);

#ifdef __cplusplus
}
#endif
#endif

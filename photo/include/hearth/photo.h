#ifndef HEARTH_PHOTO_H
#define HEARTH_PHOTO_H

#include "hearth/foundation.h"

#ifdef __cplusplus
extern "C" {
#endif

#define HEARTH_PHOTO_ABI 1u

/* Pixels are RGBA8888. Input is borrowed for this call only; output bytes
 * belong to this library and must be released with hearth_bytes_release. */
typedef struct HearthPhotoView {
    uint32_t struct_size;
    const uint8_t* pixels;
    size_t byte_length;
    uint32_t width;
    uint32_t height;
    size_t row_stride;
} HearthPhotoView;

typedef enum HearthPhotoOperationKind {
    HEARTH_PHOTO_CROP = 1,
    HEARTH_PHOTO_ROTATE_90 = 2,
    HEARTH_PHOTO_ROTATE_180 = 3,
    HEARTH_PHOTO_ROTATE_270 = 4,
    HEARTH_PHOTO_FLIP_HORIZONTAL = 5,
    HEARTH_PHOTO_FLIP_VERTICAL = 6,
    HEARTH_PHOTO_GRAYSCALE = 7
} HearthPhotoOperationKind;

typedef struct HearthPhotoOperation {
    uint32_t struct_size;
    HearthPhotoOperationKind kind;
    uint32_t x;
    uint32_t y;
    uint32_t width;
    uint32_t height;
} HearthPhotoOperation;

typedef struct HearthPhotoResult {
    uint32_t struct_size;
    uint32_t width;
    uint32_t height;
    size_t row_stride;
    HearthBytes pixels;
} HearthPhotoResult;

/* One immutable operation per call. This first correctness slice is for small
 * decoded images; a tiled graph and colour-managed high-bit-depth path are
 * separate work. Failure returns no partial image. */
HearthStatus hearth_photo_apply(const HearthPhotoView* source,
                                const HearthPhotoOperation* operation,
                                HearthPhotoResult* result,
                                HearthBytes* error);

/* Additive resize ABI. Version 1 accepts only straight-alpha sRGB RGBA8888,
 * bilinear sample-center mapping, clamped edges and premultiplied-alpha
 * interpolation. IDs are stored with a document operation; unknown values
 * fail rather than silently selecting a different filter. Input is borrowed
 * for this synchronous call. Output/error use hearth_bytes_release. */
#define HEARTH_PHOTO_RESIZE_ABI 1u
#define HEARTH_PHOTO_RGBA8888_SRGB_STRAIGHT 1u
#define HEARTH_PHOTO_RESIZE_BILINEAR 1u
#define HEARTH_PHOTO_EDGE_CLAMP 1u
#define HEARTH_PHOTO_ALPHA_PREMULTIPLIED 1u
typedef struct HearthPhotoResizeRequest {
    uint32_t struct_size;
    uint32_t abi_version;
    const HearthPhotoView* source;
    uint32_t pixel_format;
    uint32_t target_width;
    uint32_t target_height;
    uint32_t filter;
    uint32_t edge;
    uint32_t alpha;
} HearthPhotoResizeRequest;

/* Source and target are each <=12,000,000 pixels and <=16,384 per axis;
 * source byte length plus output bytes must be <=128 MiB. The callback runs
 * on the caller thread at the start and after each row; returning zero
 * cancels. No result bytes escape on any failure or cancellation. */
HearthStatus hearth_photo_resize(const HearthPhotoResizeRequest* request,
                                 HearthProgressCallback progress,
                                 void* progress_context,
                                 HearthPhotoResult* result,
                                 HearthBytes* error);

/* Additive layer-composite ABI (docs/research/photo-layers-source-gate-2026-09-27.md).
 * Version 1 composites ONE borrowed layer over a caller-owned destination IN
 * PLACE with Porter-Duff source-over. Both images are straight-alpha sRGB
 * RGBA8888 (HEARTH_PHOTO_RGBA8888_SRGB_STRAIGHT); the arithmetic is done on
 * premultiplied values (HEARTH_PHOTO_ALPHA_PREMULTIPLIED) with exact integers
 * and a single round-half-up back to straight RGBA8888:
 *   S = layer_alpha * opacity_percent (0..25500), D = destination alpha,
 *   T = 25500 - S, N = 255*S + D*T,
 *   alpha_out = round(N / 25500),
 *   colour_out = round((255*layer_colour*S + destination_colour*D*T) / N).
 * A pixel whose alpha_out rounds to 0 keeps its destination bytes, so opacity
 * 0 and fully transparent layer pixels change nothing. This is sRGB
 * code-value compositing, not linear-light or colour-managed compositing. */
#define HEARTH_PHOTO_COMPOSITE_ABI 1u
#define HEARTH_PHOTO_COMPOSITE_SOURCE_OVER 1u

/* A caller-owned, writable RGBA8888 image. Only bytes inside
 * [0, width*4) of each of the height rows are read or written. */
typedef struct HearthPhotoMutableView {
    uint32_t struct_size;
    uint8_t* pixels;
    size_t byte_length;
    uint32_t width;
    uint32_t height;
    size_t row_stride;
} HearthPhotoMutableView;

typedef struct HearthPhotoCompositeRequest {
    uint32_t struct_size;
    uint32_t abi_version;
    /* Borrowed for this synchronous call; never written. */
    const HearthPhotoView* layer;
    uint32_t pixel_format;
    uint32_t mode;
    uint32_t alpha;
    /* 0..100. */
    uint32_t opacity_percent;
    /* Layer top-left in destination pixels; may be negative or beyond the
     * destination. The layer is clipped to the destination; no overlap is a
     * successful no-op. */
    int32_t x;
    int32_t y;
} HearthPhotoCompositeRequest;

/* Each image is <=12,000,000 pixels and <=16,384 per axis; the destination
 * and layer byte ranges must not overlap. Every argument is validated before
 * the first write and no memory is allocated, so on any non-OK status the
 * destination is unchanged. Not cancellable: work is bounded by the overlap
 * area; callers check cancellation before and after. The error bytes are
 * library-owned; release them with hearth_bytes_release. */
HearthStatus hearth_photo_composite(HearthPhotoMutableView* destination,
                                    const HearthPhotoCompositeRequest* request,
                                    HearthBytes* error);

/* Additive tone ABI. In place on a caller-owned straight-alpha sRGB RGBA8888 image;
 * alpha bytes are never changed; RGB channels go through one 256-entry LUT
 * (SATURATION alone is per pixel, see below).
 * EXPOSURE: amount = hundredths of a stop, -200..200, nonzero. For code v:
 *   c = v/255; lin = c <= 0.04045 ? c/12.92 : pow((c+0.055)/1.055, 2.4);
 *   lin2 = min(1, lin * exp2(amount/100.0));
 *   out = lin2 <= 0.0031308 ? 12.92*lin2 : 1.055*pow(lin2, 1/2.4) - 0.055;
 *   code = (uint8) floor(out*255 + 0.5) clamped to 0..255   (double precision)
 *   The exact value out*255 is a .5 tie for amount -100 (odd v <= 9) and -200
 *   (v = 2, 6, 10); a double result within 1e-9 of a tie rounds up, so the table
 *   equals exact-arithmetic round-half-up (the nearest non-tie is >1e-6 away).
 * CONTRAST: amount = percent, -100..100, nonzero. Exact integers:
 *   n = 2550000 + (2v - 255) * (100 + amount)^2 + 10000;
 *   code = n <= 0 ? 0 : min(255, n / 20000)      (i.e. round-half-up of 127.5 + (v-127.5)*((100+amount)/100)^2)
 * HIGHLIGHTS, SHADOWS and SATURATION take amount -100..100, nonzero, and use exact
 * integers where round(p/q) = floor((2p + q) / (2q)) with floor division (so a
 * negative numerator rounds half up too), then clamp to 0..255:
 * HIGHLIGHTS (LUT): v <= 128 -> v. Otherwise t = v - 128,
 *   D = amount > 0 ? 255 - v : v - 128, out = v + round(amount*t*t*D / (100*127*127)).
 *   Positive brightens highlights toward 255; negative pulls them toward 128.
 * SHADOWS (LUT): v >= 127 -> v. Otherwise t = 127 - v,
 *   D = amount > 0 ? 128 - v : v, out = v + round(amount*t*t*D / (100*127*127)).
 *   Positive lifts shadows toward 128; negative deepens them toward 0.
 * SATURATION (per pixel): L = (77*R + 150*G + 29*B + 128) >> 8, the luma of
 *   HEARTH_PHOTO_GRAYSCALE; each of R, G, B: out = L + round((c - L)*(100 + amount) / 100).
 *   -100 gives exactly the HEARTH_PHOTO_GRAYSCALE result in every channel.
 * Unknown kind/abi, amount 0 or out of range, or a bad view fail with no change.
 * The view follows hearth_photo_apply's rules (padded rows allowed; only bytes
 * [0, width*4) of each row are touched; <=16,384 per axis). Nothing is allocated.
 * A bad struct_size or abi_version is HEARTH_ABI_MISMATCH; every other refusal
 * is HEARTH_INVALID_ARGUMENT. Error bytes are released with hearth_bytes_release. */
#define HEARTH_PHOTO_ADJUST_ABI 1u
#define HEARTH_PHOTO_ADJUST_EXPOSURE 1u
#define HEARTH_PHOTO_ADJUST_CONTRAST 2u
#define HEARTH_PHOTO_ADJUST_HIGHLIGHTS 3u
#define HEARTH_PHOTO_ADJUST_SHADOWS 4u
#define HEARTH_PHOTO_ADJUST_SATURATION 5u
typedef struct HearthPhotoAdjustRequest {
    uint32_t struct_size;
    uint32_t abi_version;
    uint32_t kind;
    int32_t amount;
} HearthPhotoAdjustRequest;
HearthStatus hearth_photo_adjust(const HearthPhotoMutableView* image,
                                 const HearthPhotoAdjustRequest* request,
                                 HearthBytes* error);

/* Additive straighten ABI. Rotates `source` by angle_centidegrees (-4500..4500, nonzero;
 * POSITIVE = CLOCKWISE on screen, y down) about its centre and renders a
 * target_width x target_height window centred on the rotated image's centre
 * (the caller computes the no-corner size; this call accepts any 1..source-axis size).
 * Output pixel (i,j) centre (i+0.5, j+0.5) maps to u = i+0.5-tw/2, v = j+0.5-th/2, then
 * source x = W/2 + u*cos(t) + v*sin(t), y = H/2 - u*sin(t) + v*cos(t) with t = angle in radians
 * (clockwise-positive for a y-down image; see below), sampled with the SAME
 * premultiplied bilinear, clamp-edge, sample-centre rules as resize v1, double precision,
 * round-half-up to straight RGBA8888. Output bytes as HearthPhotoResult (release with
 * hearth_bytes_release). Limits as resize (<=12,000,000 px, <=16,384 per axis, byte budget).
 * Clockwise check: this is the inverse of the forward map (u, v) = (x'cos t - y'sin t,
 * x'sin t + y'cos t) for a source offset (x', y') from the centre. With y pointing down,
 * a point right of centre (x' > 0, y' = 0) lands at v = x' sin t > 0, i.e. it moves DOWN
 * for t > 0: right -> down is clockwise on screen. Sampling: the source point is
 * (x - 0.5, y - 0.5) in pixel-index units; each axis clamps to [0, size - 1]; the four
 * neighbours are weighted in double by their bilinear weight times alpha; alpha is
 * floor(sum + 0.5) and each colour floor(weighted sum / alpha sum + 0.5), and a
 * pixel whose alpha rounds to 0 is (0, 0, 0, 0). Clamp-edge never produces transparency
 * from an opaque source: a window larger than the no-corner size smears edge pixels.
 * The source is <=12,000,000 px; source byte_length plus the tightly packed output
 * must be <=128 MiB. A bad struct_size or abi_version is HEARTH_ABI_MISMATCH; every
 * other refusal is HEARTH_INVALID_ARGUMENT. Not cancellable. Any failure returns no
 * result bytes. */
#define HEARTH_PHOTO_STRAIGHTEN_ABI 1u
typedef struct HearthPhotoStraightenRequest {
    uint32_t struct_size;
    uint32_t abi_version;
    const HearthPhotoView* source;
    uint32_t pixel_format;          /* HEARTH_PHOTO_RGBA8888_SRGB_STRAIGHT */
    int32_t angle_centidegrees;
    uint32_t target_width;
    uint32_t target_height;
} HearthPhotoStraightenRequest;
HearthStatus hearth_photo_straighten(const HearthPhotoStraightenRequest* request,
                                     HearthPhotoResult* result,
                                     HearthBytes* error);

#ifdef __cplusplus
}
#endif
#endif

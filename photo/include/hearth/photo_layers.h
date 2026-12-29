#ifndef HEARTH_PHOTO_LAYERS_H
#define HEARTH_PHOTO_LAYERS_H

/* Additive layer-engine ABI for P03: blend-mode compositing with an optional
 * 8-bit layer mask, and a deterministic brush/erase stroke rasterizer for
 * RGBA8888 paint layers and 8-bit masks. Sources and decisions:
 * docs/research/photo-blend-mask-brush-source-gate-2026-09-29.md.
 *
 * Common rules for every function below:
 * - Calls are synchronous. Every input is borrowed for the call only; nothing
 *   is retained and no memory proportional to the image size is allocated.
 * - Every argument is validated before the first write. On any non-OK status
 *   the destination/target bytes are unchanged; on HEARTH_OK they have been
 *   modified in place. Only bytes inside [0, width*bytes_per_pixel) of each of
 *   the height rows are read or written; row padding is never touched.
 * - Each image or mask is <=12,000,000 pixels and <=16,384 pixels per axis.
 * - Read-only inputs must not share memory with the written image.
 * - `error` must be non-NULL and zero-initialized (or released). A failure
 *   message is library-owned UTF-8; release it with hearth_bytes_release.
 *   A NULL `error` returns HEARTH_INVALID_ARGUMENT with no message.
 * - Not cancellable: work is bounded as documented per function; callers
 *   check cancellation before and after the call. */

#include "hearth/photo.h"

#ifdef __cplusplus
extern "C" {
#endif

/* 8-bit coverage, row-major; 255 = layer fully shown, 0 = hidden. One byte
 * per pixel; row_stride >= width. */
typedef struct HearthPhotoMaskView {
    uint32_t struct_size;
    const uint8_t* values;
    size_t byte_length;
    uint32_t width;
    uint32_t height;
    size_t row_stride;
} HearthPhotoMaskView;

/* A caller-owned, writable 8-bit mask with the same layout. */
typedef struct HearthPhotoMaskMutableView {
    uint32_t struct_size;
    uint8_t* values;
    size_t byte_length;
    uint32_t width;
    uint32_t height;
    size_t row_stride;
} HearthPhotoMaskMutableView;

/* ---------------------------------------------------------------------------
 * Blend (ABI 1)
 *
 * Composites ONE borrowed straight-alpha sRGB RGBA8888 layer over a
 * caller-owned straight-alpha sRGB RGBA8888 destination IN PLACE. The layer's
 * top-left is at (x, y) in destination pixels; it is clipped to the
 * destination and no overlap is a successful no-op. This is sRGB code-value
 * compositing, not linear-light or colour-managed compositing.
 *
 * Per overlapping pixel, with integers:
 *   m = mask value at the layer pixel (255 when mask is NULL)
 *   S = (layer_alpha * opacity_percent * m + 127) / 255   in 0..25500
 *       (S == layer_alpha * opacity_percent exactly when m == 255)
 *   D = destination alpha, T = 25500 - S, N = 255*S + D*T
 *   alpha_out = round_half_up(N / 25500) = (N + 12750) / 25500
 * A pixel whose alpha_out is 0 keeps ALL its destination bytes (so opacity 0,
 * mask 0 and fully transparent layer pixels change nothing).
 *
 * HEARTH_PHOTO_BLEND_NORMAL is exact integer source-over, byte-identical to
 * hearth_photo_composite (photo.h) when mask is NULL:
 *   colour_out = (2*(255*Cs*S + Cd*D*T) + N) / (2*N)     (round half up)
 *
 * Every other mode follows W3C Compositing and Blending Level 1 separable
 * blending on straight colours in [0,1] (cs = Cs/255, cb = Cd/255,
 * ab = D/255), computed in IEEE double precision:
 *   cs' = (1 - ab)*cs + ab*B(cb, cs)
 * then the same source-over with coverage S:
 *   colour_out = round_half_up((255*(255*cs')*S + Cd*D*T) / N), clamped 0..255
 * where round_half_up(v) = floor(v + 0.5) is the single rounding to 8 bits.
 * The destination alpha arithmetic is exactly the integer NORMAL formula.
 * B(cb, cs):
 *   MULTIPLY   cb*cs
 *   SCREEN     cb + cs - cb*cs
 *   OVERLAY    HardLight(cs, cb): cb <= 0.5 ? 2*cs*cb : 1 - 2*(1-cs)*(1-cb)
 *   SOFT_LIGHT cs <= 0.5 ? cb - (1-2*cs)*cb*(1-cb)
 *                        : cb + (2*cs-1)*(Dd(cb) - cb),
 *              Dd(cb) = cb <= 0.25 ? ((16*cb - 12)*cb + 4)*cb : sqrt(cb)
 *   DARKEN     min(cb, cs)
 *   LIGHTEN    max(cb, cs)
 * Non-NORMAL results are deterministic IEEE-754 double arithmetic without
 * fused multiply-add; a value whose exact rational result is a .5 tie may
 * round either way because of double rounding of intermediates. Over a fully
 * transparent destination pixel (D == 0) every mode reduces to NORMAL's
 * straight source colour. */
#define HEARTH_PHOTO_BLEND_ABI 1u
#define HEARTH_PHOTO_BLEND_NORMAL 1u
#define HEARTH_PHOTO_BLEND_MULTIPLY 2u
#define HEARTH_PHOTO_BLEND_SCREEN 3u
#define HEARTH_PHOTO_BLEND_OVERLAY 4u
#define HEARTH_PHOTO_BLEND_SOFT_LIGHT 5u
#define HEARTH_PHOTO_BLEND_DARKEN 6u
#define HEARTH_PHOTO_BLEND_LIGHTEN 7u

typedef struct HearthPhotoBlendRequest {
    uint32_t struct_size;
    uint32_t abi_version;                    /* HEARTH_PHOTO_BLEND_ABI */
    const HearthPhotoView* layer;            /* straight-alpha sRGB RGBA8888 */
    const HearthPhotoMaskView* mask;         /* NULL = all 255; else exactly layer-sized */
    uint32_t mode;                           /* HEARTH_PHOTO_BLEND_* */
    uint32_t opacity_percent;                /* 0..100 */
    int32_t x;                               /* layer top-left in destination pixels; clipped */
    int32_t y;
} HearthPhotoBlendRequest;

/* Refusals: a short struct_size or an abi_version other than
 * HEARTH_PHOTO_BLEND_ABI returns HEARTH_ABI_MISMATCH. A missing destination,
 * request or layer, an invalid or oversized view, an unknown mode, opacity
 * above 100, a mask whose width/height differ from the layer's, or a layer or
 * mask sharing memory with the destination returns HEARTH_INVALID_ARGUMENT.
 * Work is bounded by the overlap area (<=12,000,000 pixels). */
HearthStatus hearth_photo_blend(const HearthPhotoMutableView* destination,
                                const HearthPhotoBlendRequest* request,
                                HearthBytes* error);

/* ---------------------------------------------------------------------------
 * Stroke (ABI 1)
 *
 * Rasterizes one stroke into an RGBA8888 paint layer or an 8-bit mask IN
 * PLACE. Geometry is in the target's pixel space; pixel (px, py) has its
 * centre at (px + 0.5, py + 0.5), and points are given in 1/16 pixel units,
 * so a point (16*px + 8, 16*py + 8) lies exactly on that centre.
 *
 * The stroke is the UNION of capsules around consecutive segments
 * P0-P1, P1-P2, ...; a single point is a disc. For each pixel centre, in IEEE
 * double precision without fused multiply-add:
 *   d = distance to the nearest segment
 *   r = radius_px16 / 16, h = r * hardness_percent / 100
 *   f = d <= h ? 1 : d >= r ? 0 : (r - d) / (r - h)
 *   a = floor(255 * f * opacity_percent / 100 + 0.5)          in 0..255
 * A stroke never accumulates with itself: a is computed once per pixel from
 * the nearest segment (the maximum coverage), not by summing dabs, so a
 * polyline that doubles back equals the simple one. Then, per pixel with
 * a > 0 (integer arithmetic):
 *   RGBA PAINT: brush alpha' = (rgba[3]*a + 127) / 255 composited with the
 *               straight brush colour rgba[0..2] using the exact integer
 *               NORMAL source-over formula above at opacity 100
 *               (S = alpha' * 100); alpha_out 0 keeps the pixel.
 *   RGBA ERASE: alpha_out = (alpha*(255 - a) + 127) / 255; colour bytes are
 *               unchanged, except that alpha_out == 0 stores 0,0,0,0
 *               (canonical transparent).
 *   MASK PAINT: m_out = m + ((255 - m)*a + 127) / 255   (reveal toward 255)
 *   MASK ERASE: m_out = (m*(255 - a) + 127) / 255        (hide toward 0)
 * rgba is ignored for RGBA ERASE and for masks.
 *
 * Bounded work: only pixels inside the stroke's bounding box (all points
 * expanded by r, clipped to the target) are visited, one row at a time with
 * a fixed 16,384-byte stack buffer and no heap allocation. The cost is at
 * most (bounding-box rows * segments) row tests plus, per segment, the pixels
 * of its capsule's bounding band; with point_count <= 4096 and r <= 512 px a
 * dense stroke over a large target can take seconds, so call from a worker. */
#define HEARTH_PHOTO_STROKE_ABI 1u
#define HEARTH_PHOTO_STROKE_PAINT 1u   /* RGBA: source-over colour; mask: reveal toward 255 */
#define HEARTH_PHOTO_STROKE_ERASE 2u   /* RGBA: remove alpha; mask: hide toward 0 */

typedef struct HearthPhotoStrokeRequest {
    uint32_t struct_size;
    uint32_t abi_version;         /* HEARTH_PHOTO_STROKE_ABI */
    uint32_t mode;                /* HEARTH_PHOTO_STROKE_PAINT or _ERASE */
    const int32_t* points;        /* x0,y0,x1,y1,... in 1/16 pixel units of the target */
    uint32_t point_count;         /* 1..4096 points (2*point_count ints) */
    uint32_t radius_px16;         /* 8..8192 (0.5..512 px) */
    uint32_t hardness_percent;    /* 0..100 */
    uint32_t opacity_percent;     /* 1..100 */
    uint8_t rgba[4];              /* straight colour for PAINT on RGBA; ignored otherwise */
} HearthPhotoStrokeRequest;

/* Refusals: a short struct_size or an abi_version other than
 * HEARTH_PHOTO_STROKE_ABI returns HEARTH_ABI_MISMATCH. A missing target or
 * request, an invalid or oversized view, an unknown mode, a NULL points array,
 * point_count outside 1..4096, radius_px16 outside 8..8192, hardness above
 * 100, opacity outside 1..100, or points sharing memory with the target
 * returns HEARTH_INVALID_ARGUMENT. Any int32 coordinate is accepted; points
 * far outside the target are clipped, not refused. */
HearthStatus hearth_photo_stroke_rgba(const HearthPhotoMutableView* target,
                                      const HearthPhotoStrokeRequest* request,
                                      HearthBytes* error);
HearthStatus hearth_photo_stroke_mask(const HearthPhotoMaskMutableView* target,
                                      const HearthPhotoStrokeRequest* request,
                                      HearthBytes* error);

#ifdef __cplusplus
}
#endif
#endif

#ifndef HEARTH_PHOTO_PIPELINE_H
#define HEARTH_PHOTO_PIPELINE_H

/* Additive photo-pipeline ABI: run a whole edit program, render and composite a
 * whole layer, and convert pixel layouts, each in ONE call, so an application
 * keeps no per-pixel loops of its own. No pixel arithmetic is defined here:
 * every step calls the versioned entry point that already owns it
 * (hearth_photo_apply / _resize / _straighten from photo.h, hearth_photo_filter
 * from photo_filters.h, hearth_photo_blend / _stroke_* from photo_layers.h), so
 * a program produces exactly the pixels of those calls made one after another.
 * Sources and decisions: docs/research/photo-layer-filters-native-source-gate-2026-09-29.md
 * and docs/research/photo-blend-mask-brush-source-gate-2026-09-29.md.
 *
 * Common rules:
 * - Calls are synchronous; inputs are borrowed for the call only. Images are
 *   straight-alpha sRGB RGBA8888, each <=12,000,000 pixels and <=16,384 per
 *   axis, and so is every intermediate a program produces.
 * - The whole program is checked before any pixel is touched (the same rules
 *   hearth_photo_plan applies), so a bad step never wastes work. Work after that
 *   can still fail (out of memory, cancellation) and then returns no result
 *   bytes / leaves the destination unchanged.
 * - A bad struct_size or abi_version is HEARTH_ABI_MISMATCH; every other
 *   refusal is HEARTH_INVALID_ARGUMENT with a UTF-8 message ("Step N: ..." when
 *   a step is at fault, N counted from 1). `error` must be non-NULL; a NULL
 *   `error` returns HEARTH_INVALID_ARGUMENT with no message. Release output and
 *   error bytes with hearth_bytes_release.
 * - The progress callback (may be NULL) runs on the calling thread with a
 *   fraction in 0..1 before each step and, for a resize, after every row;
 *   returning zero cancels with HEARTH_CANCELLED. */

#include "hearth/photo_filters.h"
#include "hearth/photo_layers.h"

#ifdef __cplusplus
extern "C" {
#endif

#define HEARTH_PHOTO_PIPELINE_ABI 1u
#define HEARTH_PHOTO_STEP_LIMIT 2048u

/* One program step: a kind and six signed parameters p[0..5]. A parameter a
 * kind does not use must be zero. Kinds and their parameters:
 *   ORIENT     p0 = EXIF orientation 1..8. The upright image is produced from the
 *              stored one with the standard EXIF meanings, expressed as the
 *              hearth_photo_apply operations that make it:
 *              1 none, 2 flip horizontal, 3 rotate 180, 4 flip vertical,
 *              5 rotate 90 then flip horizontal (transpose),
 *              6 rotate 90 clockwise, 7 rotate 270 then flip horizontal
 *              (transverse), 8 rotate 270 clockwise. 5..8 swap width and height.
 *   CROP       p0 = x, p1 = y, p2 = width, p3 = height; x, y >= 0, width and
 *              height >= 1, all inside the image (HEARTH_PHOTO_CROP).
 *   ROTATE     p0 = clockwise quarter turns 1..3.
 *   FLIP       p0 = 1 mirror left-right, 2 mirror top-bottom.
 *   GRAYSCALE  none; HEARTH_PHOTO_GRAYSCALE.
 *   RESIZE     p0 = width, p1 = height, p2 = resize ABI, p3 = filter, p4 = edge,
 *              p5 = alpha, exactly the values hearth_photo_resize accepts
 *              (HEARTH_PHOTO_RESIZE_ABI, _BILINEAR, HEARTH_PHOTO_EDGE_CLAMP,
 *              HEARTH_PHOTO_ALPHA_PREMULTIPLIED). Runs even when the size is
 *              unchanged.
 *   SCALE      p0 = percent 10..400. Each side becomes
 *              max(1, (side * percent + 50) / 100) with 64-bit integers, resized
 *              with the same policy as RESIZE. 100 changes nothing.
 *   STRAIGHTEN p0 = angle in centidegrees (nonzero, -4500..4500, positive is
 *              clockwise), p1 = width, p2 = height, 1..the current size on each
 *              axis (hearth_photo_straighten).
 *   FILTER     p0 = HEARTH_PHOTO_FILTER_* kind 1..11, p1 = amount in that
 *              kind's range, nonzero (hearth_photo_filter, in place).
 * An unknown kind is refused. */
#define HEARTH_PHOTO_STEP_ORIENT 1u
#define HEARTH_PHOTO_STEP_CROP 2u
#define HEARTH_PHOTO_STEP_ROTATE 3u
#define HEARTH_PHOTO_STEP_FLIP 4u
#define HEARTH_PHOTO_STEP_GRAYSCALE 5u
#define HEARTH_PHOTO_STEP_RESIZE 6u
#define HEARTH_PHOTO_STEP_SCALE 7u
#define HEARTH_PHOTO_STEP_STRAIGHTEN 8u
#define HEARTH_PHOTO_STEP_FILTER 9u

#define HEARTH_PHOTO_STEP_FLIP_HORIZONTAL 1
#define HEARTH_PHOTO_STEP_FLIP_VERTICAL 2

typedef struct HearthPhotoStep {
    uint32_t kind;
    int32_t p[6];
} HearthPhotoStep;

/* ---------------------------------------------------------------------------
 * Plan: the size a program produces, without pixels. */
typedef struct HearthPhotoPlanRequest {
    uint32_t struct_size;
    uint32_t abi_version;                 /* HEARTH_PHOTO_PIPELINE_ABI */
    uint32_t width;                       /* input size, 1..16384 per axis, <=12,000,000 px */
    uint32_t height;
    const HearthPhotoStep* steps;         /* may be NULL when step_count is 0 */
    uint32_t step_count;                  /* 0..HEARTH_PHOTO_STEP_LIMIT */
} HearthPhotoPlanRequest;

typedef struct HearthPhotoSize {
    uint32_t struct_size;
    uint32_t width;
    uint32_t height;
} HearthPhotoSize;

/* Validates every step against the running size exactly as hearth_photo_run
 * does and returns the final size. `size` is zeroed on any failure. */
HearthStatus hearth_photo_plan(const HearthPhotoPlanRequest* request, HearthPhotoSize* size,
                               HearthBytes* error);

/* ---------------------------------------------------------------------------
 * Run: apply a program to one image and return the result as a new tightly
 * packed image (row_stride == width * 4), like hearth_photo_apply. An empty
 * program returns a tight copy. The source is never written. Peak memory is
 * about three tight images (the source is borrowed; the current and the next
 * intermediate are owned) plus the filter's own scratch (BLUR needs about 8
 * more bytes per pixel). */
typedef struct HearthPhotoRunRequest {
    uint32_t struct_size;
    uint32_t abi_version;                 /* HEARTH_PHOTO_PIPELINE_ABI */
    const HearthPhotoView* source;        /* padded rows allowed */
    uint32_t pixel_format;                /* HEARTH_PHOTO_RGBA8888_SRGB_STRAIGHT */
    const HearthPhotoStep* steps;         /* may be NULL when step_count is 0 */
    uint32_t step_count;                  /* 0..HEARTH_PHOTO_STEP_LIMIT */
} HearthPhotoRunRequest;

HearthStatus hearth_photo_run(const HearthPhotoRunRequest* request,
                              HearthProgressCallback progress, void* progress_context,
                              HearthPhotoResult* result, HearthBytes* error);

/* ---------------------------------------------------------------------------
 * Render layer: build one layer's pixels and composite it over `destination`
 * IN PLACE. The order is fixed:
 *   1. content: `source` (an IMAGE or TEXT layer's decoded pixels, borrowed) or,
 *      when `source` is NULL, a transparent (0,0,0,0) canvas of
 *      canvas_width x canvas_height (a PAINT layer);
 *   2. paint_strokes, in order, into the content (hearth_photo_stroke_rgba, in
 *      the content's pixel space; an IMAGE or TEXT layer normally has none);
 *   3. steps, in order (orientation, flips, turns, scale, filters ...);
 *   4. mask_strokes, in order, into a mask of the FINAL size that starts fully
 *      revealed (all 255; hearth_photo_stroke_mask). With no mask strokes there
 *      is no mask, which composites identically;
 *   5. hearth_photo_blend with the final pixels and mask at (x, y).
 * With no steps and no paint strokes the source pixels are used directly with
 * no copy. Every stroke is a complete HearthPhotoStrokeRequest (its own
 * struct_size, abi_version and point array). Refusals of its own, besides those
 * of the entry points it calls: a source together with a canvas size, or neither
 * (the canvas must then be within the limits), a stroke count above 4096, a
 * NULL stroke or step array with a nonzero count, and a blend mode outside
 * HEARTH_PHOTO_BLEND_NORMAL..HEARTH_PHOTO_BLEND_LIGHTEN or an opacity above 100.
 * On any non-OK status - including cancellation - `destination` is unchanged:
 * the layer is finished in scratch memory before the single composite. The
 * callback also runs before every stroke, and its last call (fraction 1.0) comes
 * just before the composite: after it the call can no longer be cancelled. */
#define HEARTH_PHOTO_LAYER_STROKE_LIMIT 4096u

typedef struct HearthPhotoLayerRequest {
    uint32_t struct_size;
    uint32_t abi_version;                 /* HEARTH_PHOTO_PIPELINE_ABI */
    const HearthPhotoView* source;        /* NULL for a PAINT canvas */
    uint32_t canvas_width;                /* PAINT: 1..16384; must be 0 with a source */
    uint32_t canvas_height;
    const HearthPhotoStrokeRequest* paint_strokes;
    uint32_t paint_stroke_count;
    const HearthPhotoStep* steps;
    uint32_t step_count;
    const HearthPhotoStrokeRequest* mask_strokes;
    uint32_t mask_stroke_count;
    uint32_t blend_mode;                  /* HEARTH_PHOTO_BLEND_* */
    uint32_t opacity_percent;             /* 0..100 */
    int32_t x;                            /* final layer top-left in destination pixels */
    int32_t y;
} HearthPhotoLayerRequest;

HearthStatus hearth_photo_render_layer(const HearthPhotoMutableView* destination,
                                       const HearthPhotoLayerRequest* request,
                                       HearthProgressCallback progress, void* progress_context,
                                       HearthBytes* error);

/* ---------------------------------------------------------------------------
 * Convert: change the pixel layout of a tightly packed image between the
 * library's RGBA bytes and the packed 32-bit integers Android's Bitmap uses.
 *   RGBA8888  bytes R, G, B, A per pixel (HEARTH_PHOTO_RGBA8888_SRGB_STRAIGHT);
 *   ARGB32    one native-endian uint32 per pixel, 0xAARRGGBB, as
 *             Bitmap.getPixels returns and Bitmap.setPixels takes.
 * Both are straight (non-premultiplied) alpha; no channel value changes except
 * with FLATTEN_WHITE, which composites each pixel over opaque white with
 * channel = (c * a + 255 * (255 - a) + 127) / 255 (integer division) and sets
 * alpha to 255, so a fully transparent pixel becomes white and an opaque one is
 * unchanged. Either format may be converted to itself (a copy, or a flatten).
 * source_bytes and target_bytes must each be at least width * height * 4 and
 * the two ranges must not overlap; only the first width * height * 4 bytes of
 * each are used. The target is written only on HEARTH_OK; every argument is
 * validated first. */
#define HEARTH_PHOTO_PIXEL_RGBA8888 1u
#define HEARTH_PHOTO_PIXEL_ARGB32 2u
#define HEARTH_PHOTO_CONVERT_FLATTEN_WHITE 1u

typedef struct HearthPhotoConvertRequest {
    uint32_t struct_size;
    uint32_t abi_version;                 /* HEARTH_PHOTO_PIPELINE_ABI */
    uint32_t width;
    uint32_t height;
    uint32_t source_format;
    uint32_t target_format;
    uint32_t flags;                       /* 0 or HEARTH_PHOTO_CONVERT_FLATTEN_WHITE */
    const void* source;
    size_t source_bytes;
    void* target;
    size_t target_bytes;
} HearthPhotoConvertRequest;

HearthStatus hearth_photo_convert(const HearthPhotoConvertRequest* request, HearthBytes* error);

#ifdef __cplusplus
}
#endif
#endif

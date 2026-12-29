# Hearth screenshot ruler

Measure screenshot bounds in source pixels or Android dp. Run the static server locally with Python.

```sh
python3 tools/screenshot-ruler/serve.py --port 8767
```

Open [the ruler](http://127.0.0.1:8767/) and stop it with Ctrl+C. The server only serves the tool's static files.

## Use

1. Open/drop/paste a PNG, JPEG or WebP. Limits: 32MiB encoded, 20MP decoded,
   20,000 pixels per axis. Dimensions are checked before browser decoding;
   failed replacement keeps the prior image and measurement.
2. Enter **full captured screen width in dp**. For a complete portrait screenshot,
   Developer Options Minimum width often matches this width. Landscape, tablet
   windows and split screen need the actual captured width. The tool never guesses
   from a device model, physical PPI or the browser's pixel ratio.
3. If cropped, tick **This image is a crop** and supply the full screenshot's
   pixel width **at the crop's resize scale**. Example: a 1080px screenshot cropped
   with no resize still uses 1080; that crop resized to half size uses 540.
   A stretched source cannot be calibrated with one uniform scalar.
4. Drag guides or tap Place, type coordinates, or nudge by 1px/1dp. Choose vertical
   or horizontal distance. Guides are pixel **boundaries**: rows 364–382 occupy
   the interval `[364,383)` and span 19px.
5. View zoom/pan is independent of measurement. Mouse wheel and two-finger pinch
   zoom; Pan moves the view. Canvas keyboard arrows nudge the selected guide,
   Shift multiplies by 10. Escape/cancellation restores a guide draft. **1:1** means
   one image pixel per browser CSS pixel, not one Android dp.
6. Optional edge snap suggests the strongest nearby contrast boundary within
   24 source pixels, averaged across the middle third of the image. It is not
   automatic semantic/card recognition. Verify text, shadows and rounded edges.
7. Add screenshot B for independent calibration/guides and side-by-side display.
   The difference summary compares dp only when both sources are calibrated and
   use the same axis. Fit scales can differ; image display sizes are not dp-normalized.
8. Download an annotated PNG or JSON report. Images remain in browser memory and
   do not survive reload. Reports include dimensions, source boundaries, calibration
   and formula. A browser download request is not filesystem completion.

The alternative **Logical DPI + resize factor** method implements
`dp = imagePx × 160 / (logicalDpi × resizeFactor)`. Minimum width 384dp is not
384DPI. Missing/invalid calibration leaves dp unavailable while pixels remain
usable. Decimal output is calibration-derived, not a subpixel accuracy claim.
The readout includes the dp equivalent of one image pixel.

## Files

| File | Owns |
|---|---|
| `index.html`, `styles.css` | Responsive, keyboard-labelled presentation using Hearth tokens |
| `src/measurement.mjs` | Pure conversion, source/view mapping, guide span, report contract and contrast selection |
| `src/canvas.mjs` | Source image display, exterior pixel rulers, guides, pointer draft/cancel and view gestures |
| `src/image-file.mjs` | PNG/JPEG/WebP header bounds, browser decode and bounded contrast sampling |
| `src/app.mjs` | A/B ownership, picker/drop/paste, independent calibration, errors and actual UI actions |
| `src/export.mjs` | Frozen annotated PNG and JSON download requests; originals stay unchanged |
| `serve.py` | Allowlisted static LAN server with no POST/upload endpoint |
| `tests/measurement.test.mjs` | Conversion/crop/resize/zoom, missing calibration, edges, report and malformed-header contracts |

No third-party script, font, analytics, model or CDN is loaded. The CSP denies
network connections; image files use local object URLs. The Android documentation
link is an explicit external navigation, not an image upload. No Android project
document, native ABI, research clone or existing APK changed in this web slice.

## Evidence and limits

Run `node --test tools/screenshot-ruler/tests/measurement.test.mjs`.
Browser evidence
records exact scope. No S22/S25 hardware or Android picker/gesture journey was
run. Browser responsive simulation is not a phone measurement.

Source basis, checked 3 October:
[Android density conversion](https://developer.android.com/training/multiscreen/screendensities),
[MDN pointer events](https://developer.mozilla.org/en-US/docs/Web/API/Pointer_events),
[MDN browser pixel ratio](https://developer.mozilla.org/en-US/docs/Web/API/Window/devicePixelRatio).
Research is limited to these unit/input contracts; no external implementation
was copied. Screenshots cannot recover hidden component padding, declared spacers,
font scale, or physical centimetres. cm/in, video comparison, general image
registration, persistent sessions and PWA installation are outside this tool.

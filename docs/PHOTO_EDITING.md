# Edit photos on Android

Use **PhotoCraft** to edit a project, then **Export** to save a separate file. Hearth copies the image into the project on import. **Apply** saves changes there. Choose a new filename when exporting to keep the original file intact.

## Adjust the workspace

On an unfolded or wide screen, open **Adjust** and drag the vertical divider to give the photo or the controls more room. Tap it to expand the preview or return to the fitted layout. **Light** and **Color** share the inspector when there is enough height. Switch between them on shorter screens. Review and apply the draft beside the picture. Narrow windows use a bottom tray.

## Compare and save an SVG

1. Open a reference photo and apply or discard pending edits. Open **Vectorize**. Use **Compare an SVG file** for existing artwork, or trace the photo with Unlimited-SVG. Import works offline without a model. Try the [alpine cabin SVG](../tests/fixtures/cabin.svg) on a 1536 × 1024 canvas. Choose a static UTF-8 SVG up to 8 MB with self-contained artwork and inline presentation attributes.
2. The two panels show the original photo and the vector preview. Use the compare icon to cycle through a draggable divider, the original, the vector and the two panels. Select a palette color to recolor the preview.
3. Tap **Save .svg** in the result to save vector artwork through Android’s file picker. Choose a new name to keep both versions. **PNG (Alpha)** renders the vector onto transparency. Neither export includes the reference image. To keep the artwork in the project, place it as an **SVG Smart Layer**. Inspect the conversion report before choosing editable shapes or paths.
4. Reopen the saved file with **Compare an SVG file** to check the exported artwork. During review both exports use the current preview. Outside review select the desired SVG smart layer first.

[<img src="images/svg-creator.png" alt="Side-by-side comparison of a reference photo and a cabin illustration with the SVG palette and save controls" width="340">](images/svg-creator.png)

## Edit a filter later

Open **Layers** to add a filter or adjustment layer. Choose a command, change its settings and review before applying. Select the live layer again to change its parameters. Export the composite to include the effect. A filter layer needs artwork beneath it and has no standalone pixels to export.

## Make a square photo for sharing

1. On first launch, tap **Open a photo**. On Home, tap **New photo**. Choose an image in the Android picker.
2. Open **Crop → 1:1**. Drag inside the frame to center the subject and drag a corner to change how much fits. Use **Straighten** if the horizon tilts. Tap **Apply**.
3. Open **Adjust**. Try lifting **Shadows** to bring out detail in a dark face. Lower **Highlights** if the sky looks washed out. Wait for the preview to update.
4. Tap the compare icon at the bottom right of the image. Drag the divider across the face and sky. Tap again to see the full **Before** view, then again to return to the preview. **Before** shows the last applied version, so here it already includes the crop.
5. To reuse this look, [save a preset](#reuse-a-look-on-a-batch) before tapping **Apply**. For a one-off edit, tap **Apply** now.
6. For a 1,080 × 1,080 image, open **Crop → Resize → Exact Pixel Presets**, choose **1080² IG** and apply. Crop to the intended ratio first to avoid stretching. **Canvas W×H** changes the space around the artwork.
7. Tap **Export**, keep **Full Canvas**, choose **JPEG** and set the quality. For a public post, turn on **Strip EXIF / XMP (Privacy)**. Tap **Export file…**, choose a destination and open the saved image to check it.

Swipe along the bottom toolbar for more tools. Tap the selected tool again to close its panel. In a wide landscape layout, drag the divider between the panel and canvas or tap it to switch sizes. In the normal editing view, use two fingers to pan and pinch from 1× to 6×. A single finger operates the active tool.

## Revise or undo an edit

- Tap **Review** beside the edit count to inspect pending changes. Remove an individual edit where available, or use **Cancel** on the draft bar to discard the whole preview.
- Tap the project title for session history. **Undo** steps through staged changes first. With no pending edits, **Undo** and **Redo** move through available saved revisions. The history sheet also offers **Discard All** and **Apply All** for the draft.
- Leaving with pending edits gives you **Apply and leave**, **Discard changes** or **Keep editing**. Starting an export with a draft offers **Apply and continue**.

## Retouch and add lettering

1. In **Layers**, select the photo and choose **Duplicate → Apply**. Select the copy so the original stays clean.
2. Open **Heal → Spot Heal** and brush over a small blemish. For a repeating texture, choose **Clone**, tap a clean patch when prompted and brush over the damage. Use **Pick source** to sample again. Apply and check the edges at higher zoom.
3. Open **Text**, enter the lettering and drag it into place on the photo. Apply. To change the wording later, select the type layer in **Layers** and choose **Edit Text**.
4. For precise placement, select one movable layer and open **Layers → Position → Move & Align**. Turn on finger drag, use **¼× Fine** for small movements or tap X/Y to enter pixels. Apply the move. Under **Scale & Rotate**, drag a corner to keep the starting proportions. Switch **Snap** off if the layer keeps jumping to a nearby alignment.

For a logo or sticker, start with **Blank canvas → Transparent**. Each side must be 16–8,192 px and the canvas can contain up to 36 million pixels. Use **Layers → Add image** to bring in artwork, **Shapes** to drag out a shape or **Draw** to paint. Export as PNG to keep transparent areas.

## Edit by message or use image tools

Finish the current draft before opening **Chat**. Try “Apply black and white, then export as JPEG”. Check the preview and enabled steps. **Apply & review export** opens export settings. You still choose the destination. See [Agentic Studio](AGENTIC_STUDIO.md) for local requests and DeepSeek or OpenRouter setup.

| Goal | How it works and what leaves the phone |
| --- | --- |
| Ask about an edit | Regular cloud chat sends text, project details and tool results. For image feedback with a supported DeepSeek Flash model, open **Ask DeepSeek to compare** on a rendered review. **Send both previews** shares the two displayed images and your question. The reply is advice. |
| Trace a logo | In **Settings → AI models**, download or import Unlimited-SVG for on-device tracing. **Remote vLLM (Optional)** sends the tracing input to that server. In **Vectorize**, choose the source and **Vectorize to SVG**. If the trace pauses, inspect it and use **Continue Tracing** when offered. Check **Layers** for the saved SVG smart layer. |
| Split flat artwork into layers | Configure a trusted LayerGen server in **Settings → AI models**. In **Layers → Split Layers (AI)**, use **Auto / Prompt** or enter one description per line in **Per-Layer Plan**. Starting the split uploads a flattened PNG of the whole canvas and the split instructions to that server. Check the returned layers and original layer visibility before exporting. |

## Choose an export

| What you need | Choose |
| --- | --- |
| A smaller photo | **JPEG**. Lower quality reduces file size and may soften details. Transparent areas become opaque. |
| Sharp text or transparent artwork | **PNG** for lossless output, or **WebP** for the web. Turn on **Lossless WebP** to preserve fine edges. |
| A tight crop around transparent artwork | **Fit Artwork (Trim alpha)** trims transparent margins in the exported copy. Keep **Full Canvas** for exact dimensions or aligned overlays. |
| An editable document | **More… → PhotoCraft** for a native document, or **PSD** for layered interchange. For TIFF, turn on **Preserve Layers**. Check the result in the receiving editor. |
| A vector asset | **SVG** with an active SVG layer or vector preview. Use PNG for a flattened copy of the entire design. |
| One PNG per layer | In a multilayer project, open **Multi-Layer Package**. Choose **Visible only** or **Include hidden**, check the count and export the ZIP. Groups and adjustment layers have no separate PNG. |

## Reuse a look on a batch

1. Stage a color adjustment or filter. Before applying it, open **Presets → Save current edits as Preset**, enter a name and tap **Save**. Check the saved step count and any skipped steps. A preset keeps up to eight distinct supported tools. Repeated tools keep their last value.
2. Apply the edit. Try the preset on a second image before processing the set. **Replace and preview** replaces any unapplied changes, so finish those first.
3. Open **Export → Batch photos**. Choose **JPEG 90%**, **PNG** or **WebP 90%**. Set **Maximum long edge** to 1,080, 2,048 or 3,840 px, or choose **No limit**. The limit scales larger images proportionally and leaves smaller ones alone.
4. Pick the saved preset, or **No preset** for conversion alone. Tap **Choose photos for ZIP** and select up to 32 images, each up to 64 MiB. Save the ZIP when processing finishes. The batch strips EXIF and XMP and leaves the open canvas unchanged.

## Troubleshooting

| Symptom | What to try |
| --- | --- |
| Import fails | Use a copy within the 64 MiB import limit. If the app reports the 64 megapixel preview limit, reduce pixel dimensions too. |
| The brush or Chat is unavailable | Exit comparison, apply or cancel pending edits and wait for the preview to finish. For painting, select an editable pixel layer. |
| A change affects only part of the image | Look for **Selection active**. Tap **Clear ✕** before making a global adjustment. |
| A layer will not move | Select one unlinked, unlocked layer. Use **Unlock BG** for a locked background. |
| The destination picker closed | If **Retry saving export** appears, use it to choose a destination for the pending file. **Discard pending export** drops that file. |
| Batch incomplete | Every image must succeed before Hearth offers the ZIP. Check the named image, try it alone with **No preset**, then retry the set with a compatible preset or omit that image. |

For build checks and the scope of device testing, see [Validation](validation.md).

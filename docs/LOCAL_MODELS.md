# Edit on device with EmbeddingGemma 2 or D3 Edge

Hearth can suggest edits on an ARM64 Android device without a cloud account. Install one model in **Settings → AI models**, then choose **On device** in a project chat. You can switch models without making a new project.

| Choose | Download | What it does in Hearth | Example to try |
| --- | ---: | --- | --- |
| **EmbeddingGemma 2** | 388 MB | Matches your words and an optional image to one available edit or preset. A preset can include several changes. | “Give this clip a gentle push in.” |
| **D3 Edge** | 922 MB | Ranks options and can plan a sequence from the available tools. The editor requests up to six photo steps or eight video steps. | “Make this clip black and white, then fade out at the end.” |
| **Built-in requests** | None | Handles specific English requests for named presets, playback, speed ramps, effect order and export setup. | “Play from the start.” |

Both models can leave the project unchanged. A proposal still needs review and approval. For a conversation with DeepSeek or OpenRouter, see [Agentic Studio](AGENTIC_STUDIO.md).

## Install and test

1. Open **Agents**, tap the gear in the upper right, then choose **AI models** under **Your studio**. Pick a local model your device can run. D3 requires a [build with D3 enabled](BUILD_AND_TEST.md#github-debug-build).
2. Tap **Download**. Allow room for the model, temporary files and the editor's own media. You can pause a download and use **Resume download** later. Let the current operation finish before starting another.
3. Tap **Verify files** to recheck the installed data. After a restart, “Model files found” means the app detected the files. The runtime checks the pinned data before first use.
4. Leave **Accelerator** on Auto for the first run and tap **Test edits**. Hearth asks the actual local model to choose a black-and-white photo edit and half-speed playback from two small lists. It shows each choice, elapsed time and device. A mismatch also shows the expected choice. These text-only checks use sample data and leave your projects untouched. Even a 2/2 result tells you little about image understanding, multi-step plans or export quality.
5. Select the model as your local default. To try both, install the other model and run the same checks on its card.

### Import files instead

If your phone cannot reach the model host, transfer the following files to it. The links open the exact revisions on Hugging Face. Use the download button on each file page.

| Model | File | Bytes |
| --- | --- | ---: |
| EmbeddingGemma 2 | [embeddinggemma-2-text-vision-440m.litertlm](https://huggingface.co/litert-community/embeddinggemma-2-text-vision-440m-litert-lm/blob/e301f74d5551b0c2641bd5cb4652a76239d5c5f8/embeddinggemma-2-text-vision-440m.litertlm) | 387,710,976 |
| D3 Edge | [vllm-d3-edge-Q8_0.gguf](https://huggingface.co/ggml-org/vllm-d3-edge-GGUF/blob/e59a4bd76e00c243e08f01182f55fd1893142d95/vllm-d3-edge-Q8_0.gguf) | 806,232,480 |
| D3 vision projector | [mmproj-vllm-d3-edge-Q8_0.gguf](https://huggingface.co/ggml-org/vllm-d3-edge-GGUF/blob/e59a4bd76e00c243e08f01182f55fd1893142d95/mmproj-vllm-d3-edge-Q8_0.gguf) | 115,923,744 |

- **EmbeddingGemma 2** — Tap **Choose model file** and select the portable file above. Chip-specific variants have different hashes and will fail verification.
- **D3 Edge** — Use **Choose model file** for the larger GGUF and **Choose vision projector** for the file beginning with `mmproj-`. Tap **Import both files**. The pair is required even for text-only requests.

Hearth checks the exact file lengths and SHA-256 hashes before publishing the installation. The [runtime guide](../core-ai-models/README.md#model-data) lists the expected hashes.

## Try an edit in a project

Open **Chat** from an editor, or go to **Agents → Project chats** and open a project. If you have no projects, choose **Import and chat**. Tap the model name in the composer, open **On device** and select the installed model. The model picker on the Studio home screen is for cloud providers.

### Photo

1. Open an RGB photo. Select a visible layer in a visible group, leave mask editing and finish any pending tool adjustments.
2. Try “Make the photo warmer” or “Crop to a centered square.” Name a particular look such as “Bleach bypass” to help it reach the shortlist. With D3, try “Lift the shadows and make the colors warmer.”
3. Inspect the preview and the enabled steps. Optional suggestions can start switched off. If the model is unsure, choose from the available alternatives or name one specific change.
4. Apply the result you want or discard it. Check [Photo editing](PHOTO_EDITING.md) for manual controls, history and export.

### Video

1. Pause playback, select one unlocked picture clip and put the playhead inside it.
2. In project chat, open **Film looks**. Select a model, enter “black and white monochrome” and tap **Rank looks on device**. Tap a look to preview it. To compare models, use the same clip, frame and request with each model.
3. For a specific change, open **Edit tools**, pick a category such as **Motion**, describe the change and tap **Rank on device**. For titles, enter the actual words in **Title text**. For transitions, choose a clip with an eligible neighboring cut. Audio choices depend on the available sound.
4. Inspect the affected range before applying. Play through the edit to judge timing and audio. See [Video editing](VIDEO_EDITING.md) for timeline and export controls.

To skip the menus, ask in the chat box. For Gemma, name one change to the selected clip, such as “Zoom in slowly”. Put title text in quotes, as in `Put a bold title "Night Market" on this clip`. With D3, try “Mute the clip and fade out at the end.” Check every step and any omitted instructions.

The built-in English patterns can handle some messages without running either model. To check that a model actually ran, use **Test edits**, **Rank looks on device** or **Rank on device**.

## What the model sees

- In project chat the camera button adds a rendered photo or **one video frame** to a local request. In **Film looks** and **Edit tools**, check the separate **Use frame** switch. It starts enabled in Film looks. The model cannot hear the soundtrack or judge motion across a cut from a still.
- These local requests use the current prompt, editing context, available choices and any selected preview. With the camera enabled, eligible visual suggestions also get the local comparison below.
- Downloading weights contacts the model host. Local inference runs on the device. Hearth saves project chat history with the project. Before sending a cloud turn, check the selected provider and [what it receives](AGENTIC_STUDIO.md#what-can-the-ai-see). Remote photo services such as LayerGen have separate sharing controls.

## Compare and refine a preview

Turn on the camera in **project chat** before asking your local model for a visual change. Try “Slowly zoom in on the selected clip”. For an eligible model suggestion, Hearth renders the edit, compares the original and preview on device and reports a preference or uncertainty. With the camera off you can still choose **Compare on device** on an eligible review.

EmbeddingGemma 2 compares how closely each image matches your words. D3 Edge judges the two images separately. If the first result has no clear advantage, Hearth can render one gentler or stronger version of a supported single adjustment. For example, brightness or a whole-clip film look may offer another strength. It only replaces the proposed preview when the alternative beats **both** the first proposal and the original. A tie keeps the existing preview. **Try gentler** and **Try stronger** request another bounded comparison where available.

The model cannot save the edit. Review the result and tap **Apply** or **Discard**. For video the comparison is one frame per version. Use playback for sound and motion. Built-in commands, cloud replies and multi-step plans do not receive automatic strength changes.

## Measure and troubleshoot

**Run Benchmark** measures the selected runtime on your device. For Gemma, check the active accelerator, initialization, query, batch and similarity timings. For D3, compare the first vision pass with the cached pass and check text processing separately. Repeat a run after the model is resident. Record the reported accelerator, since the runtime can fall back to CPU. These timings exclude the work of rendering and saving an edit.

| Symptom | What to try |
| --- | --- |
| Model is disabled | Finish any transfer. Check that the files are installed and the build supports the runtime. Some ARM64 emulators expose incompatible CPU features for Gemma. Try a physical ARM64 device or D3 on a compatible build. |
| Verification fails | Check the revision, file size and D3 file order. Tap **Download again** or import the exact files above. |
| Benchmark or ranking fails on GPU | Select **LiteRT CPU** for Gemma or **CPU Multi-ISA** for D3, then repeat **Test edits** and the benchmark. |
| No clear match | Shorten the request, mention the target and ask for one change. For video, narrow the list with **Edit tools**. |
| A tool or preview disappeared | Hide the keyboard, finish the active review, reselect the layer or clip and reopen chat. A changed project invalidates an earlier proposal. |
| A text test succeeds but an image request fails | Try the same prompt without a frame, then with it. Capture the model, build, device, active accelerator and exact error. Keep private media and keys out of bug reports. |

## Model versions and evidence

Hearth already uses **EmbeddingGemma 2**. Google released it under Apache 2.0, and the mobile package used here contains the 440M text and vision configuration. [Google developer guide](https://developers.googleblog.com/en/embeddinggemma-2-the-developer-guide/) · [LiteRT model card](https://huggingface.co/litert-community/embeddinggemma-2-text-vision-440m-litert-lm)

The D3 Edge model and the Q8 GGUF distribution also list Apache 2.0. [D3 Edge model card](https://huggingface.co/vllm-sr/d3-edge) · [GGUF distribution](https://huggingface.co/ggml-org/vllm-d3-edge-GGUF/tree/main)

See [Third-party notices](../THIRD_PARTY_NOTICES.md) for the app and other dependencies.

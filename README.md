# Hearth Editor

Hearth is an Android photo and video editor. **PhotoCraft** edits layered images. **FilmCraft** edits a multitrack timeline. Use the touch controls or describe an edit in **Agents** or the project's **Chat**. You can edit and export without an AI account.

**[Build Hearth Editor for Android](docs/BUILD_AND_TEST.md#android-setup)** · [Verify the source build](docs/BUILD_AND_TEST.md#reproducibility-check)

Hearth targets ARM64 devices running Android 10 or later. Build a debug APK for your device or a full release with the on-device D3 runtime.

| Home | [Agentic Studio](docs/AGENTIC_STUDIO.md) | [SVG comparison](docs/PHOTO_EDITING.md#compare-and-save-an-svg) |
| :---: | :---: | :---: |
| [![Home with recent photo, video and vector projects](docs/images/home.png)](docs/images/home.png) | [![Agentic Studio ready to preview a local black and white edit and JPEG export](docs/images/agentic.png)](docs/images/agentic.png) | [![An alpine photo next to an editable 20-shape vector illustration, color palette and SVG export controls](docs/images/svg-creator.png)](docs/images/svg-creator.png) |

Captured on Android 15. See [the resulting edit review](docs/images/agent-review.png) or try the [hand-authored cabin SVG](tests/fixtures/cabin.svg) with **Vectorize → Compare an SVG file**.

| [PhotoCraft](docs/PHOTO_EDITING.md) | [FilmCraft](docs/VIDEO_EDITING.md) | [Timeline Chat](docs/AGENTIC_STUDIO.md) |
| :---: | :---: | :---: |
| [![HSL controls preview an increase in saturation on a mountain lake](docs/images/photocraft.png)](docs/images/photocraft.png) | [![Video preview with linked video and audio tracks and trim controls](docs/images/filmcraft.png)](docs/images/filmcraft.png) | [![Slow-to-fast speed ramp review with Before, After and Copy and play](docs/images/timeline-chat.png)](docs/images/timeline-chat.png) |

Captured on an Android 17 emulator using an AI-generated landscape and a clip made from that still.

[Agentic Studio](docs/AGENTIC_STUDIO.md) · [Engine coverage](docs/architecture/CRAFT_CAPABILITIES.md) · [Local models](docs/LOCAL_MODELS.md) · [Build and test](docs/BUILD_AND_TEST.md) · [Publication checklist](docs/PUBLIC_READINESS.md)

## Make a first edit

| Goal | From Home | Check the result |
| --- | --- | --- |
| [Save a square photo](docs/PHOTO_EDITING.md#make-a-square-photo-for-sharing) | Choose **New photo**, open **Crop → 1:1**, frame the subject and tap **Apply**. Adjust shadows and highlights. | Compare with the last applied image, then **Export** to a new name. |
| [Cut a movie](docs/VIDEO_EDITING.md#make-your-first-mp4) | Choose **New video**, select a V1 clip, position the playhead and use **Cut → Trim**. Check the linked audio. | Play through the cut and export **Match source · H.264**. Open the saved MP4 with sound. |
| [Edit by chat](docs/AGENTIC_STUDIO.md#try-one-edit) | Choose a project under **Agents** or open **Chat** inside it. Try “Apply Neon glitch and export at 720p” on a selected video clip. | Preview the proposed changes. Approve the edit, review export settings and choose the destination in Android. |

**Need a bigger timeline?** Close the inspector, pinch horizontally or tap the time readout for zoom and frame navigation. Zoom reaches 32× where the viewport allows. Rows are 44 dp high. The track list scrolls vertically and sizes itself automatically. There is no drag handle for row height yet. [Timeline controls](docs/VIDEO_EDITING.md#make-room-on-the-timeline)

**Which project changes?** Ordinary edits apply to the open project and support undo. Continuous speed ramps and effect reordering use **Apply as copy**. They open an editable copy and preserve the original. Speed ramps change linked audio pitch. [Speed and effect limits](docs/VIDEO_EDITING.md#choose-a-speed-edit)

## Choose how to edit by chat

Plain English works without slash commands. Availability depends on the selection, the available tools and the model you choose.

| Mode | How to start | What to expect |
| --- | --- | --- |
| Built-in English requests | Use **Run locally** without downloading a model. | Named presets, playback, seeking, eligible ramp and reorder previews and export setup. Try “Play from the start”. |
| EmbeddingGemma 2 | In **Settings → AI models**, install the 388 MB text-and-vision model. | Ranks eligible photo or video choices. One choice can be a preset with several edits. |
| D3 Edge | Use a D3-enabled build and install the 922 MB model and vision files. | Ranks choices and can propose several ordered edits from the current editor tools. |
| DeepSeek or OpenRouter | Connect a key and choose a model that supports editing tools. | Can inspect supported project facts and request an edit with playback or export follow-through. Text chat models only give advice. |

Use **Test edits** on an installed local model to try a photo question and a video question without sharing a project. [Model files, privacy and troubleshooting](docs/LOCAL_MODELS.md)

Cloud requests send text and editor context to the selected provider. Visual review can send preview images. Video comparison uses still frames, so check motion and sound in playback. **LayerGen** is a separate server feature that sends the flattened photo. See [chat and visual review](docs/AGENTIC_STUDIO.md) and [photo tools](docs/PHOTO_EDITING.md) before using private media.

## Build and verify

[Build Android from source](docs/BUILD_AND_TEST.md#source-build) with the public [FilmCraft](https://github.com/Sal7one/hearth-filmcraft) and [PhotoCraft](https://github.com/Sal7one/hearth-photocraft) snapshots. After [installing the toolchains](docs/BUILD_AND_TEST.md#android-setup), run these commands from the repository root.

```sh
rustup toolchain install 1.99.0 --profile minimal --target aarch64-linux-android
export RUSTUP_TOOLCHAIN=1.99.0
cargo install cargo-ndk --version 4.1.2 --locked
python3 scripts/craft-backends.py fetch &&
  python3 scripts/craft-backends.py verify &&
  ./gradlew :app:assembleDebug
```

Install the debug build with `adb install -r app/build/outputs/apk/debug/app-debug.apk`. The [source lock](backends/craft/README.md#source-provenance) pins FilmCraft **0.21.1** and PhotoCraft **0.25.0** with their Android adaptations. [Android reproducibility](.github/workflows/android.yml) runs two independent [full source builds](.github/workflows/build-android.yml) and compares the SHA-256 digests of the entire unsigned APKs.

Host tests work from a normal clone without recursive submodules. Run the stand-alone tests from the repository root with Python, Rust, FFmpeg and ffprobe installed.

```sh
python3 -m unittest discover -s scripts -p 'test_video*.py'
cargo test --locked --manifest-path backends/craft-extras/Cargo.toml
```

Follow [Build and test](docs/BUILD_AND_TEST.md) for Android setup, release builds and the full test commands. The [video smoke check](docs/video-smoke.md) uses a generated color chart and a test tone.

## Explore the source

- [Photo and video workspaces](feature-craft/) use Compose. The [Android app](app/) owns platform integration, media I/O and project storage.
- The [Craft bridge](backends/craft-native/) connects Kotlin to the editing engines. The [snapshot bridge](backends/craft-extras/) handles timeline transformations.
- [Automation](core-automation/) describes editor tools and validates actions. [Model adapters](core-ai-models/) support on-device decisions. Follow a proposal through [review and approval](docs/architecture/AI_REVIEW_FLOW.md).

See [Contributing](CONTRIBUTING.md), [Security](SECURITY.md) and [Privacy](PRIVACY.md).

## License

Hearth-owned code is licensed under the GNU General Public License, version 3 only ([GPL-3.0-only](LICENSE)). Third-party code, media, fonts and model weights retain their respective terms. See [Third-party notices](THIRD_PARTY_NOTICES.md).

The **Hearth Editor name and arch-and-flame app icon** are reserved as project branding. Use a distinct name and icon for your own product. See the [trademark policy](TRADEMARKS.md) for permitted uses and fork instructions.

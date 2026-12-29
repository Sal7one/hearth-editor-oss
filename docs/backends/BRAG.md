# BRAG in Hearth Video

**Starting with screenshots and recordings?** Use [Product demo](BRAG_PRODUCT_DEMO.md) to build a new project in Agentic Studio or Workshop. The workflow below adds titles to an existing timeline.

## Make a launch sequence

1. Place continuous footage on V1 starting at zero. Allow seven seconds or more. **Launch video** is in the timeline action row and in Workshop. Typing `/brag` opens the same card.
2. Give each scene a short line. Introduce the problem, reveal the product, show two things it does and finish with a closing line. Pick Polished, Cinematic or App demo. **Local AI picks** asks the installed D3 or EmbeddingGemma decision backend to choose a direction from these options. An abstention leaves the timeline unchanged. Manual selection works without a model.
3. Choose **Preview five scenes**. Tap each time to inspect a FilmCraft frame. Compare with the original. Select the share text to copy it. Discard to revise the script. Apply adds five editable graphics to a new upper track in one undo group. Use normal Video export when ready.

For a one-message local draft, send five lines separated by vertical bars in Video Workshop.

```text
/brag Too many taps? | Hearth Editor | Trim by touch | Preview each cut | Make it yours
```

The explicit command above uses the active local model if installed and selected. Otherwise it uses Polished. A configured cloud model with Workshop tool support can draft a `launch_story` card from a natural language product description. That path uses the existing provider and text context. The card is editable before preview. No network request is needed for the form or the five-part command.

## Scope and sources

Hearth adapts [latent-spaces/brag at 0637943](https://github.com/latent-spaces/brag/tree/06379432a9243c951dfcc051153be18d2d261044) and its [story planning](https://github.com/latent-spaces/brag/blob/06379432a9243c951dfcc051153be18d2d261044/skills/brag/references/step-2-plan.md) and [tone guidance](https://github.com/latent-spaces/brag/blob/06379432a9243c951dfcc051153be18d2d261044/skills/brag/references/tones.md). The [MIT notice](../../app/src/main/assets/notices/brag/LICENSE.txt) ships with the app. No upstream scripts, hosted service, music, SFX, voices, browser, Node or Hyperframes runtime are bundled. Hearth uses the user's existing footage and audio. Site capture, generated music, automatic voiceover and publishing are outside this integration.

## Implementation and limits

- `BragStory` constrains the model to five short text values and a style. The Workshop tool accepts no executable command, URL field, media path or timing. The launch card is video-only. A local decision request carries copy and style descriptions. The model cannot supply edits or file operations.
- `CraftLaunchReview` reads FilmCraft ticks and checks the frame grid. Review focus changes the preview tick only. The existing assistant receipt binds Apply to the complete rendered draft, project, session, sequence and revision. The launch is a single strict step. It cannot fall back to a partial plan.
- [video_brag.rs](../../backends/craft-native/src/video_brag.rs) fits scenes to the first continuous enabled V1 span, limited to 20 seconds. It snaps to nearby cuts and checks reading time. A longer project's remaining footage stays on the timeline and in the normal full-sequence export. The command adds title motion and opacity keys, measures the native glyph bounds and applies contrast plates. FilmCraft's title creation accepts seconds. The bridge verifies the resulting start and end against the canonical integer ticks before continuing.
- Each preview is a still. Review shows no audio or live animation. Check playback after Apply. The tool maintains original sound. Use Sound to edit it separately.
- For host inspection set `HEARTH_BRAG_FRAMES=1` and run `cargo test --locked --offline --manifest-path backends/craft-native/Cargo.toml --lib brag_`. The image fixtures are historical screenshots used as timeline media. Generated review frames go to `build/brag-preview`. They provide host renderer evidence only.

See [validation](../validation.md) for the acceptance checks.

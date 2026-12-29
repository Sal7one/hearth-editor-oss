# BRAG product demos

## Create a demo

1. Open **Agentic Studio → BRAG · Create a product demo**. In Video Workshop you can also enter notes and tap **Product demo**, or send `/demo` followed by the brief. **Launch titles** and `/brag` keep the earlier titles-on-V1 behavior.
2. Give the product a name. Paste real features, a walkthrough or a short script. For example, name the product Hearth Editor and enter four lines.

   ```text
   Dial in exposure
   Find the slider
   Drag the slider
   Preview before applying
   ```

3. Select up to eight local images and recordings. A recording of the actual interaction is the best evidence. Include the starting state and result. A recording used by a scene needs at least 1.6 seconds. All user files combined must fit within 2 GiB. The project retains copies of the selected files, including unused takes.
4. Pick 9:16 or 16:9, original audio on or off, and optionally replace or disable **Daybreak**. The original score is [authored here](../../scripts/author-daybreak.rs). It lives on A2 with gain and boundary fades. A custom track starts at zero and stops at its own end or the closing frame, whichever comes first.
5. Choose the director. Preview to see five stills from FilmCraft. Inspect the opening payoff, start, action, result and product close. Compare sampled frames, revise copy, choose a different file or window, change pacing, or focus on a control for a punch-in. A still can show a simulated tap. Recordings retain the real interaction. Refresh changes before Apply.
6. Select the share caption to copy it. **Apply & open in Video** publishes a separate editable project locally. Play it to check motion and sound before normal Video export. Cancel leaves your previous project alone.

## What the agent sees

FilmCraft produces a PNG with one row per source and columns at approximately 10%, 50% and 90%. A still repeats in its row. These samples cannot establish everything that occurred between them.

- A verified **D3 Edge** or **EmbeddingGemma 2** backend ranks source rows, moments, supplied lines and styles on device. Local models choose from the brief. They cannot author new copy. Check the selected rows and recording windows. An uncertain source selection asks you to choose an outline instead.
- A selected **OpenRouter** vision model can write the script and propose brand color, source choices, action focus and a share caption. This mode requires explicit selection and **Send samples & preview**. That request includes the product name, brief, row types and contact sheet, which may contain sensitive visible information. Original files, audio, filenames and chat history are excluded. No automatic cloud fallback. Unsupported responses or foreign fields fail validation.
- **Offline outline** applies no AI. It extracts up to four short lines in order, favors a recording for the action and uses the last file for the outcome. Change the picks during review.

The five-scene plan is bounded to one flow. Audio, source clips, titles, motion, focus and the progress rail remain editable in FilmCraft. The proof uses a fixed authored plan to test the render independently of model quality. The tool does not crawl websites, rebuild app components or publish online.

## Design and source review

The [BRAG plan](https://github.com/latent-spaces/brag/blob/06379432a9243c951dfcc051153be18d2d261044/skills/brag/references/step-2-plan.md) prioritizes the actual product flow, interaction and payoff. The [slim guide](https://github.com/latent-spaces/brag/blob/06379432a9243c951dfcc051153be18d2d261044/skills/brag-slim/SKILL.md) calls for real visuals and claims, timing for reading, share copy and visual checks. These references are MIT licensed. See [the existing notice](../../app/src/main/assets/notices/brag/LICENSE.txt).

Hearth adapts that direction to supplied screenshots and screen recordings. The editor has no access to the product's DOM or source components. User media stays authoritative. The hosted service and upstream script runners are outside this path.

- Story and review follow Hearth's existing BRAG contract in `CraftLaunchReview.kt` and `video_brag.rs`. The model can propose bounded shot references and words. It has no file or command authority.
- The pinned FilmCraft implementation in `crates/engine/src/commands.rs` places sources by integer range. `crates/render/src/lib.rs` applies source aspect, motion and fitting. The app delegates both picture and audio to this engine. See [source pins](../../backends/craft/sources.lock.json).
- Android project publication follows `CraftProjectStore.kt` and `CraftProjectPaths.kt`. An isolated new project, preview in a native fork and save after Apply protect existing edits. Normal Video export uses `CraftVideoExportGuard.kt` to wait for terminal native results.
- The existing timeline source decisions exclude generated command graphs. This flow reuses reviewed import, motion, graphics and export primitives. No external executable, codec or music asset is added.

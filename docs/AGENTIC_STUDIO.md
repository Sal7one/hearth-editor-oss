# Edit by chat in Agentic Studio

Try asking “What transitions can I use here?” or “Where can I find Gaussian blur?” In project chat a tool-capable model can search the current engine catalog. A search match can be unavailable for the selection. Ask for a preview to check whether Hearth can perform the edit. The [coverage report](architecture/CRAFT_CAPABILITIES.md) describes the difference between finding a tool and running it.

Open **Agents** in the bottom bar or **Chat** in an editor. Describe the change in plain English. You can ask for playback or export settings in the same message. You approve edits and choose where to save the finished file.

| Type a request | Review the result |
| :---: | :---: |
| [![A black and white photo request in Agentic Studio](images/agentic.png)](images/agentic.png) | [![Compare the original and monochrome result before applying and reviewing JPEG export](images/agent-review.png)](images/agent-review.png) |

## Try one edit

1. Tap the project name above **What should I change?** and check the project and media type. To start from a new file, open **Import and chat** (or **Project chats** if you already have projects), then **Import photo** or **Import video**. This opens the editor chat.
2. For a photo, try “Apply black and white, then export as JPEG”. For a video, try “Apply Neon glitch and export at 720p”. Studio’s **B&W + JPEG** and **Neon + 720p** buttons fill the draft so you can change it first.
3. Check the Studio button before tapping it. **Run locally** keeps the request on this device. **Send** uses the cloud model shown above it. The editor opens the selected project and prepares a preview. If you see a card, tap **Preview**.
4. Compare the original with the preview. Check the enabled steps and tap **Apply & review export** to continue. To leave the project unchanged, choose **Discard** or **Discard preview**. In Export, review the settings, submit the export and choose a destination when Android asks.

For the manual controls and export choices, see [Photo editing](PHOTO_EDITING.md) and [Video editing](VIDEO_EDITING.md).

## Choose how Hearth handles your message

### DeepSeek or OpenRouter

1. Open **Settings → AI models**, or tap **Connect DeepSeek or OpenRouter** in Studio.
2. Find the provider, tap **Add API key**, enter its key and tap **Save key**. Use **Check DeepSeek connection** or **Check OpenRouter connection** to verify access. Hearth encrypts keys on the device using Android Keystore. Use **Replace key** or **Remove key** here later.
3. Return to **Agents → Choose a cloud model**. Choose the provider, search for a model and select a row labeled **Chat and editing tools** or **Editing tools and visual comparison**. Tap the model name to change it later.

Studio lists models with editing tools. The model picker inside project chat also offers **Text chat** for advice only. Hearth remembers your selection across projects. With a cloud editing model selected, even the English starter requests go to that provider.

### On this device

Without a cloud editing model selected in Studio, supported English requests work without a key or model download. Start with the buttons under an empty prompt. Offline requests use English even when the interface is in Arabic or Chinese.

| Try this locally | What to expect |
| --- | --- |
| “Export as PNG” | Opens the photo export settings for the current project. |
| “Jump to 5 seconds” | Moves to five seconds from the start of the timeline. The video must extend past that point. |
| “Play from the start” | Starts playback on an idle timeline. |
| “Add a continuous slow-to-fast speed ramp at 75% strength and play it” | Offers a copy to review, then plays it if you approve. |
| “Move effect 2 to 1 and export as MP4” | Offers to reorder two existing effects on a copy and open export settings. |

Use these English patterns and exact preset names offline. For broader local requests, set up **D3 Edge** or **EmbeddingGemma 2** in **Settings → AI models** on a supported device. In project chat, tap the model selector → **On device** and select a ready model. EmbeddingGemma 2 matches your request to an available edit. D3 Edge can also plan several steps. The camera toggle includes a photo or one video frame and allows an eligible result to be [compared and refined locally](LOCAL_MODELS.md#compare-and-refine-a-preview). You still approve the edit.

## Ask a cloud model for a specific result

Name the target, the change and one next action. If you’re unsure what’s available, ask “Which effects are already on the selected clip, in order?” or “Which motion presets can I use here?”

| Goal | Message to try |
| --- | --- |
| Photo recipe | “Lift the shadows, add a little warmth and crop square. Prepare a JPEG.” |
| Photo lettering | “Add ‘جمال التفاصيل’ in Amiri with a drop shadow.” |
| Motion | “Slowly zoom in on the second clip on V1 and play from 4 seconds.” |
| Transition | “Add a dip to white at the cut between these two clips.” |
| Title | “Show me title styles for the selected clip. The text is ‘Night Market’.” |
| Audio | “Gently fade out the first audio clip on A1.” |

The available tools depend on the current selection. A transition needs a compatible cut. An audio selection offers sound edits. The model can change clip focus once per message. Check the highlighted clip before approving.

A recipe can contain up to eight distinct tools. A preset preview can combine up to four compatible choices. Ask for trims, timing changes and audio crossfades separately. For a longer sequence, apply one review, play it back, then ask for export.

## Read the approval button

- Use **Apply edits** or **Apply enabled steps** to save the enabled steps to the current project. If you change a setting or step, render the updated preview. **Save recipe** stores a reusable plan where offered.
- **Apply & play**, **Apply & go to frame** and **Apply & review export** perform the named next action after approval. A standalone request can start playback or open export settings immediately. Chat cannot choose a destination or submit an export.
- **Apply as copy**, **Copy and play** and **Copy and review export** open a new editable video project for a continuous ramp or effect reorder. Compare the same frame in both timelines, then play the copy to check motion and sound. Return to the original to try another curve.

Continuous ramps keep the duration. Choose slow to fast, fast to slow, pulse (fast middle) or dip (slow middle) at 1–95% strength. Start with a forward 1× movie clip of 3–3,600 frames without transitions. Aligned linked audio follows the curve and changes pitch. For effect moves, count editable effects from 1 at the top. Use positions when names repeat. Fixed effects can block a move.

## Reuse a workflow

In **Agents**, search for **Warm film grade**, inspect its steps, tap **Preview** and choose a compatible video project to review the recipe in chat. Use **New workflow → Save workflow** to build your own and find it under **Saved**.

**Vectorize** behaves differently. Choosing a project starts Unlimited-SVG tracing and saves a new layer automatically. Check the selected project and local or remote SVG setup first.

## What can the AI see?

**Regular cloud chat** sends your message, project details and tool results, including dimensions, timing, track positions, effect names and review outcomes when available. It also shares recent messages from this project with the same provider, even if you switch models within that provider. Media files and preview images stay on the device during regular chat. Keep private text out of prompts. Provider charges may apply.

**Optional visual comparison** is available with a supported DeepSeek Flash model. On a rendered review, tap **Ask DeepSeek to compare**. Inspect both pictures, optionally ask “Did the bright areas lose detail?”, then tap **Send both previews** to share them and your question. This separate request excludes the chat and original files. The answer stays in the dialog and cannot change your project. For video it sees one still per preview. Check motion and sound yourself.

Other Studio workflows have their own sharing rules. For example, **Product demo** in cloud mode shares sampled screen images. Check the disclosure before starting it.

## If a request stalls

| Symptom | Next step |
| --- | --- |
| No starters or missing **Run locally** button | Clear the draft, choose a project and switch off **Customize view → Hide tips**. Check whether a cloud model is selected. |
| Reply contains advice only | Check the model label. Ask for a preview of one available edit. If offered choices, pick one to continue. |
| Preview unavailable or out of date | Pause playback, finish or discard drafts, select an editable clip or layer and send a fresh request. Old chat cards cannot replay an approval. |
| Export will not open | Save or discard any pending export, then ask again. Check format availability in the editor. |
| Provider error | Check the connection, key, balance and model access. Use **Refresh models** in the picker or **Retry** in chat when offered. |

For the tool list, request limits and validation rules, see [Decision models and reviewable Craft edits](architecture/AI_REVIEW_FLOW.md).

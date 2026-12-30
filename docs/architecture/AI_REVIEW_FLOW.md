# Decision models and reviewable Craft edits

## Studio, chat and visual review · 29 December 2026

For the app walkthrough, see [Agentic Studio](../AGENTIC_STUDIO.md), [Photo editing](../PHOTO_EDITING.md) and [Video editing](../VIDEO_EDITING.md). The [validation record](../validation.md) distinguishes offline Android emulator runs from simulated provider replies. Live DeepSeek and OpenRouter accounts still need verification.

### Request routing

[Studio](../../app/src/main/java/com/sal7one/heartheditor/AppAgenticStudioRoute.kt) binds the message to a project and a configured tool-capable model. [CraftViewModel](../../app/src/main/java/com/sal7one/heartheditor/CraftViewModel.kt) opens the editor, waits for the project transcript and prepares the native context. The Studio prompt limit is 4,096 characters.

- Plain English goes to the selected cloud editing model, including starter prompts. The editor model picker also allows text-only chat without tool descriptors.
- With no cloud editing model selected in Studio, [WorkshopShortcut](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/WorkshopShortcut.kt) recognizes a bounded English grammar. Offline starters use the same tool checks as provider calls. An invalid pair produces no partial offer. Installed decision models can separately rank local alternatives in editor chat.

### Local visual review

[Camera-enabled model suggestions](../LOCAL_MODELS.md#compare-and-refine-a-preview) use short-lived private render files. [The review loop](../../app/src/main/java/com/sal7one/heartheditor/LocalPreviewLoop.kt) compares two stills against the request. EmbeddingGemma embeds the query and each image separately. D3 asks the same question independently on each image. The result can be uncertain.

An eligible single adjustment can generate one alternative per comparison. The original target and current revision must still match. Only a win over both the first preview and the original can replace the proposal. The winning commands go through normal native preview and receipt checks. The comparison cannot approve, save or export an edit.

### Tool boundary

[WorkshopToolRegistry](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/WorkshopToolRegistry.kt) runs an in-process MCP session for one project snapshot. A local callback returns preview cards to the app. The provider sees function schemas and JSON results. There is no external MCP listener, arbitrary command runner or file writer.

[WorkshopToolset](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/WorkshopToolset.kt) exposes only the tools available for the current selection and editor state.

| Tools | Scope |
| --- | --- |
| `inspect_project`, `select_clip` | Read project facts and up to 40 track-relative clip references. One focus change per turn, alone or with discovery. Batched reads use the refreshed selection. |
| `list_edits`, `list_presets`, `list_templates` | Discover compatible recipe fields, native groups, preset IDs, setting limits and built-in templates. |
| `check_recipe`, `preview_recipe`, `preview_template` | Validate a recipe or offer an editable preview with up to eight distinct tools. Rendering still checks native commands. |
| `preview_native` | Resolve up to four compatible choices from distinct families. A choice marked `standalone` requires its own review. |
| `continuous_speed_ramp` | Offer an editable copy using slow to fast, fast to slow, pulse or dip at 1–95% strength, default 75%. |
| `reorder_effect` | Move an editable effect to a 1-based position on a copy. Fixed slots remain private and cannot be crossed. |
| `review_playback` | Seek or play at an absolute sequence time in seconds, strictly before the end. |
| `prepare_export` | Open a supported format or preset in the export panel. The user submits the export and chooses a destination. |
| `show_ui` | Offer choices or specialized cards, including launch titles. |

[CloudWorkshopTurn](../../app/src/main/java/com/sal7one/heartheditor/CloudWorkshopTurn.kt) allows up to four completions with at most four calls per completion. The last round requests a final answer or offer. Compatible calls of the same preview type can merge into one recipe or one native selection. One edit can include one follow-up, either playback or export setup. The adapter accepts ordered calls or a single preview with a `then` field. Both actions must validate before a paired offer enters chat.

### Discovery and settings in 0.1.4

A request such as “Add an editable Gaussian blur layer with a 12 pixel radius” goes through the same tools as “Use a panel wipe from the east after this clip.” A provider can call `list_edits` to find the current groups, then `list_presets` to search for words such as `layer gaussian radius` or `panel wipe after`. A search covers labels, groups, IDs and control names. A page contains up to 60 matches. Follow `next_offset` when present.

Each match includes a choice ID and a human-readable label. Some matches contain `controls`, an object keyed by setting name. Each value describes a bounded number, integer, boolean, finite list of strings or two-number pixel point. For a blur choice listing a radius control, the provider can pass `"settings": {"radius": 12}` alongside that choice's `id` inside `preview_native.choices`. Omitting settings uses the preset unless the match has `requires_settings`. A transition can expose its safe duration in frames, a reverse switch and effect-specific controls.

- [PhotoCraft choices](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/CraftPhotoRegistryChoices.kt) include editable filter and adjustment layers, retuning the current filter or adjustment, smart filter controls, layer styles and filtered gallery parameters. The adapter reads bounded top-level fields for reviewed command families. It skips file inputs, unsupported RAW controls and free-form values.
- [FilmCraft choices](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/CraftVideoRegistryChoices.kt) use the current effect catalog and inspected stacks. A new effect and its parameter setters form one review step. Existing effects are addressed by position, with keyed parameters excluded. Video transitions are available only at valid adjacent cuts next to the selected clip. Audio effects require a directly selected or safely linked sound clip. Audio auto-match also needs an assigned audio type and audible material.
- The local D3 planner and EmbeddingGemma ranker receive bounded menus of preset edits. They cannot supply arbitrary settings through those menus. A native preview can still refuse an edit because of layer content, clip media or other state. A frame preview cannot demonstrate changes to loudness, track structure or markers.

[WorkshopNativeMenu](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/WorkshopNativeMenu.kt) checks the card against a fresh catalog and selection before resolving native targets. The card displays supplied settings. The model cannot replace a clip or layer ID, select an arbitrary command or bypass Apply.

### Approval and context

[WorkshopDelivery](../../app/src/main/java/com/sal7one/heartheditor/WorkshopDelivery.kt) starts a fresh standalone playback or export request on an idle project. An edit starts a review. Its approval button names any follow-up. The pair belongs to the latest message, project, session, revision, sequence, playhead and selection. The app checks readiness and duration again after approval. A restored conversation cannot replay the pair. Portable recipes can be reused. A [new project copy](../../app/src/main/java/com/sal7one/heartheditor/WorkshopCopyHistory.kt) can carry the accepted request and a noninteractive receipt.

The local transcript retains up to 80 messages per project. Cloud history takes up to 16 eligible messages from the same provider, starting with a user message. It distinguishes proposals from applied edits. Intermediate tool exchanges stay within the turn. Project facts exclude filenames, local target bindings and native clip IDs. The history summary omits locally edited step labels. Regular chat carries no image or audio attachments.

[Visual review](../../app/src/main/java/com/sal7one/heartheditor/WorkshopVisualReviewTurn.kt) requires a supported DeepSeek Flash model and explicit **Send both previews** consent. Each request sends the two displayed PNGs (up to 3 MiB each) and an optional question (up to 500 characters). It includes no transcript, original file, additional frames or tools. The text answer stays in the dialog. [DeepSeek vision format](https://api-docs.deepseek.com/guides/vision/) · [MCP tools](https://modelcontextprotocol.io/specification/2025-06-18/server/tools)

The dated entries below preserve prior implementation and validation notes. Use the current routing and approval rules above where older behavior differs.

## FilmCraft decision tools · 28 December 2026

[VideoEditSheet](../../app/src/main/java/com/sal7one/heartheditor/VideoEditSheet.kt) binds the visible target to a fresh native inspection. [CraftVideoPalette](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/CraftVideoPalette.kt) uses the same typed alternatives as the timeline planner. Each local ranking request stays within the 20-candidate protocol limit including `keep_current`. Only the chosen identifier is resolved against the original alternatives. Title copy comes from user input. Preview rechecks project, session, sequence, revision, playhead and selection before rendering. Apply uses the ordered commands of the accepted review. A changed target invalidates a review.

A direct sound target offers only audio tools. A linked gain or range adjustment uses the inspected audio ID, while Razor uses the picture ID. The optional audition builds a temporary mixer request from a matching preview receipt and refuses multiple edits, a changed session or a mismatched sound target. Video transitions sample the cut, and camera moves sample an interior frame.

FilmCraft in the GitHub build serialized time-remap keys but rendered no change in the earlier export test. For continuous ramps the [Rust snapshot bridge](../../backends/craft-extras/src/retime.rs) integrates a smooth speed curve and samples the source time at each frame boundary. FilmCraft renders the resulting nested sequence. The outer clip keeps its identity, duration and existing effects. Aligned linked sound follows the same intervals and pitch changes with speed. Clips must be 3–3,600 frames, at 1×, forward and without transitions. The separate five-step presets still use Speed/Duration and Razor on eligible unlinked tails.

Continuous ramps and stack moves both produce a staged project. The preview is rendered through a separate FilmCraft session. Approval verifies both documents and publishes a new editable project with its own local media paths. Returning to the original lets the user apply a different curve. The copy carries only the accepted chat request and a noninteractive receipt when available. No previous approval is transferable.

## FilmCraft look recommendations · 28 December 2026

[FilmLookBrowser](../../app/src/main/java/com/sal7one/heartheditor/FilmLookBrowser.kt) requests eight native previews against the same captured project, session, sequence, revision, clip and time. It rechecks the target after each render and after scoring. The local model sees the enabled inputs and a closed list of look IDs plus a keep-current choice. The image input is one private preview frame. Ranking only changes the order. Selecting a tile opens either a grade draft or one reviewable Chat step.

[CraftFilmLook](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/CraftFilmLook.kt) maps the portable preset IDs to FilmCraft menu values. Each grade appends Lumetri and sets both look and intensity on its own numeric stack index. Clip recommendations group those three commands into a single toggle. D3 timeline plans carry a typed range marker until enabled steps are expanded. A change of look, strength, timing or enabled steps invalidates the old receipt and triggers another native render.

D3 and Workshop follow a single selected picture track. Without a picture selection the planner retains the main-track default. Locked, disabled or ambiguous picture selections cannot silently redirect a grade. The [recipe compiler](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/CraftRecipeCompiler.kt) saves eligible single-clip ranges relative to the clip start and resolves the destination stack again on replay. Workshop accepts a named `timeline_recipe` with absolute times or an `edit_workflow` step with `tool=film_look`, a preset ID in `option` and integer `amount` from 1 to 200.

## Photo formats and provider picker · 23 November 2026

[CraftPhotoFormat.kt](../../core-model/src/commonMain/kotlin/dev/hearth/core/model/CraftPhotoFormat.kt) defines the exact Photo presets. The [photo toolbox](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/CraftPhotoTools.kt) resolves them through `image.crop` and `image.imageSize` against the current canvas and available native commands. The [recipe compiler](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/CraftRecipeCompiler.kt) records the effective edits and removes satisfied steps from a reusable copy. Format choices appear in manual templates and Workshop's cloud contract.

The [cloud client](../../app/src/main/java/com/sal7one/heartheditor/CloudWorkshopClient.kt) identifies earlier cards as offers or historical Apply events. The [system prompt](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/WorkshopSystemPrompt.kt) asks for the new change against the current editor snapshot. Its `starter_menu` offers validated IDs from the app catalog. Opening one runs the local preview path. The [model picker](../../app/src/main/java/com/sal7one/heartheditor/WorkshopModelPicker.kt) wraps provider labels and keeps readiness or capabilities beside each model. Exact S22 scope

## Starter templates and generated cards · 23 November 2026

The first Photo or Timeline chat lists editor-specific [starter templates](../../core-model/src/commonMain/kotlin/dev/hearth/core/model/CraftStarterTemplate.kt). The same [template rows](../../feature-workshop/src/commonMain/kotlin/dev/hearth/feature/workshop/WorkshopStarterTemplates.kt) appear in Settings → Templates → Craft templates. Template selection creates an editable card for the open or chosen project and requests a native preview. This path works before chat setup. The user can adjust results, discard a preview, apply the reviewed steps, or save a copy to the reusable library.

The [Workshop system prompt and tool schema](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/WorkshopSystemPrompt.kt) share the recipe tool IDs. Photo examples come from the starter recipes, and the Timeline example sets a clip-relative range. A tool-capable cloud model can propose an ordered recipe or ask about a choice. Accepted recipes open the same [editable card](../../feature-workshop/src/commonMain/kotlin/dev/hearth/feature/workshop/WorkshopRecipeEditor.kt) and preview against the current native session. A text-only model can explain a tool or point to a starter. Use of a starter, a local decision request and a cloud chat turn are independently available paths.

## Editable recipes and model selection · 23 November 2026

The Chat composer shows the selected model. Its picker offers installed local runtimes, DeepSeek Flash and V4 Pro, and a searchable OpenRouter catalog. A cloud turn uses the selected model ID and the matching provider's Android Keystore credential. The client sends each provider its own conversation turns and the bounded editor context. OpenRouter listings with tool support can offer edit cards, and text models can answer questions. [DeepSeek model metadata](https://api-docs.deepseek.com/api/list-models/) · [OpenRouter model metadata](https://openrouter.ai/docs/api/api-reference/models/list-all-models-and-their-properties)

| Control or data | Ownership |
| --- | --- |
| Choose or refresh models | [Model picker](../../app/src/main/java/com/sal7one/heartheditor/WorkshopModelPicker.kt) · [Catalog decoding](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/WorkshopCloudModel.kt) |
| Separate provider keys and chat requests | [Settings card](../../app/src/main/java/com/sal7one/heartheditor/CloudProviderSettingsCard.kt) · [Keystore](../../app/src/main/java/com/sal7one/heartheditor/WorkshopProviderCredentials.kt) · [Shared chat transport](../../app/src/main/java/com/sal7one/heartheditor/CloudWorkshopClient.kt) |
| Generate an edit workspace in Chat | The [typed card codec](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/WorkshopCards.kt) validates one ordered `edit_workflow`. The [recipe editor](../../feature-workshop/src/commonMain/kotlin/dev/hearth/feature/workshop/WorkshopRecipeEditor.kt) owns the real image, Original comparison, available tabs, adjustments, and editable step order. Supported D3 plans use the same editor when their enabled commands round-trip through the recipe. |
| Preview and Apply | [Recipe compiler](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/CraftRecipeCompiler.kt) resolves tools against the active document. Photo control changes after the first preview are debounced. The edited frame stays visible while Craft renders, and Apply is enabled for the latest reviewed recipe. The native preview receipt still gates the save. |
| Applied history | [Project transcript](../../app/src/main/java/com/sal7one/heartheditor/WorkshopThreadStore.kt) records enabled and skipped step labels after an engine commit. [History cards](../../feature-workshop/src/commonMain/kotlin/dev/hearth/feature/workshop/WorkshopHistoryCard.kt) expand for details and offer supported recipes for saving. Undo still uses the native project history. |
| Save and reuse | [Recipe library](../../app/src/main/java/com/sal7one/heartheditor/WorkshopLibraryDialogs.kt) is reachable from Chat and Settings → Templates or Workflows. It saves the same typed recipe into the [library's SQLite store](../../core-data/src/androidMain/kotlin/dev/hearth/core/data/SQLiteRecordStorage.kt). Use opens a fresh card for the selected project. |

Recipes carry up to six ordered operations. Photo has color, light, Blur, crop and orientation. Timeline has picture looks and adjustments, linked audio gain/mute and user-entered titles for eligible clips. Title text is a bounded value. A video range is relative to the selected clip and stored as half-open integer FilmCraft ticks. [Time conversion](../../core-model/src/commonMain/kotlin/dev/hearth/core/model/CraftRecipeTime.kt) round-trips native boundaries through decimal fields. The preview resolves the new clip and frame grid. Photo Blur scales from the new canvas long side. Pure recipes and the existing native project document retain independent histories.

The provider split follows GoodBot `c5b61670cff78469708f47ab0c4d89ae34ee463e`, particularly `goodbot/infra/src/main/kotlin/com/goodbot/infra/llm/OpenAiCompatibleChatLlmAdapter.kt` and `goodbot/app/src/main/kotlin/com/goodbot/app/service/LlmSettingsService.kt`. The `GenUiTemplates.kt` catalog and validation pattern informed the shared workflow card. Keys are entered in Hearth settings.

## Workshop chat · 23 November 2026

**Chat** in the Photo and Video editors opens a full-screen conversation for that project. The composer shows the active provider. D3 uses the local Craft catalog to plan an edit and shows the native review inside the conversation. DeepSeek replies in text and can call `show_ui` to offer a photo recipe, a timeline look with editable seconds, a choice menu or a request to plan on device. A tapped recipe rechecks the current engine context and creates a normal Craft preview. Apply is a separate action on that review.

| Responsibility | Source |
| --- | --- |
| Transcript, composer, card forms and progress | [Workshop screen](../../feature-workshop/src/commonMain/kotlin/dev/hearth/feature/workshop/WorkshopChatScreen.kt) · [Generated card controls](../../feature-workshop/src/commonMain/kotlin/dev/hearth/feature/workshop/WorkshopGeneratedCard.kt) |
| `show_ui` validation and allowed values | [Workshop wire types](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/WorkshopCards.kt) · [Photo and timeline recipe adapters](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/WorkshopNativeRecipes.kt) |
| Provider dispatch and native preview/apply | [Android host](../../app/src/main/java/com/sal7one/heartheditor/CraftWorkshopChat.kt) · [Chat dispatch and Craft session](../../app/src/main/java/com/sal7one/heartheditor/CraftViewModel.kt) · [Inline review](../../app/src/main/java/com/sal7one/heartheditor/CraftAssistantReviewCard.kt) |
| Conversation and persistence | [Session](../../app/src/main/java/com/sal7one/heartheditor/WorkshopSession.kt) · [Private per-project sidecar](../../app/src/main/java/com/sal7one/heartheditor/WorkshopThreadStore.kt) |
| Cloud setup and transport | [AI Models settings](../../app/src/main/java/com/sal7one/heartheditor/CloudProviderSettingsCard.kt) · [Android Keystore backing](../../app/src/main/java/com/sal7one/heartheditor/WorkshopProviderCredentials.kt) · [Chat client](../../app/src/main/java/com/sal7one/heartheditor/CloudWorkshopClient.kt) |

DeepSeek chat sends the cloud-provider turns and a bounded editor snapshot containing values such as canvas dimensions and playable ranges. The local provider keeps its instructions and optional photo preview on device. Both providers save display history locally in `workshop-chat.json` with the newest 80 messages. A reopened transcript restores offered cards. An unfinished native review needs a current preview receipt through the existing review store. The DeepSeek key is entered in Settings → AI models and encrypted with an Android Keystore key. The client requests `deepseek-flash` via HTTPS. [DeepSeek Chat Completion API](https://api-docs.deepseek.com/api/create-chat-completion/) · [DeepSeek tool calling](https://api-docs.deepseek.com/guides/tool_calls/)

The Workshop design follows the owner's GoodChat `agent/r120` at `8dc76967aad62e06ddd834d5817716df16cf1ed1`: `docs/WORKSHOP.md`, `docs/GENUI.md`, `WorkshopGenUiHost.kt`, and `goodlab-wire`'s `WorkshopCards.kt`. Hearth adopts the transcript, named generated templates and validated action routing. The native Craft editors remain the owners of image and timeline state. GoodChat handoff

| Chat control | Action and owner |
| --- | --- |
| Send with D3 selected | The [D3 session](../../core-ai-models/src/main/cpp/d3_session.cpp) decides among eligible native tools and parameters using the current Photo or Timeline context. The photo camera icon includes one bounded image in that local request. |
| Send with DeepSeek selected, Reply to a choice | [WorkshopSession](../../app/src/main/java/com/sal7one/heartheditor/WorkshopSession.kt) appends a turn and calls the DeepSeek client. The `show_ui` result renders through the same four typed Compose templates. |
| Photo card → Black & white, Crop, Preview | [Recipe adapter](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/WorkshopNativeRecipes.kt) resolves `image.adjustments.desaturate` and `image.crop` in the current toolbox. [PhotoSession](../../backends/craft-native/src/photo.rs) runs the proposal on a native fork. |
| Timeline card → Look, From, To, Preview | The recipe resolves the effect and verifies the requested interval against the live sequence. [FilmCraft](../../backends/craft-native/src/video.rs) previews the command batch, including the cuts that isolate the effect. |
| New edit card, Plan on device | The plus button fills a Photo or Timeline form locally. Plan on device passes the card's editable instruction to the current local decision provider. |
| Review → step controls, Apply, Discard | Review controls update the pending plan and invalidate its receipt. Apply rechecks the receipt and commits through the matching native session. Discard drops the pending review and records that outcome in the chat. |

## GoodChat follow-up · 22 November 2026

| Boundary | Ownership |
| --- | --- |
| Photo Edit suggestions | [Workspace catalog](../../feature-craft/src/commonMain/kotlin/dev/hearth/feature/craft/CraftPhotoPanelSuggestions.kt) selects eligible panels. A chip opens the same inspector as its manual button. |
| Timeline Cut suggestions | [Timeline catalog](../../feature-craft/src/commonMain/kotlin/dev/hearth/feature/craft/CraftTimelinePanelSuggestions.kt) offers Trim, Look, Sound or Titles in a deterministic order for the eligible single selection. The offer captures the active sequence ID, clip, track and exact half-open placement. A tap rechecks the offer and opens the manual inspector. |
| On-demand ranking | [Shared ranker](../../app/src/main/java/com/sal7one/heartheditor/CraftPanelRanker.kt) binds D3's offered IDs to the project, native session, revision and current workspace. Workspaces apply the order after pointer release and fall back to the deterministic chips if the model abstains or is unavailable. The local trace records offered IDs and a bounded outcome. |
| Editable Photo review | [Shared controls](../../feature-craft/src/commonMain/kotlin/dev/hearth/feature/craft/CraftPhotoReviewControls.kt) report aspect and pixel bounds. [Photo proposal validation](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/CraftPhotoAgent.kt) accepts a supported in-bounds crop for the captured canvas and issues a fresh candidate. |
| Editable Timeline review | [Step projection](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/CraftTimelineReviewRange.kt) binds a picture-effect interval to a clip, frame grid and one native sequence revision. [Range controls](../../feature-craft/src/commonMain/kotlin/dev/hearth/feature/craft/CraftTimelineReviewControls.kt) show absolute From and To (exclusive) timecodes. Both handles and frame nudges emit exact ticks. FilmCraft renders a preview after a changed drag ends or a nudge is pressed. |
| Preview receipt and Apply | [CraftViewModel](../../app/src/main/java/com/sal7one/heartheditor/CraftViewModel.kt) invalidates the receipt as step inclusion or bounds change. The [Timeline receipt](../../app/src/main/java/com/sal7one/heartheditor/CraftTimelineAssistantPlan.kt) carries the captured plan, enabled step indices and exact ordered commands that rendered successfully. Apply rechecks project, session, sequence and revision, then sends those commands to FilmCraft as one native transaction. |

The editable Timeline range must fit inside one eligible, frame-aligned picture clip for at least two frames. The expansion respects FilmCraft's two-frame minimum at internal cuts, including cuts contributed by other enabled steps. The control is available for compatible picture, gain or title peers. Plans with enabled timing changes, cuts or transitions, and a range spanning several clips, continue with the existing step review. FilmCraft renders the draft on a fork and preserves the original sequence until explicit Apply. [Range validation and command expansion](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/CraftVideoTools.kt) · [Native preview and apply](../../backends/craft-native/src/video.rs)

The phone proof covers the Photo assistant on an eligible RGB project. It includes a moved crop frame and the corresponding decoded export. Exact S22 scope · GoodChat plan

The Craft assistant offers edits for the current photo, selected video clip or active sequence. Fixed-candidate decisions receive the editor context, instruction, offered IDs and descriptions, and optionally one rendered image. D3 can also compose bounded plans from the live tool catalog. Hearth validates the typed parameters, target and order before preview and Apply. [Decision binding](../../app/src/main/java/com/sal7one/heartheditor/CraftAssistantDecision.kt) · [Offer and receipt contract](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/CraftAutomation.kt) · [System One codec](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/D3SystemOneCodec.kt)

| Fixed-candidate editor | Edits offered | Preconditions and limits |
|---|---|---|
| Photo | Black and white, half crop, fixed rotations, brightness or contrast adjustments, and black-and-white combinations with a half crop or fixed rotation | One visible RGB pixel layer with a composite channel target. Up to 19 edits plus Keep current. The [photo planner](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/CraftPhotoAgent.kt) builds parameters from the inspected canvas. |
| Video | Split at the playhead, one-frame trim at either end, 0.5× and 2× speed, black and white, invert, and the two picture effects followed by a split | One enabled movie clip on an unlocked track, with frame-aligned boundaries and no attached transition. Linked clips are eligible for the explicitly targeted picture effects. Timing edits require an eligible unlinked target, and Split keeps two frames on each side. See the [video planner](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/CraftVideoAgent.kt) and [Rust bridge](../../backends/craft-native/src/video.rs). |

The [Photo and Timeline review cards](../../app/src/main/java/com/sal7one/heartheditor/CraftAssistantReviewCard.kt) preview the selected model or manual candidate. Each included step contributes to the draft in order. Apply requires a receipt for the current enabled commands. Fixed Timeline candidates can show timing spans, and D3's ranged preview shows a frame inside the focused effect range.

Each Craft project can hold a pending review and its latest applied review. The [review store](../../app/src/main/java/com/sal7one/heartheditor/CraftAssistantReviewStore.kt) atomically saves step labels and inclusion, a document hash, target, and command fingerprint as project metadata. A fixed candidate can be restored from a matching native offer and previewed again. Reopening a D3 Timeline draft keeps its summary for reference and requires a fresh plan to edit. After a successful native Apply, the latest applied review keeps the summary of enabled and skipped steps, including an adjusted effect's frame range in its label. It is read-only. FilmCraft owns the separate undo transaction.

**Settings → AI models** owns model selection, download, import, verification, and errors. The [Android foreground service](../../app/src/main/java/com/sal7one/heartheditor/AiModelDownloadService.kt) keeps an active transfer outside the editor sheet, reports progress through the OS notification and the shared Settings state, and supplies cancellation. The [installer](../../app/src/main/java/com/sal7one/heartheditor/AiModelInstaller.kt) reuses the pinned data and integrity checks. A stopped transfer can be retried. [Android foreground service documentation](https://developer.android.com/develop/background-work/services/fgs/service-types#data-sync).

The fixed-candidate video path supports one-frame model input. D3's Timeline plan uses native inspection and renders a single before/after frame for review. See the [video control map](VIDEO_CONTROL_MAP.md) and [photo control map](PHOTO_CONTROL_MAP.md) for tool-by-tool coverage. Measured device results belong in [validation](../validation.md).

## Update · 15 November 2026 · D3 composes photo plans

This update introduced ordered D3 plans from live PhotoCraft tools, including bounded options such as Brightness +27 followed by Black and white. The [photo tool list](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/CraftPhotoTools.kt) and [toolbox](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/CraftAgentToolbox.kt) supply choices to the [native decision session](../../core-ai-models/src/main/cpp/d3_session.cpp). The plan appears as one candidate with a switch per step. The fixed list remains available for manual selection and EmbeddingGemma ranking. The current Timeline path uses its own [FilmCraft toolbox](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/CraftVideoTools.kt) with the review rules above. Photo planning design note

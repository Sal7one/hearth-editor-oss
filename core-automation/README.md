# Hearth core automation

## Craft migration contract · 2 November 2026

`CraftCatalog.read` records the native PhotoCraft or FilmCraft command list for
one engine build, project revision, native session identity and selection/context token. The app
must generate a fresh unpredictable session ID on every native session creation or reopen; native
revision numbers alone can repeat. Entries describe
the complete native registry, including disabled commands and their reasons;
catalogue presence is not a claim that Hearth has a finished UI or that a
feature was exercised on a device. Native parameter descriptions are help text,
not a JSON schema.

`CraftOffer` is groundwork for a future Craft-backed assistant. An app-owned
planner supplies specific candidates and an explicit workflow allowlist. A model
receives only candidate IDs and descriptions through `DecisionProtocol`; it
cannot construct native commands or their parameters. A candidate must consist
of currently enabled, journaled, previewable native commands. File, job,
preference, speech, history and similar side-effect operations are refused.
The app must assign a unique request ID for each offer; the contract cannot detect
an ID reused across separate offers with the same project and revision.

After a real native preview, the trusted app calls `offer.renderedPreview` with the exact candidate,
current catalog and preview ID. Its receipt belongs to that offer and frozen candidate; it cannot
be reused for another offer with the same candidate ID. After explicit user Apply, `reviewedEdits` checks the
candidate, project, session, revision, selection/context, engine build, preview receipt,
current native availability and allowlist. The consumer must revalidate and
commit atomically in the native session: a receipt is an app-provided record,
not proof by itself that a preview was rendered or approval was given. No model
runtime, Craft app consumer, recording mechanism, command execution or device
journey is provided by this contract yet. Native validation remains final
authority; an allowlisted workflow must also validate parameter values and
target IDs before constructing candidates.

`CraftTraceEvent` and `CraftTraceSequence` define a versioned, ordered semantic
event format for the future on-device agent: session, native build, document
revisions, selected context, command, parameters and whether an action was
previewed, applied, cancelled or failed. A frontend must explicitly emit every
event it intends to record; these types do not hook into UI or native sessions.
No recorder or event storage is wired up. The eventual Android adapter owns
privacy filtering, recording controls, storage bounds, retention and recovery;
the caller supplies `details`, so it must not include unwanted private data.

Deterministic, reviewable automation contracts in `dev.hearth.core.automation`, declared for Android, JVM, iOS arm64 and iOS simulator arm64. The legacy template and assistant paths depend on `core-model` and `editor-core`. The new Craft contracts below are migration groundwork and have no app consumer yet. This module owns no storage, UI, network, model runtime or media processing.

## Template application

`TemplatePlanner.plan(template, project, revision, frame, available)` turns a saved **photo** template into either:

- `Ready(TemplateCandidate)`: one centred crop to the template canvas's aspect ratio, as a `DocumentCommand.AddPhotoEdit`, bound to the project ID, the document revision, the template's `updatedAtEpochMs`, and the before and after pixel frames; or
- `Blocked(TemplateBlock)`: not a photo template or project, no canvas, missing capabilities, or the photo already has that aspect.

What it deliberately does not do:

- **It never resizes.** A 1080×1350 template applied to a 600×600 photo proposes a 480×600 crop, because resize is not an available capability.
- **Template steps are not executed.** Every step's required capability must be in the platform's `available` set, or the plan is blocked. Today the Android adapter reports only `photo.crop`.

`TemplatePlanner.revalidate` runs again at apply time. A different revision, a changed template, a different computed change, or a lost capability blocks the reviewed candidate. The Android adapter then commits the command through the same revision-checked journal path as a direct photo edit (`ProjectStore.commit` with the candidate's revision). Undo and redo are ordinary document commands afterwards.

`PhotoFrame.after(edits)` folds the photo engine's size rules: quarter turns swap sides, a crop sets them, and other edits keep them. The adapter also compares it with the frame it actually rendered for the preview.

## Local editing decisions · 11 October 2026

`LocalEditPlanner` supplies bounded, typed photo/video candidates. A candidate is
bound to the document ID and content revision; its command is app-owned.
`DecisionProtocol` accepts only offered IDs and finite typed scores, with an
explicit keep-current/abstain candidate. Invented IDs, foreign/stale revisions
and malformed results are rejected. Cosine similarity and probability remain
different score types.

The Android app consumes these contracts in its Local editing assistant. It
renders a real temporary preview and revalidates before explicit Apply. Photo
B&W + selected half is a single `PhotoEditBatch` and a single persistent Undo.
A disclosed English quick-command grammar uses rules independently of models;
ambiguous half crops require an explicit half to keep, and unknown text abstains.

An optional,
immutable rendered PNG/JPEG may therefore enter the isolated Android runtime,
with a visible local-image switch and a 1024-pixel/1 MP/4 MiB bound. The core
request has no absolute file path or image bytes. No media is uploaded.

`core-ai-models` supplies actual optional EmbeddingGemma 2 text/vision ranking;
D1 is real offline host inference only. Laya and Julia remain pinned research.
Models cannot construct commands, access editor storage, download media, save,
export, schedule, advance revisions or publish. Network acquisition of pinned
model data is a separately invoked Android adapter. The document, templates
and native processing remain authoritative and usable without any model.

Both models chose the wrong half in a synthetic image-dependent test. Visible
review is mandatory; no score autoauthorizes an edit. Source/host status is in
the handoff and runtime report.
No new phone inference or assistant journey is claimed.

## Evidence

Host tests in `commonTest` cover planning, blocking and revalidation. Android behavior, device journeys and decoded output are recorded separately in `docs/validation.md` when they are measured.

# Editor preview and commit contract

Updated 12 October 2026. Owner requirement: browsing a filter or moving a slider shows
the result without saving it. **Apply/Save commits; Cancel/X discards.** This
supersedes earlier tap-to-save photo filters and layer sliders. It reuses the
existing renderers; it does not introduce a new processing algorithm.

## Interaction

| Action | Preview | Saved document / output |
|---|---|---|
| Slider, precise field, filter choice, crop gesture | Render the current valid candidate automatically; label it unsaved | Unchanged |
| Invalid field or failed render | Explain the error; disable Apply | Unchanged |
| Another filter control | Select its control; preserve every other draft amount. Untouched adjustments start at zero, and the preview combines all active values | Unchanged |
| Reset selected | Remove only that draft adjustment; retain its peers | Unchanged |
| Apply/Save | Revalidate the candidate against the same saved base | Commit one existing typed command/group |
| Cancel/X | Clear candidate and unfinished work; display the saved media | Unchanged |
| Back, deep link or external intake while dirty | Existing Keep/Discard guard | Never implicitly apply |
| Export, Share or editable bundle | Use committed media only; leave dirty editor first | No temporary candidate is published |

Display settings, comparison view/calibration preferences and OS picker actions
have their own semantics. They are not media effects. Explicit imports and
timeline Add/Delete/Move/Split remain direct editing commands; this contract
changes effect/range/hold browsing, not all command buttons into modal forms.

## Owning paths

- `feature-photo`: revision-bound adjustment/filter, crop/transform, resize and
  layer drafts; localized unsaved/pending/error status and explicit controls.
- `app/LatestPhotoPreview.kt`: one rendering worker plus one replaceable latest
  request. Continued dragging does not start concurrent full-resolution jobs.
  A previous produced frame remains visible while the latest one renders;
  it cannot authorize Apply.
- `app/PhotoDraftContract.kt`: only owned photo assets and the same saved base;
  the requested and produced documents must both equal the command candidate.
- `EditorViewModel`: promotes the exact reviewed bitmap on successful explicit
  commit, rechecks the revision through `ProjectStore`, and clears the draft.
  A failed save retains an unsaved draft; it must be reviewed again.
- `app/VideoDraftPreview.kt`: temporary renders use the same trim/sequence
  executors with one native render at a time. Rapid changes coalesce; cancelled
  or obsolete outputs are removed. This coordinator has no project writer.
- `VideoTrimScreen`: supported source range, selected clip range and still hold
  preview automatically. Save owns journal commit; Cancel restores the saved
  artifact/source. Saved sequences are prepared after reopening without a
  manual render tap. Temporary files cannot be exported as saved media.

Photo Apply waits for the exact successfully rendered candidate. Video Save may
record the exact validated command while its preview is preparing; it reuses a
matching ready render or prepares the newly saved document automatically.
Neither path applies an obsolete candidate or exports a pending temporary file.

Layer inspectors currently stage one property group at a time. Switching groups
can discard the previous preview with an explanation. Multiple properties in
one durable layer transaction and retained drafts across process death remain
separate work. Unsupported video gain/fades, overlays and text still cannot be
applied or represented as a working rendered effect.

Within a layer's Filters group, switching filter chips never discards settings
or inserts a preset. Saved amounts remain the starting values, absent filters
start at zero, and slider changes retain all peer filters in one absolute
`SetPhotoLayerFilters` candidate. Apply saves that complete list; Cancel restores
the saved list.

Base Adjust retains one exact value per supported kind, including unfinished
typing. Its saveable UI state remains bound to the project and content revision.
An invalid inactive value blocks the entire Apply and names the affected control.
The preview and saved `PhotoEditBatch` use the same canonical order: the explicit
color choice followed by adjustment kinds in their native order. One Undo removes
the whole batch, including after checkpoint/journal reopen. Groups remain bounded
to 16 edits; bundles with any 9–16 edit group require `photo.undo-groups.v2`,
including when the group is in Redo. Existing groups of at most eight retain their
v1 capability. This does not make older APKs compatible with extended histories.

## Verification and limits

Use current host evidence for
the exact earlier build/test result. The later owner-authorized S22 regression
record fixes a reproduced zero-height
pane and adds bounded photo browsing/Apply/reopen/decoded-output proof. Preview
panes stay pinned and resizable, forms scroll separately, and opening the keyboard
clamps rather than removes the image. Video keeps its last same-base temporary
file while a replacement renders. Vertical slider swipes scroll the inspector.
Broader scenarios and complete design matrix
boards remain Partial; historical evidence does not validate a different APK.

The next device batch must browse several filters without saving, drag sliders
continuously, cancel with X, apply once, undo once, force-stop/reopen and decode
export. Repeat for crop/resize/layer drafts, and supported video range/hold
preview with Cancel/Save/export. Include rapid changes, render failure,
navigation, large text and memory pressure. Photo work remains full-resolution
within existing bounds; video preview is asynchronous rendering, not a new
real-time GPU effects player.

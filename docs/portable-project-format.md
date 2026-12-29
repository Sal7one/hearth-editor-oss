# Hearth editable project format — specification draft

**Status, 27 September 2026:** the photo-only format-1 writer and strict reader
exist in source with host tests (`ProjectBundleCodec`, `ProjectBundleWriter`,
`ProjectBundleReader`, `ProjectBundles`). Save editable project (P05) and Open
(Library → Browse files) are enabled in the default build after the S22 round trip;
`-Phearth.projectBundle=false` remains an explicit opt-out. One S22 Save → Open → edit → export journey with
byte-identical decoded output and three hostile imports is recorded in
the evidence. The release build
must still be checked separately; the earlier run used the opt-in APK. Video bundles, the
read-only preview fallback and PSD/PSB/OpenRaster/OTIO adapters do not exist. Section 2 records the A01 document decision that this format depends
on; its `editor-core` code is a KMP host-tested contract, not Android
autosave. Nothing in this file promotes a control in the
functional truth ledger or a board in the
design matrix. The ownership plan and
proposed file names are in the file map (A01 and A10); evidence
belongs in [validation](validation.md).

Terms: **MUST**/**MUST NOT** are requirements for a conforming Hearth
implementation. A requirement written here is not implemented until a test
or measured journey says so.

## 1. Purpose and non-goals

A `.hearthproj` file carries **one committed revision of an editable Hearth
project** with the original media needed to reopen it, so a person, another
device or a reviewing agent can continue editing without the sender's
storage. It is a first-party format, not a PSD clone.

Non-goals for format version 1: live synchronization, a second editing
database, executable plugins/scripts, encryption or sender authentication,
and compatibility with another application's layered/timeline format.

## 2. Document authority and schema 2 (A01 decision)

**Authority.** `editor-core`'s `EditorProject` is the only editing document.
A project's committed state is its latest valid checkpoint plus the valid
prefix of its journal (section 3). A bundle is a frozen export of one such
committed revision; importing it creates a *new* project with its own
storage. SQLite indexes, previews and thumbnails are derived data and never
become the edit source.

**Backward-compatibility boundary.** Android's `ProjectStore` currently
writes `project.json` with `ProjectCodec.encode` (schema 1, pretty JSON,
unknown keys rejected, `schemaVersion == 1` required). That legacy pair stays
**byte-identical** until the Android adapter deliberately integrates the new
contract; the owner and primary agent agreed this at the 27 September sync.
Reasons, from the current source:

- Every shipped APK, including the owner's GitHub draft, rejects any document
  whose `schemaVersion` is not 1. Writing schema 2 into `project.json` would
  make those builds report the project as damaged.
- `app/.../ProjectRevision.kt` hashes `ProjectCodec.encode` output. Proposal
  review records store that hash, so any change to legacy bytes would make
  them stale.
- A legacy decoder that silently accepted schema 2 but re-encoded schema 1
  would drop the revision. The legacy pair therefore does **not** read
  schema 2.

Schema 2 is reached only through the separate versioned API in
`editor-core` (`ProjectDocumentCodec`, `ProjectMigration`, `AutosaveJournal`).
It keeps the schema-1 body fields and adds a monotonic `revision`. Reading
schema 1 through that API migrates in memory at revision 0; it never rewrites
the source bytes. A migration or validation failure is a typed result, and
the legacy reader still decides whether the old document opens. The content
hash in `ProjectRevision` remains the app's review guard until the primary
agent integrates the new revision; the two coexist.

Schema 2 validation is stricter than schema 1 and applies to migrated
documents:

- Project, asset, track and clip IDs are 1–128 characters from
  `[A-Za-z0-9._-]`, starting with a letter or digit; clip IDs are unique
  across the whole project, not only within a track.
- Asset paths keep the schema-1 relative-path rules, are at most 512
  characters, contain no control characters and are unique.
- Titles and display names are at most 1,024 characters with no control
  characters.
- A crop's `x + width` and `y + height` fit in a signed 32-bit integer.
  A `RESIZE` edit carries positive target width/height and the explicit v1
  filter, edge and alpha policy IDs; its offsets are zero. Other non-crop
  edits carry zero geometry.
- A clip's timeline end (`startUs + outUs − inUs`) must not overflow.
- Photo history (applied plus redo) is at most 1,024 edits; a document is at
  most 1 MiB of UTF-8.

## 3. Checkpoint and journal contract (A01)

The journal gives an interrupted save a defined meaning. **An append that is
not completely and correctly written is not a committed edit.**

- A **checkpoint** is a schema-2 document with its `revision`.
- A **journal entry** names the project, `baseRevision`, `revision =
  baseRevision + 1`, and one typed command. The connected Android commands
  are add, undo and redo a photo edit (including versioned Resize), and trim
  the single supported video clip (with the platform-measured source duration
  recorded, so replay is deterministic). Bounded split/undo commands have
  host-only evidence and no enabled editor action.
- Each record is one line: an 8-digit CRC-32 of the payload, the payload's
  UTF-8 byte length, the compact JSON payload and a line feed. CRC-32 detects
  accidental damage; it is not a signature.
- Preparing an append against a stale revision returns a conflict and changes
  nothing. A command that the document rejects, or that would not change it,
  is refused before any bytes exist.
- Replay applies entries in order from the checkpoint. Entries already
  covered by the checkpoint may precede them (a crash after checkpointing
  but before truncation). A damaged or incomplete **final** record is
  reported and ignored; the caller truncates to the valid length. Damage
  followed by a valid record, a revision gap, another project's entry, a
  rejected command or an exceeded bound rejects the whole replay. The caller
  keeps the checkpoint and reports a recovery incident; it never skips a
  middle record.

The Android adapter (`ProjectDocumentFiles` behind `ProjectStore`) stores these as
`document.checkpoint.json` and `document.journal` beside the unchanged schema-1
`project.json`, which it rewrites after every commit. Preserved files go to `recovery/`.
The mirror keeps the schema-1 envelope, but a resized document has a new
`RESIZE` enum value; older strict-enum APKs cannot open that project. Unedited
legacy projects and the original schema-1 fixture remain readable as before.
Its reconciliation rules and checks are in implementation status.
Directory-entry durability remains unestablished (Java cannot fsync the
directory). A later X04 action reviews and restores one compatible preserved
photo snapshot while keeping the current bytes; other recovery artifact types
still have no restore path. Its bounded device result
is separate from the journal's earlier downgrade result.

## 4. Container

A `.hearthproj` file is a ZIP archive ([PKWARE APPNOTE](https://pkware.cachefly.net/webdocs/casestudies/APPNOTE.TXT)) with this layout:

```text
example.hearthproj
  mimetype               first entry, STORED: application/x-hearth-project (no newline)
  manifest.json          format descriptor, section 5
  document.json          the frozen schema-2 checkpoint, byte-for-byte
  assets/<sha256>        each original asset payload, named by its lowercase SHA-256
  previews/thumbnail.png required derived image, at most 256×256
  previews/merged.png    optional derived photo composite
  previews/poster.png    optional derived video frame
```

- `mimetype` MUST be the first entry, STORED and uncompressed, with exactly the bytes `application/x-hearth-project`. The identifier is unregistered; no IANA registration is claimed. Readers check it before parsing anything else.
- Entries MUST be STORED or DEFLATED. Encrypted entries, multi-disk archives, ZIP64 records and entries with a Unix symlink or device mode MUST be rejected; format 1 stays under 4 GiB (section 8).
- Entry names MUST be UTF-8 with the language-encoding flag, use `/`, be relative, and contain no empty, `.` or `..` segment, backslash, colon, control character or leading `/`. Each name is at most 255 bytes and unique after ASCII case folding. Directory entries are ignored.
- Every entry except `mimetype` and `manifest.json` MUST be listed in the manifest. **An unlisted entry rejects the whole bundle**, so no payload can travel unseen.
- `document.json` holds the exact bytes of `ProjectDocumentCodec.encode` for the frozen checkpoint. Keeping it separate from the manifest keeps the format version independent of the document schema and lets the reader reuse the same validator as local storage.
- Asset payloads are named by content hash, not by the document's `relativePath`. On import, each payload is written to its asset's `relativePath` inside the new project. Two assets with identical bytes may share one payload.

This deliberately differs from the candidate layout in the file map, which placed the document graph inside `manifest.json`. That map row should be updated to match once this specification is accepted.

## 5. Manifest

`manifest.json` is UTF-8 JSON without a byte-order mark, at most 1 MiB, with nesting at most 32 levels deep. Writers emit compact JSON with fields in the order below. Readers MUST NOT depend on byte-exact canonical form. Any unknown field outside the optional `extensions` object is rejected.

```json
{
  "format": "hearthproj",
  "formatVersion": 1,
  "minReaderVersion": 1,
  "writer": {"app": "com.sal7one.heartheditor", "version": "0.1.0"},
  "project": {"id": "<source project id>", "revision": 7, "kind": "PHOTO"},
  "document": {"path": "document.json", "schemaVersion": 2, "bytes": 1234, "sha256": "<hex>"},
  "requiredCapabilities": ["document.schema.2", "photo.edit.v1"],
  "optionalCapabilities": [],
  "payloads": [
    {"path": "assets/<hex>", "bytes": 2818, "sha256": "<hex>", "mediaType": "image/png"}
  ],
  "assets": [
    {"assetId": "source", "kind": "PHOTO", "payload": "assets/<hex>",
     "media": {"width": 600, "height": 600, "orientation": 1, "color": "unspecified"}}
  ],
  "previews": [
    {"role": "thumbnail", "path": "previews/thumbnail.png", "bytes": 912, "sha256": "<hex>", "width": 256, "height": 256}
  ],
  "provenance": {"exportedFrom": "<source project id>", "exportedRevision": 7},
  "extensions": {}
}
```

- `formatVersion` is this container format. `document.schemaVersion` is the editor document schema. The two versions change independently.
- A reader supporting format *N* MUST reject a bundle whose `minReaderVersion` is greater than *N*. If `formatVersion` is greater than *N* but `minReaderVersion` is at most *N*, the reader may import it, ignoring unknown members of `extensions` and reporting them. A later format that needs a reader to understand new data MUST raise `minReaderVersion` or add a required capability; it cannot hide that data in `extensions`.
- `project.id`, `project.revision` and `project.kind` MUST equal the values inside `document.json`.
- The `assets` array MUST name exactly the document's asset IDs, no more and no fewer. Each `payload` MUST name a `payloads` entry.
- `mediaType` comes from sniffing the payload's leading bytes, not from a filename. The reader re-probes each asset on import and rejects any disagreement with the declared kind, dimensions or duration (section 7).
- `provenance` is informational. It is never needed to reopen the project and never grants trust.

## 6. Capabilities and unsupported operations

A capability names the semantics a reader must evaluate to reproduce the document's edits. The writer derives it from document content, not from what the app happens to support.

| Capability | Required when | Meaning |
|---|---|---|
| `document.schema.2` | Always, in format 1 | The document is schema 2 as specified in section 2. |
| `photo.edit.v1` | A photo project has any applied or redo edit | Crop, quarter-turn rotation, flip and grayscale as defined by `photo/include/hearth/photo.h`, applied in order to the original asset. |
| `photo.resize.v1` | A photo project has an applied or redo `RESIZE` edit | The versioned RGBA8888 sRGB sample-center bilinear, clamp-edge, premultiplied-alpha resize policy recorded in the edit. Older readers refuse the editable bundle instead of discarding this operation. |
| `photo.layers.v1` | A photo project has an applied or redo `LAYER` edit | One raster layer above the finished base, with add, opacity, visibility and remove entries that fold in history order. It is composited source-over in 8-bit straight-alpha sRGB, using the integer formula in the layer source gate; a zero-alpha source leaves the destination unchanged. Each layer image is a separate PHOTO asset named by that history. |
| `photo.filter-choice.v1` | A photo project has an applied or redo `GRAYSCALE_OFF` edit | The base-photo Black & white / None choice: `GRAYSCALE_OFF` is an undoable return to original colour, so evaluation ignores earlier grayscale choices and keeps crop, resize and image-layer entries. This reader accepts it; older strict-enum readers cannot decode the edit. |
| `video.trim.single.v1` | A video project has a clip | One unmuted video clip at timeline zero, as in the trim contract. |
| `timeline.sequence.v1` | A video project's V1 has more than one clip, or a PHOTO still | V1 as back-to-back clips from zero: VIDEO source ranges and PHOTO stills held for `out - in` (in = 0), conformed to one canvas as in the "Sequence v1" section of the trim contract. No reader accepts it yet, so such a bundle opens read-only. |
| `timeline.audio.a1.v1` | A video project's AUDIO track has a clip | One local audio clip on track `a1`, placed at a timeline start in microseconds with a half-open source range. It is summed at unity gain with the trimmed V1 audio and truncated at the output end, as in the A1 section of the trim contract. No reader accepts it yet, so such a bundle opens read-only. |

If any required capability is unknown, or the document schema is newer than the reader supports, the reader MUST NOT create an editable project. It may show `previews/merged.png`, `previews/poster.png` or the thumbnail **read-only**, with a message naming each missing capability. It MUST NOT drop an operation and present the result as editable. An unknown optional capability is ignored and reported. Format 1 does not carry unknown optional data through a later re-export.

## 7. Media, time and color metadata

- Time stays in integer microseconds, as in the document. Rational frame rates are recorded as `{"num": …, "den": …}` and never as floating-point numbers.
- Photo metadata records width, height and EXIF orientation. Video metadata records width, height, duration in µs, frame rate, rotation and audio sample rate/channels when present. Values come from the same probes that `ProjectStore` uses for local import; they are checks, not an alternative source of truth.
- Color is recorded as declared (`"srgb"`, `"icc"` with the profile's SHA-256, or `"unspecified"`). The current photo engine is 8-bit RGBA without color management, so format 1 writers MUST NOT relabel an unspecified or ICC-tagged source as sRGB. Color-managed evaluation is a later capability.
- Original payload bytes are stored without recompression, so the bundle preserves the source's own metadata. Previews are freshly encoded and carry no source location metadata.

## 8. Limits and streaming bounds

Readers enforce these limits while streaming and never trust declared sizes alone.

| Limit | Format 1 value |
|---|---|
| Entries | at most 256 |
| `manifest.json`, `document.json` | at most 1 MiB each (`DocumentSchema.MAX_DOCUMENT_BYTES`) |
| Photo payload | at most 256 MiB, the app's current `PHOTO_IMPORT_MAX_BYTES`; decoded at most 12 MP |
| Video or audio payload | at most 2 GiB, the app's current `VIDEO_IMPORT_MAX_BYTES` |
| Each preview | at most 64 MiB; the thumbnail at most 256×256 |
| Total uncompressed bytes | at most 3 GiB, and less than 4 GiB for every entry and the archive (no ZIP64) |
| Compression ratio | a DEFLATED entry expanding beyond 200× its compressed size is rejected as a bomb |

The reader counts actual inflated bytes and stops the moment an entry exceeds its declared `bytes` or any limit. Before extraction it checks the declared expanded payloads, previews and any duplicate asset copies against usable storage plus the app's 128 MiB reserve; it checks that reserve again while streaming. A concurrent storage loss can still make a write fail, in which case staging is removed.

## 9. Integrity

Every listed payload, `document.json` and every preview carries its exact byte length and a lowercase-hex SHA-256 of its **uncompressed stored bytes**. The reader hashes while streaming and compares length and digest before any commit; one mismatch rejects the whole bundle. A same-size modified asset is therefore caught. The ZIP CRC-32 is checked too, but it does not replace SHA-256. **A digest detects accidental or unauthorized change against the manifest; it does not authenticate the sender.** Signatures are out of scope for format 1.

## 10. Writer transaction (export)

1. Freeze one committed checkpoint and encode it with `ProjectDocumentCodec`. Edits committed later cannot change the bundle.
2. Resolve every asset through the owning project's storage. If any referenced asset is missing or unreadable, the export fails with that asset's ID. There is no partial or reference-only bundle in format 1.
3. Stream the archive into an app-owned temporary file, hashing payloads from the actual bytes read, not from names or sizes.
4. Close it, then reread and validate it with the reader's structural and integrity checks (sections 4, 5, 8 and 9) without importing.
5. Only then publish through SAF or Share. Cancellation or failure deletes the temporary file and publishes nothing. The job reports success only after publication, and provider errors are shown verbatim.

## 11. Reader transaction (import) and conflicts

1. Copy the incoming stream into bounded, app-owned staging **outside the project library**. `ProjectStore.scan` treats every library subdirectory as a project, so staging inside it would appear as a damaged project.
2. Validate `mimetype`, entry names and limits, then the manifest, versions and capabilities, before extracting payloads.
3. Stream each payload to staging, checking length, SHA-256, limits and available space. Probe each asset as local import does, and compare against the manifest. This photo-only reader requires one PHOTO asset under `assets/` and rejects metadata-path collisions; validate the saved and redo crop chain against the orientation-aware source dimensions before publication.
4. Read `document.json` with `ProjectDocumentCodec.read`. It must return `Opened` at schema 2, with its ID, revision, kind and asset set matching the manifest.
5. **Conflict policy: import always creates a new project.** It gets a new ID and starts again at revision 0; its source ID and revision are kept only as index provenance. Importing the same bundle twice gives two projects. A matching source ID never overwrites or merges into an existing project.
6. Commit by atomically renaming the completed project directory into the library, then refresh the index. Until the Android adapter adopts schema 2, commit must also write the legacy `project.json` (section 2).
7. Cancellation or failure at any step deletes staging and leaves every existing project untouched. Leftover staging from a crash is removed at the next start.

## 12. Agent proposals

A bundle is data for review, not instructions. An agent that inspects a bundle writes a **separate** proposal:

```json
{"proposalVersion": 1, "projectId": "<id>", "baseRevision": 7,
 "assetDigests": {"source": "<sha256>"},
 "command": {"type": "photo.add", "edit": {"kind": "ROTATE_90", "x": 0, "y": 0, "width": 0, "height": 0}},
 "rationale": "plain text shown to the reviewer"}
```

- `command` uses the `DocumentCommand` serial names. Format 1 allows **one command per proposal**, because the journal commits one command per record. Atomic multi-command groups need a future journal group record.
- The app shows the proposal for review. Acceptance calls `AutosaveJournal.prepareAppend` with `expectedRevision = baseRevision`: a stale base returns `Conflict` and changes nothing, and digest mismatches are refused before that. Declining records nothing in the document.
- Bundles and proposals never contain executable plugins or scripts, or auto-apply flags. Model output is untrusted data that becomes an edit only through the same checks as a direct UI edit.

## 13. Relationship to PSD/PSB, OpenRaster and OTIO

| Format | What its official description establishes | Hearth takes | Hearth differs |
|---|---|---|---|
| [PSD/PSB](https://www.adobe.com/devnet-apps/photoshop/fileformatashtml/) | Five length-delimited sections (header, color mode data, image resources, layer and mask information, image data); signature `8BPS` with version 1 for PSD and 2 for PSB; PSD dimensions up to 30,000 px and PSB up to 300,000 px; a merged composite in the final section that is absent when "maximize compatibility" is off. | Length-delimited, skippable structure; an optional merged composite as a fallback, never the edit source. | Hearth stores nondestructive operations and the untouched original rather than rasterized layer pixels. No PSD/PSB reading or writing is claimed. |
| [OpenRaster](https://www.openraster.org/baseline/file-layout-spec.html) | A ZIP whose first entry `mimetype` is STORED and contains `image/openraster`; `stack.xml` references layer PNGs by full path; `Thumbnails/thumbnail.png` at most 256×256; `mergedimage.png` mandatory since 0.0.2; STORED or DEFLATED only. | The STORED `mimetype` first entry, the 256×256 thumbnail limit, full-path references and the STORED/DEFLATED restriction. | Previews are derived and optional apart from the thumbnail; unlisted entries are rejected; the edit graph lives in the schema-2 document. ORA import/export would be a separate adapter. |
| [OpenTimelineIO](https://opentimelineio.readthedocs.io/en/latest/tutorials/otio-filebundles.html) | `.otio` JSON timelines use external media references; `.otioz` (ZIP) and `.otiod` (directory) bundles hold `content.otio` plus a flat `media/` folder; references are rewritten to relative paths; media basenames must be unique; missing media follows a `media_policy`. | Self-contained bundles with relative references, and an explicit policy when media is absent. | Hearth fails export on a missing asset, names payloads by hash (no basename collisions) and keeps microsecond integer time. OTIO interchange would be a separate adapter subject to its own fidelity tests. |

Each compatibility adapter needs its own format, fidelity, license and device gate. None exists.

## 14. Fixtures

Host fixtures belong in `editor-core` tests for manifest and document rules, and in an Android or JVM adapter test for ZIP handling.

**Golden fixtures:**

- G1: photo project with applied and redo edits (the existing `SCHEMA1_PHOTO` fixture migrated to revision 0).
- G2: video project with a saved trim (`SCHEMA1_VIDEO`).
- G3: photo project with no edits.
- Each has an exact `manifest.json` and `document.json` byte golden, and each round-trips export→import→export to identical manifest and document bytes apart from the new project ID, `provenance` and `writer`.

**Hostile fixtures.** Each must be rejected with a specific reason and no library change:

- H1: path traversal, absolute path, backslash or colon name.
- H2: duplicate names after case folding.
- H3: symlink or device entry.
- H4: `mimetype` missing, not first, compressed or wrong.
- H5: an entry the manifest does not list.
- H6: a missing payload, or a manifest asset missing from the document or vice versa.
- H7: a same-size modified asset (SHA-256 mismatch).
- H8: the actual size differs from `bytes`, in either direction.
- H9: a decompression bomb, or too many entries.
- H10: manifest or document over size, too deeply nested or not UTF-8.
- H11: an unknown required capability. This must also offer the read-only preview path.
- H12: `minReaderVersion` too new, or document schema 3.
- H13: manifest project ID, revision or kind disagrees with the document.
- H14: an asset whose bytes do not decode as the declared kind, or whose probe disagrees with the metadata.
- H15: encryption, ZIP64 or multi-disk records.
- H16: cancellation at every phase, and storage exhaustion during staging.

## 15. First acceptance journey

The minimum measured proof before any Project Share or Open control is enabled:

1. Take a supported local photo project with at least two edits and one redo entry, and record its committed revision and the decoded PNG it exports.
2. Export a `.hearthproj`, pull it, and verify its manifest and hashes off-device.
3. Import it as a new project. Check that the library now has one more project and that the source project's bytes are unchanged.
4. Force-stop and reopen the imported project. Its decoded PNG must match step 1 pixel-for-pixel.
5. Apply another edit to the imported project, save, reopen and export. The output must decode as expected, and the source project must stay unchanged.
6. Repeat import with the H5, H7, H11 and H16 fixtures. Each must leave the library unchanged, with a specific message.

Record host checks, the Android build, tapped device steps and decoded outputs as separate evidence in [validation](validation.md). Update the matrix and truth ledger only for what was measured. Video bundles follow after the photo journey, using the same rules.

## 16. Open decisions

- The media-type identifier, the `.hearthproj` Android intent filter, and whether to register an identifier at all.
- Whether `previews/merged.png` is written by default, given that a 12 MP PNG can be large.
- Restore for journal damage, missing media, failed output and other recovery artifacts. The currently measured X04 action covers only a compatible preserved photo version from an older-APK conflict.
- Signatures and sender identity, reference bundles, ZIP64 above 4 GiB, fonts and text assets, and rights and provenance display for shared third-party media.
- The distribution and codec decision for bundles containing media rendered by GPL-enabled FFmpeg builds remains the owner's.

## 11 October source/host compatibility delta

Optional `photoUndoGroups` / `photoRedoGroups` metadata preserves compound photo Undo; optional `videoHistory` stores bounded timeline snapshots. Both are omitted for unchanged legacy bytes and explicitly mapped through schema-2 checkpoints. Capabilities `photo.undo-groups.v1` and `video.history.v1` are required once present. The current bounded photo reader understands photo grouping; history capability does not enable video bundles. Older APKs reject additive fields. Contracts, checks and remaining phone gate. No lossy downgrade/field stripping is authorized.

12 October: groups remain bounded to 16 edits so all existing base adjustments
and the color choice fit one Apply. Any Undo or Redo group above the legacy
eight-edit bound additionally requires `photo.undo-groups.v2`; readers without
it refuse the bundle. Smaller groups retain v1. This changes no pixel semantics
and grants no older-APK compatibility. Exact source/host scope.

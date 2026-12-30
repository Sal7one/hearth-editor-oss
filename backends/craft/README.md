# Hearth's Craft engine sources

Hearth uses FilmCraft and PhotoCraft for editing and keeps its own Compose UI
and Android adapters. For Android builds, follow [Build and test](../../docs/BUILD_AND_TEST.md).
The [GitHub debug route](../../docs/BUILD_AND_TEST.md#github-debug-build) works
with this repository’s verified 0.1.4 APK. It does not restore these source trees or
exercise changes in the UniFFI bridge.

| Source dependency | Role | Full checkout |
|---|---|---|
| [Sal7one/hearth-filmcraft](https://github.com/Sal7one/hearth-filmcraft) | Video editing, timeline, native project/history, rendering and export | [FilmCraft](../../third_party/craft/filmcraft/) |
| [Sal7one/hearth-photocraft](https://github.com/Sal7one/hearth-photocraft) | Photo editing, documents/layers/history, processing, composition and formats | [PhotoCraft](../../third_party/craft/photocraft/) |
| `MostafaXS1/artcraft-android` | Android port/build infrastructure and adapters across the 14-app suite | [Android suite](../../third_party/craft/artcraft-android/) |

[sources.lock.json](sources.lock.json) pins the selected revisions, key source,
build/lock/license hashes and all 14 suite targets. Git submodules retain the
**entire trees** without flattening thousands of upstream files into Hearth's
first-party modules. The suite builder fetches the other engines separately.

## Source provenance

Hearth uses the same stable engine versions as 0.1.4. The forks keep the Android integration from the 0.1.3 sources. PhotoCraft now omits eight upstream trademark images and outdated promotional material. That cleanup changed only documentation and its assets.

| Engine | Upstream | Android source | Tracked files |
| --- | --- | --- | ---: |
| FilmCraft | [v0.21.1](https://github.com/storytold/filmcraft/tree/b2853f13f27f3bafdaf96666f9c5f121bf98f7df) | [`036b331d`](https://github.com/Sal7one/hearth-filmcraft/commit/036b331dd0c43831a0eb3bd59912b883eaa4396c) | 967 |
| PhotoCraft | [v0.25.0](https://github.com/storytold/photocraft/tree/ce1b4ec6683c161b9686fd20ccd735539a729eaa) | [`bdffb0a6`](https://github.com/Sal7one/hearth-photocraft/commit/bdffb0a6d606d6d75d0fcf1362d9cad1ee69f3fd) | 7,658 |

FilmCraft writes version 19 project files. When Hearth duplicates a project it rewrites the media paths and drops the original fallback locations. PhotoCraft keeps the Android font catalog, bounded image imports, tablet input and eight perspective commands. The bridge has its own locked dependency graph. Always use the source build to exercise the new engines.

### Initial reconstruction for 0.1.3

The original 26 November 2026 merge objects could not be retrieved. The new repositories contain reconstructed snapshots with clean histories. The lock retains the old commits as `release012Revision` solely for the [withdrawn release audit](../../docs/BUILD_AND_TEST.md#historical-012-audit). Precompiled builds report `release014Revision`, including the [original 0.1.4 PhotoCraft pin](https://github.com/Sal7one/hearth-photocraft/commit/958f3b26c061b8512b6425cbbeb0fd0fee932d94). Source builds report the current submodule commits. All 30 previously recorded SHA-256 values match, including the two manifests, lockfiles, licenses, notices and attribution files. File counts match as well. These comparisons cannot establish the contents of every unlisted file.

| Engine | Historical merge | Reconstruction | Checked files | Tracked files |
| --- | --- | --- | --- | --- |
| FilmCraft | `d17a7bfd` | [8dd696a1](https://github.com/Sal7one/hearth-filmcraft/commit/8dd696a105514b9000f1d5815e8a9bb86c4a3790) | 16 of 16 | 967 |
| PhotoCraft | `3f7d1641` | [129f8c82](https://github.com/Sal7one/hearth-photocraft/commit/129f8c820dc4983df4e6df0bf23ee3f835e1344b) | 14 of 14 | 3,488 |

The merge history below describes the first stage. FilmCraft keeps its Android workspace and unloading hook. PhotoCraft retains pen handling and the perspective ruler. Its bounded PNG/JPEG reader uses the updated upstream I/O interfaces. The [follow-up font fix](https://github.com/Sal7one/hearth-photocraft/commit/a4c0f9e375d930288166037de3e33e5eaa87e3e6) restores Android system and app font discovery through the current catalog. The 0.1.3 source lock pins this follow-up. The standalone PhotoCraft Android app manifest refers to an obsolete `craft-ui` workspace dependency. Use Hearth’s bridge workspace to build the engine.

## Restore and verify the source tree

From the Hearth repository root, run the following commands.

```sh
python3 scripts/craft-backends.py fetch
python3 scripts/craft-backends.py verify
```

The [fetch script](../../scripts/craft-backends.py) uses shallow GitHub checkouts. It preserves existing worktrees and checks the source lock before accepting them.

`verify` checks the Git registrations, gitlinks, revisions, tracked files,
local changes and recorded hashes. It leaves the checkouts untouched.
If a populated tree fails verification, inspect its status and preserve local
changes. Avoid `git submodule update --remote`, which follows newer commits
outside the lock. Verification alone says nothing about runtime behavior.

## Android libraries

| Library | What builds it | Source requirements |
| --- | --- | --- |
| `libhearth_craft.so` | [UniFFI bridge](../craft-native/Cargo.toml) and its matching Kotlin bindings | All three source checkouts for the normal Gradle build. The GitHub debug helper takes this library from the pinned release and regenerates its bindings. |
| `libhearth_craft_extras.so` | [FilmCraft snapshot bridge](../craft-extras/src/lib.rs) for retiming, effect reordering and relocating paths in project copies | Local Rust and the ARM64 Android target on **both** routes. No engine checkout required for this crate. |

[Gradle](../../core-craft/build.gradle.kts) builds the two libraries separately.
`-Phearth.craftRelease=true` selects the optimized Rust profile on source
builds. The [native builder](../../scripts/build-craft-backends.py) accepts
`--target-dir` or `CARGO_TARGET_DIR` to move the main bridge's artifacts.
The [extras builder](../../scripts/build-craft-extras.py) uses
`build/craft-backends/extras`. Both honor `CARGO_BUILD_JOBS`.

Extend the Rust backend or its bridge when an operation is missing. Keep
editing logic out of Kotlin and preserve legacy projects. Consult the
adoption contract and
[validation record](../../docs/validation.md) for migration rules and
evidence from individual builds.

## Earlier merge history · 17 November 2026

The two Android ports were single squashed commits with no history shared with
upstream. Each port's tree was placed on the `storytold` commit it was cut from
(FilmCraft `0f87f00`, PhotoCraft `3ff283a`, found by matching file contents), and
the then-current `storytold/filmcraft` (`3f137a7`) and `storytold/photocraft`
(`5663755`) were merged on top, on branch `hearth/upstream-20261117`.

- Upstream's code wins. FilmCraft's own copy of Maintain Audio Pitch was dropped
  for upstream's. The ports keep their Android pieces, including FilmCraft's trimmed
  workspace, the PhotoCraft perspective ruler and Android pen input.
- The PhotoCraft bounded PNG/JPEG reader that used to be a patch file here is
  now a commit on that branch, so there is no patch step any more.
- Codecs moved upstream into `storytold/craft-libs` (git dependencies). The
  bridge (`backends/craft-native/Cargo.toml`) takes PhotoCraft's codecs from
  there and repeats PhotoCraft's `[patch]` pins for craft-pdf's Hayro trees,
  because a dependency's `[patch]` section does not reach the bridge workspace.

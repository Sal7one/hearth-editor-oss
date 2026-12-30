# Hearth's Craft engine sources

Hearth uses FilmCraft and PhotoCraft for editing and keeps its own Compose UI
and Android adapters. For Android builds, follow [Build and test](../../docs/BUILD_AND_TEST.md).
Both debug and release builds compile the locked engine sources and generate
matching Kotlin bindings.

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

The Android forks combine upstream stable engine sources with the Android ports recorded in the [source lock](sources.lock.json). The PhotoCraft fork omits upstream trademark images and outdated promotional material.

| Engine | Upstream | Android source | Tracked files |
| --- | --- | --- | ---: |
| FilmCraft | [v0.21.1](https://github.com/storytold/filmcraft/tree/b2853f13f27f3bafdaf96666f9c5f121bf98f7df) | [`036b331d`](https://github.com/Sal7one/hearth-filmcraft/commit/036b331dd0c43831a0eb3bd59912b883eaa4396c) | 967 |
| PhotoCraft | [v0.25.0](https://github.com/storytold/photocraft/tree/ce1b4ec6683c161b9686fd20ccd735539a729eaa) | [`bdffb0a6`](https://github.com/Sal7one/hearth-photocraft/commit/bdffb0a6d606d6d75d0fcf1362d9cad1ee69f3fd) | 7,658 |

FilmCraft writes version 19 project files. When Hearth duplicates a project it rewrites the media paths and drops the original fallback locations. PhotoCraft keeps the Android font catalog, bounded image imports, tablet input and eight perspective commands.

Hearth builds both engines through its own [bridge workspace](../craft-native/Cargo.toml) and [Cargo lock](../craft-native/Cargo.lock). PhotoCraft's codecs come from `storytold/craft-libs`. The bridge repeats the Hayro patches needed by `craft-pdf` because Cargo applies patches from the workspace root.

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
| `libhearth_craft.so` | [UniFFI bridge](../craft-native/Cargo.toml) and its matching Kotlin bindings | Gradle verifies all three locked checkouts before building the bridge. |
| `libhearth_craft_extras.so` | [FilmCraft snapshot bridge](../craft-extras/src/lib.rs) for retiming, effect reordering and relocating paths in project copies | The Rust toolchain and ARM64 Android target. This crate can also be tested separately. |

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

## Reproducible Android builds

The [Android workflow](../../.github/workflows/android.yml) runs the [full build](../../.github/workflows/build-android.yml) on two clean runners. Each runner verifies the source lock, compiles the native engines and D3, generates bindings and assembles an unsigned APK. The comparison job checks the digests of the complete packages. See [local verification](../../docs/BUILD_AND_TEST.md#reproducibility-check) to repeat the comparison.

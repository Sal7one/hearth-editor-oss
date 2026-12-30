# Android release evidence

Keep the APK, its matching source and the notices together. Free downloads also carry license obligations. The following checks cover the ARM64 build with the locked Craft engines and D3 enabled. Optional FFmpeg libraries and separately installed model weights need their own review before redistribution.

## What goes with a release

1. Record the full editor revision from the clean release checkout, the APK's embedded revision, the [engine lock](../backends/craft/sources.lock.json), the [D3 pin](../scripts/prepare-d3-runtime-source.py), toolchain versions, build flags, APK SHA-256 and public certificate fingerprint. Keep signing credentials private.
2. Offer the exact corresponding source, build scripts and instructions at no extra charge alongside the APK. Include the submodule trees or provide working links to the exact commits. GitHub's automatic source ZIP omits submodule contents. Include any necessary modifications and dependencies covered by [GPLv3 sections 1 and 6(d)](../LICENSE). Give recipients clear directions at the download location and maintain equivalent source access. A later source snapshot does not establish correspondence.
3. Supply the [license inventory](../THIRD_PARTY_NOTICES.md), including the copyright notices, applicable terms and disclaimers. The APK includes them in `assets/notices/hearth/`, `assets/notices/brag/`, `assets/fonts/` and the Compose font license resources. Keep the MPL source ZIP with the download. [Rust notices](../third_party/notices/rust/NOTICE.txt) identify exact package sources. Review separate supplier source references, including Eigen in the LiteRT-LM notice.
4. Keep the German word list and its adaptation credits under CC BY-SA 4.0. Retain the supplied source link and indicate any changes. Keep SCOWL, BSD, SIL OFL, PDF, color data and JPEG notices with their respective resources. See the [engine asset inventory](../third_party/notices/engine-assets/README.md). Runtime weights used for face detection are distinct from optional AI downloads.
5. Review the [native and design records](#native-source-and-design), the actual native dependency set, vendor terms and source availability. The Android artifact hashes identify the inputs. They cannot establish the complete internal composition of third-party binaries. A successful build alone does not settle those rights.

## Native source and design

The [source ledger](source-copies.tsv) records 77 native copies. The [per-file index](../third_party/notices/Hearth-SOURCES.tsv) maps 60 of them to public Apache-2.0 files. All 60 matched the recorded SHA-256 and Git blob IDs. Both upstream revisions carry the same [license](../third_party/notices/Apache-2.0.txt) and [NOTICE](../third_party/notices/Hearth-NOTICE.txt). Retain both with the source and binaries.

| Editor files | Count | Source evidence |
| --- | ---: | --- |
| `image-media/legacy/common/` | 48 | [Hearth 522af5b](https://github.com/Sal7one/Hearth/tree/522af5b137fc705fab34359b0fee66288dbc9ba8/common-jni/src/main/cpp/common) |
| `audio-ai/legacy/`, `audio-ai/compat/backend_abi.h` and `core-ai-models/src/main/cpp/common/lease_registry.h` | 12 | [Hearth 9c1d9a0](https://github.com/Sal7one/Hearth/tree/9c1d9a025f8cb2955f8dc99fc9c3b35c2dea5805/common-jni/src/main/cpp) |
| `image-media/legacy/ffmpeg/` and `image-media/legacy/media/` | 17 | Saleh Alanazi confirmed ownership of these adapters, tests and the report on 30 December 2026. They are included under [GPL-3.0-only](../LICENSE). |

The media adapters reference GoodBot's editing behavior and call FFmpeg APIs. These files are separate from the optional codec libraries. The [Kotlin ledger](kotlin-api-source-ledger.tsv) records 103 migration inputs. No tracked Kotlin file matched a ledger SHA-256 in the reviewed history. Check any future import against its own license.

The Hearth arch and flame in [HearthLogo](../core-ui/src/commonMain/kotlin/dev/hearth/core/ui/HearthLogo.kt) and the [launcher](../app/src/main/res/drawable/ic_launcher_foreground.xml) follow the supplied design. On 30 December 2026, Saleh Alanazi confirmed ownership of the supplied Hearth artwork, including the original icon geometry, in-app logo and launcher design. The original artwork is included under [GPL-3.0-only](../LICENSE). The [trademark policy](../TRADEMARKS.md) explains how to identify a fork and share official releases. Retain the [Feather and Lucide credits](../THIRD_PARTY_NOTICES.md#source-and-tooling) with the app.

Google's signatures on the LiteRT-LM 0.19.1 AAR and POM verified. After NDK stripping, the ARM64 library matched both 0.1.3 and 0.1.4 byte for byte. The [supplier notice and public build evidence](../third_party/notices/android/Eigen-SOURCES.txt) link the published sources. Google does not identify the exact internal Eigen commit in this prebuilt library.

## Checks before uploading

Use the [full source build](BUILD_AND_TEST.md) with the populated Cargo cache. Run the checks on the actual signed file as well. Set `APK` to its path and `OUT` to a private staging directory.

```sh
python3 scripts/craft-backends.py verify
python3 scripts/check-android-apk.py "$APK" "$(git rev-parse HEAD)"
python3 scripts/check-android-dependencies.py
python3 scripts/check-release-notices.py --apk "$APK"
python3 scripts/engine-asset-notices.py --apk "$APK"
python3 scripts/rust-licenses.py --check --mpl-archive "$OUT/hearth-mpl-source.zip"
apksigner verify --verbose --print-certs "$APK"
zipalign -c -P 16 4 "$APK"
```

The normal `:app:assembleRelease` task checks every required notice by APK path and SHA-256. When updating dependencies, inspect the new licenses and source requirements before regenerating the [notice inventory](../scripts/release-notices.sha256). Run the relevant asset and Rust scripts with `--write` only after reviewing the inputs. Update the [Android artifact list](../third_party/notices/android/JVM-ARTIFACTS.tsv) against the release dependency report. Then run `python3 scripts/check-release-notices.py --write`, inspect the diff and rebuild.

## Earlier releases

| Build | Source evidence | Distribution review |
| --- | --- | --- |
| 0.1.2 | The [local audit archive](BUILD_AND_TEST.md#historical-012-audit) identifies two unavailable historical engine commits. The main Craft library matches the earlier product demo byte for byte. The 30 sampled source hashes do not establish complete source identity. | Release withdrawn, Git tag retained. Preserve evidence and investigate any prior recipients. Exact original source or verified build inputs would be needed to resolve the gap. |
| 0.1.3 | The recorded public engine pins were used to build this version from reconstructed sources. | The original APK and checksum are unchanged. Download the [version-specific notices and sources](https://github.com/Sal7one/hearth-editor-oss/releases/download/v0.1.3-arm64/hearth-editor-v0.1.3-arm64-licenses-and-source.zip) alongside the APK. |
| 0.1.4 | The [tagged source](https://github.com/Sal7one/hearth-editor-oss/tree/v0.1.4-arm64) records the upgraded engines. The active pinned workflow verifies this APK as input. | The original APK and checksum are unchanged. Download the [version-specific notices and sources](https://github.com/Sal7one/hearth-editor-oss/releases/download/v0.1.4-arm64/hearth-editor-v0.1.4-arm64-licenses-and-source.zip) alongside the APK. |

The three signed APKs contain seven embedded engine fonts, two SCOWL payloads, face detection weights and PDF resources. The UI and editor font licenses already in the APKs cover different fonts. The 0.1.4 Craft library matched all 35 entries in the current [engine asset list](../third_party/notices/engine-assets/Assets.tsv). The 0.1.2 and 0.1.3 libraries each matched 27, with a different print profile and no byte match for the current Morphy list, two lookup tables or four font-index files. Use each build's own source and dependency inventory for follow-up.

The new packaging checks apply to new outputs. Existing signed downloads remain unchanged. Removing a download stops further distribution through that release. Any obligations to earlier recipients must still be addressed.

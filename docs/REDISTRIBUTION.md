# Android release evidence

Keep the APK, its matching source and the notices together. Free downloads also carry license obligations. The following checks cover the ARM64 build with the locked Craft engines and D3 enabled. Optional FFmpeg libraries and separately installed model weights need their own review before redistribution.

## What goes with a release

1. Record the full editor revision from the clean release checkout, the APK's embedded revision, the [engine lock](../backends/craft/sources.lock.json), the [D3 pin](../scripts/prepare-d3-runtime-source.py), toolchain versions, build flags, APK SHA-256 and public certificate fingerprint. Keep signing credentials private.
2. Offer the exact corresponding source, build scripts and instructions at no extra charge alongside the APK. Include the submodule trees or provide working links to the exact commits. GitHub's automatic source ZIP omits submodule contents. Include any necessary modifications and dependencies covered by [GPLv3 sections 1 and 6(d)](../LICENSE). Give recipients clear directions at the download location and maintain equivalent source access. A later source snapshot does not establish correspondence.
3. Supply the [license inventory](../THIRD_PARTY_NOTICES.md), including the copyright notices, applicable terms and disclaimers. The APK includes them in `assets/notices/hearth/`, `assets/notices/brag/`, `assets/fonts/` and the Compose font license resources. Keep the MPL source ZIP with the download. [Rust notices](../third_party/notices/rust/NOTICE.txt) identify exact package sources. Review separate supplier source references, including Eigen in the LiteRT-LM notice.
4. Keep the German word list and its adaptation credits under CC BY-SA 4.0. Retain the supplied source link and indicate any changes. Keep SCOWL, BSD, SIL OFL, PDF, color data and JPEG notices with their respective resources. See the [engine asset inventory](../third_party/notices/engine-assets/README.md). Runtime weights used for face detection are distinct from optional AI downloads.
5. Verify redistribution rights for legacy source inputs and supplied icon geometry. Review the actual native dependency set, vendor terms and source availability. The Android artifact hashes identify the inputs. They cannot establish the complete internal composition of third-party binaries. A successful build alone does not settle those rights.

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
| 0.1.3 | The recorded public engine pins were used to build this version from reconstructed sources. | The APK predates the expanded notices. Check its own dependency versions and supply matching notices and corresponding source before any wider distribution. |
| 0.1.4 | The [tagged source](https://github.com/Sal7one/hearth-editor-oss/tree/v0.1.4-arm64) records the upgraded engines. The active pinned workflow verifies this APK as input. | The APK also predates the expanded notices. The current PhotoCraft documentation cleanup is a later commit. Retain the original release pins for this audit. |

The three signed APKs contain seven embedded engine fonts, two SCOWL payloads, face detection weights and PDF resources. The UI and editor font licenses already in the APKs cover different fonts. The 0.1.4 Craft library matched all 35 entries in the current [engine asset list](../third_party/notices/engine-assets/Assets.tsv). The 0.1.2 and 0.1.3 libraries each matched 27, with a different print profile and no byte match for the current Morphy list, two lookup tables or four font-index files. Use each build's own source and dependency inventory for follow-up.

The new packaging checks apply to new outputs. Existing signed downloads remain unchanged. Removing a download stops further distribution through that release. Any obligations to earlier recipients must still be addressed.

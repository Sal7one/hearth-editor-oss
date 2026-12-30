# Release checks

## Hearth 0.1.4 · 30 December 2026

The [signed ARM64 build](https://github.com/Sal7one/hearth-editor-oss/releases/tag/v0.1.4-arm64) embeds source commit [0229650](https://github.com/Sal7one/hearth-editor-oss/commit/0229650a921fbbcc4b786262fbbf938b5af4a3a4). The screenshots and this report were added after building. The APK uses FilmCraft 0.21.1 and PhotoCraft 0.25.0 built from the Android forks plus the D3 runtime compiled from the pinned llama.cpp source. Check its digest against the release asset.

| Check | Result |
| --- | --- |
| Gradle | 2,600 JVM and Android host test executions passed, including shared cases run on both targets. Release assembly and vital lint passed. |
| Rust | 69 bridge and 19 snapshot tests passed. The FilmCraft engine and format suites passed 1,008 tests and skipped three benchmarks. The Android tablet adapter passed 13 tests. |
| Host | All 12 CTest checks passed with JNI and FFmpeg enabled. Ten video and eight local decision Python checks passed. |
| [Registry audit](architecture/CRAFT_CAPABILITIES.md) | All 1,889 IDs matched the host registry. The JVM replay matched both checked-in routing tables. |
| Package | Version code 5. Matching 0.1.3 release certificate, v2/v3 signatures, 22 ARM64 libraries, 16 KB ELF and ZIP alignment, notices and embedded revision verified. Three native libraries retain the local build directory in diagnostic strings. |
| Android 15 ARM64 emulator | Installed a signed candidate over 0.1.3. Opened existing photo and video projects. Played a clip and applied Brush Strokes. The 12-second 720p export decoded as 360 H.264 frames with AAC audio. |
| SVG round trip | Reopened all 20 shapes. Repeated saves created separate files. UTF-8, viewBox and shape content survived. A preview recolor changed only the requested color. Transparent PNG and reusable video overlay saves passed. |
| Final build | After label changes, installed the final signed APK, repeated SVG export with byte-identical output, and ran the offline black and white request through review, apply and a 1536 × 1024 JPEG export. |

The emulator used an AI-generated landscape, a clip made from that still and the [SVG fixture](../tests/fixtures/cabin.svg). This pass did not exercise physical devices, live providers or downloaded model inference. The catalog audit checks routing and cannot establish the rendered behavior of every command.

## Initial source snapshot checks

The initial private import was checked on macOS with JDK 21. [Build and test](BUILD_AND_TEST.md) lists the test suites and prerequisites.

| Check | Result |
| --- | --- |
| Android and JVM unit tests | 1,681 passed with no failures or skips. Includes four server credential and URL policy tests. |
| ARM64 Android debug build | Passed using the SHA-256-verified private GitHub APK for Craft and D3, generated bindings and the source-built snapshot bridge. |
| CMake host checks | Eight passed with media and JNI disabled, including the compatibility source ledger. |
| Rust snapshot bridge | 17 tests passed with the locked dependency set. |
| Python | Ten video checks and eight local model helper tests passed. The synthetic MP4 decoded successfully. |
| Repository checks | The three Git submodule entries match the lock. Both Gradle 8.13 wrapper JARs match the published checksum. |

The original Android ports did not include the historical engine merges. The later [source reconstructions](../backends/craft/README.md#source-provenance) are checked separately. The full Craft native suite, physical phone behavior, model inference, authenticated cloud editing and a new signed release were outside this validation run. The original device reports are excluded. Historical notes in design and control documents describe earlier work.

## Dependency scope

Trivy reported no known vulnerabilities in either Cargo lockfile or the 127 external modules resolved for Android’s release runtime classpath. The Gradle check used an exported dependency list. The Python scan covered the direct host requirements. These checks do not cover every transitive dependency or inspect prebuilt native code. Gitleaks checks for recognizable credentials. These scans cannot prove their absence.

The optional [host model tools](../tools/local-decision/) use Pillow 13.0.0. The scan still flags [CVE-2026-137940](https://github.com/advisories/GHSA-rr9w-vmjp-9cg9) in ImageMath. The host scripts do not directly call ImageMath and these Python requirements are outside the Android APK. Use trusted inputs and check for a patched release before distributing those tools.

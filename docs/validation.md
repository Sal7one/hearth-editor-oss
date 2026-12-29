# Source snapshot checks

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

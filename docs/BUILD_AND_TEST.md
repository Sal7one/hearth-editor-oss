# Build and test Hearth Editor

Start with a regular Git clone on macOS or Linux. No private engine mirror, release keystore or AI credentials are required. The default source path fetches the [public engine snapshots](../backends/craft/README.md#source-provenance) from GitHub. The faster APK-based route is optional.

```sh
git clone https://github.com/Sal7one/hearth-editor-oss.git
cd hearth-editor-oss
```

## Host checks

Use Python 3.9+, stable Rust with Edition 2024 support and a C/C++ toolchain. Install FFmpeg and ffprobe for both Python video checks. The fixture check decodes a synthetic test clip. Repeat it with an exported copy of the same clip to check the app's output.

```sh
cargo test --locked --manifest-path backends/craft-extras/Cargo.toml
python3 -m unittest discover -s scripts -p 'test_video*.py'
python3 scripts/video_smoke.py --verify app/src/main/assets/engine-bench/clip.mp4
```

For portable C++ tests, use CMake 3.22+ and a C++17 compiler. These flags skip JNI and FFmpeg-dependent tests.

```sh
cmake -S . -B build/host -DCMAKE_BUILD_TYPE=Debug \
  -DHEARTH_BUILD_JNI=OFF -DHEARTH_BUILD_MEDIA=OFF
cmake --build build/host --parallel 4
ctest --test-dir build/host --output-on-failure
```

## Android setup

Install JDK 17 for the Kotlin toolchain, Android SDK command-line tools and Rust via rustup. CI runs Gradle on JDK 21 with JDK 17 also installed. Install a host C/C++ compiler, Git, Python 3.9+ and CMake. Set `JAVA_HOME` and `ANDROID_HOME` and put `sdkmanager` on your path. Initial setup downloads dependencies. If your global Gradle properties select another JDK, pass `-Dorg.gradle.java.home="$JAVA_HOME"` to `./gradlew`.

```sh
sdkmanager "platform-tools" "platforms;android-36" "build-tools;35.0.0" \
  "ndk;27.0.12077973" "cmake;3.22.1"
rustup target add aarch64-linux-android
```

These Gradle tests run on the host without Craft sources, an APK, model weights or provider credentials.

```sh
./gradlew :core-model:jvmTest :core-automation:jvmTest :core-ui:jvmTest \
  :feature-home:jvmTest :feature-workflows:jvmTest :feature-workshop:jvmTest \
  :feature-craft:jvmTest :core-ai-models:testDebugUnitTest
```

Both debug build paths below compile the [Rust snapshot bridge](../backends/craft-extras/) locally and produce `app/build/outputs/apk/debug/app-debug.apk` for **ARM64 devices running Android 10 or newer**.

## Source build

This path compiles the Rust engines and generates matching Kotlin bindings. Hearth builds its own workspace in `backends/craft-native`. Run all commands below at the Hearth repository root. The standalone Android apps in the submodules are separate projects.

```sh
rustup toolchain install 1.99.0 --profile minimal --target aarch64-linux-android
export RUSTUP_TOOLCHAIN=1.99.0
cargo install cargo-ndk --version 4.1.2 --locked
python3 scripts/craft-backends.py fetch &&
  python3 scripts/craft-backends.py verify &&
  ./gradlew :app:testDebugUnitTest :app:assembleDebug
```

The [source lock](../backends/craft/sources.lock.json) includes the original port revisions, upstream commits, current Android fork revisions and historical release identifiers. Fetch initializes missing submodules. It preserves existing worktrees. If you checked out the old pins, keep any local changes and try a fresh clone. Verification rejects incorrect origins, revisions, tracked file counts, dirty trees and mismatched hashes.

### Full unsigned source release with D3

Use the same environment as above. The first command needs a new directory. Skip it when reusing an already verified llama.cpp checkout. The optional D3 build compiles seven CPU variants plus Vulkan and OpenCL for ARM64. It can take considerably longer than the default debug build.

```sh
mkdir -p research/oss
python3 scripts/prepare-d3-runtime-source.py fetch research/oss/llama-cpp-d3
python3 scripts/prepare-d3-runtime-source.py verify research/oss/llama-cpp-d3 &&
  ./gradlew --no-build-cache --max-workers=2 -Phearth.craftRelease=true \
    -Phearth.d3Prototype=true -Phearth.d3Experimental=true \
    -Phearth.d3LlamaSource="$PWD/research/oss/llama-cpp-d3" \
    :app:assembleRelease :app:lintVitalRelease
```

## GitHub debug build

Both workflows use the Rust version covered by the packaged standard library notices. For parity with CI, run `rustup toolchain install 1.99.0 --profile minimal --target aarch64-linux-android` and `export RUSTUP_TOOLCHAIN=1.99.0`.

The [debug helper](../scripts/github-craft-debug.py) and release preparation script use this repository’s [0.1.4 release](https://github.com/Sal7one/hearth-editor-oss/releases/tag/v0.1.4-arm64). Use an authenticated GitHub CLI for private access. Public downloads can use curl. To reuse a downloaded copy, set `HEARTH_PINNED_APK` to the full path of `hearth-editor-v0.1.4-arm64-release.apk`. The helper checks the APK against the following SHA-256, verifies that the embedded Git revision matches the release tag at `0229650a921fbbcc4b786262fbbf938b5af4a3a4`, and checks the ARM64 libraries before extraction.

```text
22a10c0970bd6a2e4e6c212f085f1b2c7b6c504d2ce8d3a88c5f9fef67216f3e
```

Omit `--with-d3` for a smaller debug build.

```sh
python3 scripts/github-craft-debug.py --with-d3
```

The helper verifies the pinned APK's SHA-256, extracts prebuilt ARM64 libraries, generates Kotlin bindings and runs the Craft UI and app unit tests before building. This path cannot validate engine source changes. Use [AI model settings](LOCAL_MODELS.md) to install model weights separately.

## Release checks

After source verification, run `./gradlew :app:assembleRelease :app:lintVitalRelease -Phearth.craftRelease=true`. Keep debug init scripts out of release builds. The APK stays unsigned unless the [app signing configuration](../app/build.gradle.kts) has a release key. Keep signing material and credentials outside version control.

### ARM64 release with pinned engines

This release build path uses the same verified engine package as the D3 debug build. The [preparation script](../scripts/prepare-pinned-release.py) checks the APK, extracts the ARM64 libraries, checks the D3 entry points and generates the UniFFI bindings. Run both commands together from a clean checkout with access to the 0.1.4 release.

```sh
python3 scripts/prepare-pinned-release.py &&
  ./gradlew -I scripts/pinned-release.gradle -x :core-craft:buildCraftNative \
    -Phearth.craftRelease=true :app:assembleRelease :app:lintVitalRelease
```

The [release override](../scripts/pinned-release.gradle) uses the verified Craft and D3 libraries for this build. The snapshot bridge is compiled locally. Changes to the main Craft Rust sources require a [source build](#source-build). Do not combine the override with a local D3 build.

The `:app:assembleRelease` task checks packaged licenses against the [reviewed inventory](../scripts/release-notices.sha256). Follow the [redistribution checklist](REDISTRIBUTION.md) before sharing binaries. Release packages use `com.sal7one.heartheditor.release` and include notices under `assets/notices/hearth`. Android requires the matching signing certificate and an increasing version code for updates. Verify the signature with `apksigner verify --verbose --print-certs` and alignment with `zipalign -c -P 16 4` before uploading the APK and SHA-256 checksum. Keep the keystore and credentials outside Git.

### Historical 0.1.2 audit

The 0.1.2 GitHub release and its assets were withdrawn. The Git tag `v0.1.2-arm64` remains at `2939f47acbd4ae55f4e11af89b342fb53f6108c2`. The APK records the earlier source revision `5d5c7d536e33c9ae6a5a2dcf2eedbc50cd67c6f5`. Preserve that distinction when investigating this build.

The maintainer keeps the exact signed APK, its checksum, release notes, GitHub metadata and the earlier product-demo comparison APK in `~/.local/share/hearth-editor/release-audit/v0.1.2-arm64/`, outside the checkout. Only the original 0.1.2 bytes can be used for that audit. Stop if the file is unavailable or this check fails.

```sh
(
  cd "$HOME/.local/share/hearth-editor/release-audit/v0.1.2-arm64" || exit 1
  echo '26a36a2d3c30f1abd71ac8805edf26e0ae5fc2124b13edbcca35131911076356  hearth-editor-v0.1.2-arm64-release.apk' | shasum -a 256 -c -
)
```

The current helper rejects that file. The two historical merge IDs in `release012Revision` identify missing Git objects. The [reconstructions](../backends/craft/README.md#initial-reconstruction-for-013) match the recorded samples but cannot establish exact historical source.

### Reproducibility check

Use two clean clones of the same Git commit at different paths. Build unsigned releases on each with the same JDK, SDK, NDK, CMake, Rust compiler, Python and host platform. Leave signing properties unset. Use Rust 1.99.0 with its ARM64 Android target, JDK 21 with the Java 17 toolchain installed, NDK 27.0.12077973 and CMake 3.22.1. Compare the two `app/build/outputs/apk/release/app-release-unsigned.apk` files with `cmp` and record their SHA-256 digests. Keep the embedded Git revision intact.

The comparison covers two unsigned builds of the checked-out commit with the same precompiled engines on one host platform. The signed 0.1.4 APK supplies the engine binaries. Its SHA-256 is the input checksum. Compare the two newly built unsigned APKs with each other. The separate source build checks compilation of the locked sources.

## What CI proves

[Android reproducibility](../.github/workflows/android.yml) runs on pushes to main, pull requests and manual runs. Two clean Ubuntu runners check out the same revision under different directory names. They independently fetch and verify the 0.1.4 package, regenerate bindings, compile the app and snapshot bridge, and run release lint. They check the packaged Git revision, ARM64 libraries and ZIP alignment, then compare the SHA-256 of the entire unsigned APK. A missing digest fails the comparison. No signing key is needed. The workflow does not publish a build.

[Android from engine sources](../.github/workflows/android-source.yml) runs when engine pins or the native bridge change. You can also run it in GitHub Actions with **Run workflow**. It fetches and verifies the locked checkouts, builds Craft and D3 from source and runs the same packaging checks without the APK override. Missing engine commits fail this check. Success of the first workflow alone does not establish that the engine sources are available.

For local verification of the packaged revision and architecture after a D3-enabled release build, run the following commands with the Android build tools on your path.

```sh
apk=app/build/outputs/apk/release/app-release-unsigned.apk
python3 scripts/check-android-apk.py "$apk" "$(git rev-parse HEAD)"
zipalign -c -P 16 4 "$apk"
```

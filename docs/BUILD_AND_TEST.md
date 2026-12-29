# Build and test Hearth Editor

Start with a regular Git clone without recursive submodule initialization. Run commands from the repository root on macOS or Linux. The host tests work without private engine access. Building the Android app currently requires either the pinned Craft sources or the verified 0.1.2 APK from this repository.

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

Install JDK 17 or 21, Android SDK command-line tools and Rust via rustup. Set `JAVA_HOME` and `ANDROID_HOME` and put `sdkmanager` on your path. Initial setup downloads dependencies. If your global Gradle properties select another JDK, pass `-Dorg.gradle.java.home="$JAVA_HOME"` to `./gradlew`.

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

Choose this path to work on the engines or their UniFFI bindings. The [source lock](../backends/craft/sources.lock.json) pins FilmCraft and PhotoCraft merges missing from their registered GitHub origins. If you have mirror access, set `HEARTH_CRAFT_MIRROR` to the authorized base URL without credentials. Configure authentication through Git separately. Skip `fetch` if all three pinned trees are present.

```sh
rustup toolchain install 1.99.0
rustup target add --toolchain 1.99.0 aarch64-linux-android
cargo +1.99.0 install cargo-ndk --version 4.1.2 --locked
python3 scripts/craft-backends.py fetch &&
  python3 scripts/craft-backends.py verify &&
  ./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Keep the pins intact if verification fails. For the optional D3 runtime, obtain the pinned llama.cpp checkout in a fresh directory and verify it before building. Skip the first two commands on subsequent builds.

```sh
mkdir -p research/oss
python3 scripts/prepare-d3-runtime-source.py fetch research/oss/llama-cpp-d3
python3 scripts/prepare-d3-runtime-source.py verify research/oss/llama-cpp-d3 &&
  ./gradlew :app:assembleDebug -Phearth.d3Prototype=true \
    -Phearth.d3Experimental=true -Phearth.d3LlamaSource="$PWD/research/oss/llama-cpp-d3"
```

## GitHub debug build

The [debug helper](../scripts/github-craft-debug.py) and release preparation script use this repository’s [0.1.2 release](https://github.com/Sal7one/hearth-editor-oss/releases/tag/v0.1.2-arm64). Use an authenticated GitHub CLI for private access. Public downloads can use curl. To reuse a downloaded copy, set `HEARTH_PINNED_APK` to the full path of `hearth-editor-v0.1.2-arm64-release.apk`. All paths verify the same SHA-256 before extraction. Omit `--with-d3` for a smaller debug build.

```sh
python3 scripts/github-craft-debug.py --with-d3
```

The helper verifies the pinned APK's SHA-256, extracts prebuilt ARM64 libraries, generates Kotlin bindings and runs the Craft UI and app unit tests before building. This path cannot validate engine source changes. Use [AI model settings](LOCAL_MODELS.md) to install model weights separately.

## Release checks

After source verification, run `./gradlew :app:assembleRelease :app:lintVitalRelease -Phearth.craftRelease=true`. Keep debug init scripts out of release builds. The APK stays unsigned unless the [app signing configuration](../app/build.gradle.kts) has a release key. Keep signing material and credentials outside version control.

### ARM64 release with pinned engines

This release build path uses the same verified engine package as the D3 debug build. The [preparation script](../scripts/prepare-pinned-release.py) checks the APK, extracts the ARM64 libraries, checks the D3 entry points and generates the UniFFI bindings. Run both commands together from a clean checkout with access to the 0.1.2 release.

```sh
python3 scripts/prepare-pinned-release.py &&
  ./gradlew -I scripts/pinned-release.gradle -x :core-craft:buildCraftNative \
    -Phearth.craftRelease=true :app:assembleRelease :app:lintVitalRelease
```

The [release override](../scripts/pinned-release.gradle) uses the verified Craft and D3 libraries for this build. The snapshot bridge is compiled locally. Changes to the main Craft Rust sources require a [source build](#source-build). Do not combine the override with a local D3 build.

Release packages use `com.sal7one.heartheditor.release` and include notices under `assets/notices/hearth`. Android requires the matching signing certificate and an increasing version code for updates. Verify the signature with `apksigner verify --verbose --print-certs` and alignment with `zipalign -c -P 16 4` before uploading the APK and SHA-256 checksum. Keep the keystore and credentials outside Git.

### Reproducibility check

Use two clean clones of the same Git commit at different paths. Build unsigned releases on each with the same JDK, SDK, NDK, CMake, Rust compiler, Python and host platform. Leave signing properties unset. Use Rust 1.90.0 with its ARM64 Android target, JDK 21 with the Java 17 toolchain installed, NDK 27.0.12077973 and CMake 3.22.1. Compare the two `app/build/outputs/apk/release/app-release-unsigned.apk` files with `cmp` and record their SHA-256 digests. Keep the embedded Git revision intact.

This checks the assembly of a new unsigned app using precompiled engines. The 0.1.2 APK predates these path fixes. Rebuilding the engines themselves still requires the pinned engine sources.

## What CI proves

[Android reproducibility](../.github/workflows/android.yml) runs on pushes to main, pull requests and manual runs. Two clean Ubuntu runners check out the same revision under different directory names. They independently fetch and verify the 0.1.2 package, regenerate bindings, compile the app and snapshot bridge, and run release lint. They check the packaged Git revision, ARM64 libraries and ZIP alignment, then compare the SHA-256 of the entire unsigned APK. A missing digest fails the comparison. No signing key is needed. The workflow does not publish a build.

[Android from engine sources](../.github/workflows/android-source.yml) runs when engine pins or the native bridge change. You can also run it in GitHub Actions with **Run workflow**. It fetches and verifies the locked checkouts, builds Craft and D3 from source and runs the same packaging checks without the APK override. Missing engine commits fail this check. Success of the first workflow alone does not establish that the engine sources are available.

For local verification of the packaged revision and architecture after either release build, run the following commands with the Android build tools on your path.

```sh
apk=app/build/outputs/apk/release/app-release-unsigned.apk
python3 scripts/check-android-apk.py "$apk" "$(git rev-parse HEAD)"
zipalign -c -P 16 4 "$apk"
```

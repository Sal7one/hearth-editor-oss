# Build and test Hearth Editor

Clone the repository on macOS or Linux. Both Android variants compile the [public engine sources](../backends/craft/README.md#source-provenance) pinned in the checkout. A debug build or unsigned release requires no signing credentials, private mirror or AI account.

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
rustup toolchain install 1.99.0 --profile minimal --target aarch64-linux-android
export RUSTUP_TOOLCHAIN=1.99.0
cargo install cargo-ndk --version 4.1.2 --locked
```

These Gradle tests run on the host without Craft sources, an APK, model weights or provider credentials.

```sh
./gradlew :core-model:jvmTest :core-automation:jvmTest :core-ui:jvmTest \
  :feature-home:jvmTest :feature-workflows:jvmTest :feature-workshop:jvmTest \
  :feature-craft:jvmTest :core-ai-models:testDebugUnitTest
```

## Source build

Run these commands at the repository root in the same shell as the setup commands. The [source lock](../backends/craft/sources.lock.json) records the Android forks, upstream revisions and file checksums. Fetch initializes missing submodules and preserves existing worktrees. Verification checks origins, gitlinks, revisions, file counts, local changes and recorded hashes. If a checkout fails verification, preserve any local changes and use a fresh clone.

```sh
python3 scripts/craft-backends.py fetch &&
  python3 scripts/craft-backends.py verify &&
  python3 scripts/audit-craft-coverage.py
```

Gradle builds the [Rust engine bridge](../backends/craft-native/), its Kotlin bindings and the [snapshot bridge](../backends/craft-extras/). Hearth targets **ARM64 devices running Android 10 or later**.

### Debug build

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The install step uses a connected device with USB debugging enabled. The default debug build omits the optional D3 runtime. To include it, fetch and verify the llama.cpp source below and pass the same three D3 properties to `:app:assembleDebug`.

### Full unsigned source release with D3

Keep release signing properties unset for an unsigned build. The fetch command needs a nonexistent destination. Skip it when reusing an already verified llama.cpp checkout. The optional D3 build compiles seven CPU variants plus Vulkan and OpenCL for ARM64. It can take considerably longer than the default debug build.

```sh
mkdir -p research/oss
python3 scripts/prepare-d3-runtime-source.py fetch research/oss/llama-cpp-d3
python3 scripts/prepare-d3-runtime-source.py verify research/oss/llama-cpp-d3 &&
  ./gradlew --no-build-cache --max-workers=2 -Phearth.craftRelease=true \
    -Phearth.d3Prototype=true -Phearth.d3Experimental=true \
    -Phearth.d3LlamaSource="$PWD/research/oss/llama-cpp-d3" \
    :app:assembleRelease :app:lintVitalRelease
```

## Release checks

The unsigned output is `app/build/outputs/apk/release/app-release-unsigned.apk`. Run these checks after the full D3 build. The checks cover the packaged Git revision, native ABI, ZIP alignment, dependency records, [license inventory](../scripts/release-notices.sha256) and embedded engine assets.

```sh
apk=app/build/outputs/apk/release/app-release-unsigned.apk
python3 scripts/check-android-apk.py "$apk" "$(git rev-parse HEAD)"
"$ANDROID_HOME/build-tools/35.0.0/zipalign" -c -P 16 4 "$apk"
python3 scripts/check-android-dependencies.py
python3 scripts/check-release-notices.py --apk "$apk"
python3 scripts/engine-asset-notices.py --apk "$apk"
python3 scripts/rust-licenses.py --check
```

For a signed release, configure `hearth.releaseKeystore`, `hearth.releaseStorePassword`, `hearth.releaseKeyAlias` and `hearth.releaseKeyPassword` as described in the [app signing configuration](../app/build.gradle.kts). Keep the key and credentials outside Git. Run the full release build again and verify the resulting signed file with `apksigner verify --verbose --print-certs`. Android updates require a matching signing certificate and an increasing version code.

The release application ID is `com.sal7one.heartheditor.release`. Release builds include notices under `assets/notices/hearth/`. Follow the [redistribution checklist](REDISTRIBUTION.md) before sharing a build.

### Reproducibility check

Use two isolated, clean environments with matching platforms and toolchains. In each, clone the same commit at the **same absolute path**, such as `/work/source`. The Rust bridge (`libhearth_craft.so`) produced different bytes when the checkout path changed. This check leaves reproducibility across different paths unverified.

In each checkout, run the [Android setup](#android-setup), [engine checks](#source-build) and [full unsigned build](#full-unsigned-source-release-with-d3). Keep release signing and optional local codec settings unset. Copy the two unsigned APKs into one comparison directory as `first.apk` and `second.apk`, then run these commands there.

```sh
cmp first.apk second.apk
shasum -a 256 first.apk second.apk
```

Matching digests establish identical unsigned output for the tested commit and environment. Signing changes the package bytes. Run device tests separately to confirm editing and export behavior.

## What CI proves

[Android reproducibility](../.github/workflows/android.yml) runs on pushes to `main`, pull requests and manual runs. It invokes the [full Android build](../.github/workflows/build-android.yml) on two independent Ubuntu runners. Each runner checks out the commit under `source` in its own fresh workspace. Each job verifies the locked engine sources, compiles Craft and D3, generates Kotlin bindings, assembles and lints the unsigned release without the Gradle build cache, then checks the packaged revision, ARM64 libraries, alignment and notices.

The comparison job requires equal, valid SHA-256 digests of the entire unsigned APKs. Both builds start from source. CI does not sign or publish a release. To diagnose a build failure, run [Android from engine sources](../.github/workflows/android-source.yml) manually for a single build without the comparison.

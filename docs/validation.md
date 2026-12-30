# Release checks

## Verifying a candidate

For the commit being released, review [source checks](../.github/workflows/source-checks.yml) and the [two independent Android builds](../.github/workflows/android.yml). Both build the Craft engines and D3 from source. The comparison covers the full unsigned APK before signing. Follow the [build instructions](BUILD_AND_TEST.md) to run the host suites and the [release checklist](REDISTRIBUTION.md) to inspect the signed file.

Record the exact commit, engine pins, certificate fingerprint, APK SHA-256, checks performed and their results with each candidate. A registry audit checks command routing. Verify rendering and exports separately on Android.

- Test a fresh install and an upgrade with saved photo and video projects.
- Check playback and export a photo and a video with audio. Decode both files and check output dimensions, frame count, duration and audio.
- Reopen a saved [SVG fixture](../tests/fixtures/cabin.svg), verify the viewBox and shapes, and test transparent PNG and video overlay export.
- Record emulator and physical device results separately. Exercise installed decision models and authenticated providers only with approved test data.

## Dependency scope

Trivy reported no known vulnerabilities in either Cargo lockfile or the 127 external modules resolved for Android’s release runtime classpath. The Gradle check used an exported dependency list. The Python scan covered the direct host requirements. These checks do not cover every transitive dependency or inspect prebuilt native code. Gitleaks checks for recognizable credentials. These scans cannot prove their absence.

The optional [host model tools](../tools/local-decision/) use Pillow 13.0.0. The scan still flags [CVE-2026-137940](https://github.com/advisories/GHSA-rr9w-vmjp-9cg9) in ImageMath. The host scripts do not directly call ImageMath and these Python requirements are outside the Android APK. Use trusted inputs and check for a patched release before distributing those tools.

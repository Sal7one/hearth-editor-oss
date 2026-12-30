# Publication checklist

This is a **private preparation repository**. GitHub hosts the signed APKs for repository members. Review source and release artifacts separately before changing visibility.

## What is ready

- Hearth-owned code has a [GPL-3.0-only license](../LICENSE). Fonts, copied source, engine notices and third-party assets are tracked in the [notice inventory](../THIRD_PARTY_NOTICES.md).
- The repository starts from a new source snapshot. Previous commits, device screenshots, release archives, logs, original design bundles, unused reference copies and signing material are excluded. [Test charts](../tests/fixtures/) replace personal device captures.
- [Host tests](BUILD_AND_TEST.md#host-checks), [contribution instructions](../CONTRIBUTING.md), [privacy information](../PRIVACY.md) and [source checks](../.github/workflows/source-checks.yml) are included.

## Before making the source public

1. Review the [engine sources](../backends/craft/README.md#source-provenance) and verify that both [independent source builds](../.github/workflows/android.yml) succeed with the same unsigned APK digest for the proposed commit.
2. Keep the [native and design ownership record](REDISTRIBUTION.md#native-source-and-design) current. The [Apache source index](../third_party/notices/Hearth-SOURCES.tsv) covers 60 files. The owner confirmed the remaining 17 media files and original Hearth artwork. Verify the source offer for vendor libraries, including [Eigen](../third_party/notices/android/Eigen-SOURCES.txt).
3. Confirm a working [private reporting channel](../SECURITY.md), review the exact proposed history, verify all retained media and repeat scans. Recheck the [host dependency advisory](validation.md#dependency-scope).
4. Review enabled GitHub Actions, repository metadata, issues, tags and any attached artifacts immediately before changing visibility. Verify that any APK has its matching source and notices available at the download location.

## Before distributing a binary

Follow the [redistribution checklist](REDISTRIBUTION.md). Record the exact source, configuration, dependency inventory, signing certificate fingerprint and APK digest. Review codec build flags, binary licenses, downloadable models and corresponding sources. Verify ARM64 ABI, Android signing, ZIP and ELF alignment, foreground services and startup. On a physical phone, check project recovery, linked audio, long playback, photo and video export, offline inference and authenticated provider calls using approved test inputs.

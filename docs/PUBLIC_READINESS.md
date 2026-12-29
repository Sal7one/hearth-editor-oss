# Publication checklist

This is a **private preparation repository**. The source snapshot and any future downloadable app require separate reviews.

## What is ready

- Hearth-owned code has a [GPL-3.0-only license](../LICENSE). Fonts, copied source, engine notices and third-party assets are tracked in the [notice inventory](../THIRD_PARTY_NOTICES.md).
- The repository starts from a new source snapshot. Previous commits, device screenshots, release archives, logs, original design bundles, unused reference copies and signing material are excluded. [Test charts](../tests/fixtures/) replace personal device captures.
- [Host tests](BUILD_AND_TEST.md#host-checks), [contribution instructions](../CONTRIBUTING.md), [privacy information](../PRIVACY.md) and [source checks](../.github/workflows/source-checks.yml) are included.

## Before making the source public

1. Supply authorized, reachable sources for both pinned engine merges. The declared FilmCraft and PhotoCraft GitHub origins lack those commits. Update pins and bindings together if the underlying revisions change. Prove the Android build from an empty checkout without a private mirror or APK.
2. Complete the [remaining attribution and ownership checks](../THIRD_PARTY_NOTICES.md#review-before-distribution). Match both asset attribution files to the exact engine revisions and review legacy code and supplied icon geometry.
3. Confirm a working [private reporting channel](../SECURITY.md), review the exact proposed history, verify all retained media and repeat scans. Recheck the [host dependency advisory](validation.md#dependency-scope).
4. Review enabled GitHub Actions, repository metadata, issues, tags and any attached artifacts immediately before changing visibility.

## Before distributing a binary

Record the exact source, configuration, dependency inventory, signing certificate fingerprint and APK digest. Review codec build flags, binary licenses, downloadable models and corresponding sources. Verify ARM64 ABI, Android signing, ZIP and ELF alignment, foreground services and startup. On a physical phone, check project recovery, linked audio, long playback, photo and video export, offline inference and authenticated provider calls using approved test inputs.

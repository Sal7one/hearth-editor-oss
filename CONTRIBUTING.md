# Contributing to Hearth Editor

Start with [Build and test](docs/BUILD_AND_TEST.md). Clone without recursive submodules. Use `python3 scripts/craft-backends.py fetch` for the source build. The standalone host suites need no engine checkout. Use the [generated fixtures](tests/fixtures/) and [engine benchmark](app/src/main/assets/engine-bench/) when reporting behavior.

## Making a change

1. Start a branch from `main`. Describe the observable issue and add a small regression test where practical.
2. Keep editing operations in the engine and bridge modules. The Android UI handles gestures, project state and I/O. Route assistant mutations through the same validation, preview and approval path as touch edits.
3. Run the affected suites. For an editor change report the build type, device or emulator, steps, expected output and what you measured. For exports, decode the file and check duration, frames and audio.
4. Stage only the intended files. Review the diff and run the checks below using Gitleaks 8.30.1 or newer.
5. In the pull request, list tests run, untested paths, any new network requests and the source and terms of new dependencies or assets.

```sh
git diff --cached --check
python3 scripts/check-source.py
python3 scripts/verify-source-copies.py
gitleaks git --staged --redact --ignore-gitleaks-allow --max-archive-depth=2 .
```

See [Security](SECURITY.md) for sensitive reports and [Privacy](PRIVACY.md) for data flows. Contributions to Hearth-owned code use [GPL-3.0-only](LICENSE). Keep upstream notices and update [third-party notices](THIRD_PARTY_NOTICES.md) when introducing external material.

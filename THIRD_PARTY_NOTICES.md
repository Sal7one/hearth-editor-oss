# Third-party notices

Hearth's own code uses [GPL-3.0-only](LICENSE). See the [trademark policy](TRADEMARKS.md) for the Hearth Editor name and app icon. The components and assets below retain their own terms. This inventory covers the source tree. The dependency list for a particular Android build depends on the features and libraries packaged with it.

Saleh Alanazi confirmed ownership of the 17 media and FFmpeg adapter files and the original Hearth artwork. See the [ownership record](docs/REDISTRIBUTION.md#native-source-and-design). The FFmpeg libraries, Feather and Lucide designs and other third-party material remain subject to their respective licenses.

## Source and tooling

| Material | Origin and notices |
| --- | --- |
| FilmCraft | The [video bridge](backends/craft-native/src/video.rs) includes an adaptation of FilmCraft Android's `edits.rs`. ArtCraft Team and FilmCraft contributors. [MIT](third_party/notices/filmcraft-LICENSE-MIT.txt) or [Apache-2.0](third_party/notices/craft-LICENSE-APACHE.txt) · [NOTICE](third_party/notices/filmcraft-NOTICE.txt) |
| PhotoCraft | ArtCraft Team and PhotoCraft contributors. [MIT](third_party/notices/photocraft-LICENSE-MIT.txt) or [Apache-2.0](third_party/notices/craft-LICENSE-APACHE.txt) · [NOTICE](third_party/notices/photocraft-NOTICE.txt) |
| ArtCraft Android suite | ArtCraft Team. [MIT](third_party/notices/artcraft-android-suite-LICENSE.txt) |
| llama.cpp | The [D3 adapters](core-ai-models/src/main/cpp/) draw on the server and multimodal interfaces from [the pinned revision](https://github.com/ggml-org/llama.cpp/tree/efe3626b119ff81033e309c3ba07a770bef2c546). The ggml authors. [MIT](third_party/notices/llama.cpp-LICENSE.txt) · [Source checks](scripts/prepare-d3-runtime-source.py) |
| BRAG | The product demo workflow adapts [BRAG planning and review](https://github.com/latent-spaces/brag/tree/06379432a9243c951dfcc051153be18d2d261044) by Shunit Haviv Hakimi. [MIT](app/src/main/assets/notices/brag/LICENSE.txt) |
| Hearth native adapters | 60 unchanged source files by Saleh Alanazi and contributors. [Source files and hashes](third_party/notices/Hearth-SOURCES.tsv) · [Apache-2.0](third_party/notices/Apache-2.0.txt) · [Hearth NOTICE](third_party/notices/Hearth-NOTICE.txt) |
| Feather and Lucide | [HearthIcons](core-ui/src/commonMain/kotlin/dev/hearth/core/ui/HearthIcons.kt) includes geometry corresponding to Feather's [pen tool](https://github.com/feathericons/feather/blob/v4.29.2/icons/pen-tool.svg), [move](https://github.com/feathericons/feather/blob/v4.29.2/icons/move.svg) and [type](https://github.com/feathericons/feather/blob/v4.29.2/icons/type.svg) in Compose paths. Cole Bemis, [MIT](third_party/notices/Feather-LICENSE.txt). PhotoCraft's source icon set includes Lucide icons under [ISC and MIT](third_party/notices/Lucide-LICENSE.txt). |
| Gradle wrappers and speech toolkit | The [root wrapper](gradlew), [bindings wrapper](bindings/kmp/gradlew) and legacy [speech implementation](image-media/legacy/common/stt_kit.cpp) and [header](image-media/legacy/common/stt_kit.h) identify [Apache-2.0](third_party/notices/Apache-2.0.txt). |

The [Craft lock](backends/craft/sources.lock.json) records repositories, commits and file hashes. The Craft license and NOTICE files here match those hashes. Both engines use the same Apache text. Their notices describe upstream projects and paths, including components optional in Hearth.

## Fonts and media

- **Interface fonts** use SIL OFL 1.1. See [Bricolage Grotesque](core-ui/src/commonMain/composeResources/files/licenses/bricolagegrotesque/OFL.txt), [IBM Plex Mono](core-ui/src/commonMain/composeResources/files/licenses/ibmplexmono/OFL.txt) and [Readex Pro](core-ui/src/commonMain/composeResources/files/licenses/readexpro/OFL.txt). The [font manifest](core-ui/font-provenance.tsv) records original files, hashes and [generated static weights](core-ui/scripts/instance-fonts.py).
- **Editor fonts** include Amiri, Aref Ruqaa, Cairo, Marhey, Mirza, Qahiri, Rakkas, Reem Kufi and Scheherazade New. Each family has a corresponding `*-OFL.txt` with attribution and SIL OFL 1.1 terms [alongside the fonts](app/src/main/assets/fonts/).
- **Demo and test media** have reproducible sources. The [Daybreak cue](scripts/author-daybreak.rs) is authored separately from BRAG. The [benchmark script](scripts/generate-bench-fixtures.sh) uses FFmpeg test patterns and a synthetic tone.

## Android release notices

The source paths below are relative to this repository. In the APK, look under `assets/notices/hearth/` for the corresponding `android/`, `engine-assets/` and `rust/` directories. The [release checklist](docs/REDISTRIBUTION.md) covers source access and older APKs.

- [Engine assets](third_party/notices/engine-assets/README.md) include seven font files under SIL OFL 1.1, SCOWL word lists, a German Morphy adaptation under CC BY-SA 4.0, Shiqi Yu's libfacedetection weights under BSD-3-Clause, PDF resources, imaging data and JPEG credits.
- [Android libraries](third_party/notices/android/README.txt) include LiteRT-LM supplier notices, JNA and libffi, AndroidX, Compose, the D3 inference backend and UI font credits. See [Eigen source information](third_party/notices/android/Eigen-SOURCES.txt) for the supplier mirror and the public build inputs.
- [Rust packages](third_party/notices/rust/NOTICE.txt) and the [standard library](third_party/notices/rust/rust-std.txt) include individual license texts and source references. MPL-covered Rust packages are available under MPL-2.0 via the listed URLs and the accompanying source bundle.

This software is based in part on the work of the Independent JPEG Group.

## Review before distribution

1. The [FilmCraft](https://github.com/Sal7one/hearth-filmcraft/blob/036b331dd0c43831a0eb3bd59912b883eaa4396c/ATTRIBUTION.md) and [PhotoCraft](https://github.com/Sal7one/hearth-photocraft/blob/bdffb0a6d606d6d75d0fcf1362d9cad1ee69f3fd/ATTRIBUTION.md) attribution files match the current source lock. The upstream marks are reserved. Retain the original credits and review any change to the packaged assets.
2. See the [native source and design audit](docs/REDISTRIBUTION.md#native-source-and-design) for coverage of the 77 native files, the Kotlin reference ledger and the design assets.
3. Check the Gradle, Cargo and native inventories against each binary. Review [craft-libs and Rust patches](backends/craft-native/Cargo.toml), UniFFI, JNA, AndroidX, Compose, LiteRT-LM, accelerator backends and the actual FFmpeg codec configuration. Include applicable licenses, notices, modifications and source materials with the distribution.
4. Review [separately downloaded model weights](docs/LOCAL_MODELS.md) and their accompanying files at the chosen revisions before bundling or mirroring them. Runtime code and models have separate terms.

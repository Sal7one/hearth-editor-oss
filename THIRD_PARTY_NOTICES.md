# Third-party notices

Hearth's own code uses [GPL-3.0-only](LICENSE). The components and assets below retain their own terms. This inventory covers the source tree. The dependency list for a particular Android build depends on the features and libraries packaged with it.

## Source and tooling

| Material | Origin and notices |
| --- | --- |
| FilmCraft | The [video bridge](backends/craft-native/src/video.rs) includes an adaptation of FilmCraft Android's `edits.rs`. ArtCraft Team and FilmCraft contributors. [MIT](third_party/notices/filmcraft-LICENSE-MIT.txt) or [Apache-2.0](third_party/notices/craft-LICENSE-APACHE.txt) · [NOTICE](third_party/notices/filmcraft-NOTICE.txt) |
| PhotoCraft | ArtCraft Team and PhotoCraft contributors. [MIT](third_party/notices/photocraft-LICENSE-MIT.txt) or [Apache-2.0](third_party/notices/craft-LICENSE-APACHE.txt) · [NOTICE](third_party/notices/photocraft-NOTICE.txt) |
| ArtCraft Android suite | ArtCraft Team. [MIT](third_party/notices/artcraft-android-suite-LICENSE.txt) |
| llama.cpp | The [D3 adapters](core-ai-models/src/main/cpp/) draw on the server and multimodal interfaces from [the pinned revision](https://github.com/ggml-org/llama.cpp/tree/efe3626b119ff81033e309c3ba07a770bef2c546). The ggml authors. [MIT](third_party/notices/llama.cpp-LICENSE.txt) · [Source checks](scripts/prepare-d3-runtime-source.py) |
| BRAG | The product demo workflow adapts [BRAG planning and review](https://github.com/latent-spaces/brag/tree/06379432a9243c951dfcc051153be18d2d261044) by Shunit Haviv Hakimi. [MIT](app/src/main/assets/notices/brag/LICENSE.txt) |
| Gradle wrappers and speech toolkit | The [root wrapper](gradlew), [bindings wrapper](bindings/kmp/gradlew) and legacy [speech implementation](image-media/legacy/common/stt_kit.cpp) and [header](image-media/legacy/common/stt_kit.h) identify [Apache-2.0](third_party/notices/Apache-2.0.txt). |

The [Craft lock](backends/craft/sources.lock.json) records repositories, commits and file hashes. The Craft license and NOTICE files here match those hashes. Both engines use the same Apache text. Their notices describe upstream projects and paths, including components optional in Hearth.

## Fonts and media

- **Interface fonts** use SIL OFL 1.1. See [Bricolage Grotesque](core-ui/src/commonMain/composeResources/files/licenses/bricolagegrotesque/OFL.txt), [IBM Plex Mono](core-ui/src/commonMain/composeResources/files/licenses/ibmplexmono/OFL.txt) and [Readex Pro](core-ui/src/commonMain/composeResources/files/licenses/readexpro/OFL.txt). The [font manifest](core-ui/font-provenance.tsv) records original files, hashes and [generated static weights](core-ui/scripts/instance-fonts.py).
- **Editor fonts** include Amiri, Aref Ruqaa, Cairo, Marhey, Mirza, Qahiri, Rakkas, Reem Kufi and Scheherazade New. Each family has a corresponding `*-OFL.txt` with attribution and SIL OFL 1.1 terms [alongside the fonts](app/src/main/assets/fonts/).
- **Demo and test media** have reproducible sources. The [Daybreak cue](scripts/author-daybreak.rs) is authored separately from BRAG. The [benchmark script](scripts/generate-bench-fixtures.sh) uses FFmpeg test patterns and a synthetic tone.

## Review before distribution

1. The [FilmCraft](https://github.com/Sal7one/hearth-filmcraft/blob/036b331dd0c43831a0eb3bd59912b883eaa4396c/ATTRIBUTION.md) and [PhotoCraft](https://github.com/Sal7one/hearth-photocraft/blob/958f3b26c061b8512b6425cbbeb0fd0fee932d94/ATTRIBUTION.md) attribution files match the current source lock. Collect the notices for assets actually included in each build, including fonts, artwork, dictionaries and model data.
2. Confirm rights for the [legacy native sources](docs/source-copies.tsv), [Kotlin migration inputs](docs/kotlin-api-source-ledger.tsv) and supplied SVG geometry used by [HearthIcons](core-ui/src/commonMain/kotlin/dev/hearth/core/ui/HearthIcons.kt). The ledgers document origin and hashes.
3. Inventory the exact Gradle, Cargo and native dependency graph for each binary. Review [craft-libs and Rust patches](backends/craft-native/Cargo.toml), UniFFI, JNA, AndroidX, Compose, LiteRT-LM, accelerator backends and the actual FFmpeg codec configuration. Include applicable licenses, notices, modifications and source materials with the distribution.
4. Review [separately downloaded model weights](docs/LOCAL_MODELS.md) and their accompanying files at the chosen revisions before bundling or mirroring them. Runtime code and models have separate terms.

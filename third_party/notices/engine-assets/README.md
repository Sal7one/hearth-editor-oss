# Hearth Editor native engine assets

These notices accompany the Android ARM64 edition of Hearth Editor. Each resource retains its own terms. Keep the notices with redistributions. [Assets.tsv](Assets.tsv) records the source paths, byte counts and SHA-256 hashes of the 35 packaged resource files checked in the native library. [Asset-credits.txt](Asset-credits.txt) preserves upstream credits, conversions and source references.

The corresponding sources are [PhotoCraft](https://github.com/Sal7one/hearth-photocraft/tree/bdffb0a6d606d6d75d0fcf1362d9cad1ee69f3fd), [FilmCraft](https://github.com/Sal7one/hearth-filmcraft/tree/036b331dd0c43831a0eb3bd59912b883eaa4396c) and [craft-libs](https://github.com/storytold/craft-libs/tree/a7a019e1a4b923a2cd3d75f367214e3d56f92c6f). See the [PhotoCraft notice](../photocraft-NOTICE.txt), [FilmCraft notice](../filmcraft-NOTICE.txt), [craft-libs notice](craft-libs-NOTICE.txt) and [Rust dependencies](../rust/NOTICE.txt). The upstream notices also describe optional packages, desktop components and test data.

## Spelling and language resources

* The **German word list** is Daniel Naber and contributors' [german-pos-dict 1.2.4](https://github.com/languagetool-org/german-pos-dict/tree/a0d7adc94c13c0532e087b839159452663f7ea93), derived from Morphy by Wolfgang Lezius with contributions from korrekturen.de and LanguageTool. PhotoCraft exported distinct surface forms with suggestion priorities and compressed the result. Hearth embeds this [downloadable data file](https://github.com/Sal7one/hearth-photocraft/blob/bdffb0a6d606d6d75d0fcf1362d9cad1ee69f3fd/assets/dict/de_DE-morphy-1.2.4.txt.gz) unchanged. This adaptation remains under [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/). [Full credits, changes and license](LICENSE-DE-MORPHY.txt).
* The **US English word list** comes from Kevin Atkinson and the SCOWL contributors. See the [PhotoCraft spelling notice](LICENSE-SCOWL.txt) and [craft-text notice](craft-text-LICENSE-SCOWL.txt) for the word selection, conversion and permissions. The raw DEFLATE payload of PhotoCraft's gzip file matches the craft-text resource.
* The release check found no byte matches for the 17 optional spelling and hyphenation inputs from [craft-i18n](https://github.com/storytold/craft-i18n/tree/3cce58e1cf01573ef18ab2d80680fa1678045cbb/language-data) or the fallback Moby word list. The [Hungarian oracle fixtures](https://github.com/storytold/craft-libs/tree/a7a019e1a4b923a2cd3d75f367214e3d56f92c6f/crates/proof/tests/data/hu) and their MPL notices belong to upstream tests. Additional language packs carry their own notices.

## Type, PDF and imaging

* The Inter, JetBrains Mono and Noto Project authors provide the bundled engine fonts under the SIL Open Font License 1.1. See [Inter](OFL-Inter.txt), [JetBrains Mono](OFL-JetBrainsMono.txt) and [Noto Serif](OFL-NotoSerif.txt). PhotoCraft shares four of FilmCraft's seven faces. The four [craft-font-index](https://github.com/storytold/craft-font-index/tree/96acbe21fe22804645b33ffeeb7e86f97a2d905a) catalog files are unchanged Apache-2.0 metadata. A catalog entry alone does not bundle a font.
* PDF support uses 14 Foxit fallback font files from Foxit Software Inc. and the PDFium Authors, plus Adobe CMaps. See the [font redistribution terms](PDF-Fonts-LICENSE.txt) and [Adobe terms](PDF-CMaps-LICENSE.txt). Clinton Ingram's CGATS001Compat profile, PhotoCraft's synthetic Coated CMYK profile and the craft-libs coated print profile use [CC0](CC0-1.0.txt).
* Fogra Forschungsinstitut für Medientechnologien e.V. supplied the [FOGRA39 reference data](https://fogra.org/en/downloads/work-tools/characterisation-data) used to generate the coated print profile. See [Fogra's terms](craft-libs-NOTICE.txt). FOGRA39 identifies the reference data only. No certification or endorsement is implied. The original FOGRA39, FOGRA51 and FOGRA52 tables had no direct byte matches.
* The LightCraft contributors generated [camera matrices](https://github.com/storytold/craft-libs/blob/a7a019e1a4b923a2cd3d75f367214e3d56f92c6f/crates/develop/src/sensor/spectral_table.rs) from Academy Software Foundation [rawtoaces-data](https://github.com/AcademySoftwareFoundation/rawtoaces-data/tree/5cfa53707b053594b2d0d48e8019fb56e6582d6c) under [Apache 2.0](craft-libs-LICENSE-APACHE.txt). Inputs include the [CIE 1931 standard colorimetric observer](https://doi.org/10.25039/CIE.DS.xvudnb9b), International Commission on Illumination, Vienna, 2019. The [source document](https://github.com/AcademySoftwareFoundation/rawtoaces-data/blob/5cfa53707b053594b2d0d48e8019fb56e6582d6c/data/cmf/cmf_1931.json) credits scitech. The color-matching functions are [CC BY 4.0](CC-BY-4.0.txt). The matrices are compiled numbers. The binary check uses a coefficient sequence as a marker.
* PhotoCraft contributors packed their measured temperature, tint, vibrance and saturation calibration grids. They also converted Shiqi Yu's [libfacedetection](https://github.com/ShiqiYu/libfacedetection) CNN weights to half precision. [BSD 3-Clause terms](LICENSE-libfacedetection.txt). The upstream [PhotoCraft attribution file](https://github.com/Sal7one/hearth-photocraft/blob/bdffb0a6d606d6d75d0fcf1362d9cad1ee69f3fd/ATTRIBUTION.md) describes each transformation.

## JPEG

This software is based in part on the work of the Independent JPEG Group.

The native lock selects [jpeg-encoder 0.7.1](https://crates.io/crates/jpeg-encoder/0.7.1). This directory includes its [IJG](jpeg-encoder-0.7.1-LICENSE-IJG.txt), [MIT](jpeg-encoder-0.7.1-LICENSE-MIT.txt) and [Apache](jpeg-encoder-0.7.1-LICENSE-APACHE.txt) terms and the [IJG](jpeg-encoder-0.7.1-IJG-NOTICE.txt) and [SIMD](jpeg-encoder-0.7.1-SIMD-NOTICE.txt) source credits. The 0.6.1 references in upstream notices describe an earlier version.

## Verification

Use the checked-out engines and the Cargo cache populated by the native build. Set `CARGO_HOME` to the build's cache if needed. From the Hearth repository root, run the following commands with Python 3.9 or later.

```sh
python3 scripts/engine-asset-notices.py --check
python3 scripts/engine-asset-notices.py --apk /path/to/release.apk
```

The second check reads the native payload and requires all files in this directory to match their copies in the APK. Use `--library /path/to/libhearth_craft.so` to check an extracted library independently. After a source or dependency update, review the asset set, regenerate with `--write` and inspect the diff. Preserve the [official CC BY 4.0 text](https://creativecommons.org/licenses/by/4.0/legalcode.txt). The verifier checks known payloads and selected optional-data markers. A different set of fonts, language packs, model files or transformed data needs a fresh review.

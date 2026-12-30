# Hearth core UI

Reusable Compose Multiplatform components in `dev.hearth.core.ui`, declared for Android,
JVM, iOS arm64 and iOS simulator arm64. Platform declarations alone do not demonstrate
an iOS or desktop runtime. This module owns no media processing, storage, navigation
routes or backend state. Text and actions come from consuming features.

The supplied `design/hearth-editor-design/tokens.json`, DS01–DS04 and S01/P01/V01
boards define the Kiln palette, type scale and geometry. The logo follows the S01 SVG
paths. The 24px icons use design paths, additional Hearth drawings and
geometry shared with Feather. See [the icon credits](../THIRD_PARTY_NOTICES.md#source-and-tooling)
and [Feather's MIT terms](../third_party/notices/Feather-LICENSE.txt).

## Integration

Wrap the application in `HearthTheme(reducedMotion = systemPreference)`. Font families
are bundled; `hearthFontFamilies(language)` chooses Readex for Arabic display and
Bricolage for Latin display. Chinese uses platform glyph fallback; a bundled Noto Sans
SC family is not implemented. A platform host supplies its window insets. Sheets and
scaffolds do not guess a platform navigation stack; dismissal and unsaved-change
confirmation belong to the caller. Required icon labels and caller-provided state
summaries must be localized.

`HearthAction`, `HearthNavItem`, `HearthMediaKind`, and callback-driven controls are
presentation contracts. Loading/progress values, thumbnails and waveform peaks must
come from real caller state. Empty thumbnail/waveform data does not fabricate media.
Timeline coordinates, snap rules, exact time arithmetic and edit commits remain in
the document/engine owner. `HearthMediaLtr`, `HearthTimecode` and `hearthLtrIsolate`
keep media/time physical direction separate from RTL chrome. `HearthTrimHandle`
reports pixel deltas and cancellation; its caller owns rollback and equivalent
accessibility actions. Ruler keyboard increments are explicit caller parameters.

Buttons and chips animate state changes using the 120ms token, or zero duration when
reduced motion is selected. Reduced motion also removes progress-ring rotation and
uses a nonsliding dialog sheet. Toolbars become scrollable labelled pills at 150%
font size; timeline clip labels cap at 130% and the full name is available in semantics
and `HearthSelectionHeader`. Other text follows system font scaling.

Selection groups expose tab/radio roles and the caller's selected state. Bottom
navigation and segmented choices have visible keyboard-focus outlines; segmented
choices also have a check mark so their selection does not depend on color.
Scrollable groups reveal a restored selection after placement. Keyboard focus
can reveal another segment without selecting it; Enter/Space use the normal
enabled control callback. Disabled controls do not activate or take keyboard
focus. Headless JVM Compose tests exercise these contracts, including Tab and
Shift+Tab, but do not establish Android TalkBack or Switch Access behavior.

## Fonts and provenance

Downloaded from Google Fonts commit
[`23e54b51ddffbc7713c583748e3bd86f62b1fa4a`](https://github.com/google/fonts/tree/23e54b51ddffbc7713c583748e3bd86f62b1fa4a).
`font-provenance.tsv` records exact SHA256 values and pinned source URLs for every
original font, packaged font and license. OFL notices are bundled in
`src/commonMain/composeResources/files/licenses/` so consumers can expose them.

- Bricolage Grotesque: static weight 700 from the original variable font; original
  width and optical-size defaults retained.
- Readex Pro: static weights 400/500/600/700, with the original HEXP default. Its
  Arabic and Latin glyphs are retained.
- IBM Plex Mono: unmodified upstream Regular and Medium TTF files.

Original variable font bytes are retained in `font-sources/`. Static weights avoid
assuming platform-specific variable-axis selection. Reproduce them with
`fonttools==4.60.1` and `python scripts/instance-fonts.py` from any working directory.
The script does not download anything. IBM Plex files are not modified. Bricolage has
no reserved font name in its notice; Readex reserves “RevReading Lexend”, which is not
used as the packaged family name. Distribution still must preserve each font notice.

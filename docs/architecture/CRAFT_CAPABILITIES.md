# Craft command and effect coverage in Hearth 0.1.4

The [command table](../proof/command-routing.tsv) lists each native command and the [effect table](../proof/effect-routing.tsv) lists each FilmCraft effect and transition. Search by ID to see which routes the audit found. For everyday workflows see the [photo guide](../PHOTO_EDITING.md) and [video guide](../VIDEO_EDITING.md).

## What the host and JVM checks found

| Engine | Registered IDs | Journaled | Preview eligible | Enabled in empty session | Pass mobile filter | Toolbox IDs | Workshop IDs |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| PhotoCraft 0.25.0 | 1,141 | 963 | 891 | 156 | 830 | 198 | 199 |
| FilmCraft 0.21.1 | 748 | 643 | 526 | 179 | 617 | 32 | 29 |

The [source pins](../../backends/craft/sources.lock.json) include Hearth's Android integration. Compared with the 0.1.3 source pins, the PhotoCraft manifest grew from 1,026 to 1,141 IDs. Both FilmCraft source scans found the same 748 IDs. Earlier control maps and the [device benchmark](../proof/engine-inventory.tsv) describe older builds.

* **Native registry** measures unique commands. The [Rust host check](../../backends/craft-native/examples/engine_inventory.rs) matches every installed ID, journal flag and parameter description to the Hearth bridge. It checks that every previewable command is journaled. The preview flag is independent of the current selection and enabled state.
* **Mobile filter** measures which IDs pass the [picker predicate](../../feature-craft/src/commonMain/kotlin/dev/hearth/feature/craft/CraftToolChooserModel.kt) before the enabled, search, group and target filters. With **All engine cmds** and **Show unavailable** the full registry passes the picker. A row can be disabled, require a particular selection or need exact parameters.
* **Toolbox** counts native IDs declared by the decision tools in the sampled contexts. The active planner can narrow that list based on selection and request. **Workshop** counts IDs emitted when the JVM resolves individual [native menu cards](../../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/WorkshopNativeMenu.kt). Some cards require settings, while some tools use recipes or compound steps. The columns overlap. A dash means the audit found no example in these cards.
* A Workshop example is a fixture name followed by a menu choice ID. These IDs are local to the captured menu. The app rebuilds the menu and validates the selection before previewing a card.

## Why effect counts differ from command counts

One command such as `effects.apply` can address many different effects. These rows compare the picker definitions with the effect IDs emitted by individually resolved Workshop cards.

| FilmCraft kind | Listed | In picker | Workshop examples |
| --- | ---: | ---: | ---: |
| Video effects | 131 | 126 | 126 |
| Audio effects | 58 | 55 | 54 |
| Video transitions | 112 | 112 | 112 |
| Audio transitions | 3 | 3 | 3 |

The 126 picture effects match the [native reorder list](../../backends/craft-extras/src/reorder.rs). The JVM found 433 bounded picture slider ranges. Existing keyframes or a missing target can still prevent a change. Motion, opacity, time remapping, graphic text and graphic shapes fall outside the addable picture stack. Volume, channel volume and panning fall outside the audio picker. The loudness meter is in the picker and is excluded from Workshop edits.

## What chat can discover

In an open project, the in-process MCP tool `find_editor_tools` searches all 1,889 registered names across the two editors, one active engine at a time. It accepts a keyword query and optional offset, returning up to 24 names with availability and preview flags. The query runs locally. The provider receives matching entries only. File paths, disabled reasons, layer names and parameter values are excluded. The provider can use these results to help find a manual control under **All tools**.

For actions, `list_presets` returns selection-specific choices and ranges. Only validated choices can go into `preview_native`. A registry name alone grants no execution privileges. The command table counts action routes separately from read-only discovery.

## Remaining limits

The command table separates discovery from execution. For example, the mobile filter admits `image.adjustments.curves`, `channel.load.slot3`, `graphics.align` and `multicam.cut`, but the sampled Workshop cards did not produce them. Script tools such as `script.create` also require the utility filter. File, network and project operations can require a dedicated adapter. For instance, the bridge blocks generic `markers.edit` because its parameter help admits a URL.

The [JVM probe](../../scripts/CraftCoverage.kt) uses synthetic photo layers, a selection, one or two movie clips with sound, a mask, a selected sound clip and a graphic. It enables all previewable photo commands together to exercise the available menu definitions. A real photo document can enable a much smaller set. Video tools take the journaled preview list and inspect the selected timeline. The check validates every sampled card against its toolbox policy and tests representative settings. It also checks the new photo layer forms and FilmCraft field defaults.

These numbers measure routes only. The probe makes no provider calls, skips the rendered Compose screen and does not execute edits, save projects or export media. Other app actions, recipes, native helpers and model-specific shortlists can provide additional routes. Use [device validation](../validation.md) and the [video smoke guide](../video-smoke.md) for output checks.

## Repeat the checks

Initialize the engine sources using the [build guide](../BUILD_AND_TEST.md). The quick check needs Python 3.9+ and both source trees. It checks recorded IDs, flags and the reorder list. The PhotoCraft manifest is explicit. The FilmCraft source scan is heuristic and accounts for the upstream substitution of `trim.applyDefaultTransition` for `sequence.applyDefaultTransitionsToSelection`.

```sh
python3 scripts/audit-craft-coverage.py
```

For the full comparison, use the Android build prerequisites plus the Kotlin JVM command-line compiler and runner on PATH. The audit was run with Rust 1.99.0 and kotlinc 2.4.21. Gradle supplies the project's JVM jars and serialization libraries. Run from the repository root.

```sh
python3 scripts/craft-backends.py verify
./gradlew :core-common:jvmJar :core-model:jvmJar :editor-core:jvmJar :core-automation:jvmJar :feature-craft:jvmJar
report=$(mktemp)
cargo +1.99.0 run --locked --manifest-path backends/craft-native/Cargo.toml --example engine_inventory > "$report"
python3 scripts/audit-craft-coverage.py --host "$report"
```

To refresh the evidence, repeat the final command with `--write`, inspect both TSV diffs, update these counts and replay without `--write`. Keep this host export separate from Android Engine bench reports. The older `scripts/engine-inventory.py --runtime REPORT.json` path expects device evidence.

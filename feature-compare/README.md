# Image comparison

Reusable KMP display and measurement workspace, connected to Android at **Photo →
Compare**. It compares two still images. Source implementation and host checks
are separate from the pending phone journey; see
the measurement contract
and [validation](../docs/validation.md).

| File | Responsibility |
|---|---|
| `ComparisonSession.kt` | Validated, versioned session, immutable image references, per-image calibration, placement and both guide axes |
| `ComparisonGeometry.kt` | Source-coordinate conversions, dp/physical calibration, normalization, viewport mapping and bounded ruler ticks |
| `ComparisonScreen.kt` | Adaptive workspace, persistent control tabs, expanded canvas, calibration preview toggle and saving/error presentation |
| `ComparisonCanvas.kt` | Independent-alpha display, exterior rulers, labelled guide handles, selected-image movement and shared view gestures |
| `CompareImageControls.kt` | Both image pickers/opacities, exact position/scale, arrows, free movement, centre/reset/order/refresh |
| `CompareMeasurementControls.kt` | Guide axis, source, units, coordinates and distances |
| `CompareCalibrationControls.kt` | Logical density, screenshot resize factor, independent physical pixel factor, PPI and known-length calibration |
| `ComparisonDevicePresets.kt` | 18 manufacturer-sourced panels, approximate PPI where unpublished and full-frame/rotation checks |
| `CompareDevicePresetControls.kt` | Device dropdown, explicit capture assumption, physical-only apply and Custom switch |
| `commonTest/…/ComparisonDevicePresetsTest.kt` | Density separation, reduced-resolution/rotation, known length and legacy/current codec coverage |
| `CompareFields.kt` | Localized numeric input, validation and scientific/Arabic numeral handling |
| `commonTest/…/ComparisonMeasurementTest.kt` | Geometry, source-density rules, physical calibration and persistence codec contracts |
| `jvmTest/…/ComparisonPresentationTest.kt` | Three layouts, actual callbacks, Arabic/200% reachability and interrupted surface disposal |

Android owns `AppCompareRoute`, `ComparisonImageLoader`, `ComparisonSessionFiles`
and `ComparisonPersistence`. Platform URIs never enter KMP state. Images are
copied into `files/comparisons/<project UUID>/`; `session.json` uses the existing
Android atomic-file adapter. Replacement publishes the image first, then the
session, and only then removes unreferenced copies. A reserved in-flight import
cannot be deleted by an unrelated auto-save.

Image A starts as a frozen copy of the committed photo. Refreshing A is explicit;
both slots can also be replaced through Photo Picker. Comparison edits never
write `project.json`, journal entries or media output. Ordinary fields/arrows
auto-save; a pointer gesture is a live draft until release, with rollback on
interruption. Back waits for queued writes. A failed save retains the old
session and offers Retry or explicit exit without the latest comparison changes.

dp requires the **source screenshot's** logical DPI and uniform resize factor.
Developer options **Minimum width** is a width in dp, not a density in DPI.
Calibration shows a per-source 1dp/4dp pixel example; Measure shows the raw
source-pixel span and image dimensions to make resize/density errors visible.
Physical units require separate per-axis PPI, or a known real length between the
guides. Stretched screenshots need an undistorted original for dp normalization.
Using this device's density is an explicit shortcut with a capture-density
warning. It never silently supplies density for somebody else's screenshot.

Calibration has a **Show preview during calibration** toggle. Turning it off
removes the image canvas/layout/zoom controls and gives the forms the full
workspace. Tabs and the toggle stay available; leaving Calibration displays the
canvas normally. This is saveable view state, not an image or calibration change.

The physical-device dropdown includes Pixel 8 Pro, S24/S25/S26 (base, Plus,
Ultra), and Fold6/Fold7/Flip6/Flip7 with separate inner/main and cover displays.
Choose a profile, select the correct capture assumption, then **Use this screen
calibration**. The profile ID and physical pixel factor persist per image.
Full-screen mode handles rotation and matching reduced resolution, and rejects
aspect mismatches. Native-pixel crop is an explicit assumption for an unresized
crop; resized/cropped captures need manual/known-length calibration. Profiles
never set logical DPI, dp resizing or the other image. PPI is rounded or estimated,
not a measured physical calibration. The independent physical factor avoids
applying screenshot resize twice, or confusing lower display resolution with
Android layout density. Custom/manual overrides retain that factor unless it is
cleared explicitly. Field labels sit outside the input at large text to prevent
overlapping wrapped labels. Verified specification sources.

Previews are at most 4.5 MP/4,096 pixels on the longest edge, while measurement
uses upright full-size source dimensions. Larger previews are sampled, not
tiled. Imports/snapshots are bounded to 64 MiB encoded and 100 MP source. Small
screenshots within that preview budget retain every decoded pixel. Static
previews are not synchronized video playback, difference analysis or report
export; those controls are not exposed.

## Resume and verify

1. Build/test `:feature-compare:jvmTest :core-navigation:jvmTest
   :core-ui:jvmTest :app:testDebugUnitTest :app:assembleDebug :app:lintDebug`.
2. Review generated **desktop** captures under `build/reports/comparison/`.
3. Use one exact APK and a synthetic
   screenshot pair. Test both picker cancellations, replacement/provider failure,
   each layout/opacity, arrow/typed/free move, zoom/pan, crossed vertical and
   horizontal guides, missing calibration, 48dp at known density, normalization,
   physical known-length calibration, preset/Custom selection, full-screen mismatch
   refusal, preview hide/show and 200% English/Arabic text. Back, kill and
   reopen; compare `session.json` and both image copies, and hash every editor
   project before/after. No connected-test runner or reinstall without `-r`.
4. Android picker restoration, EXIF orientation, low-memory/cancellation behavior
   and actual TalkBack need device evidence. Desktop tests are not that evidence.

Potential follow-ups: blink/swipe, native difference heatmaps, report export,
status/navigation-bar exclusion, multiple named sessions and synchronized video.

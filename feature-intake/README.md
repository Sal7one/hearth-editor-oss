# Intake presentation

Reusable Compose Multiplatform presentation for design boards S03–S06 and X03.
Android, JVM and iOS targets share the same screen code. Compilation alone is
not native/runtime evidence for any provider or platform.

`dev.hearth.feature.intake` exposes `LinkIntakeScreen`, `ExistingCopyScreen`,
`DownloadScreen`, `ReadyScreen` and `LinkErrorScreen`. Each accepts its matching
immutable `State`, an `onAction` callback and a `Modifier`. Media screens also
accept an optional `preview` composable for an application-owned thumbnail.
Wrap in `HearthTheme`; the platform host owns insets and layout direction.

The application owns URL persistence, clipboard, metadata resolution, download
execution, file verification, asset registration and navigation. All formats,
steps and progress come from supplied state. A missing preview renders a media
icon; there is no sample image, metadata or simulated progress. `ReadyState`
requires verified data before enabling editor handoff. `ExistingCopyState`
requires verified data before reuse. Provider availability defaults to false,
with an editable URL field and local-import action. Android has an opt-in direct
HTTPS MP4 adapter behind `-Phearth.directLink=true`; it supplies one source
format and real job state. The default APK remains offline. This adapter has
host/build evidence only; provider-page extraction and a phone-verified journey
are pending.

Provider error text is displayed verbatim and selectable; the copy action lets
the application place it on the platform clipboard. `ChangeUrl` invalidates
any previously resolved metadata in the application state holder. `SelectMode`
must likewise clear a format selection that no longer belongs to that mode.

# Export, jobs and recovery presentation

Reusable Compose Multiplatform presentation for design boards X01, X02 and X04.
Android, JVM and iOS targets share the same screen code. This module does not
implement encoding, background execution, autosave or relinking.

`dev.hearth.feature.export` exposes `ExportScreen`, `JobsScreen` and
`RecoveryScreen`. Each accepts its matching immutable `State`, an `onAction`
callback and a `Modifier`. `ExportScreen` also accepts an optional `preview`
composable supplied by the application. Wrap in `HearthTheme`; the platform
host owns insets and layout direction.

`ExportState` describes requested settings separately from available backend
options and the ability to execute. The application persists setting actions,
checks the document/backend profile and starts the actual export. It supplies
real output details and estimates; the UI performs no size or success guessing.

`JobsState.jobs` is populated from persisted `JobRecord` data. The screen shows
only those records, and enables retry/cancel from supplied capability sets.
Set `progressKnownIds` only when the executor reports determinate progress.
Set `runsInBackground` only when the application actually supports it.

`RecoveryState` contains actual recovery notices, missing asset references and
the failed export record. Relink/history/retry callbacks remain application
adapters. An empty state does not claim a recovery or a successful file scan.

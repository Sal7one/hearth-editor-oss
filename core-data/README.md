# Application data stores

`core-data` persists the application's library index, preferences, job history,
export presets, templates, typed workflows and reviewable automation proposals.
The editor document and original media remain authoritative in `editor-core` and
application-owned files. Deleting an index record does not delete those files.

Open one application-owned Android store, then share its repositories:

```kotlin
val store = AndroidHearthStore.open(applicationContext).getOrThrow()
val repositories = store.repositories
repositories.preferences.save(UserPreferences(language = AppLanguage.AR))
// Observe repositories.preferences.state and repository.records as StateFlow.
```

All mutations are suspending and return `DataResult`: missing records, stale
state, invalid data, storage failure and a closed store are distinct failures.
Observers receive changes after the database transaction commits. Cancellation
can arrive after a small transaction commits but before its dispatcher returns;
re-read by the stable record/job ID before retrying. A successful database write
does not prove a native/media job succeeded.

`AndroidHearthStore` uses Android SQLite, not an in-memory substitute. Schema 1
contains the project/preference collections. Schema 2 transactionally extends
the collection constraint to jobs/events, presets, templates, workflows and
proposals while preserving old rows. Unknown future versions and malformed
records fail open explicitly; the adapter never resets or silently empties the
database. SQLite migrations only affect this metadata database. Existing app
preferences and project directories require explicit application reconciliation;
they are not migrated by this module.

Job creation accepts queued work only. Compare-and-set transitions reject stale
progress, terminal-state revival and success after a cancellation request.
Success requires an output reference supplied by an executor after verification.
Record and event writes are one transaction, retaining the latest 256 events per
job. Reopening converts running/cancel-requested jobs to interrupted, preserving
their last progress; it does not restart work or fabricate completion. The
application must use a new job ID for each retry; deletion does not retain ID
tombstones. A retry is a new job selected by the application.

Proposal acceptance requires the current document revision to match its base
revision. Acceptance records the user's review; a separate executor must apply
supported operations and persist the authoritative document. Workflow and export
settings report required capability IDs; storing them does not advertise an
implemented backend or authorize execution/network access.

Use `InMemoryHearthStore` for deterministic common/JVM consumers and tests. It
shares the same repositories and state-machine implementation. iOS declarations
and common Kotlin compilation do not provide an iOS database runtime. Flows
observe their owning store instance; this adapter is not a cross-process change
subscription service.

Validation commands:

```sh
./gradlew :core-model:jvmTest :core-data:jvmTest
./gradlew :core-data:connectedDebugAndroidTest
```

The Android suite exercises real SQLite reopen, schema migration, trigger-induced
transaction failure, observer integrity and preservation of corrupt/future data.

# Shared application models

Serializable metadata/configuration for the library, EN/AR/ZH preferences,
jobs/events, export presets, templates, typed workflows and automation review.
These models are independent of Android, native handles and the editor document.

Project metadata uses relative paths. Workflow steps are typed data with explicit
capability requirements; shell commands and arbitrary generated code are not step
types. Templates retain configuration, not copied media or a fabricated render.
Export configuration describes a request; platform capabilities decide whether
it can execute. `AutomationProposal.ACCEPTED` records review against a document
revision, not application of edits.

Constructors validate paths, IDs, dimensions, source intervals, export ranges and
status invariants. JSON round-trip/invalid-input coverage runs in `jvmTest`.

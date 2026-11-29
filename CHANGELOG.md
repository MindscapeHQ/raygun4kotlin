# Candidate changes

## Unreleased

This is an unpublished, alpha-level Kotlin/JVM Crash Reporting provider under active development, not a production release. The project uses the [MIT License](LICENSE). Public coordinates, maintainers, and release approval remain open. Real Raygun acceptance, routing, and grouping require separately authorized qualification.

### Added

- MIT license, copyright 2026 Raygun Limited.
- Kotlin-first JVM-17 client with manual `Throwable` and explicit `ErrorInfo` reporting, bounded application context, per-event filtering and replacement, and explicit application version.
- Main generic-ingestion field representation: user, tags, custom/error data, grouping key, request/response, breadcrumbs, all 28 typed environment inputs, and explicit cause/frame columns. Collection is opt-in, not automatic.
- Optional `responseStatusDescription` context and snapshot access, representing the additional response field in Raygun's troubleshooting example. Code and description replace inherited response context together; backend consumption/display remains unqualified.
- Opt-in JVM default-uncaught-handler reporting with predecessor delegation and a separate bounded reporting opportunity. Framework-consumed failures, universal coroutine interception, native faults, and VM-fatal reliability are not covered.
- Bounded asynchronous delivery, transient retry, pending-at-entry flush, nonflushing close, and explicit SDK ownership-release waiting. Admission is not delivery confirmation or an exactly-once guarantee.
- Optional bounded plaintext restart persistence with private-directory ownership, destination/privacy binding, strict JSON/Unicode validation, retention, startup replay, and explicit purge.
- Separate Ktor reporter with one application-owned error boundary, bounded in-flight work, off-request capture preparation, method/time-only automatic context, cancellation propagation, and application-owned responses/client lifetime.
- Dummy-key local CLI, JDK HTTP server, Ktor CIO, and Swing samples. The JDK server defaults to port 18081 and accepts `--port=0` for an unused loopback port; Ktor uses ephemeral loopback ports. Both server samples have real-process route/shutdown qualification with explicit SDK ownership release.
- Source-derived API, operations/privacy/troubleshooting, Ktor, and release-procedure documentation; artifact-compiled guide examples and independently asserted local wire fixtures.
- Revisioned local release rehearsal and credential-free CI definition for JDK 17/21/25 and selected Kotlin consumer compilers. CI results are evidence only after execution.

### Corrected during candidate qualification

- Diagnostic callback interruption no longer terminates SDK delivery workers; application-caller interruption still restores its interrupt flag.
- Earlier prototype qualification also addressed late uncaught delivery, diagnostic feedback, worker self-reporting, context-replacement privacy, premature ownership release, bounded encoding, and malformed retained Unicode. The [prototype findings](docs/reports/Prototype%20implementation%20findings.md) preserve the before/after evidence and its limits.

### Release boundaries

This candidate does not implement Android, KMP, Apple/Native, JS/Wasm, native minidumps, management operations, or symbol uploads. Message and source-filename privacy switches are explicit field omissions, not general secret filtering. Storage is not encrypted or power-loss certified. No published compatibility/support policy follows from the local compiler/runtime checks. Follow the [release procedure](docs/releasing.md) before selecting a version or publishing.

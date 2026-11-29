# Kotlin/JVM Crash Reporting documentation

This repository contains an alpha-level Kotlin/JVM Crash Reporting provider, local samples and qualification tools, and the research behind its design. It's under active development, not an approved release or a verified Raygun service integration. The project uses the [MIT License](../LICENSE); public release coordinates haven't been approved.

## Use the core

Start with the guides for implemented behavior, not proposed APIs in historical reports. All example delivery must remain local unless you separately authorize a live test with a dedicated Raygun application.

| Goal | Read |
| --- | --- |
| Create a client and capture an error | [Core API and usage](guides/api.md): factory, builder defaults, results, context, typed fields, filtering, ownership, lifecycle, and focused Kotlin/Java examples. |
| Operate reporting safely | [Core operations](guides/operations.md): admission versus delivery, retry/status behavior, flush/close, exception boundaries, privacy/consent, plaintext persistence, diagnostics, and troubleshooting. |
| Report selected Ktor failures | [Ktor integration](guides/ktor.md): local installation, application-owned `StatusPages` policy, bounded off-request capture, context, cancellation, and shutdown. |
| Run local CLI, server, Ktor, or Swing examples | [Sample instructions](../samples/README.md). Samples default to dummy-key loopback ingestion; live examples require explicit opt-in. Ktor integration documentation is separate from these core guides. |
| Resolve an actual local artifact rather than SDK source | [Local artifact qualification](../README.md#development-status), [qualification script](../qualification/qualify-local-artifact.sh), and [isolated consumer](../qualification/consumer/). Coordinates are provisional and local-only, not a published installation contract. |
| Check independently asserted local payloads | [Backend qualification consumer](../qualification/backend/README.md). It has no live mode and does not prove Raygun acceptance/grouping. |
| Prepare and qualify a release candidate | [Release procedure](releasing.md), [candidate changes](../CHANGELOG.md), and [working acceptance checklist](release-candidate.md). Local qualification and external release gates remain separate. |
| Review runtime components and notice requirements | [Dependency inventory](dependencies.md): core versus optional Ktor graph, reproducible JAR hashes, declared licenses, and unresolved notice/security review. |

The core implements manual and opt-in JVM default-uncaught-handler reporting, explicit bounded context, managed asynchronous delivery, opt-in bounded restart persistence, and application-owned shutdown. JVM target 17, built-in HTTP, and internal Gson keep mandatory framework/coroutine dependencies out of the core. Ktor adapter work is separately packaged; do not infer adapter capabilities from the core guides. Java 8/11, Android, KMP, native faults, and universal coroutine observation are outside this candidate.

Persistence replays on construction, before any manual capture. Decide consent first. Stored JSON is plaintext; capture may perform synchronous disk I/O, so keep it off UI/event-loop threads. Admission is not remote acceptance. No universal interception, power-loss durability, or physical HTTP cleanup guarantee is established.

## Develop and qualify the candidate

The [release-candidate checklist](release-candidate.md) is the working status and evidence record for the **eight-hour local effort on November 26, 2026, 09:54–17:54 UTC**, from baseline commit `da21a67`. This authorization supersedes the earlier six-hour pass and no-commits statements. Coherent, verified local commits are permitted; pushes, tags, releases, external publication, and live Raygun requests are not. Raygun access is expected after this block. Elapsed time or scheduled checkpoints do not certify active engineering time or release readiness.

Use `python3 qualification/check-documentation.py` to check local links and compile the complete Kotlin/Java guide examples against locally published artifacts. Signature-only listings and Gradle dependency fragments are identified separately, not passed off as executable application examples. This command compiles examples; it does not run their functions or contact Raygun. First generate the artifacts with `qualification/qualify-local-artifact.sh`. Coordinate serialized Gradle/qualification runs with other work in the checkout.

Use the checklist's revisioned evidence for candidate status, the [root development overview](../README.md#development-status) for qualification commands and runtime caveats, and the [core sources](../src/main/kotlin/com/raygun/kotlin/) and [tests](../src/test/kotlin/com/raygun/kotlin/) for implementation details. Build/compiler/runtime floors do not establish support for every compatible-looking version.

The [requirements](requirements.md) record product scope. [Prototype implementation findings](reports/Prototype%20implementation%20findings.md) preserve observations and milestones at their recorded checkpoints; they are not final-candidate certification. The [backend-provider comparison](reports/Backend%20provider%20comparison.md) explains release ownership and qualification priorities. [Prototype API coverage](research_notes/Kotlin%20crash%20reporting%20architecture/prototype-api-coverage.md) separates generic ingestion fields from management, symbols, and minidump contracts.

Real backend acceptance/routing/grouping, approved coordinates, dependency notices, maintainers, supported versions, and publication need separate evidence and owner decisions. Completing local checks does not close those gates.

## Start with the working proposal

Read [Start Kotlin crash reporting with JVM](reports/Kotlin%20crash%20reporting%20architecture.md) for design rationale, proposed APIs, target boundaries, phased implementation, acceptance matrix, and decision log. The proposal includes historical release contracts; use the core guides and final candidate source for implemented behavior and the release-candidate checklist for release status.

## Navigate the proposal

The architecture below retains proposed release contracts as well as implemented concepts. The core implements manual filtering, owned immutable events, context/error replacement, and typed environment input. Per-event identity clearing does not clear hook defaults. Privacy controls omit configured fields, not arbitrary sensitive content. The links remain available to explain design decisions, not to replace the API reference.

- [Runtime choice and reuse gate](reports/Kotlin%20crash%20reporting%20architecture.md#one-jvm-product-keeps-the-first-commitment-testable)
- [Provisional JVM/toolchain baseline](reports/Kotlin%20crash%20reporting%20architecture.md#provisional-jvm-baseline)
- [Proposed server and desktop call sites](reports/Kotlin%20crash%20reporting%20architecture.md#a-consumer-scenario-guides-kotlin-ux-validation)
- [Public contract and ownership](reports/Kotlin%20crash%20reporting%20architecture.md#a-small-contract-separates-capture-from-delivery)
- [Payload mapping and bounded delivery](reports/Kotlin%20crash%20reporting%20architecture.md#ingestion-needs-explicit-mapping-and-bounded-delivery)
- [Private implementation invariants](reports/Kotlin%20crash%20reporting%20architecture.md#short-internal-invariants)
- [Runtime coverage and capture limits](reports/Kotlin%20crash%20reporting%20architecture.md#capture-promises-stop-at-runtime-boundaries)
- [Desktop toolkit coverage and application lifetime](reports/Kotlin%20crash%20reporting%20architecture.md#desktop-and-application-lifetime-boundaries)
- [Server reporting ownership](reports/Kotlin%20crash%20reporting%20architecture.md#server-exception-ownership)
- [Observed standard-JVM premises](reports/Kotlin%20crash%20reporting%20architecture.md#observed-standard-jvm-premises)
- [Observed generic Kotlin API/ABI premises](reports/Kotlin%20crash%20reporting%20architecture.md#observed-generic-kotlin-premises)
- [Future Android/Apple adapter seams and tasks](reports/Kotlin%20crash%20reporting%20architecture.md#future-androidapple-adapter-gates)
- [Implementation gates, acceptance, decisions, and backend questions](reports/Kotlin%20crash%20reporting%20architecture.md#evidence-gates-turn-the-proposal-into-a-release)
- [Review-pass history and changed decisions](reports/Kotlin%20crash%20reporting%20architecture.md#review-pass-history-explains-the-changed-recommendation)

## Research and review

The evidence is split by responsibility. Existing providers vary in quality and completeness; none is the parity standard for this proposal.

| Document | What it establishes |
| --- | --- |
| [Raygun ingestion contract](research_notes/Kotlin%20crash%20reporting%20architecture/api-contract.md) | Ingestion prose versus management OpenAPI; fields, status/limit conflicts, grouping, symbol-upload routes, and unresolved backend semantics. |
| [Provider implementation patterns](research_notes/Kotlin%20crash%20reporting%20architecture/providers.md) | Revision-pinned Java, Android, Apple, Flutter, browser, and Node source findings; reuse opportunities and concrete weaknesses, with observed behavior separated from concerns. |
| [Kotlin targets and SDK constraints](research_notes/Kotlin%20crash%20reporting%20architecture/kotlin-targets.md) | Runtime categories, coroutine/exception behavior, Native/Wasm limits, publishing, compatibility, and target-specific verification requirements. |
| [Published Java reuse gate](research_notes/Kotlin%20crash%20reporting%20architecture/java-reuse-gate.md) | Static source/binary evidence for published core 4.1.1; feasible DTO seams, replacement-transport options, limited retained value and a future comparative spike. No executed Kotlin/networking gate. |
| [Kotlin API design](research_notes/Kotlin%20crash%20reporting%20architecture/kotlin-api-design.md) | Official guidance and pinned library patterns, instance/context DSL, lifecycle and ABI proposals. Report reconciles its key/value tag sketch, cancellation default and suspend preference rather than adopting them verbatim. |
| [JVM compatibility research](research_notes/Kotlin%20crash%20reporting%20architecture/jvm-compatibility.md) | Published floors/dependencies, compiler versus stdlib/runtime distinctions and future artifact/ABI/HTTP fixtures. Its Java 8/OkHttp/coroutines recommendation is deliberately superseded by the report's smaller provisional baseline. No artifact/runtime tests. |
| [KMP adapter seams](research_notes/Kotlin%20crash%20reporting%20architecture/kmp-adapter-seams.md) | Released Android 6.3.1/Apple 2.1.6 public seams, ObjC/cinterop evidence, bounded-message and original Native fidelity/privacy/replay tasks. Source availability is not certified KMP support. |
| [Desktop boundaries](research_notes/Kotlin%20crash%20reporting%20architecture/desktop-boundaries.md) | Version-pinned Swing/AWT, JavaFX and Compose ownership/lifecycle findings; retained/consumed failures, duplication risks, bundled-module fixtures and optional persistence follow-up. No executed toolkit/image tests. |
| [Server boundaries](research_notes/Kotlin%20crash%20reporting%20architecture/server-boundaries.md) | Ktor/Spring MVC/WebFlux and executor/scheduler source seams, one application reporting owner, request privacy and graceful shutdown. No framework dependency/plugin/new public API needed; snippets uncompiled and integrations untested. |
| [JVM premise experiments](research_notes/Kotlin%20crash%20reporting%20architecture/jvm-premise-experiments.md) | **22 isolated Java child probes**, Temurin **17.0.21.1+2** and JBR **21.0.11+10-b1163.116**: 20 zero exits, two deliberate uncaught-main exit-1 cases, no harness timeouts. Observed handler bypass, submit/execute difference, worker survival, versioned ThreadDeath, graph identities, dummy-key redirect forwarding and request-timeout/body distinction. Not sender/SDK qualification. |
| [HTTP response premises](research_notes/Kotlin%20crash%20reporting%20architecture/http-response-premises.md) | **26 more Java child JVMs**, all exit 0, no harness timeouts, same exact 17/21 runtimes: raw loopback withheld headers/fixed/chunked bodies support `ofInputStream()` → status → immediate close without reads. Completed-future cancellation is not body close; a second same-client request progressed independently. No hard cleanup/lane/resource guarantee. |
| [Kotlin premise experiments](research_notes/Kotlin%20crash%20reporting%20architecture/kotlin-premise-experiments.md) | Generic producer 2.2.21/consumer 2.1.20 accepted metadata 2.2 without bypass; eight runtime combinations exercised DSL/Duration/named/default calls and explicit-null presence. Distinct constructor/factory signatures work; identical signatures conflict even if private. Additive builder property preserved old callers; adding a defaulted function parameter broke both old explicit/default callers. Not actual SDK/Gradle graph qualification or lower-stdlib support. |
| [Ingestion conformance](research_notes/Kotlin%20crash%20reporting%20architecture/ingestion-conformance.md) | Separates local, authorized backend and UI/grouping checks and narrow release gates from nonblocking clarifications. Its [illustrative payloads](research_notes/Kotlin%20crash%20reporting%20architecture/ingestion-conformance.md#illustrative-payload-fixtures) are independently derived unverified planning fixtures, not official schema or executed backend results. |
| [Oracle initial architectural review](reviews/oracle-initial.md) | Reuse-first challenge, scope and lifecycle gates, validation spikes, and unresolved product questions. It is an input, not final approval. |
| [Oracle review of Draft 1](reviews/oracle-draft-1.md) | Second review: ownership/revalidation, admission/send-start barriers, bounded accounting, fatal-path compromises and narrowing the first milestone. Design counterexamples, not reproduced implementation defects. |
| [Oracle JVM unhandled design](reviews/oracle-jvm-unhandled.md) | Runtime-source-backed default-hook scope, versioned fallback, reserved daemon/expiry/privacy design, bounded wait and proposed child-process qualification. No executed SDK checks. |
| [Oracle review of Draft 4](reviews/oracle-draft-4.md) | Useful default events/context, logical start tickets and late cancellation handles, offered/running ownership, nonblocking close, pending-set flush and modest ordinary retry. Static counterexamples, not reproduced SDK bugs. |
| [Oracle JVM-baseline review](reviews/oracle-jvm-baseline.md) | Chooses provisional 17/built-in/Gson/blocking over the research's wider stack, preserves cancellation/resource caveats and corrects user-clear/retry-flush details. No executed qualification. |
| [Oracle Draft 7 readiness review](reviews/oracle-draft-7.md) | Ready for user review subject to validation/product decisions; small ownership/normalization errata and filter/privacy/identity clarifications. Not implementation approval or a substantive-work completion certificate. |
| [Implementation-start readiness audit](reviews/implementation-readiness.md) | Historical three-ticket bootstrap/publication outline and effort assumptions. Authorization-only, effort, and optional-spool recommendations are superseded by the prototype findings; qualification obligations remain useful. |

Drafts 1–2 explored Java reuse and a manual minimum; Draft 3 established confirmed release scope. Drafts 4–5 supplied the DSL, useful defaults, two lanes, bounded retry and corrected lifecycle semantics. Draft 6 selected the provisional baseline/KMP gates; Draft 7 adds desktop ownership/packaging boundaries and actionable ingestion qualification without artificial coding blockers. Detailed provenance stays in notes and [review history](reports/Kotlin%20crash%20reporting%20architecture.md#review-pass-history-explains-the-changed-recommendation); static source behavior is not live ingestion or passing runtime evidence.

Evidence scopes remain separate: **48 Java child invocations** and the generic Kotlin mini-library's **eight runtime combinations** are not SDK qualification. Prototype local checks add implementation evidence, not real Raygun acceptance or UI/grouping proof. Historical research notes and audits remain unchanged; their unimplemented/optional-spool statements describe the earlier stage. Launch still needs SDK/artifact/application/backend qualification, owners, and separate publication approval.

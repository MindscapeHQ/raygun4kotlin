# Kotlin release-candidate checklist

This is the working checklist for the eight-hour local release-candidate effort, **November 26, 2026, 09:54–17:54 UTC** (22:54–06:54 NZDT). A completed local gate does not establish live Raygun acceptance or authorize publication.

The user authorizes local commits of coherent, verified work. No pushes, tags, remote publication, releases, or live Raygun requests are authorized. Raygun access will be supplied after this block. Preserve useful original JVM frames; do not fabricate source locations or impersonate another provider to pass backend checks.

## Supported scope

- One Kotlin/JVM core, JVM target 17, without mandatory framework or coroutine dependencies.
- Manual and opt-in JVM default-uncaught-handler capture, explicit bounded context, managed asynchronous delivery, optional bounded restart persistence, and explicit shutdown.
- One separately packaged Ktor server adapter, with application-owned reporting boundaries and client lifetime.
- CLI, loopback server, Ktor, and Swing samples. Native faults, universal coroutine observation, KMP, and Android are outside this candidate.
- Public support claims describe exercised runtime/compiler combinations, not every version allowed by dependency resolution.

## Local acceptance gates

### 1. Revisioned baseline and core correctness

- [x] Preserve existing source, qualification tools, samples, and research in an initial local commit: `da21a67`.
- [x] Rerun the existing core and Ktor sample tests on JDK 17; baseline command completed successfully, with all tasks executed. Log: `.amp/in/artifacts/rc-baseline-jdk17.log`.
- [x] Rerun and stamp JDK 21 test provenance, counts, and outcomes: 52 SDK and 2 Ktor sample tests, zero failures/errors/skips. Both tasks log JBR `21.0.11+10-b1163.116` and the selected installation. Log: `.amp/in/artifacts/rc-baseline-jdk21.log`.
- [x] Resolve the confirmed Oracle core finding: a diagnostic `InterruptedException` no longer stops the sender. The new regression fails before the fix and passes afterward; the JDK 17 core suite passes 53 tests. Existing application-caller interruption restoration remains covered. Logs: `.amp/in/artifacts/rc-diagnostic-interruption-before.log` and `rc-diagnostics-ktor-jdk17.log`.
- [ ] Confirm privacy, corruption/retention/capacity, retry/status, unhandled ownership, and shutdown contracts through the final candidate's public behavior.

### 2. Maintained Ktor integration

- [x] Provide a separately packaged adapter without introducing Ktor/coroutines into the core dependency graph.
- [x] Preserve application exception propagation and cancellation; document exactly which boundary observes an error.
- [x] Snapshot only explicitly allowed bounded request context before disposal. Do not collect bodies, credentials, cookies, query values, or identities by default.
- [x] Perform synchronous exception projection/filtering and optional persistence off event-loop threads, with bounded in-flight reporting work.
- [x] Real-engine tests cover expected/recovered/cancelled controls, one report for a selected unexpected error, original frames/causes, concurrent request isolation, reporting failures, and shutdown.
- [x] Update and execute the Ktor sample against the adapter; verify process shutdown and SDK ownership release.

### 3. Distributable and repeatable qualification

- [x] Derive SDK identity and artifact version from one build source; preserve qualification-only coordinates until release coordinates are approved.
- [x] Produce core and adapter binary/sources artifacts with accurate dependency metadata, without external publication.
- [x] Isolated Kotlin and Java consumers resolve actual artifacts through Gradle module metadata and POM-only paths; no project/source substitution.
- [x] Exercise the declared compiler/stdlib/JDK combinations and an unchanged-binary upgrade from the initial baseline.
- [x] Provide an executable local release rehearsal with revision, runtime, artifact hashes, test results, and independently asserted loopback payloads.
- [x] Add CI that runs the same checks without Raygun credentials, live events, or publication. Workflow YAML parses locally; GitHub execution remains unverified until an authorized push.

### 4. Documentation and samples

- [x] Installation and quickstart use actual local candidate artifacts and distinguish provisional from approved coordinates.
- [x] Document configuration, reporting/error/context fields, filtering, privacy defaults, retry/status behavior, persistence/consent, and shutdown.
- [x] Document Ktor integration, reporting ownership, bounded request context, cancellation, and blocking-work placement.
- [x] Provide troubleshooting and supported-platform/dependency limits, including diagnostics and known loss/duplicate behavior.
- [x] Exercise documented commands and compile representative API examples; check local documentation links.
- [x] Prepare candidate release notes and a human release procedure, without tagging or publishing.

### 5. Final local release rehearsal

- [ ] Run the complete local qualification from a clean, revisioned candidate; preserve actual commands and runtime stamps.
- [ ] Review final public APIs, dependency graph, packaging, operational/privacy contracts, and documentation together.
- [ ] Record exact commits, executed checks, limitations, and an explicit local go/no-go assessment.

## After the work block: external gates

- [ ] Obtain dedicated Raygun test-application access and explicit permission for synthetic test events. Do not discover or use existing credentials during this block.
- [ ] Verify real service acceptance, truthful Kotlin provider routing, selected hasher, grouping relationships, cause chains, custom grouping, recursive omissions, unknown lines, and frameless output. Local HTTP 202 is not this evidence.
- [ ] Agree the project license, copyright holder, notices, release coordinates, maintainers, and supported versions with the owner. Do not choose a legal license or fabricate ownership metadata.
- [ ] Obtain separate approval for pushing, tagging, merging, signing, and publication.

## Work record

Only executed work belongs here. Elapsed time and scheduled wake-ups do not certify active engineering hours.

| Checkpoint (UTC) | Work and evidence | Delivery |
| --- | --- | --- |
| 09:54 | Preserved 76 baseline files in the initially empty repository. Generated files and `.amp/in/` remain excluded. | Local commit `da21a67`; no push. |
| 09:56 | Fresh JDK 17 baseline: `./gradlew --no-daemon --no-parallel --max-workers=1 -PtestJava=17 test :samples:ktor-server:test --rerun-tasks`; build succeeded. | Log retained locally; no live ingestion. |
| 09:59 | Applied `testJava` to all test projects and added actual runtime/vendor/path logging. `-PtestJava=21 :test :samples:ktor-server:test --rerun-tasks` passes 52 + 2 tests on the stamped JBR 21 runtime. Added explicit wrapper/script line-ending policy. | Verified local build infrastructure; no external CI or ingestion. |
| 10:08 | Reproduced diagnostic interruption terminating retries; fixed isolation on SDK workers while preserving application interruption. Fresh JDK 17 suite passes 53 core tests; initial adapter suite passes 4 real-engine tests. | Core regression/fix is a separate local change; integration work remains in progress. |
| 10:14 | Separate Ktor adapter and updated sample pass 4 + 2 tests on both JDK 17 and 21; 53 core tests also pass on 21. `qualification/qualify-local-artifact.sh` verifies both JARs/sources, exact metadata dependency boundaries and target-17 bytecode, then passes four isolated consumer runs (core Kotlin/Java and real-CIO adapter, module and POM modes). | Logs: `rc-core-ktor-jdk21.log`, `rc-ktor-sample-jdk17.log`, `rc-core-ktor-artifacts.log`. Local artifacts only; live backend and final-candidate gates remain open. |
| 10:19 | Added source-derived API/install and operations guides, linked the Ktor guide, and compiled all 7 complete Kotlin/Java guide examples against actual local artifacts. Local-link/heading checks pass; API declarations and Gradle fragments are explicitly reference-only. The documented CLI command admits and flushes one dummy loopback report. | Logs: `rc-documentation.log`, `rc-docs-cli.log`. Snippet compilation does not execute the guide functions or prove live acceptance. |
| 10:23 | Generated SDK identity and JAR manifest versions from the root build version. Both runtime suites pass again (53 core + 4 adapter + 2 sample tests each). Refreshed core/adapter publications pass four isolated-consumer modes and all 13 independent loopback fixtures. Built the original `da21a67` JAR from its Git archive; baseline-compiled Kotlin/Java bytecode runs unchanged with the current JAR on 17 and 21. | Logs: `rc-version-{jdk17,jdk21,artifacts,backend}.log`, `rc-initial-baseline-jar.log`, `rc-initial-binary-upgrade.log`. Baseline JAR retained as `rc-initial-da21a67.jar`; one snapshot upgrade is not a general ABI promise. |
| 10:35 | Full development rehearsal completed: 53 + 4 + 2 tests on each runtime; actual-artifact consumers with Kotlin 2.4.21/2.3.21, module/POM resolution, and unchanged bytecode on 17/21; 7 guide examples; 13 independent wire fixtures on each runtime; three CLI modes; headless Swing actions; initial-snapshot binary upgrade. Added a pinned macOS/Linux CI definition, unreleased candidate notes, and the human release procedure. | `build/release-rehearsal/20261126T103031854648Z-5e67ac00da62/manifest.json` records `LOCAL_PASS_DIRTY`, not a clean revision qualification. CI YAML parses; GitHub CI has not run. |
| 10:40 | Repeated all 28 rehearsal steps from clean commit `304ac08`; both 59-test runtime suites, selected compiler/artifact matrix, wire fixtures, guides, samples and initial-snapshot upgrade pass with no source/artifact change. | `build/release-rehearsal/20261126T103541688068Z-304ac0816d2e/manifest.json` records `LOCAL_PASS` for that exact revision. Subsequent candidate changes require new qualification. |
| 10:43 | Added an ephemeral-port option to the JDK HTTP sample while preserving default 18081, plus explicit shutdown ownership waiting. Two public sample tests pass on both runtimes: invalid startup options and a child JVM with real route/method/path controls, one local admission, SIGTERM flush, ownership release, listener closure and process exit. Included these tests in the shared rehearsal and updated sample/release instructions. | `rc-jdk-server-jdk{17,21}.log` and `rc-jdk-server-documentation.log`; 7 guide examples still compile. No listener on 8080 or 18081 was touched. |
| 10:48 | Clean revision `a047087` passes the complete rehearsal, now including 61 tests on each runtime. Rebuilt the unsigned macOS desktop image from the current SDK: bundled launcher/actions, trusted TLS 1.3 delivery, untrusted/wrong-host rejection and missing-HTTP-module negative control pass. Ready/flushed panel captures were inspected without clipping. | `build/release-rehearsal/20261126T104352219372Z-a047087bf29f/manifest.json` is `LOCAL_PASS`; packaging log `rc-desktop-image.log`. This packaging pass is headless, not a new native-window or signing qualification. |
| 10:54 | Recorded the actual core (4 JARs) and optional Ktor (20 JARs) runtime graphs, with reusable coordinate/filename/SHA-256 inventories and a dependency/license-review guide. Independently recomputed all JAR hashes; inspected the pinned POM license declarations, including SLF4J's inherited MIT declaration. Seven guide examples and maintained links still pass; inventory tasks run without the initially detected execution-time Project-access deprecation. | `rc-runtime-inventories{,-clean}.log`, `rc-dependency-documentation.log`. The shared rehearsal retains both inventories; this is not a vulnerability clearance, notice bundle, project-license decision or complete SBOM. |
| 10:59 | Clean revision `711aa49` passes all 29 release-rehearsal steps, including 61 tests on each of JDK 17 and 21 and the newly retained runtime inventories. Read-only OSV queries returned no matches for 21 unique runtime coordinates/versions and 13 observed multiplatform metadata aliases; the known-vulnerable Log4j positive control returned eight advisories. | `build/release-rehearsal/20261126T105512867760Z-711aa49a33d6/manifest.json` is `LOCAL_PASS`. Exact advisory requests/responses/timestamps are retained in `rc-osv-{advisory-query,metadata-aliases}.json`; this is a dated lookup with the limits in the dependency guide, not security clearance. |
| 11:10 | Temporarily downloaded Temurin 25.0.5.1+2-LTS and verified its archive SHA-256 against the vendor metadata. All 61 tests pass on the stamped JDK 25 runtime. Actual-artifact core/Ktor consumers and 13 independent wire fixtures pass on 25; consumer class hashes remain unchanged. Extended the shared rehearsal, snapshot-upgrade script, CI definition and release instructions to 17/21/25. The baseline-compiled Kotlin/Java upgrade now passes unchanged on all three runtimes, and all seven guide examples still compile. | `rc-jdk25-tests/`, `rc-jdk25-{consumer,ktor-consumer,backend,binary-upgrade,documentation,toolchains}.log`. CI YAML parses with three declared toolchains; GitHub CI remains unexecuted. The complete three-runtime rehearsal still needs a clean-revision run. No global JDK installation or settings change; JVM target remains 17. |
| 11:16 | Clean revision `e273629` passes the complete 39-step macOS rehearsal: 61 tests on each of 17/21/25, both selected Kotlin compilers and artifact-resolution paths, unchanged consumer bytecode and the initial-snapshot upgrade on all three runtimes, 13 wire fixtures per runtime, seven guide examples and the sample checks. | `build/release-rehearsal/20261126T111018082531Z-e273629717a6/manifest.json` is `LOCAL_PASS`. No live Raygun or external CI execution. |
| 11:20 | A fresh Linux checkout exposed a genuinely dirty Windows wrapper: its CRLF blob contradicted the declared checkout policy. Renormalized only that blob; a new checkout of `4132f16` is clean before Gradle runs. | `rc-fresh-checkout-{before,after}.log`. The clean-source rehearsal gate correctly refused the earlier snapshot; wrapper commands are unchanged. |
| 11:29 | Independently ran all 39 rehearsal steps on clean `4132f16` in a local Ubuntu 24.04 Linux ARM64 container, with 61 tests on each of 17/21/25 and all consumer, wire, guide, sample and snapshot-upgrade checks passing. Core and adapter binary/sources JARs, POMs and module metadata are byte-for-byte identical to the macOS outputs. Inspected the Linux headless Swing ready/flushed captures; controls and status are readable without clipping. | `.amp/in/artifacts/rc-linux-rehearsal-4132f16/manifest.json` is `LOCAL_PASS`; image/toolchain provenance is in `rc-linux-environment/`. This is container/Linux ARM64 and headless-render evidence, not native Linux desktop, x86, Windows or signing qualification. |
| 11:30 | Added a real-coroutine ownership case using the optional adapter's existing coroutines dependency. Five adapter and two Ktor sample tests pass on each of 17/21/25: one supervised root reaches the SDK default hook, three explicit owners report manually, and retained deferred/cancellation/recovery controls add no automatic reports. Original Kotlin frame/cause, manual-only filter, usable supervisor and predecessor restoration assertions pass. Updated the boundary guides and rehearsal's adapter minimum; all seven guide examples still compile. | `rc-coroutine-boundaries/ktor-jdk{17,21,25}.xml`, `rc-coroutine-boundaries-jdk*.log`. No new core dependency or production behavior. The updated complete matrix will contain 62 tests per runtime; that clean-revision run remains pending. |

The [backend-provider comparison](reports/Backend%20provider%20comparison.md) explains why qualification, one maintained integration, and release ownership take priority over copying every feature from other providers. Historical research and reports remain evidence at their recorded checkpoints, not a current release-status checklist.

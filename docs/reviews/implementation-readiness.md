# Implementation-start readiness audit

## Recommendation

**Ready for user review and, after explicit authorization, bounded implementation qualification. Not ready for launch. No additional architecture iteration is needed.** Keep one Kotlin/JVM artifact, JDK 17/built-in HTTP/internal Gson/blocking core, useful context/message/location defaults, and **both manual and opt-in unhandled capture at launch**. Manual-only remains an engineering checkpoint. Do not build KMP modules, transport plugins, a body-processing framework, or a general delivery product now.

The thin areas are actual SDK ownership/concurrency, published-consumer compatibility, selected application integration, and backend interpretation. More prose cannot prove them. A preliminary planning range is **78–138 engineering hours**, including qualification and contingency, under the assumptions below—not a date or shipment guarantee.

### Reviewed evidence

Read the current [proposal](../reports/Kotlin%20crash%20reporting%20architecture.md), [requirements](../requirements.md), [index](../README.md), [Draft 7 review](oracle-draft-7.md), and all three premise records: [Kotlin](../research_notes/Kotlin%20crash%20reporting%20architecture/kotlin-premise-experiments.md), [JVM](../research_notes/Kotlin%20crash%20reporting%20architecture/jvm-premise-experiments.md), [HTTP response](../research_notes/Kotlin%20crash%20reporting%20architecture/http-response-premises.md). The repository still has no SDK/build implementation.

Initial hashes were taken before reading. Concurrent documentation updates were then noticed, re-read and incorporated; these SHA-256 values identify the rechecked versions, not edits made by this audit:

| Document | SHA-256 |
| --- | --- |
| Main proposal | `fdec5261046bf0d5154e4b8fdc7726733b24c67c3cebca698885c8363a3e0888` |
| Requirements | `fe0796abdf7e94ffff78a14dc5b60102a9e1ce53b42d82ae85af3e6cb999dca3` |
| Index | `376c66e25bea3c887d9900b4684af5a3aa6a4ac7089ec59bc311bbb6740809d1` |

## Go/no-go gates

“Go” below means the plan is sufficiently specified for the next authorized activity, not that this documentation request authorizes implementation or external writes.

| Stage | Decision | Who resolves it / minimum exit evidence |
| --- | --- | --- |
| User direction | **GO for review now.** Need is established; do not reopen it. | User accepts/revises the three decisions below and authorizes engineering separately. |
| Baseline qualification / Ticket 1 | **GO after authorization; no backend prerequisite.** | Maintainer resolves the actual graph, compiles contract fixtures and isolated artifact consumers, verifies JVM 17 metadata/API use. Failure reopens only the failed baseline choice. |
| Manual vertical slice / Ticket 2 | **GO after baseline passes.** | Local payload, privacy, admission and status-only transport evidence. Known-location mapping and proposed 201/202 policy do not wait for exact KB units or UI classification. Not a launchable manual-only provider. |
| Required reliability + hook / Ticket 3 | **GO incrementally after the slice.** | Actual retry/flush/close and hook child-process evidence, including adverse interleavings and host handling. Generic Java observations do not satisfy this gate. |
| Launch | **NO-GO today.** | SDK qualification; actual artifact/ABI and claimed application-image tests; narrow backend checks below; maintenance/security/support ownership and separately approved publication. Both capture modes must be present. |
| Optional spool / future KMP | **Not JVM-launch prerequisites.** | User may promote minimal desktop recovery explicitly. Do it before speculative target expansion; later Android/Apple wrappers retain their own fidelity/privacy gates. |

### Three product decisions available now

1. **JDK floor:** accept patched JDK 17 as the provisional minimum, explicitly excluding deployed 8/11 applications. Recommended: **accept**; reopen for an actual excluded deployment or failed transport qualification, not hypothetical universal reach. Select supported vendors/CI updates before claiming support; two installed runtimes are not the complete matrix.
2. **Desktop spool priority:** recommended **first focused follow-up, ahead of speculative targets**, not mandatory launch or automatic “phase 1.5.” A desktop pilot/product owner can promote offline/restart recovery without proving a new customer. Record memory-only crash loss plainly if it remains deferred. Eventual Android/Apple KMP remains a confirmed direction, not an abandoned requirement.
3. **Backend UI classification:** recommended **do not promise a distinct handled/unhandled dashboard classification until backend owners confirm its representation**. Keep both SDK capture modes regardless. If the UI distinction is promised at launch, its mapping becomes a launch gate; a guessed tag/field is not sufficient.

Also name one initial desktop toolkit/version/image and application reporting owner. Qualify advertised integrations rather than treating the entire research matrix as mandatory support for every server framework and UI toolkit.

## Empirical findings simplify, rather than expand, the design

### HTTP: select the simple public primitive

Use `BodyHandlers.ofInputStream()`, inspect status/needed headers, and immediately close the stream in guaranteed cleanup **without reading/draining/logging its body**. In the [26-child raw-server follow-up](../research_notes/Kotlin%20crash%20reporting%20architecture/http-response-premises.md#results-response-availability-and-immediate-close), fixed-length responses with no bytes and unfinished chunked responses exposed their status; direct blocking `send` also worked. Primary closes took 5–8,875 µs in this sample, peer EOF was observed before teardown, and next requests completed. This is supported by the installed 17/21 `ofInputStream` contract and cancellation-based close implementation ([versioned source cross-check](../research_notes/Kotlin%20crash%20reporting%20architecture/http-response-premises.md#versioned-source-cross-check)).

**No custom subscriber or separate body timer framework is justified merely to ignore the body.** Retain pending-header timeout/cancellation and SDK lifecycle ownership. A completed response future cannot substitute for closing its body; pending cancellation and returned-stream ownership need a tested race-safe handoff. Neither close duration nor peer EOF proves synchronous termination of every internal task. Keep physical reservations until the callable actually returns; do not market hard-real-time close or process-exit delivery.

### Kotlin: useful narrow success, not an SDK support certificate

The [generic fixture](../research_notes/Kotlin%20crash%20reporting%20architecture/kotlin-premise-experiments.md#2-observed-results-and-bytecode-evidence) demonstrated Kotlin 2.1.20 consuming a 2.2.21-produced library with default metadata `[2,2,0]`, without bypass flags, and running on installed 17/21 with the tested stdlibs. Duration/named/default calls and simple omitted-versus-null snapshots worked. Adding a defaulted function parameter broke unrecompiled callers; adding the independent builder property did not break that fixture.

This supports testing the proposed 2.1.20 floor; it does **not** verify the SDK/Gson transitive graph, Gradle resolution, public event types, nested context ownership, Java ergonomics, or an eventual published SDK. Keep the candidate language/API 2.2 and stdlib 2.2.21 rather than changing them solely because the tiny fixture also ran with stdlib 2.1.20. Compiler-process coroutines/reflect dependencies in that experiment are not required SDK runtime dependencies.

### Final factory signatures are distinct

The refreshed report now explicitly selects this nonconflicting shape:

```text
final class RaygunClient private constructor(config: ClientConfig)
fun RaygunClient(apiKey: String,
    configure: ClientBuilder.() -> Unit = {}): RaygunClient
```

`ClientConfig` is internal; the top-level function reaches the private constructor through an internal companion creation entry. The constructor takes one full-config argument; the factory takes key plus builder lambda. Thus they do not have identical signatures. This is verified at the planning-signature level, not by compiling the SDK. Do **not** give the constructor the same `(String, receiver-lambda)` signature as the factory, even if private: the Kotlin experiment's identical-signature negative control failed. Preserve the selected factory's facade/name/default descriptors across releases; test actual calls before freezing ABI. No public HTTP/Gson/coroutine/provider types are needed.

### Remaining contradictions

**No substantive architecture contradiction remains.** Draft 7's ownership/overflow/filter errata are incorporated. The concurrent evidence integration also resolves the three carry-forwards checked here:

- Proposal “Provisional JVM baseline” / requirements / index now distinguish **generic empirical success from unexecuted actual SDK artifact qualification**, and separately account for 48 Java child invocations and the Kotlin runtime combinations. Keep that distinction.
- The status-only candidate now explicitly uses input-stream close without reads, rejects drain/custom-subscriber machinery, and retains real SDK cleanup/handoff gates. Do not reinterpret those gates as a requirement for another body timer framework.
- The public API sketch now specifies distinct private full-config constructor/public builder-factory signatures and an internal creation entry. Compile that exact shape in Ticket 1 rather than substituting an identical-signature constructor.

## Minimal repository/build/publishing design

Proposed paths only; none are created by this review:

- Root `settings.gradle.kts` and `build.gradle.kts`, a checked-in verified Gradle wrapper, and **one root JVM artifact** named `raygun4kotlin`. Use Kotlin JVM, `java-library`, and `maven-publish`; no convention-plugin project, engine plugins or KMP module. Candidate versions remain Gradle 8.14/KGP 2.2.21/Gson 2.14.0, subject to actual resolution.
- JDK 17 toolchain and JVM target/API access, explicit Kotlin API mode, language/API 2.2, accurate JVM variant 17. Public Duration supplies stdlib API; Gson remains implementation-only, but its transitives are not hidden from consumers. Record the full graph, licenses and unexpected dependencies; no coroutines/reflect/OkHttp runtime by default.
- `src/main/kotlin/com/raygun/crashreporting/` for API and private `internal/` packages; package name is a proposed convention, not an already approved coordinate. `src/test/` holds unit/local-server/child-JVM fixtures. Add shared test-fixtures infrastructure only if genuinely reused. No toolkit/runtime dependency merely to compile examples.
- `samples/cli/Main.kt` demonstrates configuration, identity, manual capture, opt-in hook and orderly flush/close; compile it as an isolated consumer fixture. Add only the selected desktop application's packaging fixture when testing that support claim. Consumer fixtures are not additional published SDK artifacts.
- One Maven publication from the JVM component, sources and repository-required documentation artifacts, accurate POM/module metadata and truthful SDK version. Test a file repository under `build/` with separate consuming builds—not composite substitution or a shared `mavenLocal` workaround. Maintainer confirms Maven group, release identity, credentials/signing and repository requirements before **separately authorized** publication. No publishing now.

## First three engineering tickets

### 1 — Bootstrap and qualify the selected baseline (6–12 hours)

**Paths:** root Gradle files/wrapper; `src/test/resources/consumers/`; small contract fixtures under `src/test/`. No production sender yet.

**Contract:** one JVM artifact/graph; distinct factory/constructor; idiomatic named/default/Duration calls and omitted/clear/override intent. Resolve the declared Gson/stdlib graph, not just cached compiler jars. A minimal contract fixture can precede SDK behavior; never return fake `ACCEPTED` from a stub to make it pass.

**Tests/exit evidence:** wrapper/build succeeds on JDK 17; generated JAR/POM/module metadata and dependency tree; class version 61 and no newer-JDK API use; isolated Kotlin 2.1.20 and producer-matched consumer compilations with no metadata skips; pinned newer consumer lane chosen; constructor conflict negative control; descriptor/API baseline. Produce a qualification result explaining what is still only a fixture. Actual SDK consumption is rerun after Ticket 2 and before launch. Gradle version output alone is not a build result.

### 2 — A useful manual vertical slice (18–30 hours)

**Paths:** `src/main/kotlin/com/raygun/crashreporting/{RaygunClient,ClientBuilder,ReportContext}.kt`; private full configuration/snapshot/wire/HTTP files under `internal/`; corresponding tests and `samples/cli/Main.kt`.

**Contract:** real owned capture → shared field policy → optional manual filter → revalidation/encoding → finite admission → one local transport attempt. Include message/original frames/release, user inherit/clear, string tags and supported nested values; enforce deterministic normalization and final-byte rejection. Admission is not delivery. Implement status-only HTTP/close on every status. This checkpoint's single-attempt behavior is internal, not the final reliability contract.

**Tests/exit evidence:** independently asserted local JSON fixtures, not encoder-decoder self-agreement; cause cycles/Unicode/final 119,999/120,000/120,001 bytes; field omission before/after filter and drop/throw outcomes; context mutation/invalid overrides/no request bleed; raw-server incomplete-body/status/redirect/timeout cases on actual transport; sample and actual artifact consumers compile/run. The sample uses the manual-only checkpoint here; enable its hook example in Ticket 3, never pretend an unsupported option works. Record payload bytes/status/outcomes and cleanup, never real keys. Backend ambiguities do not block known-location mapping; unknown representations remain explicitly gated.

### 3 — Complete ordinary lifecycle and required unhandled opportunity (24–42 hours)

**Paths:** private `OrdinaryDelivery.kt`, `ClientLifecycle.kt`, `UnhandledCapture.kt`; reuse snapshot/wire/HTTP; add focused child-process and deterministic scheduler/latch fixtures under `src/test/`. Implement ordinary lifecycle first, then hook ownership/daemon/handoff; each substep retains the working manual slice.

**Contract:** existing three-attempt/30-second ordinary policy, ready selection, pending-at-entry flush and logical nonblocking close; independent one-shot hook with two-second added wait, exclusive same-SDK installation and once-only predecessor handling. No SDK UI recovery, forced exit, thread replacement, global observer or heuristic deduplication. Keep diagnostics bounded/off delivery callbacks; no public scheduling knobs.

**Tests/exit evidence:** retry exhaustion/age/capacity and reordered captured-set flush; empty-before-busy and waiter detachment; pre/post start-ticket close, late cancellation handle and callback-reentrancy cases; healthy competing owner/rollback/newer foreign handler; null/per-thread/group/Future exclusions; prior throw/exit/reentry; blocked accessor, offered/claimed cancellation, busy/expired hook and real-return slot release. Actual sender must allow a fast hook request while ordinary I/O is stalled. Forked main-failure delivery and continuing-worker fixtures measure hook wait, predecessor duration and callable lifetime separately. Both manual and opt-in unhandled must pass before any launch candidate; future cancellation flags alone are not exit evidence.

## Evidence ledger and launch proof

| Evidence actually available | What remains executable later |
| --- | --- |
| **22 Java premise children:** Temurin 17.0.21.1+2/JBR 21.0.11+10-b1163.116; 20 exit 0, two deliberate main exit 1; dispatch, Future retention, process lifetime, Throwable identities, redirect and timeout/body distinction. | Actual SDK hook installation/fallback/delegation, queue/filter/identity behavior, two-second wait and physical ownership/lifecycle races. |
| **26 HTTP follow-up children:** all exit 0; raw flushed headers, no/unfinished body, all listed statuses, immediate close, pending cancellation and second-request availability. | Actual transport's race-safe cancellation/body handoff, TLS/redirect policies and stalled upload/DNS/header scenarios; HTTP/2 or advertised resource/isolation behavior. No universal cleanup bound was established. |
| **Generic Kotlin compiler/consumer and ABI experiments:** actual 2.1.20 consumption of tested 2.2.21 output; positive Duration/DSL/presence cases, expected naming failure and two expected `NoSuchMethodError` controls. Gradle 8.14 version command only. | Real Gradle/plugin/dependency resolution and SDK artifact consumers, default-call/ABI replacement, graph/strict-pin conflicts, public Java usability and desktop image. Patched 17/21 plus selected current-LTS lane (25 if claimed) need actual SDK checks. |
| **Pinned provider/JDK/framework/ingestion source research**, cited through the report and notes. | Selected server/desktop execution, packaging with `java.net.http`, genuine routing/grouping and privacy acceptance. Source seams are not integration support. |

**Backend confirmation / separately authorized fixture set:** truthful Kotlin client identity/routing; expected group relations under the selected hasher; truthful unknown-line/native/frameless representation including causes; recursive message/filename omission acceptance. Add handled/unhandled UI mapping only if promised. Keep live ingestion, local JSON and UI/grouping as separate evidence. 201/202 discrepancy, KB units and throttle details remain parallel clarifications, not a reason to suspend implementation or invent an official ingestion schema.

**Local launch work:** rerun actual artifact consumption/ABI, SDK adverse interleavings, selected framework/coroutine ownership controls and chosen desktop bundled-image/quit path. Publish only qualified claims. Document volatile loss/possible duplicates, privacy defaults/opt-outs, host-handler limits and shutdown ownership. Assign security/dependency, release and support owners. The remaining hardest area is handoff/accounting under real cancellation and close—not another architecture narrative.

## Effort assumptions and follow-up order

Ranges are **engineering effort**, assuming one experienced Kotlin/JVM library engineer, accessible caches/CI, one selected desktop stack and server ownership fixture, no legacy-JDK pivot, no native/KMP work, and an available backend counterpart. Six productive hours is one engineering day; parallel staffing does not automatically halve elapsed time.

| Work | Preliminary effort |
| --- | ---: |
| Tickets 1–3 | 48–84 hours |
| Actual artifact/ABI, selected application-image and authorized backend qualification, docs/release preparation | 18–30 hours |
| Integration/rework contingency | 12–24 hours |
| **Memory-only launch-candidate planning envelope** | **78–138 hours (13–23 engineering days)** |
| Optional minimal desktop spool, if promoted: bounded private commit/restart replay, retention/consent/purge coordination and fault tests | **Additional 24–48 hours** |

Backend response/access waits, publication approval and unexpected platform failures are excluded elapsed delays, not promised away. Re-estimate after Ticket 1 and the first concurrency fixtures; if a premise fails, stop and review that bounded failure rather than declaring the range a guarantee. This replaces the report's unhelpful “XL >2d” shorthand for planning purposes, without editing it.

Order after a correctly scoped JVM candidate: **useful optional desktop recovery first; then concrete Android/Apple facade fidelity/privacy experiments; speculative JS/Native/Wasm expansion later.** Do not turn restart replay into a general delivery engine or infer durable acceptance from memory admission.

**Bottom line:** the main plan is ready for user review. Decide the floor/spool priority/UI promise, authorize qualification separately, and move uncertainty into executable tickets. No further broad architectural iteration, release approval, implementation, commit, external write, or two-hour active-work certification is supplied by this audit. Only this review file was written.

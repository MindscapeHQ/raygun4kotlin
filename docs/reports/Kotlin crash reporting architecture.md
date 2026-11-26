# Start Kotlin crash reporting with JVM

**Working release architecture with an authorized JVM prototype—not launch approval.** The [requirements record](../requirements.md) governs updated scope. [Prototype implementation findings](Prototype%20implementation%20findings.md) records actual behavior, local observations, gaps, and revised milestones; it takes precedence over older unimplemented/authorization-only statements.

**Ship an idiomatic Kotlin/JVM client with manual and opt-in unhandled reporting.** Include useful bounded messages, original filenames/frames, explicit user/context and application version. Use one ordinary sender with modest transient retry, plus an independent one-shot unhandled opportunity. Share normalization, declarative field privacy and an owned HTTP implementation. SDK-owned offline/restart persistence is in scope and implemented as an opt-in prototype. KMP is not needed for this iteration.

## Prototype delta

The repository contains a JVM prototype under `src/main/kotlin/com/raygun/kotlin` and CLI, JDK HTTP-server, Ktor CIO, and Swing samples under `samples/`. The build uses Kotlin/KGP 2.4.21, Gradle 9.4.1, explicit API mode, and JVM target 17. The SDK suite passes on JDK 17/21; isolated Kotlin/Java consumers pass local artifact resolution. Older consumer compilers remain unqualified; the 2.2/2.1 toy experiments below are historical only. Manual `Throwable` and explicit `ErrorInfo` capture, owned manual filtering/replacements, typed environment values, retry/flush/close, opt-in default-handler capture, and bounded startup replay exist. This is not a claim that the full release invariants below are implemented or qualified.

The API accepts the documented generic ingestion fields, including structured user/request/response, all 28 environment fields, millisecond breadcrumb timestamps, grouping keys, and explicit per-cause data/frame columns. Collection is application-supplied, not automatic. Management and symbol-upload APIs remain separate. The source contract distinguishes canonical fields from troubleshooting-only `response.statusDescription`.

Persistence binds a private single-owner directory to key, endpoint, and privacy policy; it stores atomically renamed sanitized bytes with bounds of 64 reports, 120,000 bytes/report, and seven-day file-modification-time retention. It provides no encryption or fsync/power-loss guarantee. Capture performs synchronous disk I/O outside the lifecycle monitor when persistence is enabled: **keep capture off UI/event-loop threads**. `awaitClosed` provides a bounded ownership-release observation after nonblocking close. API/ABI, lifecycle/platform qualification and real backend grouping remain open.

Current SDK checks include real child-JVM uncaught failures and 64 MB oversized-payload rejection; Ktor checks use actual CIO sockets, negative controls and SIGTERM shutdown. CLI handled/uncaught, deterministic two-process replay and headless Swing checks used only local dummy ingestion. Isolated Kotlin/Java consumers resolve the locally published artifact using module metadata and POM-only resolution. No keys were provided, no Raygun live requests ran, and nothing was published externally or committed. See the findings report for current counts and exact observation boundaries. The six-hour build pass starting at `2026-11-26T03:36:26Z` is in progress; elapsed time or scheduled checkpoints do not certify active work.

The remaining sections retain release design and historical rationale. API sketches, private invariants, and the acceptance matrix are targets, not an implemented-feature checklist. Older optional-spool, legacy-JDK, eventual-KMP, and implementation-authorization recommendations are superseded by this delta and the updated requirements; historical notes/audits remain unchanged.

### Decisions for review

Need, modern Kotlin/JVM, manual+unhandled capture, SDK persistence, and the bounded prototype build are established. The decisions below replace the earlier authorization and optional-spool choices:

| Decision | Recommendation and consequence |
| --- | --- |
| JDK floor | Keep **JDK 17+** for this iteration; Java 8/11 compatibility is explicitly unnecessary. Qualify the selected modern Kotlin/JVM consumers and packaged images. |
| SDK spool | Keep opt-in offline/restart persistence in scope; qualify storage ownership, consent/purge, retention, races, and truthful admission semantics. Do not move storage into a UI layer. |
| Backend UI classification | Do not promise a distinct handled/unhandled dashboard classification until confirmed. If promised, mapping becomes a release gate; both capture modes remain required either way. |

Read [call sites](#a-consumer-scenario-guides-kotlin-ux-validation), [public contract](#a-small-contract-separates-capture-from-delivery), [runtime boundaries](#capture-promises-stop-at-runtime-boundaries), or [implementation and evidence gates](#evidence-gates-turn-the-proposal-into-a-release). Select one initial desktop toolkit/image and application reporting owner before qualifying support claims.

## One JVM product keeps the first commitment testable

Customer **and** internal need, dissatisfaction with the Java provider, modern Kotlin-first UX, JVM first, both manual/unhandled capture and SDK-owned persistence are confirmed by the user. KMP is deferred. Android already has RG4Android in Kotlin. Do not reopen demand or present manual-only as a public launch. Existing providers vary in quality/completeness: evidence, not a parity standard.

The provisional backend is **one owned JVM HTTP implementation**, not a Java-provider dependency. Published `com.mindscapehq:core:4.1.1` DTO/null-error-constructor/setter/time/raw-send seams were verified statically against sources and principal binary descriptors, **not executed**. DTO assembly plus replacement transport is feasible without a broad rewrite/upstream release. It retains mainly mutable DTO/Gson value while Kotlin owns most desired behavior. A plain Java core client has no hidden queue/hook; per-send executor behavior belongs to servlet code. Disconnect-before-response is observed source order, not measured runtime failure. Reopen reuse for demonstrated maintenance/distribution savings, not a reuse-first label. Preserve notices/provenance for substantial MIT source reuse and applicable dependency licenses. ([Released reuse audit](../research_notes/Kotlin%20crash%20reporting%20architecture/java-reuse-gate.md))

Keep normalization, mapping, delivery and lifecycle as internal packages of one JVM artifact. No public backend/plugin/store hierarchy. SDK maintainers own compatibility/security/loss triage; backend owners approve ingestion interpretation; application owners choose framework reporting boundaries. Assign named owners before pilot.

### Provisional JVM baseline

Choose **patched JDK 17+, built-in `java.net.http`, internal Gson explicit tree/strict writer and blocking core without coroutines**. This reduces transport dependencies, not customer reach evidence: deployed 8/11 applications are excluded, including desktop bundles needing repackaging. JDK 17 documents interrupt/future cancellation (introduced in 16), but lacks public client shutdown until 21. Neither cancellation nor timeouts prove physical termination. Use finite connect/request/SDK budgets, redirects off and bounded body cancellation/closure; discarding a body still may wait for its end. Qualify two-lane isolation and cleanup on 17, not borrowed 21+ APIs.

**Status-only HTTP candidate:** use `BodyHandlers.ofInputStream()` → obtain status → immediately close the stream **without reads**, using `try/finally` that attempts body close on every path. No `discarding()`, drain or custom body-subscriber framework. Before headers, retain request/connect/SDK budgets and pending-operation cancellation; after headers, close the returned body, not its already-completed response future. Cleanup failure is diagnostic, not a reason to retry a known accepted status. [Response probes](../research_notes/Kotlin%20crash%20reporting%20architecture/http-response-premises.md) support this primitive, not a hard close/resource deadline. Actual SDK ticket, body-ownership handoff, cleanup and lane qualification remain open.

Java 8/11 reach is not required. Reconsider the transport only for a demonstrated failure of built-in timeout/lifecycle/isolation qualification, not a speculative legacy compatibility layer. No reflective/multi-release engine selector. Maintain patched JVM TLS as well as dependency security.

The table below preserves the historical baseline investigation, **not the prototype build target or consumer support policy**. The prototype upgrade target is Kotlin/KGP 2.4.21 with explicit API mode and JVM target 17. The implementation owner freshly checked the [official release history](https://kotlinlang.org/docs/releases.html), which identifies stable 2.4.21 released October 8, 2026. Generic 2.2/2.1 experiments do not qualify consumers of this SDK.

| Dimension | Candidate and proof needed |
| --- | --- |
| Producer/build | KGP/compiler 2.2.21, language/API 2.2, explicit API mode; Gradle 8.14/build JDK 17. Consumers do not inherit this wrapper/compiler. Both JVM bytecode/API restriction and published `org.gradle.jvm.version` must be 17. |
| Kotlin consumer | A generic 2.1.20 consumer accepted 2.2.21-produced metadata 2.2 without bypass flags. Actual SDK/artifact consumption remains untested. Keep candidate declared stdlib 2.2.21 (2.2+ for planned API 2.2); the toy's lower-stdlib success does not establish future SDK support for 2.1. This is not a Native/KMP compiler promise. |
| JSON/runtime graph | Gson 2.14.0 tree/writer, explicit fields/null/numbers and capped sink; no arbitrary-object/Throwable reflection or handwritten escaping. Candidate graph includes stdlib/annotations and Gson's declared error-prone annotations—not just two JARs. No OkHttp/Okio/coroutines/reflection/serialization runtime required. |

Publish accurate POM/module metadata; `implementation` does not hide transitives/conflicts. Internal kotlinx.serialization remains a valid alternative if maintainers demonstrate simpler fixed wire mapping, not a KMP prerequisite or public plugin requirement. Pin versions only after resolution, oldest-consumer and binary-upgrade checks. [Compatibility evidence](../research_notes/Kotlin%20crash%20reporting%20architecture/jvm-compatibility.md) proposes Java 8/OkHttp/suspend; this report deliberately follows Oracle's smaller 17/blocking baseline instead.

### A consumer scenario guides Kotlin UX validation

Direct Java `send(Throwable)` leaves bounded capture/privacy, scheduling, response interpretation and lifecycle largely to the consumer. Kotlin should make ordinary reporting concise without requiring knowledge of queues or transports. These are **proposed, unimplemented and uncompiled sketches**, not measured consumer preference. Application functions/settings/logging and `seconds` imports are illustrative.

```kotlin
// Server: one application-owned client, explicit request-local identity.
val raygun = RaygunClient(settings.key) {
    release = settings.version
    captureUnhandledExceptions = true
    defaultContext { tag("invoice-service") }
    onDiagnostic = { log.warn(it.message) }
}
fun handleInvoice(user: String?) {
    try { loadInvoice() }
    catch (cancelled: CancellationException) { throw cancelled }
    catch (failure: Exception) {
        raygun.capture(failure) {
            userId = user // Explicit null means no user, not inherit.
            tag("invoice.read")
            customData = mapOf("operation" to "read")
        }
        respondWithError() // Handles the failure; do not report then rethrow.
    }
}
// Orderly shutdown after producers stop; off request/UI/hook threads:
if (!raygun.flushBlocking(2.seconds)) log.warn("Flush did not confirm delivery")
raygun.close()
```

```kotlin
// Desktop: fixed/single-account context also applies to unhandled events.
val raygun = RaygunClient(settings.key) {
    release = appVersion
    captureUnhandledExceptions = true
    defaultContext {
        userId = consentedAccountId // Optional, supplied by the application.
        tag("desktop")
        customData = mapOf("channel" to "stable")
    }
    // includeExceptionMessages = false // Stricter collection if needed.
    // includeSourceFileNames = false
    // persistenceDirectory = appData.resolve("raygun") // Opt-in SDK storage; capture off UI threads.
}
fun showImportFailure(failure: Exception) {
    raygun.capture(failure) { tag("import") }
    showErrorDialog("Import failed")
}
// Off the UI thread during normal shutdown:
raygun.flushBlocking(2.seconds)
raygun.close()
```

The default hook cannot observe errors consumed by a server framework, UI toolkit or `Future`. Integrate at that framework's documented boundary. Desktop `main` exit and UI event-loop failure require separate qualification. A fixed desktop identity is application-chosen, never generated; server clients should not store request identity in default context. For changing accounts, omit user from defaults and pass identity per event. **Per-event clear does not clear hook defaults.** Changing automatic identity requires a chosen context strategy/client replacement, which can fail while old hook work is stuck; no mutable global user is added.

## A small contract separates capture from delivery

### Proposed public API and observable meaning

Names/signatures/defaults throughout are **SDK proposals, not existing APIs or verified Raygun requirements**. Prefer a final instance, required key outside a receiver-lambda DSL, frozen configuration and per-call context. No mandatory singleton, public coroutine scope, serializer/HTTP types, evolving public data classes or inline privacy logic. Preserve named-argument/default-call ABI with old compiled-consumer tests. ([Kotlin API research](../research_notes/Kotlin%20crash%20reporting%20architecture/kotlin-api-design.md))

```kotlin
class RaygunClient private constructor(config: ClientConfig) { // Internal full config.
    fun capture(error: Throwable, context: ReportContext = ReportContext.Empty): CaptureResult
    fun capture(error: Throwable, configure: ReportContext.Builder.() -> Unit): CaptureResult
    fun flushBlocking(timeout: Duration): Boolean
    fun close() // Idempotent, nonblocking; never a flush.
}
fun RaygunClient(apiKey: String, configure: ClientBuilder.() -> Unit = {}): RaygunClient
```

Signature sketch only: the public function uses an internal companion creation entry to reach the private constructor. Keep constructor/factory parameter signatures distinct; identical signatures conflict even with a private constructor. Generic probes support the class-named DSL shape, Duration/default/named calls and additive builder properties—not this SDK API. Preserve old binary entry points: adding a defaulted function parameter broke both old explicit and default callers in the [Kotlin experiments](../research_notes/Kotlin%20crash%20reporting%20architecture/kotlin-premise-experiments.md).

`capture` waits for neither network nor capacity. It takes an owned bounded snapshot, applies shared field policy and any optional `beforeManualSend`, recopies/revalidates/encodes, then atomically admits immutable sanitized bytes or rejects. Its `ACCEPTED`, `IGNORED` and `REJECTED` categories mean volatile admission, deliberate filtering and no admission—not delivery or durable storage. Routine calls need not branch. Snapshot time is **invocation time**, not original throw time; saved exceptions may be reported hours later. Accessors/caller code can block, so there is no hard call-latency promise or atomic view of a concurrently mutating graph.

Configuration/context lambdas run once on the caller; invalid configuration and builder exceptions are caller failures. SDK capture failures and filter rejection instead produce nonthrowing admission outcomes, without claiming arbitrary VM/OOM recovery. An optional filter sees bounded event values, not live throwables; its invalid/oversize output rejects rather than undoing privacy. Reapply field policy/ownership after transformation, never re-enrich. **`beforeManualSend` is manual-only**; unhandled data follows the declared shared policy and never secretly bypasses an all-events callback. Safe best-effort diagnostics explain rejection/network issues without payloads, keys or arbitrary HTTP exceptions.

Proposed optional callback type: `beforeManualSend: ((ManualEvent) -> ManualEvent?)?`. `ManualEvent` is an SDK-owned immutable value exposing capture time, bounded `ErrorSnapshot` (class/message, leading frame values and cause) and effective `ReportContext`; no Throwable/provider DTO or live mutable container. Return the supplied event to continue or null to drop (`IGNORED`); a throwing callback or invalid/oversized returned event yields `REJECTED` with a safe diagnostic. No rerun or restoration of removed fields. A minimal drop example, inside configuration:

```kotlin
beforeManualSend = { event: ManualEvent ->
    if ("expected-validation" in event.context.tags) null else event
}
```

This is a proposed value/result contract, not compiled API; no callback registry, serializer/plugin surface or separate transformation framework is needed.

### Context and collection defaults

Freeze a small `defaultContext` at construction. Per-report values produce one effective context, not a mutable scope tree:

- `tag(String)` adds a string; effective tags are a stable first-occurrence union of default and report tags. Wire tags remain an **array of strings**, never key/value objects or an invented namespaced encoding.
- `customData` accepts ordinary finite numbers, strings, booleans, null, lists and nested string-keyed maps. Replace matching default keys **at the top level**; preserve other default keys, never recursively merge. Null is an explicit JSON value. An invalid overriding entry is omitted without restoring the overridden default. No reflection, arbitrary `toString`, custom numbers or object serialization. Omit invalid optional subtrees with bounded value-free diagnostics, retaining valid siblings/the exception; final byte limits still apply.
- Optional `userId` maps to Raygun's explicit user identifier. A builder that never assigns it **inherits**; assigning nonblank text **replaces**; assigning null **clears**. Track assignment privately, with no new public scope hierarchy. Blank is invalid, not an anonymous ID; reject invalid construction rather than accidentally inherit. Default context has no parent, so omitted/null means no user. `ReportContext.Empty` inherits defaults. The hook uses only the frozen default context, never a last request's state.
- Deep-copy supported values; builders are confined, not thread-safe reusable objects. Concurrent source mutation is unsupported; post-construction mutation cannot change queued bytes. No automatic user/device IDs, IPs, hostname, requests, breadcrumbs or source-file contents.

Preserve the private user-assigned bit in immutable contexts. Do not copy an unresolved nullable getter (`userId = anotherContext.userId`): an inherited null can become explicit clear. Consumer tests must cover this distinction, not add a mutable global user to avoid it.

**Collection warning:** bounded exception messages and original `StackTraceElement.fileName` strings are included by default on both paths; they may contain personal/business data or unusual path text. Shared `includeExceptionMessages = false` and `includeSourceFileNames = false` omit those fields recursively, not copies deliberately supplied in allowed tags/custom data/user fields. There is **no universal content scanner**. Do not read source files, infer paths or claim supplied filenames are safe basenames; no automatic basename transformation. Type/class/method strings can also be sensitive; omission controls must permit a stricter profile. Minimize explicit context. Upload policy does not sanitize predecessor/application stderr.

`release` maps to app version: absent/null omits it; supplied blank is a configuration error. No inferred version/identity. SDK identity is separate. Explicit **manual cancellation is reportable**; automatic `CancellationException` is ignored. Examples rethrow routine cancellation, do not introduce `runCatching` tutorials that swallow it, and require no extra escape API.

### Flush and close are small lifecycle operations

`flushBlocking` captures the bounded set of admitted ordinary/replay events **pending at entry**, excluding preparing calls, later admissions, unadmitted disk records and the independent hook job. Evaluate **empty-set success before busy**. Otherwise true means all members obtained service acceptance within the wait; false means **delivery was not confirmed**: failure/discard, timeout, interruption, close cancellation or another active flush. A later empty flush may be true after earlier terminal loss; this is not historical success, a sequence-prefix assertion or dashboard visibility. Waiting does not drain future work. Timeout/interruption detaches only the waiter; restore interruption, not cancel delivery.

Retryable attempt failure leaves its event pending and does not fail flush; acceptance satisfies that member, terminal expiry/exhaustion fails it. Call off UI/request/hook threads, after stopping producers, then close. Core uses a blocking JVM wait with no required coroutines dependency. A future optional suspend adapter needs explicit `kotlinx.coroutines` dependency and cancellable waiter registration/detachment/timing; merely wrapping blocking work in `Dispatchers.IO` is insufficient. No dependency-free cancellation machinery is promised.

`close()` logically deactivates admissions/hook and new start authorizations, then requests best-effort cancellation without draining, joining or synchronously calling blocking dependency close. Claimed attempts can still transmit; cleanup can linger. It is not heap erasure, remote recall or proof every task stopped. A new hook-enabled client **fails explicitly while the old capture callable is stuck**; a manual-only client can still operate. Do not silently restart a daemon or claim restored coverage.

## Ingestion needs explicit mapping and bounded delivery

Raygun ingestion is JSON over HTTPS `POST https://api.raygun.com/entries`, `X-ApiKey`. Its public contract is **prose plus annotated example, not an official generated schema**. The genuine v3 management/symbol OpenAPI does not specify `/entries`. Use SDK-owned wire mapping/golden fixtures, not management models or an “official ingestion client” claim. ([Contract research](../research_notes/Kotlin%20crash%20reporting%20architecture/api-contract.md); [ingestion reference](https://raygun.com/documentation/product-guides/crash-reporting/api/))

Implement the published known-location payload now. The [small and nested-cause illustrative payloads](../research_notes/Kotlin%20crash%20reporting%20architecture/ingestion-conformance.md#illustrative-payload-fixtures) are independently derived **unverified planning fixtures**, not official schema, compiler-output evidence or executed backend results. Independent JSON assertions, authorized ingestion and UI/grouping are three different proof tracks.

| Input | Wire mapping |
| --- | --- |
| Manual invocation/hook observation time | `occurredOn`, UTC ISO 8601 `Z`, unchanged on retries/replay; neither necessarily knows throw time. |
| Original outer exception/causes | `details.error.className`, bounded `message`, original `stackTrace`, cause projection through `innerError`. Do not replace outer error with deepest cause or fabricate `"null"`. |
| Original frames | `className`, `methodName`, `fileName`, numeric `lineNumber`; first frame highest. Preserve unknown/native provenance, never invent throw sites. Omission/frameless/sentinel edge cases need confirmation. |
| App/SDK versions | `release` → `details.version`; truthful library name/version/URL → `details.client`, derived from SDK release metadata. |
| Effective context | `userId` → `details.user.identifier`; tags → `details.tags`, e.g. `["desktop", "import"]`; custom values → `details.userCustomData`. No implicit anonymous identity. |
| Capture origin | Internally `Handled`/`UnhandledLanguage`, mapped only to backend-approved representation; `UnhandledException` string tag is a candidate, not proof of classification. Never assume process death. |

Grouping stays server-owned with original frame provenance; overrides are deferred. Client-identity routing/grouping effects are hypotheses, not a known `client.name` algorithm. Verify agreed fixtures under the selected hasher; different type/location need not always create a different group. Truncation/privacy can change useful evidence and potentially grouping; measure, do not infer. User/message/file/version fields are documented basics, not discoveries awaiting a new schema. Precise null/unknown/grouping edges remain open.

### Ordinary retry and independent crash delivery

Use one ordinary sender that selects **ready** events, not strict FIFO across delayed retries. Proposed default: **at most three total SDK attempts within a 30-second age budget from capture invocation**, including preparation/queue age. Short jittered waits (initial proposals: uniform 0–1 second, then 0–2 seconds) never extend that age; request timeout is clipped to remaining age. The budget limits authorization/waiting, not stalled task/socket lifetime; a previously claimed ticket retains the transmission exception below. Retain delayed events within existing capacity, allowing newer ready events through. No retry worker per event or caller-selectable policy framework. Age expiry/attempt exhaustion is terminal loss; no durability is implied.

| Outcome | Ordinary path | Unhandled opportunity |
| --- | --- | --- |
| Completed candidate `{201, 202}` | SDK policy treats both documented statuses as service acceptance, without mandatory body parsing; stop. Resolve prose conflict without blocking implementation; not all 2xx. | Same classifier; acceptance is not later UI processing. |
| Transient network failure or `5xx` | Retry within count/age limits, including ambiguous transmission with duplicate warning. Certificate/security/configuration failures are terminal, not retryable network outages. | At most one attempt, no backoff or manual backlog drain. |
| `400`, `403`, `404`, `413`, `429` | Terminal for this policy; no unchanged resend, redirects with keys or rapid quota loops. `429` may mean plan/quota exhaustion. | One terminal/ambiguous result, no retry. |
| Unexpected 2xx/redirect/other status | Not assumed success or transient; terminal diagnostic. | Same. |
| Timeout/disconnect/cancellation | `FailedBeforeSend` only if no transmission is proven; otherwise `Ambiguous`. Lifecycle cancellation does not schedule retry. | Same uncertainty; never call timeout accepted. |

All attempts reuse sanitized immutable bytes/time, not throwable rereads or filter reruns. Possible acceptance followed by a lost response means a retry may duplicate; no ingestion idempotency contract is established. Disable hidden transparent retries where possible: limits describe **SDK attempts**, not guaranteed physical socket/packet counts. Certificate verification, finite timeouts, bounded response handling and no key-bearing redirects are required on both lanes. ([Retry decision and limits](../reviews/oracle-draft-4.md#priority-2-choose-a-realistic-loss-policy-one-shot-is-a-product-tradeoff-not-the-definition-of-simplicity))

### Short internal invariants

These are implementation obligations, **not public permits/dispatcher settings**. Detailed static counterexamples remain in the [Oracle review](../reviews/oracle-draft-4.md).

1. **Owned capture:** iterative identity traversal; preserve outer error and visit direct causes before optional suppressed branches. Keep leading original frames; truncate selected strings at valid Unicode/UTF-8 boundaries. Stop repeated identities/cycles without invented causes; retain safe known-omission/truncation counts, not guessed totals from unvisited graphs. Omit wire suppressed summaries until agreed. Initial private budgets: 32 nodes/depth 16, 128 frames/node/512 total, 8 suppressed edges/node, 4,096 UTF-8 bytes/string; custom depth 8/256 nodes/16,000 bytes. Selected accessors read once/node, no full rendering. Accessors can allocate/block; only SDK traversal/retained output is bounded. If structurally bounded valid output still exceeds **120,000 final encoded bytes, reject before admission** with safe diagnostic. No adaptive trimming subsystem, filter rerun, restored data or policy widening.
2. **Admission/space:** capture → shared policy → optional manual transform → owned revalidation/policy/encoding → atomic lifecycle/generation/capacity admission. Reject stale filter generations at return/admission; no locks around user code. Private finite preparation capacity cannot consume the independent hook reservation. Proposed final payload cap 120,000 encoded bytes (not Raygun's verified interpretation of “128 KB”). Proposed ordinary capacity: 64 events/4,000,000 bytes including retries/in-flight; reserve one separate 120,000-byte hook event, **4,120,000 retained event-byte total**. Preparation/context are separately bounded; these numbers do not bound raw referenced throwable graphs, VM/accessor allocation or transport buffers.
3. **Logical start tickets:** under short coordination, reject or claim/register an in-flight ticket with generation/deadline; invoke transport outside locks. Close/expiry cancels unclaimed work and marks claimed tickets cancelled. A cancellation handle published later immediately receives recorded cancellation; completion before publication cannot resurrect accounting. Recheck cancellation before invocation to reduce the window, not to claim atomic transmission. **A ticket claimed before close/expiry may invoke/transmit afterward, even if no bytes previously left.** Never invoke network/cancellation callbacks/user code under locks. Disk commit/purge needs a separate real critical section; a request ticket does not authorize a late rename.
4. **Unhandled slot:** private `offered → running → returned`; rejection/cancel-before-start may remove only offered work. Worker claim is atomic; once running, only actual task exit releases reservation. A worker losing to cancellation never executes the removed job. Future cancelled/done flags are not proof of return. One active SDK attempt per lane; shared HTTP must not serialize the hook behind ordinary network work. No replacement capture daemon while its callable is blocked; underlying cancelled I/O/resources may linger. Qualify transport resource bounds separately, not “exactly two sockets/tasks.”
5. **Close/install/flush:** one active same-SDK hook owner per cooperating ownership domain; validate/prestart before publication, fail/roll back unsuccessful construction without overwriting existing/newer handlers. No blocking dependency `close`, join or cancellation listener under locks; defer cleanup through existing bounded ownership. Pending flush captures actual bounded membership/counters, not a completion prefix under reordered retry; empty precedes busy, no historical ledger. Callback-free logical deactivation does not certify physical quiescence.
6. **Diagnostics:** only if configured, one small bounded best-effort dispatcher; coalesce/rate-limit/drop notices, isolate callback failures/reentrancy. No payload/key logging, lossless stream, hook/sender/completion-thread user callbacks or replacement threads for a blocked sink. Diagnostics cannot block delivery/accounting.

## Capture promises stop at runtime boundaries

Compilation, explicit capture, unhandled observation, native fatal recording, delivery and symbolication are separate capabilities. A compiling Kotlin artifact or posted JSON cannot establish all of them. This matrix is proposed scope, **not tested support**. ([Target evidence](../research_notes/Kotlin%20crash%20reporting%20architecture/kotlin-targets.md))

| Runtime | Position and evidence gate |
| --- | --- |
| JVM server/CLI/desktop | Launch: manual plus opt-in default hook, provisional JDK 17+. Qualify vendors/updates, consumers, frames/grouping and lifecycle; no VM-abort/native-fault promise. |
| Android managed Kotlin/Java | Existing Kotlin RG4Android; eventual facade candidate. Prove device lifecycle/privacy/storage ownership, minSdk and R8 mapping, not just JVM tests. |
| Android NDK | Separate native recorder/signal/symbol/device crash-restart gate; not covered by managed exceptions. |
| Kotlin/JS browser | Deferred provider bridge assessment: arbitrary rejection values, late handlers, cross-origin redaction, CORS/CSP/storage permissions, production source maps. No renderer-crash/unload-delivery promise. |
| Kotlin/JS Node | Independent version/flags/module/source-map/termination gate; async fatal HTTP may never finish. Not browser support. |
| Native Apple mobile/desktop | Concrete RG4Apple/KMP direction; prove Kotlin stack/causes, `@Throws` boundaries, hook/duplicate ownership and image UUID/dSYM. An `NSException` wrapper alone loses original Kotlin location. |
| Native Linux | Deferred architecture/libc/host, language-hook, async-signal-safe recorder and ELF/build identity/backend-symbol gate. Not Apple support. |
| Native Windows | Deferred MinGW/runtime/symbol acceptance; do not infer PDB or ARM64 from JVM desktop. |
| Wasm-JS browser/Node | Separate host/toolchain/exception-versus-trap/frame/backend mapping gates. JS source maps do not establish Wasm symbolication. |
| Wasm-WASI | No launch support; named demand plus host networking/filesystem/exit-recording/symbol proof required. No assumed Native hook. |

Compose is packaging, not another crash runtime. Raw native signals cannot safely run ordinary Kotlin allocation/JSON/locks/HTTP: use validated platform recording and healthy-process import. Symbol uploads belong to release tooling with separate credentials; JS maps, Android mappings and native binary symbols are distinct. Never ship a v3 PAT in the runtime or conflate management and legacy symbol routes. Obfuscated JVM retracing/non-JVM symbolication remain outside launch claims. ([Symbols/grouping research](../research_notes/Kotlin%20crash%20reporting%20architecture/api-contract.md))

### Desktop and application lifetime boundaries

The [desktop audit](../research_notes/Kotlin%20crash%20reporting%20architecture/desktop-boundaries.md) supplies version-pinned examples, not universal toolkit certification. Core adds **no UI toolkit dependency or experimental handler default**. Application snippets observe one documented owner boundary:

| Host | Observation and lifecycle boundary |
| --- | --- |
| Main/CLI/server | Escaping main/default-chain failure is eligible; caught framework failures and retained Future results need explicit observation. A failed server worker need not end the process. Initialize before launch and keep the client application-owned. |
| Swing/AWT | EDT dispatch may forward to its handler and continue. `invokeAndWait` retains failure for its caller; SwingWorker requires completion/result observation. Returning bootstrap `main` is not GUI shutdown; close from the quit controller, not around `invokeLater`. |
| JavaFX | Application-thread dispatch may forward; constructor/init/start/stop failures have a distinct launch-wrapper boundary. Task failures require failure-event observation; consumed/logged render errors are not automatically observed. Initialize before launch, coordinate quit before `Platform.exit`; do not block the FX thread in `stop`. |
| Compose Desktop | Version-specific experimental window handler can observe selected events/render/effects, not every coroutine/retained Deferred or consumed Skiko render failure. Report then delegate to a rethrowing default can duplicate via JVM hook. No automatic decorator/dedup. Normal post-application cleanup requires a qualified path such as `exitProcessOnExit = false`. |

Stop producers, perform bounded flush **off UI threads** while services remain alive, then nonblocking close and application-owned exit. No SDK UI recovery/forced termination. Shutdown hooks are at most short best-effort application fallbacks, never UI-dependent delivery guarantees. Test actual bundled images, not just Gradle `run`: include `java.net.http` (Compose distribution setting `modules("java.net.http")`) and host UI modules; missing-module linkage cannot report itself. Native graphics aborts remain outside JVM capture. SDK persistence is explicitly in scope, independent of GUI branding; the prototype's synchronous disk-backed capture must also stay off UI/event-loop threads.

### Server exception ownership

The completed [server-boundary audit](../research_notes/Kotlin%20crash%20reporting%20architecture/server-boundaries.md) inspects Ktor 3.6.1 and Spring 7.0.8 source, not running framework integrations. **No additional SDK public API, framework dependency or plugin module is needed**: use ordinary manual capture with original throwable and bounded per-event context at one application reporting owner.

| Boundary | Application-owned observation |
| --- | --- |
| Ktor | Existing unexpected-error StatusPages responder, or one propagation-preserving CallFailed observer—not both. Inner recovery can hide errors; `unhandled` calls/status 500 alone are not throwable observations. |
| Spring MVC | Existing unexpected-error advice, or a tail resolver returning null after earlier resolvers decline. Resolved errors vanish from outer catches/afterCompletion; async redispatch and pre-MVC filters need their actual owner. |
| WebFlux | Observe terminal error signals at chosen responder/ordered handler, preserving original publisher error. Synchronous try/catch alone misses deferred errors; no extra subscribe/block/swallow, report-per-retry or response rewrite after commitment. |
| Executor/scheduled jobs | `submit` retains Future failures; ordinary `execute` may forward to thread handler. Observe once at task/result owner. JDK periodic failure suppresses later runs; Spring repeating policy may log/suppress/continue—preserve host scheduling behavior. |

Framework-unhandled **request** failure is neither thread/process death nor a backend classification. Never dispatch it artificially through the JVM hook. Preserve cancellation, expected business/4xx recovery and committed streaming responses; a 500 without throwable does not justify inventing one. Avoid direct capture plus route/logging recapture. No full request collection: copy only explicit allowlisted values, never retain request objects, bodies, credentials, raw URLs/query or arbitrary MDC. Graceful stop cuts off producers, allows bounded in-flight completion, flushes off request/event-loop callbacks while dependencies live, then closes under host lifecycle ordering. Research snippets remain uncompiled; actual engine/resolver/filter/retry/logging order needs zero/one/deliberate-two-owner negative controls.

### Future Android/Apple adapter gates

The completed [KMP seam audit](../research_notes/Kotlin%20crash%20reporting%20architecture/kmp-adapter-seams.md) establishes public source seams, **not working adapters**. Start future experiments against released Android **6.3.1** (minSdk 23, compileSdk 36, Java 17/language 2.2) and Apple **2.1.6**, not Android's beta/HEAD. Provider omissions call for targeted improvements, not parity construction:

| Seam | Android | Apple |
| --- | --- | --- |
| Bounded handled capture | High-level Throwable converter is recursive before callback; public raw-JSON enqueue helper permits bounded sanitized payloads but lacks a supported facade/receipt. | Public Objective-C `sendMessage:`/`storeCrashReport:` and frame/image DTOs are credible cinterop input; NSError/NSException convenience conversion is not original Kotlin fidelity proof. |
| Privacy/replay | Callback veto precedes new report cache, not anonymous-ID collection; initialization replays before later filtering. | Direct messages can be sanitized before storage; native recorder files exist before upload filtering, replay bypasses callback. |
| Outcomes/ownership | Process-global delivery, no facade flush/purge/uninstall receipt. | Shared recorder/state, no truthful common delivery/flush/purge; storage BOOL needs real write verification, causes lack typed `innerError`. |

Future tasks: compile `androidMain` plus Apple device/simulator consumers; use Pod-generated ObjC cinterop or explicit framework/`.def` first, checking selectors/nullability/blocks, linking/embed and exactly one Raygun/KSCrash copy. Resolve Pod/SwiftPM deployment-floor disagreement. SwiftPM import is **Alpha**, not default commitment or reason to raise today's JVM compiler.

Test original throw/catch sites, bounded cycles/causes and empty stacks. Android needs a supported sanitized bounded-message seam rather than permanent dependence on a worker helper. Apple explicit thread/frame/image construction must preserve original Native addresses, unsigned bits/order, image ranges/UUIDs and matching app/framework dSYMs on optimized devices; test cause representation with backend owners. Ordinary NSError/NSException conversion cannot substitute. Prove consent **before replay**, identity opt-out and privacy in raw recorder files as well as JSON. Request provider replay/lifecycle/storage-result/cause improvements only for promised capabilities; fatal hook ownership and follow-on native-report dedup need child-app tests, not guessed SIGABRT suppression.

Keep future common Throwable/context independent of JVM frames, HTTP/serializer types and Native experimental APIs. Inject one host-owned delegate; no shared sender/spool or new breadcrumbs scope now. A provider handoff is not service acceptance. JVM flush/purge and isolated-client guarantees remain platform capabilities; do not weaken them to force a common interface. These future gates do not block a correctly scoped JVM release.

### Required opt-in unhandled capture

`captureUnhandledExceptions` defaults false; true deliberately installs the process default and prestarts one dedicated daemon. Capture only errors **forwarded to that default**, not consuming per-thread/groups, caught framework failures or errors held in `Future`. No thread rewriting/global observer. The hook hands off observation time/deadline, original throwable and frozen defaults; extraction/encoding/HTTP happen asynchronously on the reserved worker, with isolation only after extraction. No manual callback, request lookup, flush, normal backlog or inline throwable rendering. Automatic cancellation/`ThreadDeath`/`VirtualMachineError` skips preserve host handling; ordinary exceptions/non-VM errors remain eligible. ([Hook design](../reviews/oracle-jvm-unhandled.md))

Proposed added wait: **two seconds** for handoff/wait, not prior-handler execution, stderr, scheduling pauses or stalled-worker lifetime. Busy drops promptly and delegates. Timeout/interruption expires unclaimed authorizations, requests cancellation of claimed work and restores interruption. A claimed ticket retains the transmission exception described above; late extraction cannot claim a fresh request/commit. One blocked accessor can occupy the daemon indefinitely; subsequent hooks drop busy. No forced thread termination/replacement or universal hard bound.

Delegate once in `finally` with original thread/throwable even after capture failure. A throwing/exiting predecessor is not retried and gets no extra fallback. A per-thread reentrancy guard returns from nested invocation without recapturing/reinvoking the predecessor; the outer call owns delegation. SDK workers never report/wait on themselves. Null predecessor uses direct baseline terminal printing, never ThreadGroup/current-handler redispatch or temporarily clearing the global slot. Inspected **OpenJDK 17/19 suppress explicit `ThreadDeath` printing; 20/25 print it**; validate selected supported runtime/vendors, not all vendors by assertion. Baseline stderr remains unsanitized host behavior.

At most **one active same-SDK hook-enabled client per cooperating SDK/classloader ownership domain**, healthy or stuck: no silent nested same-SDK hooks. Construction fails explicitly if already owned, permission-denied or visible installation verification fails. Validate/prestart before publication; unwind unsuccessful construction without disturbing the existing installation. Hook-disabled clients remain valid. Serialize cooperating install/close and record exact predecessor; independently loaded SDKs/uncoordinated foreign setters remain outside this coordination. Close marks inactive first, restores only if current and leaves newer handlers untouched; retained closed wrappers forward without capture. Reject replacement while old capture work is stuck; no watcher, chain surgery or replacement daemon. Never force `System.exit` or infer process death. Healthy child fixtures must deliver locally before dispatch/exit; actual crashes remain best effort.

Coroutine integration stays examples, no mandatory coroutine dependency/service-loaded handler/wrapper scopes. Root/supervised `launch` may reach its handler, children propagate, root `async` retains failure until observed; no universal deferred observer or logical-stack promise. Choose one owner; report-and-rethrow can duplicate through the hook. Preserve cancellation; no identity/time-window dedup heuristic. ([Kotlin exceptions](https://kotlinlang.org/docs/exception-handling.html))

### SDK offline/restart persistence

Persistence is in scope and the prototype implements opt-in sanitized storage before upload, a private exclusive directory, immutable destination/privacy binding, atomic rename, and bounded startup replay. See the findings report for actual limits and caveats. The following release requirements still need qualification: no raw throwable/key filenames/resolver; one replay attempt per retained record per launch outside the fresh-event retry loop; delete on confirmed acceptance/permanent rejection; retain transient/ambiguous records within finite retention. A cross-launch attempt cap is a design option, not an implemented prototype guarantee. Bound parsing/volume; corrupt/full/unwritable stores must yield truthful loss, not false durable admission.

Admission before commit remains volatile; restart visibility is not guaranteed power-loss durability. Offline main crashes, expired/busy jobs without a record can be unrecoverable. Failed deletion/ambiguous acceptance can duplicate. Expiration and consent cleanup must coordinate actual commits separately from request tickets; no late commit after successful purge, explicit incomplete cleanup if blocked. Define storage/consent interface before promoting this milestone. TTL is a retention ceiling, not outage tolerance; Draft 1's nine exponential waits from one second total 511 seconds, not seven days. No general retry/pause/credential engine is implied.

## Evidence gates turn the proposal into a release

### Observed standard-JVM premises

The [premise experiment record](../research_notes/Kotlin%20crash%20reporting%20architecture/jvm-premise-experiments.md) reports **22 isolated standard-JVM child probes**, on **Temurin 17.0.21.1+2** and **JBR 21.0.11+10-b1163.116**: **20 exit 0, two deliberate uncaught-main failures exit 1, no harness timeouts**. These are actual standalone Java observations, separately cross-checked with API/pinned or installed source—not SDK, Kotlin, toolkit/framework, ingestion or lifecycle qualification.

- Consuming per-thread/group handlers bypassed default; `submit` retained failure whereas `execute` forwarded and replaced its worker. Worker death did not kill main/process. Null-default `ThreadDeath` printing differed: absent on tested 17, present on tested 21, supplementing earlier versioned source evidence.
- Ordinary Throwables formed indirect cause cycles and repeated/shared suppressed identities. Array copies did not make the graph immutable; overridden/concurrent accessors remain untested.
- Default redirects were `NEVER`. Explicit NORMAL redirect across loopback ports forwarded **dummy `X-ApiKey`**, while stripping Authorization on these updates. This is not TLS/remote/POST/proxy qualification.
- A **200 ms** request timeout expired for delayed headers but allowed newly generated body data after 500 ms. `discarding()` remained pending after an external **800 ms** wait (803/801 ms observed); cancellation request did not prove physical cleanup. Timeout is not a body deadline.

These independently observed premises justify existing graph/hook/credential boundaries and sharpen bounded header/body cancel/close requirements. They do **not** prove the selected sender, lane isolation, hook installation/chaining, two-second wait, retry/flush/close races, resource termination, or backend semantics.

The [HTTP response follow-up](../research_notes/Kotlin%20crash%20reporting%20architecture/http-response-premises.md) adds **26 child JVMs, all exit 0, no harness timeouts**, on the same exact 17/21 runtimes. Raw loopback peers withheld headers or fixed/chunked body completion. Both blocking and async `ofInputStream()` returned status before EOF; immediate close without reads allowed peer EOF and subsequent progress. Cancelling an already-completed response future did not close its body. An independent second request on the **same client** progressed while the first unread stream remained open. This supports the status-only primitive, not SDK lane isolation, hard real-time bounds or complete resource reclamation. **22 earlier + 26 follow-up = 48 Java child invocations**, with separate scopes; none tests ingestion.

### Observed generic Kotlin premises

The [Kotlin mini-library experiments](../research_notes/Kotlin%20crash%20reporting%20architecture/kotlin-premise-experiments.md) used producer **2.2.21**, consumer **2.1.20**, metadata **2.2** accepted without bypass, and a lowered-2.1 comparison. **Eight runtime combinations** crossed those two producer settings, stdlib 2.1.20/2.2.21 and the installed 17/21 runtimes; these are not part of the 48 Java-probe count. Distinct-signature class-named DSL factory, Duration/named/default calls and explicit-null assignment-bit snapshots worked. A narrow replacement with an additive builder property preserved old callers; adding a defaulted function parameter instead reproduced `NoSuchMethodError` for both old explicit and default callers. Identical constructor/factory signatures failed compilation even with a private constructor.

These are generic API/ABI observations, not actual SDK deep-copy/merge, API-2.2-feature use or dependency-graph qualification. Lower-stdlib toy runs do not override the planned SDK's declared stdlib 2.2+ requirement. Compiler processes used JBR 21; no Gradle project/plugin/publication, Java-source consumer, actual SDK, coroutine/toolkit/framework or backend qualification ran.

### Implementation plan

The latest instruction authorizes a six-hour implementation pass, superseding stopping at the original prototype checkpoint. The historical readiness audit's human-hour forecast is superseded, not validated by this prototype. Build timing remains underway; no completion-duration claim is made here. Use the [revised milestones](Prototype%20implementation%20findings.md#next-milestones), with explicit evidence gates and no invented delivery dates.

The audit's [three engineering tickets](../reviews/implementation-readiness.md#first-three-engineering-tickets) below are historical sequencing, not remaining estimates or permission gates. A working prototype now spans all three, without completing their qualification obligations:

1. **Bootstrap/baseline:** the root JVM project, sample consumers and isolated local artifact/metadata checks exist; ABI upgrade and wider consumer qualification remain.
2. **Manual slice:** capture/context/wire mapping, owned immutable event/filter replacement and bounded transport exist; complete adverse privacy/ownership qualification.
3. **Reliability + required hook:** retry/flush/close, hook, and spool exist; qualify adverse interleavings, predecessor behavior, restart recovery, and independent delivery opportunity while retaining the working samples.

**Bootstrap outline:** one root JVM Gradle artifact `raygun4kotlin`, verified wrapper, Kotlin JVM/`java-library`/`maven-publish`; candidate toolchain/versions above. Keep API/private implementation and local/child-process tests in conventional source sets; compile a CLI sample as an isolated consumer. Test one JVM publication with sources/POM/module metadata in a file repository under `build/`, not composite substitution. Confirm coordinates, release identity/signing and owners before separately authorized publication. No KMP/convention-plugin/engine project now.

Then qualify actual ABI, selected application/bundled-image claims, persistence, and narrow separately authorized backend fixtures before launch. Android/Apple/KMP and speculative targets are deferred.

### Acceptance includes boundaries and negative controls

These are required **future SDK/integration checks, not executed**; isolated premise observations above are narrower evidence. Detailed interleavings are in [Oracle Draft 4](../reviews/oracle-draft-4.md); desktop, server and ingestion notes supply discriminating matrices without expanding core mechanisms.

| Area | Discriminating cases and expected evidence |
| --- | --- |
| Useful defaults/context | Manual/hook preserve bounded message/original file/line/release; null message/unknown file stay truthful. Opt-outs remove exact fields. User absent/inherit/clear/override, string-tag union and top-level custom replacement have no request bleed. |
| Snapshot/data | Saved throwable uses invocation time; below/at/above node/depth/frame/string limits, direct-cause versus suppressed competition, repeated identities and surrogate boundaries. Changing/throwing/blocked accessors read once. Finite/nonfinite/custom-object/cyclic maps and nested lists/null; valid siblings retained. Final 119,999/120,000 bytes fit; 120,001 rejects before admission even if structural limits fit. |
| Privacy/filter | Null drop, throw, invalid/oversize/blocked/reentrant filter, close then unblock: owned bytes, stale rejection, exact configured omissions reapplied at every cause/frame; no callback on hook. Sentinel removal assertions target configured fields and SDK diagnostics, not independent copies supplied in allowed context. No universal secret scanning; baseline stderr separate. |
| Retry | Transient failure/`503` then acceptance, three failures, age at/over 30 seconds, younger ready event bypassing delayed retry, full queue. No fourth SDK attempt, unchanged timestamp/bytes; ambiguous acceptance can duplicate. No retry on terminal statuses/lifecycle cancel. |
| Logical start | Pause before ticket: close/expiry prevents claim. Pause after claim/before invocation: later handle gets recorded cancellation, possible transmission disclosed. Completion before publication never resurrects accounting. No no-byte-after-close assertion. |
| Slot/close | Offered cancellation versus worker claim, cancellation while running, close/recreate while extraction stuck then after real return. Exactly one release owner/no replacement daemon; manual-only still works; close never calls blocking dependency cleanup. Lingering physical I/O is not called bounded/quiescent by lane count. |
| Flush | Reordered retry completions, captured-set loss, old terminal loss, later admissions, timeout/interruption/close. Empty while old waiter wakes succeeds **before busy**; busy false means not confirmed. No prefix/history assertion, no hook drain. |
| Hook dispatch | Fast main failure reaches local endpoint before exit; null/per-thread/group consuming/forwarding, prior throwing/exiting/reentering, versioned `ThreadDeath` stderr, SDK worker failure. Correct report counts/once-only prior behavior, no recursion/self-wait/forced exit. |
| Hook ownership | Two healthy same-domain hook-enabled constructions: second fails without nested reporting. Permission/verification failure rolls back resources/ownership; close-order/newer foreign handler/stuck-old cases preserve predecessor and reject unsafe replacement. Hook-disabled clients remain usable. |
| Hook opportunity | Manual I/O hung while hook endpoint is fast; concurrent error while first accessor blocked; expiry then unblock/prestart cancel. Independent one-shot opportunity, busy drops and prior dispatch, no fresh ticket/commit after expiry; measure wait/prior/task lifetimes separately. |
| Coroutines/frameworks | Root/child/supervised launch, awaited/unawaited root/child async, caught errors/Future-held failure, routine cancellation and explicit manual cancellation. One owner, zero automatic non-observation controls, cancellation/continuation unchanged. |
| Server | Actual Ktor engine/MVC async-filter/WebFlux recovery-streaming order; expected 4xx/recovered success/cancellation yield zero captures, selected unexpected owner one, deliberate duplicate owner two. Preserve original cause/response/scheduler behavior; no request/context bleed or event-loop flush. Source recipes are not executed fixtures. |
| Desktop | Forked EDT continuation/retained worker, FX launch/Task/consumed render, Compose factory absent/consuming/delegating and actual Compose/Skiko pair. Count duplicates; distinguish main return/window hide/disposal/quit. Test off-UI stalled shutdown and bundled images with/without HTTP module; no universal toolkit or native-abort coverage. |
| Compatibility/backend | Resolve actual JAR/POM/module metadata in isolated consumers: KGP 2.1.20, producer-matched and pinned newer; no composite substitution/metadata skips. Exercise named/default/Duration/DSL/null calls and Java use; record full dependency graph/strict-old-pin failures, class/API references and JVM variant 17. Run oldest compiled consumer on patched 17/21/25 and `java.net.http` desktop image. Replace N with N+1 without recompiling to test defaults/ABI. Local status fixtures are not Raygun/UI grouping proof. |
| Built-in HTTP | On 17: interrupted send, hung ordinary versus fast hook, stalled DNS/upload/headers, all-status immediate stream close without reads and header-delivery/cancellation handoff races. TLS/redirect isolation, cleanup failure after known acceptance, close/expiry tickets and desktop exit. No 21+ shutdown assumptions, EOF drain or universal DNS/cleanup deadline claim. |
| Conditional spool/targets | Interrupted/corrupt/oversized/full/mismatched store, competing owners, paused commit during purge/expiry, failed deletion/offline restart. No false durability/cross-routing; finite one-replay-attempt policy/duplicates. Future symbol claims need real host/artifact/UI proof. |

### Decisions and residual release blockers

The [decisions for review](#decisions-for-review) are product choices, not a demand-validation gate. API/ABI, baseline and retry tuning remain provisional until actual consumer and failure fixtures qualify them; reopen only a demonstrated failing premise.

Backend priorities follow the [conformance questions](../research_notes/Kotlin%20crash%20reporting%20architecture/ingestion-conformance.md#prioritized-questions-for-internal-engineering). **Release gates:** truthful Kotlin identity/routing and expected group relations under the selected hasher; one truthful unknown-line/frameless representation (including causes); recursive message/filename omission acceptance for promised privacy controls. **Conditional gate:** exact backend classification only if UI handled/unhandled classification is promised—manual+unhandled capture is required independently. No guessed fields or Java identity impersonation.

**Nonblocking clarifications:** 201/202 discrepancy (support both), exact 128 KB units (120,000-byte cap is below common interpretations), lower field limits relevant to that candidate, quota/throttle hints, idempotency/event-age. These do not prevent published known-location implementation. Omit optional suppressed summaries until agreed; defer symbol-pipeline questions until a corresponding support claim. Local conformance, separately authorized backend acceptance and UI grouping evidence remain distinct.

Release requires actual SDK capture/privacy/lifecycle qualification, artifact/ABI/transport and claimed application-image evidence, narrow backend gates above and operational ownership. Generic probes do not satisfy those gates. No unresolved technical premise blocks authorized baseline work; the manual slice follows baseline qualification. Publication needs separate approval.

### Review-pass history explains the changed recommendation

Research began approximately November 26, 2026, at **08:13 NZDT**. Pass times/active stopwatch are absent; the two-hour active-work requirement is not certified.

| Pass | Why the decision changed |
| --- | --- |
| Draft 1 | Original three notes and [initial Oracle](../reviews/oracle-initial.md) supported JVM investigation/reuse-first but assumed broad replay/lifecycle. |
| Draft 2 | [Draft 1 review](../reviews/oracle-draft-1.md) challenged stateful minimum/ownership; [released reuse audit](../research_notes/Kotlin%20crash%20reporting%20architecture/java-reuse-gate.md) showed feasible low-value DTO reuse. Chose owned sender/manual minimum. |
| Draft 3 | User confirmed need, JVM/manual+unhandled and KMP; removed demand/off-ramp and manual-only launch assumptions. |
| Draft 4 | [Unhandled research](../reviews/oracle-jvm-unhandled.md) and [API research](../research_notes/Kotlin%20crash%20reporting%20architecture/kotlin-api-design.md) supplied daemon/DSL design; chose string tags, manual cancellation by intent, blocking core flush and config-owned hook. Conservative field omission/one-shot ordinary delivery remained provisional. |
| Draft 5 | [Draft 4 review](../reviews/oracle-draft-4.md) restores useful messages/files/context and modest ordinary retry; corrects tickets/late handles, offered/running ownership and empty-before-busy flush. Safeguards move into private invariants. |
| Draft 6 | Baseline review selects 17/built-in/Gson/blocking rather than wider compatibility. KMP audit supplies released seams/fidelity/privacy tasks; user presence/copying and retry-pending flush become explicit. |
| Draft 7 | Desktop/ingestion audits add toolkit/image fixtures and narrow backend gates, not runtime dependencies or artificial coding blockers. Payload examples remain unverified. |
| Draft 7 audit errata | [Review](../reviews/oracle-draft-7.md) restores exclusive hook ownership/rollback, deterministic overflow and byte rejection; clarifies filter, fixed-account defaults and exact-field privacy tests. |
| Evidence integration | Server audit needs no new public API. Java/HTTP and generic Kotlin observations support the status-only primitive and distinct-signature factory, while preserving empirical limits above. |
| Implementation readiness | [Audit](../reviews/implementation-readiness.md) finds no substantive architecture contradiction. Adds bounded tickets, root JVM bootstrap and preliminary effort/contingency; user review and executable qualification remain next. |

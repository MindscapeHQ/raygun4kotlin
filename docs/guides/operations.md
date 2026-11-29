# Operate the Kotlin/JVM core

Use this guide to choose reporting boundaries, understand delivery outcomes, protect stored reports, and shut down the core without assuming that admission means remote success. The [API and usage guide](api.md) lists the implemented configuration and payload types.

This is an **unpublished alpha**, not production approval or verified Raygun service integration. The project uses the [MIT License](../../LICENSE); public release coordinates haven't been approved. The [release-candidate checklist](../release-candidate.md) tracks local evidence and separate runtime, backend, dependency-notice, and publication gates. Local tests cannot establish real Raygun acceptance, storage, routing, or grouping.

## Separate admission from delivery

A manual report passes through synchronous projection, validation, privacy processing, and the optional filter before admission. If enabled, persistence writes sanitized bytes before `capture` returns `ACCEPTED`. The sender then attempts delivery asynchronously. Capture and filters can do blocking work; keep them off UI/request/event-loop threads and coordinate that work at an application-owned boundary.

`CaptureResult.ACCEPTED` means admission, not an HTTP acknowledgment, durable power-loss storage, or a dashboard result. `IGNORED` means the manual filter returned null. `REJECTED` means the report was not admitted. Construction and application configuration-lambda failures can throw instead of returning one of these values.

There is no public per-event delivery receipt or later status query. A diagnostic is a logging signal, not a report identifier. `flushBlocking` observes a particular pending set; it is not a historical success counter.

### Queue and retry behavior

The ordinary sender has one pending set of at most 64 reports, including queued work, a running report, delayed retries, and loaded replay work. A full pending set rejects new manual reports instead of waiting for network capacity. Persistence has its own 64-file capacity; either limit can prevent admission. The uncaught lane is independent and single-flight, not an extra general-purpose queue.

The private ordinary-delivery policy permits at most 3 SDK attempts for a newly admitted report. Retry delays are approximately 250–349 ms after the first failed attempt and 500–599 ms after the second. A ready report can pass a report waiting for its retry delay. One logical report retains the same sanitized bytes and occurrence time across retries.

The sender uses a roughly 30-second admission-age budget: it schedules further retries only before age 25 seconds and avoids a new transport attempt from age 28 seconds, with an ordinary attempt waiting up to 2 seconds. Queue time counts toward this age. The HTTP client also has a 2-second connection timeout. These are fixed private bounds, not builder options, delivery latency promises, or hard limits on DNS, filesystem operations, callbacks, or physical HTTP resource cleanup.

Responses are classified by status only:

| Outcome | Status or failure | Action |
| --- | --- | --- |
| Transport acceptance | HTTP `201` or `202` | Complete the pending report successfully and attempt to delete its stored file. Does not prove backend processing or grouping. |
| Transient failure | Network/transport exceptions, timeout, HTTP `408`, or HTTP `500`–`599` | Retry a new ordinary report within its attempt/age budget. Retain stored bytes when attempts are exhausted. |
| Terminal rejection | Every other status, including `200`, redirects, `400`, `401`, `403`, `413`, and `429` | Do not retry. Complete unsuccessfully and attempt to delete the stored file. |

The prototype treats `429` as terminal, consistent with the documented Raygun plan-limit interpretation; it does not implement generic throttling retries or `Retry-After`. Redirects are disabled so the ingestion key is not forwarded to a new location. Responses are status-only: the sender closes the body stream without reading or logging it.

A replay record receives one attempt per client startup, not the ordinary 3-attempt cycle. A transient replay failure leaves it on disk but removes it from the in-memory pending set for that run. A full retained spool can therefore reject new captures even when an empty flush returns true. Deliberate retention/consent decisions, not a retry loop around `capture`, must resolve that state.

Timeout or cancellation cannot prove that a receiver got nothing. Retrying can duplicate a request already accepted remotely. A later application capture is a new report, not an idempotent continuation. There is no exactly-once or backend deduplication guarantee.

### Flush is a snapshot, not a drain lock

`flushBlocking(timeout)` observes only ordinary/replay events already pending **and offered to the sender** when it takes its snapshot. It excludes future admissions, a capture still preparing its storage step, and all uncaught-lane work.

- An empty snapshot returns true, even if earlier reports failed and have already left the pending set.
- A nonempty snapshot returns true only if all observed reports finish with transport acceptance.
- A timeout, interruption, close during the wait, or unsuccessful observed report returns false. Interruption restores the interrupt flag.
- A second simultaneous nonempty flush returns false rather than sharing the first wait.
- Timeout does not cancel delivery. A false result does not establish that nothing was transmitted.

Stop and join application producers and in-progress capture calls before using flush as a shutdown checkpoint. Do not keep producing while expecting flush to establish that all application errors have been delivered.

## Shutdown and ownership release

The application owns client lifetime. SDK workers are daemon threads: they do not keep a process alive to finish sending. There is no automatic JVM shutdown hook that flushes everything.

For an orderly shutdown, run these steps off UI/event-loop threads:

1. Stop new reporting producers and wait for in-progress capture calls to return.
2. Call `flushBlocking` with an application-selected finite timeout if you want to observe remaining ordinary/replay delivery. Handle false as unconfirmed, not proof of absence.
3. Call `close()` in a `finally` block even if flushing or application work fails.
4. Call `awaitClosed` with a finite timeout before replacing a hook-enabled client or reopening/purging its storage. Do not bypass storage ownership if it returns false.

This helper assumes the application has already stopped producers:

```kotlin
import com.raygun.kotlin.RaygunClient
import kotlin.time.Duration.Companion.seconds

fun stopReporting(client: RaygunClient): Pair<Boolean, Boolean> {
    var ownershipReleased = false
    val deliveryConfirmed = try {
        client.flushBlocking(5.seconds)
    } finally {
        client.close()
        ownershipReleased = client.awaitClosed(3.seconds)
    }
    return deliveryConfirmed to ownershipReleased
}
```

The two booleans answer different questions. `deliveryConfirmed` describes the flush snapshot; `ownershipReleased` describes completed SDK work and ownership cleanup after close. Neither confirms real backend grouping. The example's timeouts are application choices, not configurable network/retry budgets.

`close()` is idempotent and does not flush. It revokes admissions, marks pending ordinary work unconfirmed, requests cancellation, interrupts the sender, and initiates asynchronous cleanup. It retains stored reports rather than purging them. `use { ... }` only guarantees a call to `close`, not delivery or completed cleanup.

When closing a hook-enabled client, the core restores its predecessor only if its own hook is still the JVM default handler. It does not overwrite a handler installed later by someone else. Ownership remains reserved until active SDK work finishes; another hook-enabled client can still fail construction immediately after `close()`.

`awaitClosed(timeout)` returns false before close, on timeout/interruption, or if storage cleanup fails. It waits for SDK-owned active work, including uncaught projection and a reserved capture storage step, to release ownership. Arbitrary application work in an unfinished manual filter is not a flush target; its late result cannot admit after close. A true wait is not a certificate of physical HTTP thread/socket reclamation and cannot recall bytes already transmitted.

If the ordinary sender terminates unexpectedly, pending events become unconfirmed and new manual captures reject. Stored files remain for a later startup. There is no automatic worker replacement. The independent uncaught lane is not disabled by ordinary-sender termination. Close, await ownership release, then construct a replacement client if the application chooses to recover.

## Choose one exception-reporting boundary

Manual capture at an application-owned boundary is the predictable path for errors a framework catches or retains. Decide which layer reports before enabling several integrations; reporting the same error at a controller, framework hook, and uncaught hook can create duplicates. The core does not coordinate reporting owners across frameworks.

Set `captureUnhandledExceptions = true` only when you intend to own the JVM **default uncaught-exception handler** boundary. Construction fails if another Raygun client owns it. Ordinary manual-only clients can coexist if they do not share a persistence directory.

The hook:

- Reports errors that actually reach that default handler. A thread-specific handler or framework-owned error path can bypass it.
- Uses frozen application defaults, not the last request's user/context, and never calls `beforeManualSend`.
- Uses a reserved single-flight lane with one attempt and up to 2 seconds of additional waiting before delegating. Concurrent crashes can skip reporting when the lane is occupied. Expired work cannot start a later request; cancellation cannot recall an already-started request.
- Delegates to the previously installed default handler, or the JVM-style stderr fallback if none existed. It does not exit the process or suppress the application's failure behavior. The no-predecessor fallback preserves the older-JVM `ThreadDeath` suppression rule on runtimes below 20.
- Skips automatic reporting of `java.util.concurrent.CancellationException`, `ThreadDeath`, and `VirtualMachineError`, but still delegates them. Manual capture does not apply these automatic-hook exclusions.
- Excludes SDK-owned threads by an internal marker, not application thread names. SDK worker failures delegate without reporting themselves when this hook handles them.

The waiting budget is not a crash-delivery guarantee. Slow projection, disk I/O, or uncooperative work can continue after the failing thread resumes. No memory-exhaustion, native-fault, forced-halt, or process-kill reliability claim follows from this hook.

Errors retained in `Future` objects, consumed by executors/frameworks, handled coroutine failures, and cancellation are not universally intercepted. Swing, JavaFX, Compose, and server frameworks have their own consumed-error boundaries. This core is not an automatic coroutine observer or request collector. Ktor integration belongs in a separate adapter guide, not an inferred core capability.

### Coroutine failures need a reporting owner

The core does not depend on coroutines or install a `CoroutineExceptionHandler`. If your application already uses coroutines, distinguish these boundaries:

| Application boundary | Reporting consequence |
| --- | --- |
| A `launch` owned by a `SupervisorJob`, on `Dispatchers.Default`, without an application exception handler | The coroutine runtime forwards the unhandled failure to the JVM thread's handler. The opted-in SDK default hook can report it and delegates to its predecessor. This does not mean the thread or process died. |
| A failed `async`, even after `join()` | The deferred result retains the failure; joining it does not report through the default hook. Observe it with `await()` and select one application reporting/recovery policy. An unawaited deferred is not automatically discovered by this SDK. |
| A child `launch` inside `coroutineScope` | Failure propagates to the scope's caller. Catch/report at the owning boundary if appropriate, rather than expecting an independent child exception handler to recover it. |
| An application `CoroutineExceptionHandler` that consumes a root failure | That handler is the reporting owner. Do not also forward the same failure to another reporting handler unless duplicate reports are intentional. |
| Routine cancellation or a locally caught/recovered failure | Neither automatically reports in the qualified scenarios. Preserve cancellation instead of treating it as an unexpected error. Explicit core manual capture remains an application choice. |

The optional Ktor integration tests exercise these cases with coroutines 1.11.0, an actual core client and loopback ingestion. They check one original default-hook report, three explicitly owned reports, no cancellation/recovery/unobserved-deferred reports, original Kotlin frames/causes, continued scope use, manual-only filtering and predecessor restoration. See the release work record for executed JDKs; this is not every dispatcher, parent relationship, framework or coroutine version.

Capture still performs synchronous preparation and optional disk I/O. Use an application-owned suspending boundary and dispatch capture off UI/event-loop threads. `CoroutineExceptionHandler` cannot suspend and can run on a UI thread; do not perform capture, flush, or shutdown waits on UI/event-loop threads. Do not launch an unowned reporting coroutine or report-and-rethrow into another reporting owner. The SDK does not promise logical coroutine stack reconstruction. See [Kotlin exception handling](https://kotlinlang.org/docs/exception-handling.html) for coroutine propagation rules and the [Ktor guide](ktor.md) for request ownership.

## Apply privacy before capture and before replay

Messages and error stack-frame filenames are **included by default**. Set `includeExceptionMessages = false` and/or `includeSourceFileNames = false` when your policy requires omission. The core applies these switches recursively before the manual filter, persistence, and delivery, and reapplies the receiving client's policy to a replacement event.

These switches remove named error fields; they are not a sensitive-content scanner. Tags, custom data, explicit error data, request headers/query/form/raw data, breadcrumb text, user properties, machine name, environment, class names, and method names can still expose information. Do not include passwords, tokens, authorization headers, cookies, unnecessary personal data, or URLs containing secrets. Supply only bounded, explicitly allowlisted context. No host/request collection occurs automatically.

`beforeManualSend` is not a universal consent or redaction gate: it never runs for uncaught reports or startup replay. Uncaught errors use fixed defaults, so clearing identity for one manual report does not clear an application-wide default user. Avoid fixed personal identity in defaults for multi-user processes.

Application handlers and the predecessor uncaught handler can still log the original exception to stderr or another sink, regardless of SDK privacy settings. Review those outputs separately.

### Consent before replay

Do not construct a storage-enabled client until you have decided whether the application may send the retained reports. Opening a client acquires storage and starts replay automatically; waiting to grant consent before the first manual capture is too late.

For consent withdrawal or a deliberate destination/privacy change:

1. Stop producers and close each client that could use the directory.
2. Check `awaitClosed(timeout)` off UI/event-loop threads. If it returns false, do not bypass the lock or reopen storage.
3. Call `purgeStoredReports(directory)` and handle a thrown failure. Do not claim erasure if deletion failed or only partially completed.
4. Reconstruct a client only after deciding the new consent and destination policy.

Purging removes retained report files, `.tmp` partial files, and `.owner` binding under exclusive ownership. A missing directory is a no-op. It leaves the directory and `.lock` file. An in-flight or already accepted request cannot be recalled; local purge is not backend deletion.

## Manage persistence deliberately

Persistence is disabled unless you set `persistenceDirectory: Path?`. Choose a dedicated application-owned private directory, not a shared downloads/temp directory or one used for unrelated JSON files. The core locks it for one active client and rejects direct symbolic-link storage/metadata paths. Treat path ownership and ancestor-directory permissions as application responsibilities, not a security sandbox.

Stored sanitized JSON is **plaintext, not encrypted**. Where POSIX permissions are supported, the core applies owner-only directory/file permissions. Windows ACL behavior is not qualified. Do not rely on this storage to protect data from the application's own account or privileged software.

### Destination and policy binding

The directory records a SHA-256 identity binding derived from the API key, exact endpoint URI, and the message/filename privacy switches. The raw API key is not persisted. The binding is not encryption or a general integrity/authenticity signature for report contents.

Changing any of those bound values fails construction rather than sending old reports under a new destination or policy. Existing `.json` reports without ownership metadata also fail construction instead of being adopted. Do not hand-edit `.owner` or copy reports between accounts. Close, await release, and deliberately purge if discarding the old reports is appropriate. Changes to release, defaults, or filter callbacks do not rewrite retained bytes.

### Capacity, retention, and validation

The private storage bounds are 64 `.json` files, each at most 120,000 bytes, with a startup retention cutoff of 7 days based on file modification time, not `occurredOn`. There is no continuous retention timer or public retention configuration.

Startup removes `.tmp` files, empty/oversized records, stale records, invalid records, and overflow beyond 64 retained valid entries. Directory iteration is not an oldest-first retention guarantee. Storage must be dedicated: the SDK treats matching files as its own. A deletion/read/permission failure during startup can fail construction instead of completing cleanup.

Validation rejects malformed UTF-8, non-strict JSON, duplicate object keys, nonfinite numbers, and unpaired surrogates in decoded JSON strings/keys, including JSON escapes. It applies private parse bounds of depth 24 and 64,000 values and checks the occurrence time and essential error structure. This is a bounded local safety check, not full backend schema validation or tamper detection. Valid retained bytes replay unchanged, without the manual filter or reserialization.

Capture-time storage uses a temporary file and atomic rename. If atomic rename is unsupported, it fails rather than silently claiming atomic storage. This is not fsync/power-loss-certified durability. Capture can block on disk even though delivery is asynchronous.

### Write and delete failures

- A manual persistence write failure rejects admission and does not send that report. Inspect safe diagnostics, storage capacity, permissions, and filesystem capabilities. Retry only after addressing the cause and considering whether the application itself already reported the error elsewhere.
- An uncaught persistence write failure falls back to volatile delivery within its existing lane deadline and emits a diagnostic. Do not infer a stored copy exists.
- Acceptance or a terminal status triggers deletion. A deletion failure emits `Stored report cleanup failed; replay may duplicate`. Confirmed HTTP acceptance can still make a flush return true even if deletion failed.
- A transient failure retains the stored record for a later startup. Close does not remove it. Failure after transmission, an accepted report whose file could not be deleted, or process interruption can produce duplicates on replay.
- Purge can partially delete files before a later deletion fails; it is not a transaction. Honor the thrown failure and recheck ownership and permissions before retrying under application control.

Persistence reduces some restart loss; it cannot guarantee delivery, power-loss durability, privacy consent, or exactly-once behavior.

## Use safe diagnostics

Set `onDiagnostic` to a fast logging-only sink during construction. Messages report categories such as rejected/invalid context, persistence failure, transport failure, cleanup failure, or HTTP status with retryable/terminal classification. They do not include the API key, payload, request/response body, or a raw exception dump.

The callback can run on the capture thread or SDK workers. Make the sink thread-safe and nonblocking. Do not call network reporting, `flushBlocking`, shutdown waits, or storage operations from the callback. Log the diagnostic string and a safe application-owned timestamp/category if needed; do not add headers, credentials, bodies, or personal context.

Same-thread recursive diagnostics and capture back into that client are suppressed/rejected. Avoid feeding SDK diagnostics into the SDK through any route, including another thread. Callback `Exception` failures are contained. A diagnostic `InterruptedException` restores the interrupt flag on an application caller, but is contained on SDK workers so a logging failure does not interrupt the sender or cleanup worker. JVM `Error` failures are not isolated and can stop a sender. No default diagnostic logger is installed, and not every rejection emits a diagnostic (for example, queue/closed checks).

## Troubleshoot without exposing reports

Start with the return value, lifecycle state, and safe diagnostic category. Use synthetic context and loopback qualification before any authorized live investigation.

| Symptom | Check and action |
| --- | --- |
| Client construction fails | Validate the key as a header value without logging it, release/endpoint values, frozen default context, storage permissions/atomic move support, and hook/directory ownership. No network authorization check occurs during factory validation. An identity mismatch needs a deliberate purge decision, not a metadata edit. |
| `capture` returns `IGNORED` | Inspect your `beforeManualSend` condition. This result is intentional filtering, not a transport error. |
| `capture` returns `REJECTED` | Check close/sender state and pending/storage capacity. Reduce context, use only supported JSON values, fix cycles/key collisions/Unicode, inspect request form/raw rules, and test filter behavior. Check for recursive callback capture. The generic rejection diagnostic does not identify one exact field. |
| An exception escapes `capture` | Inspect the application's per-capture DSL lambda and fatal `Error` behavior. Do not assume every application callback is inside the SDK's containment boundary. |
| Nonaccepting HTTP status | `401`/`403`: verify the intended test application's ingestion key and destination out of band. `413`: review payload size/backend limits. `429`: investigate plan limits; the core does not retry it. `408`/`5xx`: transient within the fixed budget. Other statuses are terminal. Do not log response bodies or automatically resend uncertain outcomes. |
| `Delivery not confirmed: transport failure` | Check endpoint reachability and application/JDK TLS trust, proxy, and DNS setup using non-sensitive tooling. The core supplies no custom proxy/TLS/transport configuration API and intentionally omits low-level exception details from diagnostics. |
| Flush returns false | Check whether the snapshot timed out, closed, was interrupted, overlapped another flush, or observed failed delivery. It does not cancel delivery or prove absence. Stop producers before a shutdown flush. |
| Flush returns true but no report is visible | An empty snapshot can succeed after a previous failure. Inspect admission and safe status evidence. Even `201`/`202` is transport acceptance, not proof of Raygun storage/grouping. Backend inspection needs separate authorized access. |
| New captures reject although no work is pending | Retained transient-failure files can fill storage after leaving the pending set; the ordinary sender can also have stopped. Inspect safe capacity/state evidence, then close/await and make a replay or purge decision. There is no in-place worker restart or online spool eviction API. |
| Purge/reopen fails after close | Wait for `awaitClosed` to return true; inspect uncooperative in-flight work and safe cleanup diagnostics. Check other clients/processes and permissions. Do not remove a live lock to force access. |
| Duplicate reports | Check multiple application reporting boundaries, retries after uncertain network results, retained files after delete failure, and restart replay. There is no exactly-once contract. |
| An error was not automatically captured | Confirm it reached the default uncaught handler, was not consumed/retained by the framework or a thread-specific handler, and was not a skipped fatal/cancellation class. Select one explicit manual boundary where necessary. |
| Context appears inherited or missing | Review shallow merging, explicit user-null clearing, breadcrumb/tag limits, and full-context replacement. A per-event user clear does not change uncaught defaults. See the [context reference](api.md#configure-reportcontext). |

## Runtime and release boundaries

The core is Kotlin/JVM with target 17, built with a JDK 17 toolchain and Kotlin/KGP 2.4.21 in the documented baseline. It uses JDK HTTP and internal Gson, with no mandatory Ktor or coroutine dependency. A browser-shaped environment DTO does not imply a browser/JavaScript runtime implementation.

Java 8/11, Android, Kotlin Multiplatform, Apple/Native, JS/Wasm, native minidumps, management operations, and symbol uploads are outside this core. No universal coroutine/framework interception, automatic environment/request collection, encrypted spool, online policy reconfiguration, or hard physical HTTP cleanup guarantee is implemented. Application response codes and descriptions are explicit context, not ingestion outcomes; see the [whole-response replacement rules](api.md#configure-reportcontext) and unverified backend description semantics.

Use [local artifact qualification](../../README.md#development-status) for isolated Kotlin/Java consumer, metadata, bytecode, and binary-upgrade procedures. Those procedures use provisional local-only coordinates and loopback dummy ingestion, not external publication. The [backend qualification consumer](../../qualification/backend/README.md) independently checks actual local artifact output; its local `202` responses are not Raygun evidence. Keep Gradle runs serialized with other work in the checkout and use the release checklist for revision-specific executed results.

JDK/compiler/stdlib and packaged-runtime support must be tied to recorded candidate evidence, not inferred from a version floor. DNS/TLS/proxy/HTTP2 behavior, hard resource reclamation, filesystem/power-loss behavior, Windows ACLs, and unexercised runtime/compiler combinations remain qualification work. An unsigned local desktop image is not signing/notarization or cross-platform evidence.

After the local work block, real ingestion/routing/hasher selection, original frames/causes, unknown-line and frameless acceptance, recursive privacy, and grouping relationships need a separately authorized dedicated Raygun test application and backend inspection. No live request, push, tag, release, or publication is authorized by these guides. License, ownership/notices, approved coordinates, maintainers, and support policy also need owner decisions before release.

## Source basis

Behavior in this guide was read from [`RaygunClient.kt`](../../src/main/kotlin/com/raygun/kotlin/RaygunClient.kt), [`Spool.kt`](../../src/main/kotlin/com/raygun/kotlin/Spool.kt), [`Payload.kt`](../../src/main/kotlin/com/raygun/kotlin/Payload.kt), [`Configuration.kt`](../../src/main/kotlin/com/raygun/kotlin/Configuration.kt), [`ManualEvent.kt`](../../src/main/kotlin/com/raygun/kotlin/ManualEvent.kt), and [`Environment.kt`](../../src/main/kotlin/com/raygun/kotlin/Environment.kt), alongside the [root overview](../../README.md) and release-candidate checklist during the November 26, 2026 documentation pass. Recheck any concurrent core/lifecycle changes before approving the candidate.

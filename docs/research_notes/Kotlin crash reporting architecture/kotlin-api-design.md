# Idiomatic Kotlin public API for Raygun Crash Reporting

Research date: 2026-11-25. Scope: Kotlin/JVM first, manual and unhandled reporting, server and desktop consumers, and possible later KMP facades over RG4Android/RG4Apple. The customer/internal motivation and dissatisfaction with the Java provider make Kotlin usability a product requirement, not an optional wrapper feature. This note researches public API choices; it does not implement an SDK, select a transport, or specify the JVM fatal-hook mechanism.

All external documentation was accessed on the research date. Source modification dates and inspected Git revisions are identified below. **Recommendations and consumer examples are proposals, not existing Raygun APIs or verified runtime guarantees.**

## What do official guidelines and established Kotlin libraries actually support?

### Takeaway

Use an explicitly owned client instance, a small receiver-lambda configuration builder, ordinary Kotlin values for call-site data, and a small set of documented lifecycle operations. Kotlin-first design does not require a new delivery framework, a global singleton, a suspend modifier on every method, or exposing serialization internals. This conclusion follows the official emphasis on mental complexity, defaults, core operations, and avoiding unnecessary dependency types. [Library introduction, 2024-11-26](https://kotlinlang.org/docs/api-guidelines-introduction.html), [simplicity, 2026-06-16](https://kotlinlang.org/docs/api-guidelines-simplicity.html), [readability, 2026-07-28](https://kotlinlang.org/docs/api-guidelines-readability.html).

### Cited Findings

#### Official Kotlin guidance

- **A DSL is a builder interface, not an alternative to object ownership.** Kotlin's guidelines recommend builder functions with a final receiver lambda, required arguments outside that lambda, and type-named factories. They explicitly explain that adding builder properties is easier to evolve than extending a function's parameter list. A required API key should therefore be a factory argument, not a nullable property discovered missing during reporting. [Readability: use DSLs, 2026-07-28](https://kotlinlang.org/docs/api-guidelines-readability.html#use-dsls).
- **Keep the model small and types deliberate.** The simplicity guidelines recommend explicit API mode, explicit public types, a limited core API, and standard concepts such as `kotlin.time.Duration`. They caution against dependency and platform-specific types becoming public coupling. [Simplicity, 2026-06-16](https://kotlinlang.org/docs/api-guidelines-simplicity.html).
- **Defaults and mutable state require a contract.** The predictability guidelines recommend useful defaults, read-only collection interfaces, defensive copies when needed, validation of invalid configuration, and avoiding accidental disclosure in error messages. Read-only Kotlin collections are not necessarily immutable; a mutable collection can be passed behind a read-only interface. [Predictability, 2024-06-24](https://kotlinlang.org/docs/api-guidelines-predictability.html), [collections overview, 2026-11-03](https://kotlinlang.org/docs/collections-overview.html).
- **Name and error handling are part of usability.** Keep parameter order/names and overload semantics consistent. Kotlin supports exceptions, nullable returns, custom results, and `Result`; the guidelines do not require one mechanism everywhere. Avoid exceptions for ordinary control flow. State belongs in classes; stateless derived operations can be top-level/extension functions. [Consistency, 2024-06-24](https://kotlinlang.org/docs/api-guidelines-consistency.html).
- **Extensions should build on core concepts.** The readability guidelines recommend extensions for derived functionality, but do not require every stateful operation to be an extension. DSL receiver scopes can be constrained with `@DslMarker`. [Readability](https://kotlinlang.org/docs/api-guidelines-readability.html#use-extension-functions-and-properties), [type-safe builders](https://kotlinlang.org/docs/type-safe-builders.html#scope-control-dslmarker).
- **Debuggability needs an explicit exception policy.** The guidelines distinguish exposing a dependency for convenience from keeping it an implementation detail; in the latter case low-level library-specific exception types should not become the consumer's contract. Useful `toString()` output must avoid sensitive data. [Debuggability, 2026-09-07](https://kotlinlang.org/docs/api-guidelines-debuggability.html).
- **Kotlin fluency and compatibility are separate.** Adding a defaulted argument can break existing binaries; changing return types can also break binaries even if source still compiles. Public data classes expose generated constructor/copy/component functions. Public inline code is compiled into consumers; `@PublishedApi` internals referenced by that code become effectively public ABI. [Backward compatibility, 2026-07-15](https://kotlinlang.org/docs/api-guidelines-backward-compatibility.html), [inline restrictions, 2025-06-23](https://kotlinlang.org/docs/inline-functions.html#restrictions-for-public-api-inline-functions).
- **A common API is a behavior commitment, not just shared syntax.** KMP guidelines recommend common-code APIs and platform-specific settings, but require consistent behavior or clearly documented differences. They do not establish that a JVM-only library can be used in `commonMain`. [Building for multiplatform, 2026-07-28](https://kotlinlang.org/docs/api-guidelines-build-for-multiplatform.html).

#### Representative source patterns

These examples establish API patterns, not superiority, reliability, adoption measurements, or suitability of their implementations for Raygun. Default-branch revisions were inspected because this task has no resolved dependency versions; they are not assertions about a released version.

| Library / revision | Exact source evidence | Relevant pattern and limit |
| --- | --- | --- |
| AWS SDK for Kotlin, `f30485fdf171194cdd4e00fc9c295de9b7329661`, commit dated 2026-11-24 | [S3 consumer example, lines 41–55](https://github.com/awslabs/aws-sdk-kotlin/blob/f30485fdf171194cdd4e00fc9c295de9b7329661/examples/s3-media-ingestion/src/main/kotlin/aws/sdk/kotlin/example/Main.kt#L41-L55); [request DSL and suspend extension, lines 92–115](https://github.com/awslabs/aws-sdk-kotlin/blob/f30485fdf171194cdd4e00fc9c295de9b7329661/examples/s3-media-ingestion/src/main/kotlin/aws/sdk/kotlin/example/Main.kt#L92-L115) | Instance construction `S3Client { region = ... }`, then domain requests with receiver builders. The sample demonstrates call shape, not a recommendation to copy its broad catch or its lifecycle code. |
| AWS SDK Kotlin runtime, same revision | [ImdsClient private constructor, captured builder fields, factory, and suspend get, lines 61–114](https://github.com/awslabs/aws-sdk-kotlin/blob/f30485fdf171194cdd4e00fc9c295de9b7329661/aws-runtime/aws-config/common/src/aws/sdk/kotlin/runtime/config/imds/ImdsClient.kt#L61-L114); [close and builder, lines 150–190](https://github.com/awslabs/aws-sdk-kotlin/blob/f30485fdf171194cdd4e00fc9c295de9b7329661/aws-runtime/aws-config/common/src/aws/sdk/kotlin/runtime/config/imds/ImdsClient.kt#L150-L190) | A receiver-lambda factory and mutable builder coexist with an instance and private captured settings; suspend is used for work returning a network-derived value. This is a Kotlin SDK pattern beyond Java-shaped setter chains. It does not prove deep immutability or thread safety of every builder field. |
| AWS SDK Kotlin official client documentation, living page | [Create a service client](https://docs.aws.amazon.com/sdk-for-kotlin/latest/developer-guide/creating-clients.html) | Documents configuration lambdas, defaults, `close()`, and `use`. Creation from environment is explicitly suspend. Lifecycle and suspension are chosen for operations, not mechanically attached to every API. |
| Ktor, `3bcd1654d99bbd43a3678b6668f049390a8c3903`, commit dated 2026-11-25 | [HttpClient factory taking config lambda, lines 962–965](https://github.com/ktorio/ktor/blob/3bcd1654d99bbd43a3678b6668f049390a8c3903/ktor-client/ktor-client-core/common/src/io/ktor/client/HttpClient.kt#L962-L965); [DSL-marked config and properties, lines 56–95](https://github.com/ktorio/ktor/blob/3bcd1654d99bbd43a3678b6668f049390a8c3903/ktor-client/ktor-client-core/common/src/io/ktor/client/HttpClientConfig.kt#L56-L95) | An instance-oriented Kotlin networking library with configuration DSL. A DSL does not imply a global singleton or `.build()` at every call site. |
| Ktor, same revision | [request builder overloads, lines 34–83](https://github.com/ktorio/ktor/blob/3bcd1654d99bbd43a3678b6668f049390a8c3903/ktor-client/ktor-client-core/common/src/io/ktor/client/request/builders.kt#L34-L83); [GET delegating to request, lines 193–202](https://github.com/ktorio/ktor/blob/3bcd1654d99bbd43a3678b6668f049390a8c3903/ktor-client/ktor-client-core/common/src/io/ktor/client/request/builders.kt#L193-L202); [nonblocking close contract, lines 1447–1490](https://github.com/ktorio/ktor/blob/3bcd1654d99bbd43a3678b6668f049390a8c3903/ktor-client/ktor-client-core/common/src/io/ktor/client/HttpClient.kt#L1447-L1490) | Request DSL overload delegates to a builder-based primitive; convenience extensions compose core operations. `close()` explicitly does not await completion. Do not copy Ktor's public pipeline/CoroutineScope exposure into a crash SDK: HTTP middleware and crash reporting have different requirements. |
| Sentry Kotlin Multiplatform, `ebbb469387eb4d42c5d77756013424a8cd24088d`, commit dated 2026-11-24 | [Sentry entry point, configuration types and init, lines 11–49](https://github.com/getsentry/sentry-kotlin-multiplatform/blob/ebbb469387eb4d42c5d77756013424a8cd24088d/sentry-kotlin-multiplatform/src/commonMain/kotlin/io/sentry/kotlin/multiplatform/SentryKMP.kt#L11-L49); [captureException overloads, lines 91–107](https://github.com/getsentry/sentry-kotlin-multiplatform/blob/ebbb469387eb4d42c5d77756013424a8cd24088d/sentry-kotlin-multiplatform/src/commonMain/kotlin/io/sentry/kotlin/multiplatform/SentryKMP.kt#L91-L107) | Contrasting crash-SDK pattern: global object, ordinary non-suspend capture returning an ID, optional per-call scope callback. Its configuration is `(SentryOptions) -> Unit`, not a receiver-lambda DSL; distinguish these rather than labeling every lambda a DSL. An ID return alone does not prove delivery. |
| Sentry Kotlin Multiplatform, same revision | [scope mutable maps and user, lines 15–34](https://github.com/getsentry/sentry-kotlin-multiplatform/blob/ebbb469387eb4d42c5d77756013424a8cd24088d/sentry-kotlin-multiplatform/src/commonMain/kotlin/io/sentry/kotlin/multiplatform/Scope.kt#L15-L34); [context overloads, lines 57–120](https://github.com/getsentry/sentry-kotlin-multiplatform/blob/ebbb469387eb4d42c5d77756013424a8cd24088d/sentry-kotlin-multiplatform/src/commonMain/kotlin/io/sentry/kotlin/multiplatform/Scope.kt#L57-L120); [options and beforeSend, lines 52–96](https://github.com/getsentry/sentry-kotlin-multiplatform/blob/ebbb469387eb4d42c5d77756013424a8cd24088d/sentry-kotlin-multiplatform/src/commonMain/kotlin/io/sentry/kotlin/multiplatform/SentryOptions.kt#L52-L96) | Demonstrates serializer-independent context input and configuration callbacks. It is not evidence that Raygun should expose mutable shared scopes or accept arbitrary objects. This research did not audit concurrency or value conversion in those implementations. |

### Inferences

- The product can reuse implementation internals while presenting a genuinely Kotlin API. The public model should be independently designed around Kotlin consumers; requiring them to understand Java provider setters, Java-specific maps, callback chains, and transport classes would not satisfy the clarified goal.
- “Instance builder versus DSL” is a false binary. Prefer one instance plus one short builder DSL. A second fluent Java builder is unnecessary for a Kotlin-first release.
- Use the representative patterns selectively: AWS/Ktor-style instance construction, crash-SDK-style non-suspend capture, and explicit local context. Do not inherit a large scope/pipeline/transport system merely because another SDK exposes one.

### Gaps

- No claim is made that all Kotlin developers prefer one syntax. Customer interviews or a small call-site usability exercise should validate naming and the few required fields.
- These are source-level observations, not runtime quality/concurrency audits. No external library was built or tested.

## What is the smallest ergonomic contract for JVM server and desktop consumers?

### Takeaway

Recommend **one `RaygunClient` instance, `RaygunClient(apiKey) { ... }`, non-suspend `capture`, immutable per-report context, cancellable bounded `flush`, and nonblocking idempotent `close`**. Make process-wide unhandled capture an explicit application-level configuration choice, and keep offline persistence opt-in. Consumers should not have to select senders, queues, serializers, dispatchers, retry pipelines, or event subscriptions to report an exception.

### Cited Findings

- DSL-required arguments outside lambdas and additive configuration properties are directly supported by the readability guideline. [Use DSLs](https://kotlinlang.org/docs/api-guidelines-readability.html#use-dsls).
- Both suspend network-result operations and non-suspend crash capture exist in the inspected Kotlin APIs; neither precedent establishes that enqueue/admission and network completion are the same operation. [AWS suspend operation](https://github.com/awslabs/aws-sdk-kotlin/blob/f30485fdf171194cdd4e00fc9c295de9b7329661/aws-runtime/aws-config/common/src/aws/sdk/kotlin/runtime/config/imds/ImdsClient.kt#L95-L114), [Sentry capture](https://github.com/getsentry/sentry-kotlin-multiplatform/blob/ebbb469387eb4d42c5d77756013424a8cd24088d/sentry-kotlin-multiplatform/src/commonMain/kotlin/io/sentry/kotlin/multiplatform/SentryKMP.kt#L91-L107).
- Kotlin JSON's valid output domain is object, array, number, string, boolean, and null; the predictability guideline uses this to explain restricting invalid extensions. This is a sound boundary for custom data, independent of the JSON library used internally. [Predictability: prevent invalid extensions](https://kotlinlang.org/docs/api-guidelines-predictability.html#prevent-unwanted-and-invalid-extensions).
- Cancellation is cooperative; catching `CancellationException` requires rethrowing it to preserve propagation. `runCatching` catches any `Throwable`, so wrapping suspend reporting or user work in plain `runCatching` is not a cancellation policy. [Cancellation guidance](https://kotlinlang.org/docs/cancellation-and-timeouts.html), [runCatching API, Kotlin 2.4](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/run-catching.html).
- `CoroutineExceptionHandler` observes failures with no remaining propagation path, after completion. Ordinary children propagate to parents; `async` carries failure in `Deferred`; supervision changes ownership. It is not a universal error hook. [Coroutine exceptions, 2026-07-20](https://kotlinlang.org/docs/exception-handling.html).

### Inferences

#### Proposed surface and semantics

Names are illustrative. The table is a public contract recommendation, not source to compile.

| Operation / type | Proposed contract | Why this amount of surface |
| --- | --- | --- |
| `RaygunClient(apiKey: String, configure: ClientConfig.() -> Unit = {})` | Final client with validated required key. Configuration lambda runs synchronously once; runtime settings are snapshotted, not retained as a live mutable builder. No network request is required to validate construction. | Short first use, discoverable named settings, additive options without a constructor parameter list that grows indefinitely. |
| `capture(exception: Throwable, context: ReportContext = ReportContext.Empty): CaptureResult` | Non-suspend. Takes a bounded snapshot and admits a report for SDK-owned delivery. No network wait or wait for queue capacity. Returns `ACCEPTED`, `IGNORED`, or `REJECTED`; the result can be ignored at routine call sites. | Useful from plain Kotlin, UI callbacks, catches, and coroutine handlers. Avoids `launch { capture(...) }` boilerplate and its lifetime bugs. |
| `capture(exception: Throwable, configure: ReportContext.Builder.() -> Unit): CaptureResult` | Call-site convenience with the same semantics as building a context and invoking the core overload. Builder lambda runs once, on the calling thread, before capture returns. | Makes tags/user/custom data pleasant without requiring a DTO for every report. A local builder is not mutable global context. |
| `ReportContext { ... }` | Final immutable snapshot with a builder for `userId`, `tag(key, value)`, and `customData: Map<String, Any?>`. Empty is a reusable value. No public data-class constructor/copy contract and no inherited mutable scope. | Reusable request/operation context plus a concise per-call DSL. Do not introduce both `CaptureOptions`, `Event`, and `Scope` with overlapping meanings. |
| `suspend flush(timeout: Duration): Boolean` | Wait for the reports pending at call entry to finish successful ingestion within the bound. Return false if any of that set is not successfully delivered within the bound, including permanent discard during this wait. Newer concurrent reports do not extend the set. Does not close the client. Caller cancellation throws `CancellationException` and cancels only this wait. | One bounded await operation, with a precise success boundary. No receipt stream, per-event futures, or public delivery state machine. Transport acceptance is not a guarantee of eventual UI visibility. |
| `close(): Unit` | Idempotent, nonblocking resource shutdown. Stops new admissions and SDK work, releases resources/hooks it owns, and does not promise a flush. Already persisted records remain eligible for next-run replay. Normal lifecycle order is stop producers → flush → close. | Familiar ownership without hiding blocking network work in `use`/`close`. Need not expose `Job` or implement public `CoroutineScope`. |
| Configuration diagnostics callback | `onDiagnostic { diagnostic -> ... }`; concise final read-only diagnostic value with safe message/category, not payload/API key. Invoked for rejected reports/fields, queue/storage/network issues, and shutdown timeout where relevant. | Explains nonthrowing outcomes without requiring consumers to subscribe to a delivery framework. No HTTP-client exception types in the public contract. |

`CaptureResult.ACCEPTED` means **admitted**, not sent, not durably stored, and not “will appear in Raygun.” `IGNORED` means deliberately filtered, including normal cancellation; `REJECTED` means no admission, such as closed client or full queue. Diagnostic details explain reasons. Keep these broad categories stable rather than adding a public enum case for each HTTP/storage condition.

The pending-set and failure details are behavioral requirements to validate with the transport/API work. Do not document `flush = true` as “queue empty” if failed/discarded events can also empty the queue. Previously discarded reports are diagnosed when discarded and are outside a later flush's set; an empty set succeeds. This avoids retaining an unbounded historical delivery ledger merely to implement a boolean. If reliable acknowledgement is unavailable, narrow the documented flush guarantee before release rather than silently equating attempted and delivered.

#### Instance/configuration alternatives

| Alternative | Benefit | Cost | Recommendation |
| --- | --- | --- | --- |
| Constructor with many named/default arguments | Familiar, minimal machinery for two or three settings. | New arguments still change JVM/default-call ABI; long option lists become difficult to evolve. | Use for essential stable arguments, not the entire configuration surface. |
| Fluent `.builder().setX().build()` | Familiar Java API; staged builders can enforce some required values. | Extra ceremony for Kotlin; two builder styles double documentation and testing. | Do not make this the primary API or add it solely for Java parity. |
| Receiver DSL around a mutable configuration builder | Discoverable property names; concise nesting; options grow additively. | Required values hidden in the lambda would fail at runtime; builder lifetime/receiver scope need care. | Primary approach, with required key as argument and `@DslMarker` where nested scopes could be confused. |
| Global `Raygun.init/capture` object | Short calls and one process-level hook owner. | Hidden initialization order/state, test isolation, request context bleed, and multiple-project ambiguity. | No mandatory singleton. Applications may hold their own shared instance. A convenience singleton can wait for demonstrated demand. |

Start configuration with only proven settings: release/environment, explicit `captureUnhandledExceptions` opt-in, optional persistence, diagnostics, and a compact reusable default context if required. Do not expose a strategy enum for every internal decision. Unhandled support must ship, but “supported” does not require every instance constructor to replace a process-wide handler silently: **default this setting to false and show `captureUnhandledExceptions = true` in application initialization examples**. Hook ownership and coexistence mechanics remain with the JVM-hook researcher.

Persistence can be one optional JVM setting such as `persistenceDirectory: Path?`, not a public `EventStore` hierarchy. `null` means memory-only. When configured, it means offline replay is enabled; it does not upgrade an asynchronously admitted report to guaranteed durable storage at capture return. Document size/age limits and protected storage defaults; expose only limits customers actually need. If synchronous durable admission is later required, acknowledge its blocking cost with a separate explicit contract rather than changing `capture` silently.

#### Context, JSON usability, and thread safety

- **Prefer explicit per-report context.** A client can be shared across requests/threads; request user IDs and custom data must not be set by mutating a shared global user before a capture call. Default client context is frozen at construction; per-report values override matching defaults. Tags merge by key; custom data merges only at the top level, with the per-report value replacing the matching default value. Avoid undocumented recursive merges.
- **Use ordinary Kotlin data first.** Accept `mapOf("job" to jobId, "attempt" to 2, "cached" to false, "selection" to listOf("a", "b"))`, including nested string-keyed maps and nulls. Do not require `JsonElement`, `JsonObject`, `KSerializer`, `@Serializable`, Jackson nodes, or a public generic `serialize<T>()` entry point for this case. JSON encoding remains internal.
- **A broad type needs a narrow documented domain.** `Any?` is an ergonomic input type, not permission for arbitrary objects/reflection. Document supported primitives, finite numeric values, nested string-keyed maps, and lists. Normalize ordinary integral/floating values; reject nonfinite numbers, custom `Number` implementations unless explicitly supported, arbitrary objects, arrays unless deliberately supported, cycles, excessive depth/size, and non-string keys. Do not silently invoke arbitrary `toString()` or reflect object properties, which can expose secrets or execute user code.
- **Retain the exception when optional data is bad.** Recommended runtime policy: omit an invalid custom-data entry/subtree, retain valid siblings and the exception, and emit a bounded diagnostic identifying the field path but not its value. A prepared `ReportContext` normalizes/copies its data at construction; invalid-field notices can be retained as bounded metadata for diagnostics on capture. Configuration errors such as blank key/negative limits fail fast. Exceptions thrown by a consumer's builder lambda remain consumer-code errors, not successful reports. This distinction must be documented so consumers do not put arbitrary application work inside the reporting DSL.
- **Read-only is not enough.** Defensively snapshot nested custom-data collections as well as the outer map. The caller must not concurrently mutate a collection during snapshotting; mutation after the call/context construction must not affect a queued report. Do not claim a defensive copy can repair a race while the caller is modifying the source. Builders are confined to their construction call and are not thread-safe/reusable across concurrent calls.
- **The client is the thread-safe object.** Capture/admission and lifecycle state must handle concurrent calls; flush waiters must not cancel each other's waits; capture versus close has a documented admission boundary. User diagnostics may run on different SDK/caller threads and must be fast and thread-safe. Never call user diagnostics while holding internal locks. Contain callback failures without recursively reporting them.
- **Safety should be concise.** No compulsory report envelope, typed JSON-value tree, lock, coroutine scope, event ID, result matching, or per-report callback is required in the happy path. Payload limits/redaction protections apply by default; users should not have to opt in separately for every report. User input still needs deliberate data minimization.

This choice favors map usability over compile-time JSON-value checking. A fully typed value DSL would eliminate some invalid inputs, but adds another public type family and repetitive conversions. `Map<String, String>` is smaller but loses booleans/numbers/arrays and encourages JSON encoded inside strings. Raw JSON strings postpone validation and escaping problems. Optional serialization adapters can be added later as extensions without making serializer types mandatory.

#### Suspension, results, and diagnostics alternatives

| Choice | Trade-off | Recommended boundary |
| --- | --- | --- |
| Suspend-only `report` that uploads | Natural for request/response SDKs; caller gets actual attempt result. Cannot be called directly in ordinary callbacks or non-suspend fatal handlers, and ties reporting to the failed caller's lifetime. | Not the primary crash-reporting API. A later explicitly named `send`/awaited operation needs demonstrated demand. |
| Non-suspend capture with hidden blocking network | Superficially short call. May stall UI/exception paths and makes a coroutine-friendly API misleading. | Reject. Non-suspend alone does not mean nonblocking: specify no network wait and bounded local work. |
| Non-suspend admission + suspend bounded flush | Works in ordinary code; only waiting suspends; lifetime belongs to client. | Primary model. Snapshot CPU cost remains bounded; no promise of hard real-time or crash safety. |
| `Unit` from capture | Least result surface, normal logging-style usage. | Viable if all feedback is diagnostic-only, but loses a cheap admission check useful for tests and desktop handling. |
| Boolean from capture (`true = accepted`) | Small, but less self-describing when debugging. | Possible minimum, but prefer three broad `CaptureResult` categories without mandatory branching. |
| `Result<Unit>` / `Result<EventId>` | Familiar failure combinators. Success can be mistaken for upload success, and ordinary filters/full queues are not necessarily exception failures. Cancellation must not become `Result.failure`. | Do not use it for admission. Do not introduce both throwing and `Catching` methods without an actual use case. |
| Large sealed `DeliveryResult` hierarchy, `Deferred`, receipts/Flow | Rich per-event state. Couples users to retries/delivery lifecycles and creates extensibility/ABI obligations. | Out of scope. A small sealed admission result is possible, but offers little here over three categories plus diagnostics. |

The diagnostics value should be final, have read-only properties, and keep constructors internal. Prefer a small stable category plus a safe message, not an exhaustively matchable hierarchy mirroring internal failure causes. Do not require callers to log an arbitrary `Throwable` to learn why capture was rejected. Rate-limit repeated diagnostics and redact messages/`toString()`; do not log API keys or full custom data by default.

Ordinary SDK encoding, storage, queue, and network failures should become rejection/diagnostics rather than escape into the application's original error handling. Document that policy separately from invalid construction arguments, consumer lambda failures, and JVM fatal conditions; do not implement the promise by indiscriminately swallowing every `Throwable`. The public contract should not claim capture is infallible during VM resource exhaustion.

#### Cancellation and coroutine ownership

- The SDK owns delivery work until client close; it is not a child of whichever request or UI coroutine called `capture`. Do not accept a caller `CoroutineScope` just to make initialization “coroutine-friendly,” and do not return/expose the sender `Job`. Internal scope design is not part of this public API proposal.
- Filter routine `CancellationException` at capture by default so ordinary cancellation is not treated as a crash. Catch/rethrow cancellation at application boundaries; a reporting library cannot repair application code that swallows it. Do not add a default `runCatching { operation() }.onFailure(client::capture)` tutorial.
- Cancelling `flush` cancels waiting only, not already admitted delivery or other flush callers. An explicit flush timeout returns false; caller cancellation propagates as cancellation, not false or `Result.failure`. `close` is the explicit operation that stops owned work.
- Do not introduce a public `withReporting`/`launchReported` abstraction in v1. It would need to define rethrow/recovery, cancellation, duplicate reporting, result ownership, and nested scopes. A short explicit catch is easier to understand and does not force an event-delivery framework on every call.
- A documented `CoroutineExceptionHandler { _, error -> client.capture(error) }` can be used at an application-owned root/supervision boundary. It does **not** intercept every child, await deferred results, restore the coroutine, or preserve the runtime's previous fatal behavior automatically. It can overlap with the installed JVM handler. Publish such an example only with an explicit reporting owner; do not install a service-loaded global coroutine handler by default. Hook integration specifics belong to the other researcher.

#### Two proposed consumer examples

The following snippets are concise call-site sketches. `InvoiceService`, `Reply`, `DesktopApplication`, and the logging functions represent application code; no Raygun class in these snippets is implemented here.

**Server: one shared client, request-local data, and reporting at the final handled boundary.**

```kotlin
val raygun = RaygunClient(apiKey = settings.raygunKey) {
    release = settings.version
    captureUnhandledExceptions = true
    onDiagnostic = { log.warn(it.message) }
}

suspend fun invoiceReply(id: String, service: InvoiceService): Reply =
    try {
        Reply.ok(service.load(id))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        raygun.capture(failure) {
            tag("operation", "invoice.read")
            customData = mapOf("invoiceId" to id)
        }
        Reply.internalError() // This boundary owns and handles the failure.
    }

// Called by the server's normal lifecycle after requests have stopped.
suspend fun stopReporting() {
    try {
        if (!raygun.flush(timeout = 2.seconds)) log.warn("Reports remain unsent")
    } finally {
        raygun.close()
    }
}
```

Do not report here and then rethrow to another automatic/framework reporting boundary. If the framework owns unhandled request failures, integrate there instead of adding this catch. Normal request cancellation is rethrown. This example does not claim that a thread hook observes exceptions handled by a server framework or failures stored in `Deferred`.

**Desktop: optional disk replay, reusable immutable context, and bounded shutdown off the UI thread.**

```kotlin
val raygun = RaygunClient(apiKey = settings.raygunKey) {
    release = appVersion
    captureUnhandledExceptions = true
    persistenceDirectory = appData.resolve("raygun") // JVM Path, opt-in.
    onDiagnostic = { desktopLog.warn(it.message) }
}
val importContext = ReportContext {
    tag("screen", "import")
    customData = mapOf("format" to "csv", "previewEnabled" to true)
}

fun showImportFailure(failure: Exception) {
    raygun.capture(failure, context = importContext)
    showErrorDialog("Import failed") // UI recovery is the application's choice.
}

// Invoked in the application's shutdown coroutine, not runBlocking on the UI.
suspend fun DesktopApplication.stopReporting() {
    try {
        if (!raygun.flush(timeout = 2.seconds)) desktopLog.info("Retry next run")
    } finally {
        raygun.close()
    }
}
```

“Retry next run” applies only to records actually persisted and retained, not every accepted in-memory report. Do not imply that queue admission is already durable. Neither shutdown example promises completion after a fatal VM error, process kill, or power failure. If shutdown runs in an already-cancelled scope and finishing a bounded wait is required, the application may use `withContext(NonCancellable)` around cleanup; that is a deliberate lifecycle policy, not an SDK default that defeats cancellation. [Cancellation cleanup guidance](https://kotlinlang.org/docs/cancellation-and-timeouts.html).

### Gaps

- `flush` success must be matched to actual ingestion acknowledgements, discard/retry policy, and persistence implementation. The proposed pending-set boundary is a requirement to evaluate, not evidence of an existing mechanism.
- Sensitive-data defaults and exact payload normalization limits need the ingestion/privacy work. This note recommends their call-site usability and observable error policy, not new Raygun schema fields.
- Existing RG4Android/RG4Apple behavior may not expose identical admission/flush guarantees. A future facade must document differences or narrow its common guarantee; it must not fabricate acknowledgements.

## How can this API evolve without sacrificing Kotlin ergonomics or promising KMP early?

### Takeaway

Keep common-shaped values where practical, but publish an honest JVM library now. Protect a small stable API with compatibility checks; keep JVM-only hooks/storage adapters explicitly JVM-specific and move code to common source sets only when there is an actual second backend and tested behavior.

### Cited Findings

- Named arguments improve call-site intent, but public parameter names/order should remain consistent. Adding defaulted arguments is not automatically binary-compatible. Public data-class generated methods and inline `@PublishedApi` references enlarge the compatibility surface. [Consistency](https://kotlinlang.org/docs/api-guidelines-consistency.html), [backward compatibility](https://kotlinlang.org/docs/api-guidelines-backward-compatibility.html).
- A Kotlin library can use explicit API mode to prevent accidental public declarations/inferred return-type changes. Kotlin Gradle plugin 2.2+ supports binary compatibility validation. [Simplicity](https://kotlinlang.org/docs/api-guidelines-simplicity.html#use-explicit-api-mode), [compatibility validation guidance](https://kotlinlang.org/docs/api-guidelines-backward-compatibility.html#binary-compatibility-validation-in-the-kotlin-gradle-plugin).
- KMP guidance places APIs in the broadest relevant source set, with platform-specific options where appropriate and documented behavior differences. This is not a requirement that every JVM API already be an `expect` declaration. [Building for multiplatform](https://kotlinlang.org/docs/api-guidelines-build-for-multiplatform.html).
- Kotlin-to-Java interoperability provides `@JvmStatic` and `@JvmOverloads`; Kotlin defaults are not ordinary Java overloads. These tools exist but do not require designing the primary Kotlin API as a Java builder. Current documentation also describes experimental `@IntroducedAt` version-based overload generation; manual preserved overloads avoid making v1 depend on that experimental feature. [Calling Kotlin from Java, 2026-08-13](https://kotlinlang.org/docs/java-to-kotlin-interop.html), [backward compatibility](https://kotlinlang.org/docs/api-guidelines-backward-compatibility.html#use-overloads-to-preserve-binary-compatibility).

### Inferences

#### Compatibility rules for the proposed API

1. **Freeze primary call signatures.** The initial `capture(exception, context = Empty)` default is useful; adding a new `severity`, `attachments`, or `user` parameter later still changes the generated default-call ABI. Extend the context/configuration builder instead, or add explicit overloads while preserving the old descriptors/default entry points. Changing parameter names can break source using named arguments even when bytecode is unchanged.
2. **Keep builders local and additive.** Final builder classes with properties/methods are easier to evolve than consumer-implemented option interfaces. Do not make mutable builder objects the runtime config. Adding DSL names can still introduce source ambiguity with receiver extensions, so “additive” is not an absolute source-compatibility guarantee.
3. **Do not expose public data classes for evolving option/context/result records.** Final classes with internal/private construction and read-only properties allow controlled evolution. A builder can produce a final immutable snapshot without making the public model a data class. Useful redacted `toString()` can be handwritten.
4. **Avoid public inline/reified APIs in v1 unless required.** Configuration and capture lambdas do not need `inline`. Public inline snapshot/redaction/reporting logic would remain in old consumer binaries after upgrading the SDK; `@PublishedApi` helpers would become compatibility obligations. Do not inline security-sensitive normalization merely to remove a lambda allocation. Optional serialization adapters may later need reification, with a deliberately narrow ABI.
5. **Keep result categories broad and stable.** An exhaustively matched sealed result/enum can create source and behavioral compatibility problems when expanded. Do not encode every retry reason as a new public subtype/case. Conversely, do not rename or reinterpret `ACCEPTED` to mean sent in a later release.
6. **Keep admission, durability, and completion separate.** Changing admission from local bounded work to network-blocking behavior is a behavioral break even if the signature is unchanged. Changing `close()` to start waiting unexpectedly can break UI/lifecycle behavior. Preserve documented defaults or make the migration explicit.
7. **Test old binaries as well as new source.** API dumps/checks should be paired with a previously compiled Kotlin client that uses defaults/DSL overloads, named-argument source fixtures, and basic Java calls. Include negative DSL scope/invalid-data tests, caller-owned collection mutation after capture, concurrent capture/close, diagnostic recursion, cancellation, and shutdown semantics. These are proposed checks, not tests run here.

#### Core members versus extensions

- Keep stateful core operations (`capture`, `flush`, `close`) discoverable on the client. The DSL capture overload can be a thin public extension over `capture(exception, context)` if that materially keeps the core smaller; it must not implement a different reporting policy.
- Add optional Ktor/server adapters, `kotlinx.serialization` conversion helpers, and coroutine handler helpers as separate extensions/integrations only when requested. Consumers should not need extra imports just to call the one core report operation.
- Avoid `Throwable.report()` with a hidden global client. An extension that needs a client should receive it explicitly; otherwise ownership becomes harder to test and understand.
- Do not expose raw payload events, arbitrary interceptor chains, transport factories, or queue/store interfaces for hypothetical extensibility. Add a narrowly scoped redaction/filter callback only if concrete requirements cannot be met with safe metadata input/defaults. A full mutable `beforeSend(Event)` API is not free: it creates another public event model and threading contract.

#### Java is supported, but secondary

- Preserve an ordinary JVM-callable core accepting `Throwable` and explicit `ReportContext`. A Kotlin-friendly DSL and `Duration` may remain the primary API even if Java users need a more verbose call.
- Add a no-context Java overload and a small static factory only if needed; do not generate every permutation with `@JvmOverloads` or introduce a parallel builder hierarchy preemptively. If binary Kotlin compatibility requires a bridge, test that separately: `@JvmOverloads` is not a universal fix for Kotlin `$default` call sites.
- Do not let Java convenience force suspend lifecycle operations into callback-based APIs. A bounded JVM blocking flush adapter can be introduced later for actual Java/non-coroutine callers; it should have an explicit `Blocking` name and must not be the path used on UI/fatal-handler threads.

#### Leave a path to commonMain without publishing promises

- Prefer `Throwable`, `String`, Kotlin collections, and `kotlin.time.Duration` in the conceptual core; no public `java.util.concurrent.Future`, `Thread`, `StackTraceElement`, `File`, `HttpClient`, `JsonElement`, or `CoroutineScope` is needed for ordinary capture. Internal stack extraction and delivery can remain JVM-specific.
- A JVM persistence path can legitimately use `Path` now. Keep it out of `ReportContext` and isolate it as a JVM configuration option/helper when common configuration is introduced later. Do not replace a useful JVM type with a string pretending filesystem semantics are portable, or invent a storage-provider abstraction merely to avoid one future migration.
- Do not publish empty `expect/actual` providers, fake common thread IDs, universal unhandled-handler interfaces, or unimplemented platform artifacts. Source-compatible-looking types cannot erase platform-specific fatal behavior.
- If Android/Apple facades become committed, share the small client/context vocabulary and normalize only behavior the delegates can actually provide. Keep platform initialization/hook/storage options in appropriate source sets. Preserve the JVM package and descriptors or ship compatibility adapters; moving code into KMP is not automatically binary-neutral.
- Favor internal composition over a public implementable `RaygunProvider` interface in v1. If a future common facade needs backend delegation, that can begin as an internal contract rather than an ecosystem extension point consumers must understand.

### Gaps

- Final naming, release/environment schema mapping, payload privacy defaults, queue acceptance guarantees, and fatal hook ownership must be reconciled with the report/API/JVM-hook researchers. No hook algorithm is proposed here.
- The most important usability assumption is that customers want concise Kotlin configuration and reporting with transparent semantics, not simply a renamed Java API. Validate the two call sites with actual customers before stabilizing the contract.
- This is research and contract comparison only. Examples were reviewed for intended semantics but not compiled against a runtime, because the proposed API does not exist.

#### Local clones

- `awslabs/aws-sdk-kotlin` at `f30485fdf171194cdd4e00fc9c295de9b7329661`: `/tmp/amp-librarian/awslabs__aws-sdk-kotlin`.
- `ktorio/ktor` at `3bcd1654d99bbd43a3678b6668f049390a8c3903`: `/tmp/amp-librarian/kotlin-api/ktorio__ktor`. A different pre-existing `/tmp/amp-librarian/ktorio__ktor` directory lacked Git metadata and was left unchanged.
- `getsentry/sentry-kotlin-multiplatform` at `ebbb469387eb4d42c5d77756013424a8cd24088d`: `/tmp/amp-librarian/getsentry__sentry-kotlin-multiplatform`.

# Kotlin/JVM core API and usage

Use the core to report a `Throwable` or an explicit `ErrorInfo`, attach bounded application context, and manage delivery and shutdown. All public types in this guide are in `com.raygun.kotlin`.

This guide describes the **unpublished alpha**, not a release approval, a published dependency, or verified Raygun ingestion/grouping. Use JDK 17 for these local examples; target-17 bytecode alone does not qualify every later runtime. The project uses the [MIT License](../../LICENSE); public release coordinates haven't been approved. Start with the repository's [local artifact qualification](../../README.md#development-status) and [local sample instructions](../../samples/README.md), not an invented Maven Central dependency. Framework integration is separate; this page describes only the core.

For delivery, persistence, privacy, and shutdown details, see [Core operations](operations.md). For release evidence and unresolved gates, see the [release-candidate checklist](../release-candidate.md).

## Install the local candidate

Use a Kotlin/JVM application with a JDK 17 toolchain. This checkout builds with Kotlin 2.4.21 and Gradle 9.9.2; review the [build-tool security and compatibility limits](../dependencies.md#build-tool-security-and-compatibility). The [isolated artifact consumer](../../qualification/consumer/) verifies the selected compiler/runtime rather than inferring support from a version number.

From the SDK checkout, generate both candidate artifacts and run isolated consumption checks:

```sh
./qualification/qualify-local-artifact.sh
```

In your application's `build.gradle.kts`, add this repository and dependency:

```kotlin
repositories {
    maven { url = uri("/ABSOLUTE/PATH/TO/raygun4Kotlin/build/qualification-repository") }
    mavenCentral()
}
dependencies {
    implementation("local.raygun.qualification:raygun-kotlin-jvm:0.0.0-local")
}
```

Replace the repository path with the SDK checkout's absolute path. These coordinates resolve generated local artifacts only, not a published Raygun release. Do not use `mavenLocal()` or add the SDK source directory to pretend an artifact works. The core brings Kotlin stdlib and runtime-only Gson; it does not bring Ktor or coroutines. For server integration, follow the [separate Ktor guide](ktor.md).

To execute a complete dummy-key loopback example without configuring a receiver yourself, run `./gradlew :samples:cli:run` from the SDK checkout. The [sample instructions](../../samples/README.md) explain its output and additional server/desktop modes. The factory example below illustrates application integration; it requires the stated receiver and is not that self-contained sample.

## Create a client

The public entry point is a top-level Kotlin factory, not a public constructor:

```kotlin
fun RaygunClient(
    apiKey: String,
    configure: ClientBuilder.() -> Unit = {},
): RaygunClient
```

Construction snapshots and validates defaults, opens optional storage, loads replay records, starts daemon workers, and optionally installs the default uncaught-exception handler. **Construction with persistence enabled can start replay without any call to `capture`. Decide consent before constructing the client.** Keep a client for the application lifetime instead of creating one for each request.

This loopback-only example requires a local receiver at port `18081` that accepts `POST /entries`. It uses no real key and cannot confirm Raygun behavior:

```kotlin
import com.raygun.kotlin.CaptureResult
import com.raygun.kotlin.RaygunClient
import java.net.URI
import kotlin.time.Duration.Companion.seconds

fun reportToLocalReceiver() {
    val client = RaygunClient("local-guide-dummy-key") {
        endpoint = URI("http://127.0.0.1:18081/entries")
        release = "local-example"
        includeExceptionMessages = false
        includeSourceFileNames = false
        defaultContext { tag("example-service") }
    }
    try {
        val admission = client.capture(IllegalStateException("Synthetic example")) {
            tag("manual")
            customData = mapOf("operation" to "example", "attempt" to 1)
        }
        if (admission == CaptureResult.ACCEPTED) {
            val confirmed = client.flushBlocking(5.seconds)
            // Inspect confirmed: false does not mean the receiver received nothing.
        }
    } finally {
        client.close() // Does not flush.
        check(client.awaitClosed(3.seconds)) { "SDK cleanup is not confirmed" }
    }
}
```

The endpoint defaults to real Raygun. For an explicitly authorized live test only, obtain a dedicated test application's ingestion key, omit the loopback override, and supply the key yourself. None of these examples discovers credentials or authorizes a live request.

### ClientBuilder properties and defaults

Configure these properties inside the factory lambda. They are configuration-time values, not mutable client settings.

| Property | Type and default | Behavior |
| --- | --- | --- |
| `release` | `String? = null` | Optional application version, serialized as `details.version`. Non-null values must not be blank. |
| `captureUnhandledExceptions` | `Boolean = false` | Opts into the JVM default-uncaught-handler boundary. Only one client can own this boundary. |
| `includeExceptionMessages` | `Boolean = true` | When false, omits error messages recursively, including causes. Does not scan other context. |
| `includeSourceFileNames` | `Boolean = true` | When false, omits error stack-frame filenames recursively. Class, method, and available line information remain. |
| `endpoint` | `URI = URI("https://api.raygun.com/entries")` | HTTPS, or HTTP only for `localhost`, `127.0.0.1`, or `[::1]`. No user information, query, or fragment. Redirects are disabled. |
| `persistenceDirectory` | `Path? = null` | Optional private application-owned directory. Enables synchronous capture-time storage and automatic startup replay. |
| `beforeManualSend` | `((ManualEvent) -> ManualEvent?)? = null` | Runs once for a valid, bounded manual event before admission. Return an event or replacement to continue, or null to ignore. Not called for uncaught reports, retries, or replay. |
| `onDiagnostic` | `((String) -> Unit)? = null` | Optional logging-only callback. No diagnostic output is installed by default. Must not block or report back into the client. |

`defaultContext(configure: ReportContext.() -> Unit)` configures shared context. Repeated calls edit the same builder before the factory snapshots it. Do not retain builders to reconfigure a running client. Defaults are frozen before workers start or the hook is published; later mutation of your original maps/lists does not update the client.

Factory validation requires a nonblank API key without CR/LF that is also valid as a JDK HTTP header value. This validation does not check authorization with Raygun. Invalid configuration/defaults throw rather than returning a `CaptureResult`. Storage failures and ownership conflicts can also fail construction. Application exceptions thrown by configuration lambdas propagate to their caller.

There are no public queue-size, retry-count, transport, timeout, retention, or payload-limit builder properties. The fixed limits described here are prototype behavior, not configurable promises.

## Capture an error

The client has four manual overloads:

```kotlin
fun capture(error: Throwable): CaptureResult
fun capture(error: Throwable, configure: ReportContext.() -> Unit): CaptureResult
fun capture(error: ErrorInfo): CaptureResult
fun capture(error: ErrorInfo, configure: ReportContext.() -> Unit): CaptureResult
```

Capture projects and validates the error and context on the calling thread. With persistence enabled, capture also performs synchronous disk I/O. Run it off UI and request/event-loop threads. Background delivery starts only after admission; capture does not wait for an HTTP response.

The enum distinguishes these outcomes:

| `CaptureResult` | Meaning |
| --- | --- |
| `ACCEPTED` | Admitted for managed delivery, with a successful synchronous storage step if storage is enabled. Not remote acceptance, guaranteed durability, dashboard visibility, or exactly-once delivery. |
| `IGNORED` | The manual filter returned null. No admission, storage, or delivery for this report. |
| `REJECTED` | Not admitted: for example, closed client, stopped ordinary sender, full queue/storage, invalid context, oversized payload, filter failure, or same-thread callback recursion. |

The per-capture `configure` lambda runs before the core's manual-capture exception containment. If your lambda throws, that exception propagates instead of becoming `REJECTED`. Exceptions during projection, filtering, normalization, and encoding normally produce `REJECTED`; JVM `Error` failures are not isolated. Do not treat this SDK as a safe recovery mechanism for memory exhaustion or other fatal runtime failures.

### Throwable projection

`capture(Throwable)` preserves the JVM exception class and available message, original frame order, class/method/file information, and nonnegative line numbers. Negative/unknown JVM line numbers are omitted. It follows `cause` order and stops identity cycles. It does not report suppressed exceptions, fabricate columns or missing locations, or unwrap framework wrappers automatically.

The fixed projection limits are 64 frames for each error and 8 errors in the cause chain, including the outer error. Error strings follow the text bounds described in [Context limits](#context-limits). Message and filename privacy apply recursively before the manual callback and before storage/delivery. Backend acceptance and grouping of frameless errors and unknown locations remain unqualified.

### Explicit ErrorInfo and StackFrame

Use `ErrorInfo` to import an error without a live `Throwable`, including per-cause data and source columns:

```kotlin
import com.raygun.kotlin.ErrorInfo
import com.raygun.kotlin.RaygunClient
import com.raygun.kotlin.StackFrame

fun reportImportedError(client: RaygunClient) = client.capture(
    ErrorInfo(
        className = "ExampleImportError",
        message = "Synthetic import failure",
        stackTrace = listOf(StackFrame(
            className = "example.Importer",
            methodName = "readRecord",
            fileName = "Importer.kt",
            lineNumber = 24,
            columnNumber = 7,
        )),
        data = mapOf("format" to "example"),
        innerError = ErrorInfo(className = "ExampleParseError"),
    ),
)
```

`ErrorInfo` has these constructor properties:

| Property | Type and default |
| --- | --- |
| `className` | Required nonblank `String` |
| `message` | `String? = null` |
| `stackTrace` | `List<StackFrame> = emptyList()` |
| `data` | `Map<String, Any?> = emptyMap()` |
| `innerError` | `ErrorInfo? = null` |

All `StackFrame` constructor properties are nullable and default to null: `className: String?`, `methodName: String?`, `fileName: String?`, `lineNumber: Int?`, and `columnNumber: Int?`. Supplied line/column numbers must be nonnegative. The same frame/cause limits and privacy rules apply to explicit errors. Supply only truthful locations; an empty stack is valid local input, not certified backend behavior.

## Configure ReportContext

`ReportContext` is a DSL builder supplied by `capture`, `defaultContext`, or `ManualEvent.withContext`; it has no public constructor. All fields are opt-in. No host, user, request, environment, or breadcrumb collection occurs automatically.

The initial builder values are null or empty:

| Property or function | Type / initial value | Capture behavior with defaults |
| --- | --- | --- |
| `user` | `RaygunUser? = null` | Omission inherits. Assignment replaces the whole user; explicit null clears it. |
| `userId` | `String?`, initially null | Convenience view/setter for `user.identifier`. Setting an ID creates an identifier-only user; explicit null clears the whole user. |
| `tag(value)` | `String` argument | Adds a tag to an insertion-ordered set. Default and report tags are unioned without duplicates. There is no public tags setter or clear method. |
| `customData` | `Map<String, Any?> = emptyMap()` | Maps to `details.userCustomData`. Top-level report keys replace default keys. |
| `errorData` | `Map<String, Any?> = emptyMap()` | Top-level merge of default and report data, then overlay onto the outer error's explicit `ErrorInfo.data`. Report/context keys win collisions; inner-error data is separate. |
| `groupingKey` | `String? = null` | Non-null overrides inherited key; requires 1–100 UTF-16 code units. Backend grouping effects require qualification. |
| `machineName` | `String? = null` | Non-null replaces inherited value. Does not inspect the host. |
| `request` | `RequestData? = null` | Non-null replaces the whole inherited request, not individual fields. |
| `responseStatusCode` | `Int? = null` | Must be 100–599. Maps to `details.response.statusCode`; see whole-response replacement below. |
| `responseStatusDescription` | `String? = null` | Explicit text for `details.response.statusDescription`, bounded like other context strings. See whole-response replacement below. |
| `environment` | `EnvironmentData? = null` | Non-null replaces the whole inherited environment, not individual fields. |
| `breadcrumbs` | `List<Breadcrumb> = emptyList()` | Nonempty list replaces defaults; lists are not appended together. |
| `occurredOn` | `Instant? = null` | Per-report timestamp, otherwise capture time in UTC. `defaultContext.occurredOn` is not used as a timestamp default. |

Map merging is **shallow**, not recursive. An empty report map does not remove default keys. For inherited optional fields other than user identity, assigning null means inherit, not clear. The occurrence timestamp follows its separate rule in the table. Empty report breadcrumbs do not clear inherited breadcrumbs. An environment with no supplied fields also does not clear a default environment. To remove optional context, return a `withContext` replacement from the manual filter; it starts without defaults.

The two response properties form one optional response object. Supplying either property replaces the **whole** default response, so a report-specific code cannot retain a misleading default description. Supply both when both apply. Leaving both null inherits the default object; `withContext {}` removes it. Description-only context is accepted locally without inventing a status code. Neither property is derived from the ingestion response or proves that your application's response reached its caller. The description appears in Raygun's [troubleshooting example](https://raygun.com/documentation/product-guides/crash-reporting/troubleshooting/#send-test-crash-report), not the main API example; its backend consumption/display and description-only acceptance still require service qualification.

For user identity, the final assignment wins. `user = RaygunUser(...)` replaces an inherited user, including fields such as email. A subsequent `userId = "other-id"` removes those extra fields. Either `userId = null` or `user = null` clears all inherited identity for that event only. It does not alter defaults used for uncaught events or future manual captures. Avoid request-specific identity in application-wide defaults.

This helper adds explicitly selected context to an existing client without collecting a request:

```kotlin
import com.raygun.kotlin.Breadcrumb
import com.raygun.kotlin.EnvironmentData
import com.raygun.kotlin.RaygunClient
import com.raygun.kotlin.RaygunUser
import com.raygun.kotlin.RequestData

fun reportOperation(client: RaygunClient, error: Throwable) = client.capture(error) {
    user = RaygunUser(identifier = "synthetic-account", isAnonymous = true)
    tag("checkout-example")
    customData = mapOf("operation" to "validate", "retryable" to false)
    errorData = mapOf("category" to "example")
    request = RequestData(httpMethod = "POST", url = "/example-operation")
    responseStatusCode = 500
    responseStatusDescription = "Internal Server Error"
    breadcrumbs = listOf(Breadcrumb(category = "operation", message = "Validation started"))
    environment = EnvironmentData(architecture = "example-architecture", utcOffset = -3.5)
}
```

### RaygunUser

The constructor requires a nonblank `identifier: String`. The remaining properties default to null: `isAnonymous: Boolean?`, `email: String?`, `fullName: String?`, `firstName: String?`, and `uuid: String?`. These are explicit application values, not authentication or identity discovery. Include only fields that you need and have permission to send.

### RequestData

The constructor accepts `hostName: String?`, `url: String?`, `httpMethod: String?`, `ipAddress: String?`, and `rawData: String?`, each defaulting to null. The `queryString`, `form`, and `headers` properties each have type `Map<String, Any?>` and default to `emptyMap()`.

No request inspection or credential filtering occurs automatically. `ipAddress` maps to wire key `iPAddress`. Supply safe routes rather than URLs containing secrets, and explicitly allowlist headers/query/form values.

- A nonempty `form` requires `httpMethod = "POST"` and a string `Content-Type` header whose media type is `application/x-www-form-urlencoded`. Method/header-name/media-type matching is case-insensitive; content-type parameters are ignored for this check.
- Non-null `rawData` requires a supplied method other than GET. Its content type cannot be `text/html` or `application/x-www-form-urlencoded`.
- Form keys and direct string values are truncated to 256 UTF-16 code units. Nested values use the general context limits. Raw data is truncated to a valid code-point prefix of at most 4,096 UTF-8 bytes.
- Unsupported form/raw combinations reject the report; the SDK does not convert one representation into another.

### Breadcrumb

The constructor has `timeStamp: Instant = Instant.now()` and `customData: Map<String, Any?> = emptyMap()`. All other properties default to null: `level: String?`, `type: String?`, `category: String?`, `message: String?`, `className: String?`, `methodName: String?`, and `lineNumber: Int?`.

The core retains the last 32 supplied breadcrumbs in list order and serializes timestamps as epoch milliseconds. It does not maintain an automatic breadcrumb buffer or validate a fixed set of level/type strings. Breadcrumb messages and filenames in application context are not removed by error-message/filename privacy switches.

### EnvironmentData

Every constructor argument is optional and defaults to null. Unavailable properties are omitted. Constructing this value does not inspect the host/device/browser. `diskSpaceFree` takes a defensive read-only copy at construction; other context containers are snapshotted during capture.

These are all 28 typed inputs and their exact wire keys:

| Kotlin property | Type | Wire key / unit |
| --- | --- | --- |
| `processorCount` | `Int?` | `processorCount` |
| `osVersion` | `String?` | `osVersion` |
| `windowBoundsWidth` | `Int?` | `windowBoundsWidth` |
| `windowBoundsHeight` | `Int?` | `windowBoundsHeight` |
| `browserWidth` | `Int?` | `browser-Width` |
| `browserHeight` | `Int?` | `browser-Height` |
| `screenWidth` | `Int?` | `screen-Width` |
| `screenHeight` | `Int?` | `screen-Height` |
| `resolutionScale` | `Double?` | `resolutionScale` |
| `colorDepth` | `Int?` | `color-Depth` |
| `currentOrientation` | `String?` | `currentOrientation` |
| `cpu` | `String?` | `cpu` |
| `packageVersion` | `String?` | `packageVersion` |
| `architecture` | `String?` | `architecture` |
| `deviceManufacturer` | `String?` | `deviceManufacturer` |
| `model` | `String?` | `model` |
| `totalPhysicalMemory` | `Double?` | `totalPhysicalMemory`, MB |
| `availablePhysicalMemory` | `Double?` | `availablePhysicalMemory`, MB |
| `totalVirtualMemory` | `Double?` | `totalVirtualMemory`, MB |
| `availableVirtualMemory` | `Double?` | `availableVirtualMemory`, MB |
| `diskSpaceFree` | `List<Double>?` | `diskSpaceFree`, GB for each disk |
| `deviceName` | `String?` | `deviceName` |
| `locale` | `String?` | `locale` |
| `utcOffset` | `Double?` | `utcOffset`, hours; negative finite values are valid |
| `browser` | `String?` | `browser` |
| `browserName` | `String?` | `browserName` |
| `browserVersion` | `String?` | `browser-Version`, full user-agent string described by ingestion, not just a numeric version |
| `platform` | `String?` | `platform` |

All numeric environment values must be finite. Counts, dimensions, scales, memory, and disk values must be nonnegative; `utcOffset` may be negative. Supplying a negative or nonfinite measurement rejects the report.

### Context limits

These bounds are private implementation behavior, not configuration options:

- JSON values support null, strings, booleans, `Byte`, `Short`, `Int`, `Long`, finite `Float`/`Double`, lists, and string-keyed maps. Arrays, sets, arbitrary objects, enums, `BigInteger`, and `BigDecimal` are not supported values. There is no reflection or automatic `toString()` conversion.
- Each JSON-value normalization traversal allows at most 2,048 nodes, with the root at depth 0 and a maximum depth of 8. Containers with identity cycles reject; reusing a noncyclic value is allowed. These are per-traversal bounds, not a promise that merged output of that size fits.
- General text is truncated to 4,096 UTF-16 code units; map keys and tags to 256. Truncation avoids splitting a valid surrogate pair. Key collisions within a normalized object reject instead of overwriting silently. Retained unpaired UTF-16 surrogates reject before storage or transmission; valid supplementary Unicode is preserved.
- Each default/report context retains its first 32 distinct input tags before their union. The merged list can therefore contain up to 64 tags. Breadcrumbs retain the last 32 entries of the selected list.
- The final encoded JSON report must be at most 120,000 UTF-8 bytes, including escaping and envelope fields. A smaller input can still exceed that byte limit. Unsupported, cyclic, too-deep, or oversized values reject rather than being converted to strings.

Input maps/lists are copied into owned JSON during capture, not when you construct every public DTO. Do not mutate input containers concurrently with capture. Do not retain a `ReportContext` to edit a report after capture.

## Filter and replace manual events

`beforeManualSend` receives an owned, bounded, already privacy-filtered `ManualEvent`, not a live `Throwable` or application object graph. Its public properties are `occurredOn: Instant`, `error: ErrorInfo`, and `context: ReportSnapshot`. There is no public event constructor or `capture(ManualEvent)` overload.

Configure a filter in the factory:

```kotlin
import com.raygun.kotlin.ClientBuilder

fun ClientBuilder.configureManualFilter() {
    beforeManualSend = { event ->
        if ("expected-validation" in event.context.tags) {
            null
        } else {
            event.withContext {
                // Replacement: only this optional context survives, not defaults.
                event.context.tags.forEach { tag(it) }
                customData = mapOf("operation" to "example")
                user = null
            }
        }
    }
}
```

The two replacement methods return new events; they do not mutate the input:

- `withError(error: ErrorInfo): ManualEvent` replaces the explicit error, preserving occurrence time and explicit context. Existing context-contributed outer error data is applied over the replacement's own data.
- `withContext(configure: ReportContext.() -> Unit): ManualEvent` replaces optional context **without merging defaults**. Unspecified user, tags, custom data, request, response, environment, breadcrumbs, grouping key, and machine name are removed. The error, application version, and SDK identity remain. Explicit per-error data survives; prior context-contributed `errorData` is removed unless supplied again. If a context key had hidden an explicit error-data key, removing context data reveals the explicit value. A supplied `occurredOn` replaces the original; omission preserves the original timestamp.

`ReportSnapshot` exposes read-only `tags: List<String>`, `customData: Map<String, Any?>`, `user: RaygunUser?`, `groupingKey: String?`, `machineName: String?`, `responseStatusCode: Int?`, `responseStatusDescription: String?`, `request: RequestData?`, `environment: Map<String, Any?>`, and `breadcrumbs: List<Breadcrumb>`. Its environment uses wire keys, not an `EnvironmentData` object. There is no `errorData` property: inspect the combined outer `event.error.data`. There is no snapshot `userId` convenience property; use `snapshot.user?.identifier`.

Snapshot containers, including nested maps/lists and error data/frames, cannot mutate the event. Retaining an event retains its owned JSON and privacy flags, not the client, default builders, callbacks, or the original exception. The receiving client reapplies its message/filename privacy policy and validates the final byte budget before admission. A replacement cannot opt out of that policy.

The filter runs once, synchronously, on the capturing thread. It does not run on retries, replay, or the uncaught lane. Filter exceptions or invalid output reject; an `InterruptedException` restores the caller's interrupt flag. JVM `Error` failures propagate. Same-thread recursive capture into that client is rejected. A filter that returns after the client closes cannot admit its report. Avoid blocking work and request/event-loop execution in filters.

## Lifecycle and purge API

The public lifecycle surface is:

| Function | Result and constraints |
| --- | --- |
| `flushBlocking(timeout: kotlin.time.Duration): Boolean` | Waits for ordinary/replay reports pending and offered at entry. Excludes future admissions, preparing captures, and uncaught-lane work. True for an empty set, or when every observed report has confirmed transport acceptance. A timeout does not cancel delivery. |
| `close(): Unit` | Implements `AutoCloseable`. Idempotently revokes admissions, requests cancellation, and starts asynchronous release. Does not flush or purge. `use { ... }` closes but does not implicitly flush or await release. |
| `awaitClosed(timeout: kotlin.time.Duration): Boolean` | After close, waits for active SDK work and storage/handler ownership release. False before close, on timeout/interruption, or cleanup failure. Does not flush or prove physical HTTP cleanup. |
| `purgeStoredReports(directory: java.nio.file.Path): Unit` | Top-level function. Deletes retained reports, partial files, and identity binding under exclusive storage ownership. Missing directory is a no-op. Throws if ownership cannot be acquired or deletion fails. Leaves the directory and lock file; cannot recall transmitted requests. |

Both duration-taking methods require a finite, nonnegative duration and throw `IllegalArgumentException` otherwise. Interrupted waits return false and restore the interrupt flag. See [Shutdown and ownership release](operations.md#shutdown-and-ownership-release) before purging or replacing a client.

## Call the core from Java

The core exposes JVM bytecode, but this prototype does not claim comprehensive Java ergonomics. The top-level factory is available through `RaygunClientKt`, builder properties use setters, and receiver lambdas return Kotlin `Unit`. Kotlin default arguments do not create general Java constructor overloads. `kotlin.time.Duration` lifecycle methods are not Java-friendly `java.time.Duration` bridges.

This focused factory helper matches the surface exercised by the [isolated Java consumer](../../qualification/consumer/src/main/java/qualification/JavaCaller.java). Pass an explicit loopback endpoint for local use:

```java
import com.raygun.kotlin.CaptureResult;
import com.raygun.kotlin.RaygunClient;
import com.raygun.kotlin.RaygunClientKt;
import java.net.URI;
import kotlin.Unit;

final class LocalReporting {
    static RaygunClient create(URI loopbackEndpoint) {
        return RaygunClientKt.RaygunClient("local-guide-dummy-key", builder -> {
            builder.setEndpoint(loopbackEndpoint);
            builder.setRelease("java-local-example");
            return Unit.INSTANCE;
        });
    }

    static CaptureResult report(RaygunClient client) {
        return client.capture(new IllegalStateException("Synthetic Java example"));
    }
}
```

The caller owns the returned client and must arrange shutdown; this helper does not wait for delivery. Use Kotlin lifecycle code when you need the documented duration-based flush and ownership waits. Do not infer qualification of every Java-facing constructor or signature from this example.

## Source basis

This guide was derived from the local core sources during the November 26, 2026 release-candidate documentation pass: [`Configuration.kt`](../../src/main/kotlin/com/raygun/kotlin/Configuration.kt), [`RaygunClient.kt`](../../src/main/kotlin/com/raygun/kotlin/RaygunClient.kt), [`ManualEvent.kt`](../../src/main/kotlin/com/raygun/kotlin/ManualEvent.kt), [`Environment.kt`](../../src/main/kotlin/com/raygun/kotlin/Environment.kt), [`Payload.kt`](../../src/main/kotlin/com/raygun/kotlin/Payload.kt), and [`Spool.kt`](../../src/main/kotlin/com/raygun/kotlin/Spool.kt). Reconcile this reference with any subsequent API additions or fixes before approving a candidate; historical architecture proposals are not an alternative API reference.

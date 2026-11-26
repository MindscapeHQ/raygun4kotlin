# Report errors from Ktor

Use the separately packaged `RaygunKtorReporter` at one application-owned error boundary. It preserves your response policy and original throwable while moving synchronous SDK preparation, filtering, and optional persistence to `Dispatchers.IO`. The core library has no Ktor or coroutine dependency.

The candidate targets Ktor 3.6.2 and JDK 17. It is not published externally, and live Raygun acceptance/grouping remains a release gate. Follow the [release checklist](../release-candidate.md) for qualification status.

## Install the local candidate

From this repository, publish only to its generated qualification directory:

```sh
./gradlew :publishLocalQualificationPublicationToLocalQualificationRepository \
  :integrations:ktor:publishLocalQualificationPublicationToLocalQualificationRepository
```

Resolve the adapter from that directory in a separate JVM application:

```kotlin
repositories {
    maven { url = uri("/ABSOLUTE/PATH/TO/raygun4Kotlin/build/qualification-repository") }
    mavenCentral()
}
dependencies {
    implementation("local.raygun.qualification:raygun-kotlin-ktor:0.0.0-local")
    implementation("io.ktor:ktor-server-cio:3.6.2")
    implementation("io.ktor:ktor-server-status-pages:3.6.2")
}
```

Replace the repository path with this checkout's absolute path. These coordinates are local qualification coordinates, not approved public release coordinates. The adapter exposes the core client and Ktor server-core API; the application chooses its engine, `StatusPages`, and logging implementation.

## Choose the reporting boundary

Create one core client and one reporter per application policy. The following module accepts a client whose endpoint, key, privacy, and persistence policy have already been configured by its owner:

```kotlin
import com.raygun.kotlin.RaygunClient
import com.raygun.kotlin.ktor.RaygunKtorReporter
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respondText
import kotlinx.coroutines.CancellationException

class CheckoutFailure(cause: Throwable) : RuntimeException("Checkout failed", cause)

fun Application.configureReporting(client: RaygunClient) {
    val reporter = RaygunKtorReporter(client)
    install(StatusPages) {
        exception<CancellationException> { _, cancelled -> throw cancelled }
        exception<CheckoutFailure> { call, failure ->
            reporter.capture(call, failure) {
                tag("checkout-service")
                responseStatusCode = 500
            }
            call.respondText("Checkout unavailable", status = HttpStatusCode.InternalServerError)
        }
    }
}
```

Add expected-error response mappings to that same `StatusPages` configuration without reporting them. Locally recovered failures do not need reporting. Do not add another route-level, global, or `CallFailed` reporter for the same selected error. No cross-owner deduplication is promised.

This is deliberately not a catch-all automatic plugin. `StatusPages` itself intercepts `CallFailed`; observer order can hide mapped errors or expose expected errors before mapping. An HTTP 500 alone also does not establish that an exception was unexpected. Your application selects the error policy and whether a response can still be written, especially after streaming begins.

## Supply only owned request context

The adapter snapshots the HTTP method (at most 16 characters) and occurrence time before dispatch. It does not collect URLs or paths, query strings, headers, cookies, bodies, peer addresses, user identities, or thread-local/MDC state. Even a URL path can contain personal information.

The optional `ReportContext` callback runs on IO. Snapshot authorized request values **before** calling the adapter; do not retain `ApplicationCall`, request objects, mutable session objects, or thread-local lookups in the callback. For example, resolve an application-approved user identifier on the request coroutine, then capture only the owned string in `userId = approvedIdentifier`. Omit identity when consent or policy does not allow it. The core copies supported context during capture, not before this callback executes; do not concurrently mutate captured maps or lists.

The callback supports the same fields and merge/clear rules as [manual capture](api.md). It can override the default request method/time. Supplied request data is not automatically redacted: replacing `request` with one containing authorization headers would explicitly opt into collecting those values. Use static tags and operation labels rather than raw request input. `responseStatusCode` is the application's intended context, not proof that a response reached the caller.

## Understand overload and cancellation

- Share one reporter across requests. Its default maximum is 8 in-flight adapter calls; `RaygunKtorReporter(client, maxInFlight = 16)` changes that positive limit.
- At capacity, capture immediately returns `REJECTED`; it does not queue an unbounded set of suspended waiters. This bound is separate from the core's 64-report delivery queue.
- `ACCEPTED` means core admission, not service acceptance. `IGNORED` means a manual filter dropped the event. Ordinary reporting exceptions return `REJECTED` rather than replacing your application response. JVM `Error` failures are not contained.
- A cancellation supplied as the failure, caller-job cancellation, and cancellation reaching the adapter propagate. This includes cancellation thrown by the per-capture context callback. Do not catch cancellation as an ordinary application failure.
- Exceptions inside core projection or `beforeManualSend` retain the [core's rejection behavior](api.md#filter-and-replace-manual-events). A filter's locally thrown `CancellationException` returns `REJECTED` while the caller job remains active; no exception escapes the core for the adapter to rethrow. This is not the same as cancelling the request job.
- Cancellation after synchronous capture begins may race with admission. A cancelled caller may receive no result even though the core admitted a report. Do not retry assuming cancellation means nothing happened.
- The reporter owns no detached coroutine scope or executor. It adds no shutdown hook and does not close the client. A bounded number of captures is not a hard capture-time deadline: user filters, throwable accessors, or filesystem calls can still block.

Background jobs are separate reporting boundaries from requests. Do not retain an `ApplicationCall` to report a later job failure. Select a job owner and use the core directly with explicitly owned context; `StatusPages` is not a global coroutine observer. The [core coroutine boundary guide](operations.md#coroutine-failures-need-a-reporting-owner) distinguishes supervised `launch`, retained `async`, structured child propagation, explicit handlers and cancellation.

## Shut down in order

The application owns the server and client lifetimes:

1. Stop admitting and drain requests using the engine's shutdown policy.
2. Off event-loop threads, call `client.flushBlocking` with a finite budget if delivery confirmation is required.
3. Call `client.close()`; close does not flush.
4. Off event-loop threads, inspect `client.awaitClosed` before reopening or purging persistence.

Inspect each result rather than claiming delivery on admission or an empty later flush. Stop producers before the flush snapshot. SIGKILL, VM termination, and native faults cannot run orderly shutdown. The [runnable sample](../../samples/README.md#run-the-ktor-server) implements this ordering against dummy loopback ingestion and reports SDK ownership release separately.

## Verify the integration

Run serially from the repository root:

```sh
./gradlew -PtestJava=17 :integrations:ktor:test :samples:ktor-server:test --rerun-tasks
./gradlew -PtestJava=21 :integrations:ktor:test :samples:ktor-server:test --rerun-tasks
./gradlew -PtestJava=25 :integrations:ktor:test :samples:ktor-server:test --rerun-tasks
```

The adapter tests use real CIO listeners. They cover response policy for direct and structured-child request failures, original causes/frames, twelve concurrent explicit identities without cross-request bleed, omission of automatic sensitive request context, bounded rejection, capture away from a dedicated single-thread request executor, callback failure, core-contained filter cancellation versus propagated context/supplied cancellation, and cancellation racing with admission. They also check successful admission after these failure paths with a one-call adapter limit. A background-job case separately checks the coroutine/default-hook and explicit reporting boundaries above, without adding coroutines to the core. The sample additionally exercises expected/recovered/child-cancelled controls and SIGTERM shutdown in a separate JVM. These are local integration checks, not Raygun service or arbitrary-engine certification.

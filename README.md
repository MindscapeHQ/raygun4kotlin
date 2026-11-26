# Raygun Crash Reporting for Kotlin

An **unpublished JVM prototype**, built with Kotlin 2.4.21, Gradle 9.9.2 and a JDK 17 toolchain. No Java 8/11 compatibility layer, Android dependency, Kotlin Multiplatform module or mandatory coroutine runtime.

The SDK implements manual and opt-in uncaught-exception reporting, bounded delivery/retries, declarative message/filename privacy and opt-in disk storage with startup replay. It represents the documented generic Crash Reporting ingestion fields. Local acceptance tests are **not** Raygun backend/grouping certification or a production-readiness claim.

## Run the samples

Install JDK 17 and run from this directory. The wrapper downloads Gradle and Maven dependencies as needed.

```sh
./gradlew test
./gradlew :samples:cli:run
./gradlew :samples:cli:run --args='--uncaught'
./gradlew :samples:cli:run --args='--replay-demo'
./gradlew :samples:server:run
./gradlew :samples:ktor-server:run
./gradlew :samples:desktop:run
```

All samples default to **local ingestion with a dummy key**, even if your environment contains a Raygun key. The JDK server listens on `127.0.0.1:18081`; use `GET /health` and `POST /error`. The Ktor CIO server prints its ephemeral loopback URL and demonstrates one selected reporting boundary with recovery/cancellation controls; it permits no live mode. Ktor/coroutines belong to the [separate Ktor adapter](docs/guides/ktor.md) and sample, not the core library. The desktop uses ordinary Swing on Kotlin/JVM, not KMP. See [sample instructions](samples/README.md) for local verification and explicit live-mode opt-in in the other samples.

`--replay-demo` starts two real child JVMs: the first stores a report, exhausts transient delivery attempts, and halts without closing; the next replays the identical sanitized bytes once and removes the accepted file. It uses a temporary private directory and cleans it afterward.

## Use the SDK

Start with the [core API and local installation guide](docs/guides/api.md), [operations and troubleshooting](docs/guides/operations.md), and [Ktor integration](docs/guides/ktor.md). These describe implemented behavior; historical design reports are not the API reference.

The following configuration targets **real Raygun**, so use a dedicated test application and supply its ingestion key through your environment. No real delivery has been performed during prototype development.

```kotlin
import com.raygun.kotlin.RaygunClient
import kotlin.time.Duration.Companion.seconds

val raygun = RaygunClient(requireNotNull(System.getenv("RAYGUN_API_KEY"))) {
    release = "1.0.0"
    captureUnhandledExceptions = true
    defaultContext { tag("sample-service") }
    // includeExceptionMessages = false
    // includeSourceFileNames = false
}

try {
    raygun.capture(IllegalStateException("Synthetic example")) {
        userId = "explicit-synthetic-user"
        tag("manual")
        customData = mapOf("operation" to "example", "attempt" to 1)
    }
    val confirmed = raygun.flushBlocking(5.seconds)
    // false means delivery was not confirmed, not necessarily that Raygun received nothing.
} finally {
    raygun.close() // Close does not flush.
}
```

`CaptureResult.ACCEPTED` means admission, not remote processing or exactly-once delivery. `IGNORED` means a manual filter deliberately dropped the report; `REJECTED` means the SDK did not admit it.

## Filter manual reports

```kotlin
val raygun = RaygunClient(key) {
    beforeManualSend = { event ->
        if ("expected-validation" in event.context.tags) null else event
    }
}
```

The callback receives a bounded, owned `ManualEvent` after message/filename privacy is applied. Return it unchanged, return null to ignore it, or use `withError(ErrorInfo(...))` and `withContext { ... }` to return a replacement. Context replacement removes unspecified optional fields rather than restoring defaults; explicit error data is preserved separately from context-contributed error data. The original occurrence time is preserved unless explicitly replaced. Output is validated and the receiving client's privacy policy is reapplied before storage or delivery.

The callback runs once on the calling thread, never on uncaught reports, retries or replay. A callback `Exception` or invalid/oversized result rejects the report; recursive capture from the same client's filter is rejected. An `InterruptedException` rejects while restoring the caller's interrupt flag. JVM `Error` failures are not isolated. A blocked callback cannot admit its report after close. Do not block UI/event-loop threads in callbacks. Diagnostics are logging-only: same-thread recursive diagnostics and capture back into that client are suppressed, avoiding SDK diagnostic-reporting feedback. Diagnostic callback exceptions are contained; an `InterruptedException` restores an application caller's interrupt flag without stopping SDK-owned workers. JVM errors are not isolated there either.

Failures on SDK-owned daemon threads are delegated to the predecessor handler without reporting themselves. Application threads are not excluded by name. If the ordinary sender stops unexpectedly, new manual captures reject and its pending reports become unconfirmed; stored files remain available for a later client's replay. The independent unhandled lane is not disabled by sender termination. There is no automatic worker replacement: close the client and await ownership release before constructing a replacement.

## Explicit payload fields

Per-report `ReportContext` supports string tags, custom data, user identity and all six user fields through `RaygunUser`, grouping override, explicit machine name, historical occurrence time, `RequestData`, application response status code/description, breadcrumbs and typed `EnvironmentData`. All 28 documented environment properties have named Kotlin fields, mapped to exact wire keys such as `browser-Width`, `screen-Height` and `browser-Version`. Memory values are MB, disk values GB, and UTC offset hours. Unavailable fields are omitted. Nonfinite measurements and negative counts/sizes are rejected; negative finite UTC offsets are valid. No environment values are collected automatically.

`capture(Throwable)` preserves JVM class/method/file/line and cause order, stopping identity cycles. The explicit `capture(ErrorInfo)` overload additionally represents per-cause `data` and `StackFrame.columnNumber`, which a JVM `Throwable` cannot provide. No source columns or missing line numbers are fabricated. Unknown-line and frameless backend acceptance remain unqualified.

JSON object fields accept strings, booleans, null, finite primitive numbers, lists and string-keyed maps. No arbitrary object reflection or `toString()` conversion occurs. Unsupported/cyclic/deep/oversized context rejects the report in this prototype. Object keys are truncated to 256 characters; collisions within an object reject the report instead of silently overwriting a value. Retained text containing unpaired UTF-16 surrogates rejects the report before storage or transmission rather than silently replacing characters; valid supplementary Unicode is preserved. Input containers are copied at capture; do not mutate them concurrently with capture. Default context is snapshotted and size-validated before starting workers or publishing the handler. Normalization rejects text already too large to fit, and the UTF-8 encoder separately stops at the final byte limit without materializing an entire oversized escaped JSON string.

User assignment omitted means inherit; `userId = null` or `user = null` clears the whole inherited user. Assigning a user ID replaces any previously supplied full user. Default and event tags are unioned; custom-data keys replace defaults at the top level, not recursively. Uncaught events use frozen defaults, never the last request's user.

Request data is opt-in. Forms require POST with `application/x-www-form-urlencoded`; raw body data requires a non-GET method and excludes form/HTML content types. Form names and direct string values are truncated to 256 characters during bounded normalization; nested JSON retains the general context limits. Raw data is truncated to 4,096 UTF-8 bytes. Never supply passwords, authorization headers, cookies or unnecessary personal data.

This runtime SDK does **not** implement management operations, symbol uploads or native minidump recording. Those are separate contracts and credentials, not missing fields in generic JSON ingestion. See [API coverage](docs/research_notes/Kotlin%20crash%20reporting%20architecture/prototype-api-coverage.md).

## Persistence and privacy

Enable storage only after the application has obtained the necessary consent:

```kotlin
val raygun = RaygunClient(key) {
    persistenceDirectory = privateApplicationData.resolve("raygun-reports")
    includeExceptionMessages = false
    includeSourceFileNames = false
}
```

- Storage belongs to the SDK, not Swing or a UI integration. It replays automatically at construction when enabled.
- Choose a dedicated, application-owned private directory. Sanitized JSON is **plaintext**, not encrypted. POSIX owner-only permissions are applied where available; Windows ACL behavior is not qualified.
- Up to 64 files of at most 120,000 bytes each are retained. Startup removes corrupt, excess and more-than-seven-day-old records, using file modification times. Validation rejects malformed UTF-8 and unpaired surrogates in decoded JSON keys/strings, including escaped surrogates; valid reports replay byte-for-byte without reserialization. Each retained record receives one replay attempt per startup. Transient failure retains it; acceptance or terminal rejection removes it. Retries/replay may duplicate reports.
- Key, endpoint and message/filename privacy settings bind a directory. Incompatible settings or reports without ownership metadata fail construction rather than sending old data under a new policy/account. The API key itself is not persisted.
- Capture performs synchronous disk I/O when persistence is enabled. Call it off UI and request/event-loop threads. Storage is atomically renamed but not fsync/power-loss certified.
- Before withdrawing consent or changing ownership/policy, stop producers, close clients, and check `awaitClosed(timeout)` off UI/event-loop threads. A true result confirms SDK ownership release so `purgeStoredReports(directory)` can obtain exclusive ownership and delete retained reports, partial files and identity binding. Purge fails while the directory is still owned. A false wait result means cleanup is incomplete or failed; do not bypass the lock. Purge cannot recall an in-flight request. Do not open a client before deciding whether replay is permitted.

Message/filename omission is recursive for error fields, not a content scanner for application-supplied custom data, request data, breadcrumbs, users or tags. Existing/application exception handlers can still print the original error to stderr.

## Delivery and lifecycle

The ordinary queue holds at most 64 reports and uses up to three SDK attempts, short jittered waits and an approximately 30-second admission-age budget. Ready reports can pass a delayed retry. Network failures, HTTP 408 and 5xx are transient; 201/202 confirm transport acceptance; other statuses are terminal, including 429. Raygun documents 429 as a plan limit, not ordinary transient throttling. Nonaccepting HTTP statuses produce a diagnostic containing only the status and retry/terminal classification, not the key, response body or payload. Redirects are disabled. Responses are status-only: the SDK closes the stream without reading its body. DNS/TLS/proxy/HTTP2 and hard physical cleanup bounds remain release qualification work.

The independent single-flight uncaught lane gives the predecessor handler up to two seconds of additional waiting. It never exits the process. A second hook-enabled client fails construction. Retained Futures, consumed framework errors, cancellation and native process faults are not universally intercepted. Manual reporting at one application-owned boundary remains necessary.

`flushBlocking` observes only admitted ordinary/replay events pending at entry, excluding future admissions, preparing calls and hook work. An empty flush succeeds; a second simultaneous nonempty flush returns false. A timeout does not cancel delivery. `close()` revokes admissions, restores its predecessor only if it still owns the default handler, requests cancellation and releases storage asynchronously. `awaitClosed(timeout)` observes SDK work/ownership completion after close; it returns false before close, on timeout/interruption or cleanup failure. Neither method recalls bytes already transmitted or certifies physical HTTP resource reclamation.

## Development status

The wrapper pins security-patched Gradle 9.9.2. Verify its bootstrap JAR before executing it with `python3 qualification/rehearse-release.py --verify-wrapper-only`. Gradle 9.9.2 exceeds JetBrains' published fully supported Gradle ranges for the selected Kotlin plugins; local qualification records the combinations actually exercised, not an expanded vendor support promise. See the [build-tool review](docs/dependencies.md#build-tool-security-and-compatibility) for the security rationale and limits.

Run `./qualification/qualify-local-artifact.sh` to publish the core and Ktor adapter to a dedicated directory under `build/`, inspect JAR/sources/POM/module metadata and JVM 17 bytecode, and compile/run isolated consumers through both module-metadata and POM-only resolution. The core consumer exercises Kotlin and Java; the adapter consumer runs a real CIO application and verifies its transitive core dependency and selected-error policy. It uses provisional local-only coordinates and loopback dummy ingestion, not `mavenLocal()` or external publication. Keep Gradle runs serialized with other work in this checkout.

After local publication, `python3 qualification/check-documentation.py` checks maintained local links and compiles the complete guide examples against those artifacts. It does not run the example functions or treat API signatures/Gradle fragments as application sources.

The root build version generates the SDK identity in `details.client.version` and the core/adapter JAR manifests. The local Maven alias `0.0.0-local` is qualification-only, not that identity or a release version. `ClientBuilder.release` is your application's version in `details.version`, not the SDK's version.

For one serialized candidate rehearsal, use `python3 qualification/rehearse-release.py --baseline-sdk-jar /path/to/earlier-sdk.jar` on a clean committed checkout with JDK 17, 21, and 25 installed. It retains revision/runtime/test/artifact evidence and executes the selected compiler/runtime matrix, guide compilation, loopback wire fixtures, samples, and supplied snapshot upgrade. See the [release procedure](docs/releasing.md) and [unreleased candidate changes](CHANGELOG.md). The local CI definition calls the same runner; no GitHub run or publication follows from adding that file.

The isolated consumer defaults to Kotlin 2.4.21. After local publication, select a different consumer compiler without changing the SDK producer:

```sh copy Copy Consumer Check
./gradlew -p qualification/consumer --no-daemon --no-parallel --max-workers=1 \
  -PqualificationRepository="$PWD/build/qualification-repository" \
  -PmetadataMode=module -PconsumerKotlin=2.3.21 clean run
```

Kotlin 2.3.21 compilation and execution pass through both `module` and `pom` metadata modes on JDK 17. Those compiled Kotlin/Java classes also pass unchanged on JDK 21. The consumer resolves the SDK's declared Kotlin stdlib 2.4.21; this does not establish compatibility with a pinned older stdlib, every public signature or arbitrary older compilers. No metadata-version bypass is used.

To check a specific binary upgrade, preserve an earlier SDK JAR, publish the replacement locally with `./qualification/qualify-local-artifact.sh`, then run:

```sh
./qualification/qualify-binary-upgrade.sh /path/to/earlier-sdk.jar
```

This compiles the Kotlin/Java consumer against only the earlier SDK, then runs its unchanged bytecode with the replacement from the local Maven repository on JDK 17, 21, and 25. Compilation tasks are excluded during execution; class hashes, actual runtime version and loaded SDK origin are checked. The earlier and replacement JARs must differ. Results go to `build/binary-upgrade-qualification/`. Earlier local snapshot upgrades passed on 17 and 21; the [release work record](docs/release-candidate.md) records later revision/runtime results. This is not compatibility evidence for released versions, every public API or older Kotlin compilers. Preserve baselines outside disposable packaging outputs for future comparisons.

On macOS, `./qualification/qualify-desktop-image.sh` packages an unsigned self-contained Swing application, executes its native launcher headlessly, verifies bundled-runtime TLS trust/hostname controls, and checks the missing-HTTP-module negative case. Add `--native-window` to exercise the packaged launcher's shown window, actual actions and close listener, SDK ownership release, disposal, listener closure and natural process exit. Both modes pass locally on the bundled JDK 17 runtime. See [desktop verification and packaged-image limits](samples/README.md). Dispatched window events are not OS mouse input; signing, notarization and other operating systems remain unqualified.

[The standalone backend qualification consumer](qualification/backend/README.md) records actual SDK output from the local Maven artifact and checks it independently with Jackson. Twelve manual fixtures and an optional default-handler fixture cover known/unknown locations, causes, recursive omissions, safe context and custom-grouping controls. An all-fields fixture compares the complete explicit-error/form payload, including every user, breadcrumb and environment field, with independently specified JSON. It has no live mode or credential lookup; its manifest keeps real backend acceptance/grouping explicitly untested.

[Prototype findings and revised milestones](docs/reports/Prototype%20implementation%20findings.md) distinguish executed checks from release work. [The architecture and research index](docs/README.md) retain the design rationale and source evidence.

No artifact is published externally, no compatibility promise for older Kotlin compilers exists, and no license/publication policy has been selected. Before release: qualify consumers/ABI, crash and lifecycle races, application packaging, consent/persistence behavior, supported runtimes and real Raygun ingestion/grouping.

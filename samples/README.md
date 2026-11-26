# Kotlin/JVM samples

Run a CLI, loopback HTTP server, or Swing desktop application against the SDK in this repository. These are JVM applications, not Kotlin Multiplatform projects. You need a JDK 17 toolchain and the root Gradle wrapper. Run the commands below from the repository root.

## Safety and delivery semantics

By default, each application starts an in-process HTTP ingestion server on an ephemeral `127.0.0.1` port. The SDK sends synthetic events only to that local endpoint, using a dummy key. The ingestion handler discards request bodies without logging them and responds with HTTP 202. It counts requests, not unique events, and does not validate Raygun payloads or emulate dashboard processing.

The samples do not print API keys or payloads. Exception messages and source filenames are disabled in SDK configuration. The HTTP application does not collect request bodies, headers, cookies, client addresses, query parameters, or user identities. The CLI demonstrates a fixed synthetic user ID and fixed custom data. Do not replace these values with sensitive data.

`ACCEPTED` means the SDK admitted an event; it does not prove delivery. `IGNORED` and `REJECTED` are not delivery successes. A flush result is reported separately. Local request counts show dummy ingestion activity only. Even a successful live flush does not prove that an event appears in the Raygun dashboard.

## Run the CLI

Capture one handled synthetic error and flush before closing:

```sh
./gradlew :samples:cli:run
```

Run the uncaught example in a child JVM:

```sh
./gradlew :samples:cli:run --args='--uncaught'
```

The child installs the SDK's default uncaught exception handler, starts a worker that throws, waits for the worker, flushes, and closes the client. The worker's failure does not terminate the main thread, so the child can report its flush result. There is no synchronous admission result for an uncaught exception. A synthetic exception stack trace on stderr is expected from the JVM's chained handler.

### Demonstrate offline persistence and restart

```sh
./gradlew :samples:cli:run --args='--replay-demo'
```

This local-only mode starts two real child JVMs. The first persists a synthetic report, exhausts HTTP 503 retries, and calls `Runtime.halt(0)` without closing. The second opens the same store, replays identical bytes once to an accepting local receiver, and verifies removal of the accepted record. The temporary directory is cleaned afterward. This demonstrates process restart, not power-loss durability or real Raygun acceptance. It cannot be combined with `--live`.

## Run the HTTP server

Start the server on loopback port 18081:

```sh
./gradlew :samples:server:run
```

From another terminal, check health and trigger a handled synthetic error:

```sh
curl --fail http://127.0.0.1:18081/health
curl --fail -X POST http://127.0.0.1:18081/error
```

`/health` returns `ok`. `/error` reports admission without claiming delivery; it does not turn your incoming request into event context. Unsupported methods return 405. Stop the server with Ctrl-C to run its shutdown flush. Port 18081 keeps the sample separate from services using 8080; do not stop unrelated services to run this sample.

If 18081 is also occupied, let the operating system choose an unused port:

```sh
./gradlew :samples:server:run --args='--port=0'
```

Use the port in the printed `Sample listening on` URL for requests. `--port=NUMBER` accepts 0–65535 and defaults to 18081. The listener always binds to `127.0.0.1`. The shutdown hook stops the server, flushes, closes the SDK, and waits up to three seconds for SDK ownership release before closing dummy ingestion. Flush and ownership release are reported separately.

Run `./gradlew :samples:server:test --rerun-tasks` for the two local checks: invalid options fail before starting resources, and a real child JVM on an ephemeral port preserves health/error/method/path responses, admits one synthetic event, then flushes, releases SDK ownership, closes its listener, and exits on SIGTERM. A synthetic key in the child environment must remain unused and absent from output without `--live`. These are macOS/Linux process and dummy-ingestion checks, not real Raygun or Windows evidence. The release rehearsal runs them on both JDK 17 and 21.

## Run the Ktor server

This application uses Ktor's CIO engine, routing DSL, and `StatusPages`. Both the application listener and dummy ingestion bind to ephemeral `127.0.0.1` ports. It reuses `SampleEnvironment`, disables global uncaught reporting, and sends only synthetic events to local ingestion. It accepts no arguments, rejects `--live`, and ignores `RAYGUN_API_KEY`.

```sh
./gradlew :samples:ktor-server:classes
./gradlew :samples:ktor-server:run
```

Copy the application URL printed as `Ktor sample: http://127.0.0.1:PORT`. In another terminal, replace `PORT` below with that port:

```sh
curl -i http://127.0.0.1:PORT/health
curl -i -X POST http://127.0.0.1:PORT/unexpected
curl -i -X POST http://127.0.0.1:PORT/expected
curl -i -X POST http://127.0.0.1:PORT/recovered
curl -i -X POST http://127.0.0.1:PORT/cancelled-child
```

| Route | HTTP status | Reporting behavior |
| --- | --- | --- |
| `GET /health` | 200 | No report. |
| `POST /unexpected` | 500 | The selected application-owned `CheckoutFailure` is captured once by its `StatusPages` handler. |
| `POST /expected` | 422 | An expected domain rejection is translated into a response without reporting. |
| `POST /recovered` | 200 | A recovered `IOException` uses a fallback without reporting. |
| `POST /cancelled-child` | 200 | A cancelled child operation uses a fallback only while its parent request remains active. No report. |

Unknown routes return 404; `GET /unexpected` returns 405. Neither produces a report. There is no catch-all exception reporter: other failures remain Ktor's responsibility. The unexpected-error handler owns reporting and response translation; routes do not capture the same error again. Admission results do not change the 500 response or expose error details. The handler passes the received throwable directly to the SDK, preserving its application stack and cause chain. Coroutine stack recovery can insert a same-type wrapper into that chain.

Cancellation is not an unexpected application error. The cancellation handler rethrows `CancellationException`; it does not capture it or replace it with an HTTP response. The child-cancellation example checks `ensureActive()` before recovering, so cancellation of the parent request still propagates. This example does not promise a particular response after a client disconnect.

The [separate Ktor adapter](../docs/guides/ktor.md) snapshots only the request method and occurrence time, then prepares the report on `Dispatchers.IO` with bounded in-flight work. It collects no URL, headers, query, body, identity, or thread-local context. The application adds only a fixed tag and response status; exception messages and source filenames remain disabled. The sample uses a no-op SLF4J backend to avoid printing synthetic exception traces or request details.

Stop with Ctrl-C. The application allows a one-second engine shutdown grace period with a five-second timeout, then flushes the SDK for up to five seconds, closes it, waits up to three seconds for SDK ownership release, and stops local ingestion. The terminal prints local acceptance counts and ownership release separately, not proof of dashboard processing. SIGKILL cannot run this cleanup.

### Verify the running Ktor engine locally

Run these commands serially from the repository root:

```sh
./gradlew :samples:ktor-server:classes
./gradlew :samples:ktor-server:test --rerun-tasks
```

The sample's two JUnit tests use real CIO listeners and the JDK HTTP client, not Ktor's in-memory test host. They assert response statuses and bodies, zero reporting calls and zero ingestion requests for negative controls, exactly one accepted report for `/unexpected`, the original application stack frame and complete underlying cause chain in the transmitted synthetic payload, and omission of messages and source filenames. Controls run before and after the unexpected error. Shutdown checks observe `ApplicationStopped`, successful flush, a closed listener, and rejection after SDK close. A separate child JVM runs the actual entry point, receives SIGTERM, and must print a successful one-request local flush and exit within a deadline. The signal check targets macOS/Linux development hosts; it does not test Windows signal behavior or in-flight client disconnects.

Results and captured verification summaries are under `samples/ktor-server/build/reports/tests/test/` and `samples/ktor-server/build/test-results/test/`. The test receiver retains only synthetic JSON in memory and never sends to Raygun.

### Dependency selection

Ktor `3.6.2` is a stable release listed in [Maven Central's Ktor metadata](https://repo.maven.apache.org/maven2/io/ktor/ktor-server-core-jvm/maven-metadata.xml). Its [published JVM POM](https://repo.maven.apache.org/maven2/io/ktor/ktor-server-core-jvm/3.6.2/ktor-server-core-jvm-3.6.2.pom) declares Kotlin `2.3.21`, coroutines `1.11.0`, and SLF4J `2.0.20`; the sample pins the latter two accordingly. Compilation and real-engine verification use this repository's Kotlin `2.4.21` build and JDK 17 toolchain. The adapter exposes core and Ktor server-core APIs; CIO and `StatusPages` remain application choices. Ktor/coroutines do not enter the core library's dependency graph. Inspect the resolved graph with:

```sh
./gradlew :samples:ktor-server:dependencies --configuration runtimeClasspath
```

## Run the Swing desktop application

Open the application in a graphical environment:

```sh
./gradlew :samples:desktop:run
```

Select **Capture handled error** to view its admission result, or **Throw background error** to exercise the uncaught exception handler on a worker thread. Closing the window disables both actions and flushes and closes the SDK on a shutdown thread, not on Swing's event dispatch thread. The terminal reports the flush result.

### Verify without opening a window

Pass an explicit **absolute** output directory. Gradle runs the application from its subproject directory, so a relative directory would resolve there instead of at the repository root.

```sh
./gradlew :samples:desktop:run --args="--verify $PWD/.amp/in/artifacts"
```

This entry point uses headless Swing. It renders a representative `JPanel` and invokes the same button actions as the application, without controlling your desktop. It checks handled admission, joins the uncaught worker, flushes off the event dispatch thread, and requires two local ingestion requests. It writes these PNG files:

- `desktop-ready.png`
- `desktop-handled.png`
- `desktop-background.png`
- `desktop-flushed.png`

Verification mode is local-only and rejects additional arguments, including `--live`. Treat PNGs as generated artifacts, not SDK tests or proof of native window behavior.

### Verify the native window and shutdown

In a graphical environment with `RAYGUN_API_KEY` unset, run this command separately from other desktop or Gradle qualification work:

```sh
env -u RAYGUN_API_KEY ./gradlew :samples:desktop:run --args="--verify-window $PWD/.amp/in/artifacts/desktop-window"
```

This local-only mode starts a supervised child JVM, shows the same `JFrame` as the normal application, and invokes both real button actions on the event dispatch thread. It joins the background worker, dispatches two `WINDOW_CLOSING` events to the production listener, and requires exactly one shutdown with both buttons disabled. The shared shutdown path flushes for up to five seconds, calls `close()` and waits up to five seconds with `awaitClosed`, closes the sample environment, and disposes the frame on the event dispatch thread. Flush and SDK close enforce off-EDT execution.

The child requires a successful flush and exactly two dummy loopback ingestion requests. It checks frame disposal, restoration of the previous default uncaught handler, and SDK ownership release by opening and closing another unhandled-reporting client without capturing another event. It probes the local ingestion listener before shutdown and requires a refused connection afterward. The supervisor requires the success marker and natural child exit within 30 seconds; it forcibly terminates a child only after verification fails or times out.

The native supervisor and child entry points reject additional arguments, including `--live`, and reject any defined `RAYGUN_API_KEY`, even an empty value. A headless environment fails with a graphics-display requirement instead of falling back to panel-only verification. The internal `--verify-window-child` entry point is for the supervisor; use `--verify-window` to verify process exit.

The output directory contains `desktop-window-child.log` and three PNGs: `desktop-window-ready.png`, `desktop-window-actions.png`, and `desktop-window-closing.png`. Images are rendered only from the sample panel; no desktop screenshot or unrelated window contents are captured. A synthetic background exception trace in the child log is expected. These checks exercise a real native frame and its listener, not operating-system mouse input or a packaged app launcher. They do not prove Raygun dashboard delivery. The existing `--verify` mode remains headless.

### Verify an unsigned macOS application image

On macOS with a JDK 17 installation and Python 3:

```sh
./qualification/qualify-desktop-image.sh
```

The runner builds the application distribution, derives runtime modules with `jdeps`, adds the EC TLS provider, creates a trimmed runtime with `jlink`, and packages an unsigned `.app` with `jpackage`. It executes the native launcher in headless verification mode: both button actions must produce two local reports and a successful flush. It does not open a window or control your desktop.

It also runs the SDK from the packaged JARs on the bundled runtime against a local TLS 1.3 server with a generated EC certificate. Trusted delivery succeeds; untrusted-certificate and wrong-host cases produce no application request. A separate trimmed runtime lacking `java.net.http` must fail at linkage, demonstrating why the HTTP module must be bundled. No trust checks are disabled, no real credentials are used, and no Raygun requests occur.

To also exercise the shown window through the actual packaged native launcher, use a graphical session with `RAYGUN_API_KEY` unset:

```sh
env -u RAYGUN_API_KEY ./qualification/qualify-desktop-image.sh --native-window
```

This opt-in mode passed locally: both actions produced two dummy reports, duplicate close events initiated one off-EDT shutdown, flush succeeded, SDK ownership was released, the window was disposed, the ingestion listener closed, and the packaged process exited naturally within the supervisor's 30-second deadline. The three panel renders were inspected without clipping. This verifies dispatched Swing events, not OS mouse input.

The app is `build/desktop-image-qualification/image/RaygunKotlinSample.app`. Logs, module lists and four headless rendered states are alongside it; opt-in window results are in `native-window/` and `native-window-verification.log`. The runner replaces only its dedicated generated directory; coordinate it with other Gradle work. `JDK17_HOME` can select the full packaging JDK. The image's `1.0.0` bundle version satisfies macOS packaging rules; it is not an SDK release version or publication policy. Signing, notarization and other operating systems remain unqualified. The separate `--verify-window` check above uses a regular child JVM.

## Optional: Send synthetic events to Raygun

Live delivery requires **both** `--live` and a nonblank `RAYGUN_API_KEY` environment variable. Without `--live`, the samples ignore that variable and use local ingestion. Load the key through your environment or secret manager; do not put it in command-line arguments or commit it.

With the variable already set, choose an application:

```sh
./gradlew :samples:cli:run --args='--live'
./gradlew :samples:cli:run --args='--live --uncaught'
./gradlew :samples:server:run --args='--live'
./gradlew :samples:desktop:run --args='--live'
```

Live mode keeps the SDK's real default Raygun endpoint. It makes external requests and can create real error groups; use a dedicated test application. There is no arbitrary endpoint flag. Ordinary sample modes do not enable disk persistence; only the local `--replay-demo` exercises restart recovery.

## Build all samples

```sh
./gradlew :samples:cli:classes :samples:server:classes :samples:ktor-server:classes :samples:desktop:classes
```

Each application applies the Kotlin/JVM and application plugins, uses toolchain 17, and depends on the root SDK project. `samples/common` is a shared source directory compiled into each application, not a separate Gradle subproject.

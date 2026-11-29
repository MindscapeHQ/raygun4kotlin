# Raygun Crash Reporting for Kotlin

A [Raygun Crash Reporting](https://raygun.com/crash-reporting) provider for Kotlin/JVM applications.

**This is alpha software, under active development. It isn't ready for production use.** Expect bugs, missing features, and breaking API changes.

The scope is **Kotlin/JVM and Raygun Crash Reporting only**. There's no Android, Kotlin Multiplatform, Kotlin/Native, JavaScript, or Wasm support. This provider doesn't include Raygun Real User Monitoring or APM.

## What it does

You can report exceptions and attach user information, tags, and custom data. The client sends reports in the background, with retries and optional disk persistence. You can also opt in to reporting through the JVM's default uncaught-exception handler, though that won't catch errors handled by a framework or retained in a coroutine or future.

A separate [Ktor adapter](docs/guides/ktor.md) helps report server errors without adding Ktor or coroutines to the core library.

## Try it locally

You'll need JDK 17. Run these commands from the repository root:

```sh
./gradlew :samples:cli:run
./gradlew :samples:server:run
./gradlew :samples:ktor-server:run
./gradlew :samples:desktop:run
```

Choose the sample you want to try; you don't need to run all four. They use a local receiver and a dummy API key by default, so you don't need a Raygun account. The JDK HTTP server listens on `127.0.0.1:18081`. If that port is taken, add `--args='--port=0'` to let the OS choose an unused port.

The [sample instructions](samples/README.md) cover each application, offline replay, and testing against Raygun.

## Use the client

There isn't a published Maven dependency yet. Follow the [local installation guide](docs/guides/api.md#install-the-local-candidate) to build the artifacts and use them in your application.

For a test with a dedicated Raygun application, basic usage looks like this. Unlike the samples above, **this example sends to Raygun**, using the ingestion key in `RAYGUN_API_KEY`:

```kotlin
import com.raygun.kotlin.RaygunClient
import kotlin.time.Duration.Companion.seconds

fun main() {
    val raygun = RaygunClient(requireNotNull(System.getenv("RAYGUN_API_KEY"))) {
        release = "1.0.0" // Your application's version.
    }

    try {
        raygun.capture(IllegalStateException("Synthetic test error")) {
            tag("example")
            customData = mapOf("operation" to "checkout")
        }
        if (!raygun.flushBlocking(5.seconds)) {
            System.err.println("Report delivery wasn't confirmed.")
        }
    } finally {
        raygun.close()
    }
}
```

In an application, keep the client alive rather than creating one for each error. `capture` returning `ACCEPTED` means the report was queued, not that it appeared in Raygun. Flush before closing if you want to wait for pending reports; `close()` doesn't flush.

## Things to know

Reporting through the default uncaught-exception handler isn't a general crash catcher. Native crashes and VM termination are outside its scope, and framework or coroutine errors need a reporting boundary in your application.

Disk persistence is optional and stores report JSON **without encryption**. Enabling it starts replay when the client is created, so decide consent first. Don't attach passwords, tokens, or unnecessary personal data. The [operations guide](docs/guides/operations.md) covers privacy, storage, delivery failures, and shutdown.

## Documentation

- [Client API and configuration](docs/guides/api.md)
- [Delivery, privacy, and troubleshooting](docs/guides/operations.md)
- [Ktor integration](docs/guides/ktor.md)
- [Examples](samples/README.md)
- [Design notes and research](docs/README.md)

## Development status

This project is still alpha. Local tests cover the client, integrations, and report payloads, but acceptance and grouping by the live Raygun service haven't been verified. Public release coordinates and a compatibility policy haven't been agreed either. Passing local tests doesn't make this a production-ready provider.

Run `./gradlew test` to run the tests. To build and check both library artifacts with separate Kotlin and Java consumers, run `./qualification/qualify-local-artifact.sh`. After that, `python3 qualification/check-documentation.py` checks local documentation links and compiles the guide examples.

See the [release procedure](docs/releasing.md), [release checklist](docs/release-candidate.md), and [changelog](CHANGELOG.md) for the broader checks and remaining release work. The [build-tool notes](docs/dependencies.md#build-tool-security-and-compatibility) explain the pinned Gradle and Kotlin versions and their compatibility limits.

## License

[MIT](LICENSE), copyright 2026 Raygun Limited. Dependencies have their own licenses; see the [dependency notes](docs/dependencies.md).

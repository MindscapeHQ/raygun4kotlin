package com.raygun.kotlin.ktor

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.raygun.kotlin.CaptureResult
import com.raygun.kotlin.ClientBuilder
import com.raygun.kotlin.RaygunClient
import com.sun.net.httpserver.HttpServer
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respondText
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private class CheckoutFailure : RuntimeException("private checkout message", IllegalStateException("private cause"))
private class ExpectedFailure : RuntimeException()
private fun failCheckout(): Nothing = throw CheckoutFailure()

@Timeout(40)
class RaygunKtorReporterTest {
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()

    private fun request(port: Int, path: String, id: String = "control"): HttpRequest =
        HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
            .timeout(Duration.ofSeconds(10)).header("X-Synthetic-Id", id)
            .header("Authorization", "synthetic-secret-never-collect")
            .POST(HttpRequest.BodyPublishers.noBody()).build()

    private class Fixture(
        maxInFlight: Int = 8,
        configure: ClientBuilder.() -> Unit = {},
        module: Application.(RaygunKtorReporter) -> Unit,
    ) : AutoCloseable {
        val payloads = CopyOnWriteArrayList<JsonObject>()
        private val ingestion = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/entries") { exchange -> exchange.use {
                payloads.add(JsonParser.parseString(it.requestBody.bufferedReader().use { body -> body.readText() }).asJsonObject)
                it.sendResponseHeaders(202, -1)
            } }
            start()
        }
        val client = RaygunClient("ktor-fixture-dummy") {
            endpoint = URI("http://127.0.0.1:${ingestion.address.port}/entries")
            includeExceptionMessages = false
            includeSourceFileNames = false
            configure()
        }
        private val reporter = RaygunKtorReporter(client, maxInFlight)
        private val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) { module(reporter) }
        val port: Int
        init {
            server.start(wait = false)
            port = runBlocking { server.engine.resolvedConnectors().single().port }
        }
        override fun close() {
            try { server.stop(100, 2_000) } finally {
                try {
                    client.close()
                    assertTrue(client.awaitClosed(3.seconds), "Client ownership must be released")
                } finally { ingestion.stop(0) }
            }
        }
    }

    @Test
    fun `background coroutine boundaries report only the selected owner and preserve recovery`() {
        val originalHandler = Thread.getDefaultUncaughtExceptionHandler()
        val delegated = CopyOnWriteArrayList<Throwable>()
        val predecessor = Thread.UncaughtExceptionHandler { _, error -> delegated.add(error) }
        Thread.setDefaultUncaughtExceptionHandler(predecessor)
        try {
            Fixture(configure = {
                captureUnhandledExceptions = true
                includeExceptionMessages = true
                includeSourceFileNames = true
                beforeManualSend = { event -> event.withContext { tag("manual-owner") } }
            }) { _ -> }.use { fixture ->
                runBlocking {
                    val supervisor = SupervisorJob()
                    val scope = CoroutineScope(supervisor + Dispatchers.Default)
                    try {
                        // Supervisor-owned launch has no application handler: coroutines
                        // forwards its failure to the JVM boundary, without killing this scope.
                        scope.launch {
                            throw IllegalStateException("coroutine-root", IllegalArgumentException("root-cause"))
                        }.join()
                        assertEquals(1, fixture.payloads.size)

                        val retained = scope.async { throw IllegalArgumentException("coroutine-deferred") }
                        retained.join()
                        scope.launch { throw CancellationException("routine-cancellation") }.join()
                        scope.launch {
                            try { throw IllegalArgumentException("locally-recovered") }
                            catch (_: IllegalArgumentException) { }
                        }.join()
                        // Joining a failed async is not observing it with await; neither it,
                        // routine cancellation, nor local recovery reaches the default hook.
                        assertEquals(1, fixture.payloads.size)
                        assertTrue(supervisor.isActive)

                        val handler = CoroutineExceptionHandler { _, error ->
                            check(fixture.client.capture(error) == CaptureResult.ACCEPTED)
                        }
                        scope.launch(handler) { throw UnsupportedOperationException("coroutine-explicit") }.join()
                        try { retained.await() }
                        catch (error: IllegalArgumentException) {
                            assertEquals(CaptureResult.ACCEPTED, withContext(Dispatchers.IO) { fixture.client.capture(error) })
                        }
                        try {
                            coroutineScope {
                                launch { throw java.io.IOException("coroutine-child") }
                            }
                        } catch (error: java.io.IOException) {
                            assertEquals(CaptureResult.ACCEPTED, withContext(Dispatchers.IO) { fixture.client.capture(error) })
                        }
                        assertTrue(supervisor.isActive)
                    } finally { supervisor.cancelAndJoin() }
                }
                assertTrue(fixture.client.flushBlocking(5.seconds))
                val errors = fixture.payloads.associate { event ->
                    val details = event.getAsJsonObject("details")
                    details.getAsJsonObject("error")["message"].asString to details
                }
                assertEquals(4, fixture.payloads.size, "Exactly one report per selected boundary")
                assertEquals(setOf("coroutine-root", "coroutine-explicit", "coroutine-deferred", "coroutine-child"), errors.keys)
                val root = errors.getValue("coroutine-root").getAsJsonObject("error")
                assertEquals("root-cause", root.getAsJsonObject("innerError")["message"].asString)
                val frame = root.getAsJsonArray("stackTrace")[0].asJsonObject
                assertEquals("invokeSuspend", frame["methodName"].asString)
                assertEquals("RaygunKtorReporterTest.kt", frame["fileName"].asString)
                assertTrue(frame["lineNumber"].asInt > 0)
                assertFalse(errors.getValue("coroutine-root").has("tags"), "The automatic hook must not run the manual filter")
                for (message in errors.keys - "coroutine-root") {
                    assertEquals(listOf("manual-owner"), errors.getValue(message).getAsJsonArray("tags").map { it.asString })
                }
                assertEquals(listOf("coroutine-root"), delegated.map { it.message }, "Explicit owners must not also delegate to the JVM hook")
            }
            assertSame(predecessor, Thread.getDefaultUncaughtExceptionHandler())
        } finally { Thread.setDefaultUncaughtExceptionHandler(originalHandler) }
    }

    @Test
    fun `selected boundary preserves responses original causes and concurrent request isolation`() {
        val admissions = CopyOnWriteArrayList<CaptureResult>()
        Fixture(maxInFlight = 32) { reporter ->
            install(StatusPages) {
                exception<ExpectedFailure> { call, _ -> call.respondText("expected", status = HttpStatusCode.UnprocessableEntity) }
                exception<CheckoutFailure> { call, failure ->
                    // Snapshot explicit synthetic context while the application still owns the call.
                    val id = call.request.headers["X-Synthetic-Id"]!!
                    admissions.add(reporter.capture(call, failure) {
                        userId = id
                        customData = mapOf("operation" to id)
                        responseStatusCode = 500
                    })
                    call.respondText("unavailable", status = HttpStatusCode.InternalServerError)
                }
            }
            routing {
                post("/unexpected") { failCheckout() }
                post("/unexpected-child") { coroutineScope { launch { failCheckout() } } }
                post("/expected") { throw ExpectedFailure() }
                post("/recovered") {
                    try { throw IllegalArgumentException("recovered") } catch (_: IllegalArgumentException) { }
                    call.respondText("fallback")
                }
            }
        }.use { fixture ->
            fun controls() {
                val expected = http.send(request(fixture.port, "/expected"), HttpResponse.BodyHandlers.ofString())
                assertEquals(422, expected.statusCode())
                assertEquals("expected", expected.body())
                assertEquals("fallback", http.send(request(fixture.port, "/recovered"), HttpResponse.BodyHandlers.ofString()).body())
                assertEquals(404, http.send(request(fixture.port, "/missing"), HttpResponse.BodyHandlers.ofString()).statusCode())
            }
            controls()
            assertTrue(fixture.payloads.isEmpty())
            val ids = (1..12).map { "synthetic-$it" }
            val responses = ids.mapIndexed { index, id ->
                val path = if (index % 2 == 0) "/unexpected" else "/unexpected-child"
                http.sendAsync(request(fixture.port, "$path?secret=never-collect", id), HttpResponse.BodyHandlers.ofString())
            }.map { it.get(12, TimeUnit.SECONDS) }
            responses.forEach { assertEquals(500, it.statusCode()); assertEquals("unavailable", it.body()) }
            controls()
            assertTrue(fixture.client.flushBlocking(5.seconds))
            assertEquals(List(12) { CaptureResult.ACCEPTED }, admissions.toList())
            assertEquals(12, fixture.payloads.size)
            val details = fixture.payloads.map { it.getAsJsonObject("details") }
            assertEquals(ids.toSet(), details.map { it.getAsJsonObject("user")["identifier"].asString }.toSet())
            details.forEach { event ->
                val user = event.getAsJsonObject("user")["identifier"].asString
                assertEquals(user, event.getAsJsonObject("userCustomData")["operation"].asString)
                val request = event.getAsJsonObject("request")
                assertEquals("POST", request["httpMethod"].asString)
                assertEquals(setOf("httpMethod", "queryString", "form", "headers"), request.keySet())
                assertEquals(0, request.getAsJsonObject("queryString").size())
                assertEquals(0, request.getAsJsonObject("headers").size())
                assertEquals(0, request.getAsJsonObject("form").size())
                assertEquals(500, event.getAsJsonObject("response")["statusCode"].asInt)
                val error = event.getAsJsonObject("error")
                assertEquals(CheckoutFailure::class.java.name, error["className"].asString)
                assertEquals("failCheckout", error.getAsJsonArray("stackTrace")[0].asJsonObject["methodName"].asString)
                val chain = generateSequence(error) { it.getAsJsonObject("innerError") }.toList()
                assertEquals(IllegalStateException::class.java.name, chain.last()["className"].asString)
                chain.forEach { cause ->
                    assertFalse(cause.has("message"))
                    cause.getAsJsonArray("stackTrace").forEach { assertFalse(it.asJsonObject.has("fileName")) }
                }
                assertFalse(event.toString().contains("never-collect"))
            }
        }
    }

    @Test
    fun `saturation rejects without waiting while filtering runs off the request thread`() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val offRequestThread = AtomicBoolean(false)
        // IO and Default may share a physical worker. A dedicated single-thread request
        // dispatcher proves that a blocked capture cannot occupy the request executor.
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { requestDispatcher ->
            Fixture(maxInFlight = 1, configure = {
                beforeManualSend = { event ->
                    entered.countDown()
                    check(release.await(10, TimeUnit.SECONDS))
                    event
                }
            }) { reporter ->
                routing {
                    post("/capture") {
                        val result = withContext(requestDispatcher) {
                            val requestThread = Thread.currentThread()
                            reporter.capture(call, IllegalStateException("synthetic")) {
                                offRequestThread.set(Thread.currentThread() !== requestThread)
                            }
                        }
                        call.respondText(result.name, status = HttpStatusCode.ServiceUnavailable)
                    }
                }
            }.use { fixture ->
                try {
                    val first = http.sendAsync(request(fixture.port, "/capture"), HttpResponse.BodyHandlers.ofString())
                    assertTrue(entered.await(5, TimeUnit.SECONDS))
                    // This must complete before the blocked first capture is released.
                    val rejected = http.sendAsync(request(fixture.port, "/capture"), HttpResponse.BodyHandlers.ofString())
                        .get(3, TimeUnit.SECONDS)
                    assertEquals(503, rejected.statusCode())
                    assertEquals("REJECTED", rejected.body())
                    assertTrue(offRequestThread.get())
                    assertFalse(first.isDone)
                    release.countDown()
                    assertEquals("ACCEPTED", first.get(5, TimeUnit.SECONDS).body())
                    assertEquals("ACCEPTED", http.send(request(fixture.port, "/capture"), HttpResponse.BodyHandlers.ofString()).body())
                    assertTrue(fixture.client.flushBlocking(5.seconds))
                    assertEquals(2, fixture.payloads.size)
                } finally { release.countDown() }
            }
        }
    }

    @Test
    fun `reporting failures distinguish core filter containment from adapter cancellation`() {
        Fixture(maxInFlight = 1, configure = {
            beforeManualSend = { event ->
                if ("filter-cancellation" in event.context.tags) throw CancellationException("local filter cancellation")
                event
            }
        }) { reporter ->
            routing {
                post("/failed-callback") {
                    val result = reporter.capture(call, IllegalArgumentException("synthetic")) { error("bad callback") }
                    call.respondText(result.name, status = HttpStatusCode.ServiceUnavailable)
                }
                post("/filter-cancellation") {
                    val result = reporter.capture(call, IllegalArgumentException("synthetic")) { tag("filter-cancellation") }
                    call.respondText(result.name, status = HttpStatusCode.ServiceUnavailable)
                }
                post("/callback-cancellation") {
                    val cancellation = CancellationException("local context cancellation")
                    try {
                        reporter.capture(call, IllegalArgumentException("synthetic")) { throw cancellation }
                        error("Context callback cancellation must be propagated")
                    } catch (actual: CancellationException) { assertEquals(cancellation.message, actual.message) }
                    call.respondText("callback cancellation propagated")
                }
                post("/cancelled") {
                    val cancellation = CancellationException("synthetic cancellation")
                    try {
                        reporter.capture(call, cancellation)
                        error("Cancellation must be propagated")
                    } catch (actual: CancellationException) { assertSame(cancellation, actual) }
                    call.respondText("cancellation propagated")
                }
                post("/after-failures") {
                    call.respondText(reporter.capture(call, java.io.IOException("next capture")).name)
                }
            }
        }.use { fixture ->
            val failed = http.send(request(fixture.port, "/failed-callback"), HttpResponse.BodyHandlers.ofString())
            assertEquals(503, failed.statusCode())
            assertEquals("REJECTED", failed.body())
            val filtered = http.send(request(fixture.port, "/filter-cancellation"), HttpResponse.BodyHandlers.ofString())
            assertEquals(503, filtered.statusCode())
            assertEquals("REJECTED", filtered.body(), "The core contains filter exceptions while the request job remains active")
            assertEquals("callback cancellation propagated", http.send(request(fixture.port, "/callback-cancellation"), HttpResponse.BodyHandlers.ofString()).body())
            assertEquals("cancellation propagated", http.send(request(fixture.port, "/cancelled"), HttpResponse.BodyHandlers.ofString()).body())
            assertTrue(fixture.client.flushBlocking(2.seconds))
            assertTrue(fixture.payloads.isEmpty())
            assertEquals("ACCEPTED", http.send(request(fixture.port, "/after-failures"), HttpResponse.BodyHandlers.ofString()).body())
            assertTrue(fixture.client.flushBlocking(2.seconds))
            assertEquals(1, fixture.payloads.size, "Failure paths must release the single in-flight permit without reporting cancellation")
            assertEquals(java.io.IOException::class.java.name,
                fixture.payloads.single().getAsJsonObject("details").getAsJsonObject("error")["className"].asString)
        }
    }

    @Test
    fun `cancellation after capture begins preserves cancellation and releases bounded capacity`() {
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        Fixture(maxInFlight = 1, configure = {
            beforeManualSend = { event -> entered.complete(Unit); check(release.await(10, TimeUnit.SECONDS)); event }
        }) { reporter ->
            routing {
                post("/cancel-capture") {
                    coroutineScope {
                        val capture = async { reporter.capture(call, IllegalStateException("synthetic")) }
                        entered.await()
                        capture.cancel()
                        release.countDown()
                        try { capture.await(); error("Cancelled capture must not return a result") }
                        catch (_: CancellationException) { }
                    }
                    call.respondText("cancelled")
                }
                post("/after-cancel") {
                    call.respondText(reporter.capture(call, IllegalArgumentException("next capture")).name)
                }
            }
        }.use { fixture ->
            try {
                assertEquals("cancelled", http.send(request(fixture.port, "/cancel-capture"), HttpResponse.BodyHandlers.ofString()).body())
                assertEquals("ACCEPTED", http.send(request(fixture.port, "/after-cancel"), HttpResponse.BodyHandlers.ofString()).body())
                assertTrue(fixture.client.flushBlocking(5.seconds))
                // Cancellation raced with synchronous core admission; the adapter must not retry it.
                assertEquals(2, fixture.payloads.size)
            } finally { release.countDown() }
        }
    }
}

package com.raygun.samples.ktor

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.raygun.kotlin.CaptureResult
import com.raygun.kotlin.RaygunClient
import com.raygun.kotlin.ktor.RaygunKtorReporter
import com.sun.net.httpserver.HttpServer
import io.ktor.server.application.ApplicationStopped
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class KtorSampleTest {
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()

    private fun request(port: Int, method: String, path: String): HttpResponse<String> = http.send(
        HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
            .timeout(Duration.ofSeconds(5)).method(method, HttpRequest.BodyPublishers.noBody()).build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    @Test
    @Timeout(30)
    fun `real CIO engine preserves responses and reports only the original unexpected failure`() {
        // Retain synthetic JSON only, in memory. This is not a real Raygun receiver.
        val payloads = CopyOnWriteArrayList<JsonObject>()
        val ingestion = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/entries") { exchange ->
                exchange.use {
                    check(it.requestMethod == "POST")
                    payloads.add(JsonParser.parseString(it.requestBody.bufferedReader().use { body -> body.readText() }).asJsonObject)
                    it.sendResponseHeaders(202, -1)
                }
            }
            start()
        }
        try {
            RaygunClient("local-test-key-not-a-credential") {
                endpoint = URI("http://127.0.0.1:${ingestion.address.port}/entries")
                captureUnhandledExceptions = false
                includeExceptionMessages = false
                includeSourceFileNames = false
                onDiagnostic = null
            }.use { client ->
                val originals = CopyOnWriteArrayList<Throwable>()
                val admissions = CopyOnWriteArrayList<CaptureResult>()
                val stopped = CountDownLatch(1)
                val reporter = RaygunKtorReporter(client)
                val server = sampleServer { call, failure ->
                    originals.add(failure)
                    reporter.capture(call, failure).also { admissions.add(it) }
                }
                server.application.monitor.subscribe(ApplicationStopped) { stopped.countDown() }
                try {
                    server.start(wait = false)
                    val port = runBlocking { server.engine.resolvedConnectors().single().port }
                    val controls = listOf(
                        Triple("GET", "/health", 200 to "ok\n"),
                        Triple("POST", "/expected", 422 to "Invalid synthetic order\n"),
                        Triple("POST", "/recovered", 200 to "fallback\n"),
                        Triple("POST", "/cancelled-child", 200 to "child cancelled; request still active\n"),
                        Triple("GET", "/missing", 404 to null),
                        Triple("GET", "/unexpected", 405 to null),
                    )
                    fun checkControls() {
                        for ((method, path, expected) in controls) {
                            val response = request(port, method, path)
                            assertEquals(expected.first, response.statusCode(), "$method $path")
                            expected.second?.let { assertEquals(it, response.body(), path) }
                        }
                    }
                    checkControls()
                    assertTrue(client.flushBlocking(5.seconds))
                    assertTrue(originals.isEmpty(), "Negative controls must never call the reporting owner")
                    assertTrue(payloads.isEmpty(), "Negative controls must never reach ingestion")

                    val unexpected = request(port, "POST", "/unexpected")
                    assertEquals(500, unexpected.statusCode())
                    assertEquals("Synthetic checkout unavailable\n", unexpected.body())
                    checkControls() // No stale error state or duplicate reporting after a failure.
                    server.stop(1_000, 5_000)
                    assertTrue(stopped.await(5, TimeUnit.SECONDS), "ApplicationStopped must be observed")
                    assertTrue(client.flushBlocking(5.seconds), "Drain engine before final SDK flush")
                    assertEquals(listOf(CaptureResult.ACCEPTED), admissions)
                    val original = originals.single()
                    assertTrue(original is CheckoutFailure)
                    assertEquals("failCheckout", original.stackTrace.first().methodName)
                    // Coroutine stack recovery can insert a same-type wrapper. The original
                    // application failure and its underlying cause must survive that boundary.
                    val causes = generateSequence<Throwable>(original) { it.cause }.map { it.javaClass.name }.toList()
                    assertEquals(IllegalStateException::class.java.name, causes.last())
                    val wire = payloads.single().getAsJsonObject("details").getAsJsonObject("error")
                    assertEquals(original.javaClass.name, wire["className"].asString)
                    assertEquals("failCheckout", wire.getAsJsonArray("stackTrace")[0].asJsonObject["methodName"].asString)
                    val wireCauses = generateSequence(wire) { it.getAsJsonObject("innerError") }
                        .map { it["className"].asString }.toList()
                    assertEquals(causes, wireCauses, "Capture must preserve the entire cause chain")
                    assertFalse(wire.has("message"))
                    assertFalse(wire.getAsJsonArray("stackTrace")[0].asJsonObject.has("fileName"))
                    assertFailsWith<java.io.IOException> {
                        Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 500) }
                    }
                    client.close()
                    assertEquals(CaptureResult.REJECTED, client.capture(IllegalStateException("after shutdown")))
                    println("CIO verified: 200/422/200/200/404/405 controls before and after 500; negative reports=0; unexpected reports=1; original failCheckout stack and cause preserved; stopped, flushed, closed.")
                } finally {
                    server.stop(1_000, 5_000)
                }
            }
        } finally {
            ingestion.stop(0)
        }
    }

    @Test
    @Timeout(30)
    fun `standalone application handles SIGTERM with local flush and process exit`() {
        val process = ProcessBuilder(
            "${System.getProperty("java.home")}/bin/java", "-cp", System.getProperty("sample.runtimeClasspath"),
            "com.raygun.samples.ktor.MainKt",
        ).redirectErrorStream(true).start()
        val output = CopyOnWriteArrayList<String>()
        val ready = CompletableFuture<Int>()
        val reader = CompletableFuture.runAsync {
            process.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    output.add(line)
                    Regex("Ktor sample: http://127\\.0\\.0\\.1:(\\d+)").find(line)?.let {
                        ready.complete(it.groupValues[1].toInt())
                    }
                }
            }
        }
        try {
            val port = ready.get(10, TimeUnit.SECONDS)
            assertEquals(200, request(port, "GET", "/health").statusCode())
            assertEquals(500, request(port, "POST", "/unexpected").statusCode())
            // Process.destroy() closes its stdout pipe, hiding shutdown output. Signal via
            // ProcessHandle instead so the reader observes the hook's flush confirmation.
            assertTrue(process.toHandle().destroy()) // SIGTERM on macOS/Linux.
            assertTrue(process.waitFor(12, TimeUnit.SECONDS), "Shutdown must terminate the child JVM")
            reader.get(3, TimeUnit.SECONDS)
            assertTrue(output.any { it == "Flush completed=true; local ingestion requests=1 (dummy acceptance only)." }, output.joinToString("\n"))
            assertTrue(output.any { it == "SDK ownership released=true" }, output.joinToString("\n"))
            println("Standalone SIGTERM verified: ${output.last()}; child exited=${process.exitValue()}")
        } finally {
            if (process.isAlive) {
                process.destroyForcibly()
                process.waitFor(5, TimeUnit.SECONDS)
            }
        }
    }
}

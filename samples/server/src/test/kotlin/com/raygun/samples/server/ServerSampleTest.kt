package com.raygun.samples.server

import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.jupiter.api.Timeout

class ServerSampleTest {
    @Test fun `invalid port options reject before starting sample resources`() {
        for (arguments in listOf(
            arrayOf("--port=-1"), arrayOf("--port=65536"), arrayOf("--port="),
            arrayOf("--port=not-a-number"), arrayOf("--port=0", "--port=1"),
            arrayOf("--unknown"),
        )) {
            assertFailsWith<IllegalArgumentException>(arguments.joinToString()) { main(arguments) }
        }
    }

    @Test
    @Timeout(30)
    fun `ephemeral standalone server preserves routes and releases SDK on SIGTERM`() {
        val process = ProcessBuilder(
            "${System.getProperty("java.home")}/bin/java", "-cp", System.getProperty("sample.runtimeClasspath"),
            "com.raygun.samples.server.MainKt", "--port=0",
        ).apply {
            // Local mode must ignore a present key; never inherit a real one into this child.
            environment()["RAYGUN_API_KEY"] = "unused-synthetic-server-test-key"
        }.redirectErrorStream(true).start()
        val output = CopyOnWriteArrayList<String>()
        val ready = CompletableFuture<Int>()
        val reader = CompletableFuture.runAsync {
            process.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    output.add(line)
                    Regex("Sample listening on http://127\\.0\\.0\\.1:(\\d+)").find(line)?.let {
                        ready.complete(it.groupValues[1].toInt())
                    }
                }
            }
        }
        try {
            val port = ready.get(10, TimeUnit.SECONDS)
            assertTrue(port in 1..65535)
            val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()
            fun request(method: String, path: String): HttpResponse<String> = http.send(
                HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
                    .timeout(Duration.ofSeconds(3)).method(method, HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            val controls = listOf(
                Triple("GET", "/health", 200 to "ok\n"),
                Triple("POST", "/health", 405 to "Use GET\n"),
                Triple("GET", "/error", 405 to "Use POST\n"),
                Triple("POST", "/error/extra", 404 to "Not found\n"),
                Triple("GET", "/health/extra", 404 to "Not found\n"),
            )
            for ((method, path, expected) in controls) {
                val response = request(method, path)
                assertEquals(expected.first, response.statusCode(), "$method $path")
                assertEquals(expected.second, response.body(), "$method $path")
            }
            val response = request("POST", "/error?must-not-be-context=synthetic-private-value")
            assertEquals(200, response.statusCode())
            assertEquals("Synthetic error admission=ACCEPTED; not delivery confirmation.\n", response.body())
            assertEquals("ok\n", request("GET", "/health").body())
            // Preserve stdout to observe shutdown; Process.destroy closes that pipe.
            assertTrue(process.toHandle().destroy())
            assertTrue(process.waitFor(12, TimeUnit.SECONDS), "SIGTERM must terminate the sample")
            reader.get(3, TimeUnit.SECONDS)
            assertTrue(output.any {
                it == "Flush completed=true; local ingestion requests=1 (dummy acceptance only)."
            }, output.joinToString("\n"))
            assertTrue(output.any { it == "SDK ownership released=true" }, output.joinToString("\n"))
            assertTrue(output.none { "unused-synthetic-server-test-key" in it || "synthetic-private-value" in it })
            assertFailsWith<java.io.IOException> {
                Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 500) }
            }
            println("JDK server verified: ephemeral loopback port; 200/405/404 controls; one synthetic admission; SIGTERM flush, ownership release and closed listener.")
        } finally {
            if (process.isAlive) {
                process.destroyForcibly()
                process.waitFor(5, TimeUnit.SECONDS)
            }
        }
    }
}

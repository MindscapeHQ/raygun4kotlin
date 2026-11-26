package com.raygun.kotlin

import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir

/** Qualification uses the test runtime's JVM, not a Gradle daemon or an in-process handler call. */
@Timeout(45)
class UnhandledProcessTest {
    @TempDir lateinit var directory: Path

    private data class Request(val method: String, val key: String?, val contentType: String?, val body: String)
    private data class Result(val exit: Int, val output: String, val requests: List<Request>)

    private fun runChild(scenario: String): Result {
        val classpath = System.getProperty("raygun.test.classpath")
        assertFalse(classpath.isNullOrBlank(), "Configure tasks.test: systemProperty(\"raygun.test.classpath\", sourceSets.test.get().runtimeClasspath.asPath)")
        val bin = Path.of(System.getProperty("java.home"), "bin")
        val java = bin.resolve(if (Files.exists(bin.resolve("java.exe"))) "java.exe" else "java")
        assertTrue(Files.isExecutable(java), "Test JVM executable not found: $java")
        val requests = CopyOnWriteArrayList<Request>()
        val serverFailures = CopyOnWriteArrayList<Throwable>()
        val status = AtomicInteger(if (scenario in setOf("persist-main", "diagnostic-error")) 503 else 202)
        val releaseHeaders = CountDownLatch(1)
        val executor = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "unhandled-process-receiver").apply { isDaemon = true }
        }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = executor
        server.createContext("/entries") { exchange ->
            try {
                exchange.use {
                    requests.add(Request(it.requestMethod, it.requestHeaders.getFirst("X-ApiKey"),
                        it.requestHeaders.getFirst("Content-Type"), it.requestBody.readBytes().toString(Charsets.UTF_8)))
                    if (scenario == "withheld-main" && requests.size == 1) {
                        releaseHeaders.await(10, TimeUnit.SECONDS)
                        return@use // Never attempt to write headers to the cancelled first request.
                    }
                    it.sendResponseHeaders(status.get(), -1)
                }
            } catch (failure: Throwable) {
                serverFailures.add(failure)
            }
        }
        val storage = directory.resolve("spool")
        fun launch(mode: String): Result {
            val outputFile = directory.resolve("$mode.log")
            val command = mutableListOf(java.toString(), "-Xmx64m", "-XX:-HeapDumpOnOutOfMemoryError", "-cp", classpath,
                "com.raygun.kotlin.UnhandledProcessFixture", mode, "http://127.0.0.1:${server.address.port}/entries")
            if (mode in setOf("persist-main", "withheld-main", "replay")) command.add(storage.toString())
            val child = ProcessBuilder(command).redirectErrorStream(true).redirectOutput(outputFile.toFile()).start()
            try {
                val deadlineSeconds = if (mode == "withheld-main") 5L else 15L
                val exited = child.waitFor(deadlineSeconds, TimeUnit.SECONDS)
                if (!exited) {
                    child.destroyForcibly()
                    assertTrue(child.waitFor(5, TimeUnit.SECONDS), "Child could not be killed: $mode")
                }
                val output = Files.readString(outputFile)
                assertTrue(exited, "Child exceeded $deadlineSeconds seconds: $mode\n$output")
                assertTrue(serverFailures.isEmpty(), "Loopback receiver failed: $serverFailures\n$output")
                assertTrue(output.lineSequence().any { it == "INSTALLED:$mode" }, "Fixture did not install SDK hook:\n$output")
                return Result(child.exitValue(), output, requests.toList())
            } finally {
                if (child.isAlive) {
                    child.destroyForcibly()
                    child.waitFor(5, TimeUnit.SECONDS)
                }
            }
        }
        server.start()
        try {
            val result = launch(scenario)
            if (scenario !in setOf("persist-main", "withheld-main")) return result
            assertNotEquals(0, result.exit, result.output)
            assertOriginalReport(result, scenario)
            val stored = Files.list(storage).use { paths -> paths.filter { it.fileName.toString().endsWith(".json") }.toList().single() }
            assertEquals(result.requests.single().body, Files.readString(stored))
            if (scenario == "withheld-main") {
                assertEquals(1L, releaseHeaders.count, "The first process must exit without waiting for response headers")
            }
            status.set(202)
            releaseHeaders.countDown()
            val replay = launch("replay")
            assertEquals(0, replay.exit, replay.output)
            assertTrue(replay.output.lineSequence().any { it == "REPLAY_CONFIRMED" }, replay.output)
            assertEquals(2, replay.requests.size, replay.output)
            assertEquals(result.requests.single(), replay.requests.last(), "Replay must preserve original method, credential and exact JSON")
            assertFalse(Files.exists(stored), "Accepted replay must remove its stored record")
            return result.copy(output = result.output + replay.output, requests = replay.requests)
        } finally {
            releaseHeaders.countDown()
            server.stop(0)
            executor.shutdownNow()
        }
    }

    private fun assertOriginalReport(result: Result, scenario: String) {
        assertEquals(1, result.requests.size, result.output)
        val request = result.requests.single()
        assertEquals("POST", request.method)
        assertEquals("application/json", request.contentType)
        assertEquals("process-test-dummy-key", request.key)
        val error = JsonParser.parseString(request.body).asJsonObject
            .getAsJsonObject("details").getAsJsonObject("error")
        assertEquals("java.lang.IllegalStateException", error["className"].asString)
        assertEquals("original-$scenario", error["message"].asString)
        val cause = error.getAsJsonObject("innerError")
        assertEquals("java.lang.IllegalArgumentException", cause["className"].asString)
        assertEquals("cause-$scenario", cause["message"].asString)
        val frame = error.getAsJsonArray("stackTrace")[0].asJsonObject
        assertEquals("com.raygun.kotlin.UnhandledProcessFixture", frame["className"].asString)
        assertEquals("main", frame["methodName"].asString)
        assertFalse(request.body.contains("predecessor-only-failure"), request.body)
        assertFalse(request.body.contains("reentry-only-failure"), request.body)
    }

    @Test fun `escaped oversized context rejects within a constrained heap and leaves client usable`() {
        val result = runChild("oversized-context")
        assertEquals(0, result.exit, result.output)
        assertTrue(result.output.lineSequence().any { it == "OVERSIZE_REJECTED_VALID_DELIVERED" }, result.output)
        assertEquals(1, result.requests.size, result.output)
        val error = JsonParser.parseString(result.requests.single().body).asJsonObject
            .getAsJsonObject("details").getAsJsonObject("error")
        assertEquals("AfterOversized", error["className"].asString)
    }

    @Test fun `uncaught main reports original cause before natural nonzero JVM exit`() {
        val result = runChild("main")
        assertNotEquals(0, result.exit, result.output)
        assertOriginalReport(result, "main")
        assertTrue(result.output.contains("Exception in thread \"main\" java.lang.IllegalStateException: original-main"), result.output)
        assertTrue(result.output.contains("Caused by: java.lang.IllegalArgumentException: cause-main"), result.output)
    }

    @Test fun `uncaught main retains a transiently rejected report for exact replay in a fresh JVM`() {
        val result = runChild("persist-main")
        assertNotEquals(0, result.exit, result.output)
        assertTrue(result.output.contains("Exception in thread \"main\" java.lang.IllegalStateException: original-persist-main"), result.output)
        assertTrue(result.output.contains("Caused by: java.lang.IllegalArgumentException: cause-persist-main"), result.output)
    }

    @Test fun `withheld response headers cannot indefinitely hold uncaught main and retained bytes replay unchanged`() {
        val result = runChild("withheld-main")
        assertNotEquals(0, result.exit, result.output)
        assertTrue(result.output.contains("Exception in thread \"main\" java.lang.IllegalStateException: original-withheld-main"), result.output)
        assertTrue(result.output.contains("Caused by: java.lang.IllegalArgumentException: cause-withheld-main"), result.output)
    }

    @Test fun `SDK worker failures delegate without self reporting while similarly named application threads report`() {
        val result = runChild("diagnostic-error")
        assertEquals(0, result.exit, result.output)
        assertTrue(result.output.contains("SDK_FAILURE_BOUNDARY_VERIFIED"), result.output)
        assertEquals(1, result.output.lineSequence().count { it == "SDK_FAILURE_DELEGATED" }, result.output)
        assertEquals(1, result.output.lineSequence().count { it == "APPLICATION_FAILURE_DELEGATED" }, result.output)
        assertEquals(2, result.requests.size, "Only the original request and application failure should report: ${result.output}")
        val errors = result.requests.map { JsonParser.parseString(it.body).asJsonObject.getAsJsonObject("details").getAsJsonObject("error") }
        assertEquals("OriginalRequest", errors[0]["className"].asString)
        assertEquals("original-diagnostic-error", errors[1]["message"].asString)
        assertFalse(result.requests.any { "diagnostic-only-failure" in it.body })
    }

    @Test fun `consuming per-thread handler bypasses default capture and main returns zero`() {
        val result = runChild("consuming-thread")
        assertEquals(0, result.exit, result.output)
        assertEquals(0, result.requests.size, result.output)
        assertEquals(1, result.output.lineSequence().count { it == "CONSUMED_ORIGINAL" }, result.output)
        assertTrue(result.output.lineSequence().any { it == "MAIN_RETURNED" }, result.output)
    }

    @Test fun `throwing or reentering predecessor cannot replace or duplicate original report`() {
        for (scenario in listOf("predecessor-throws", "predecessor-reenters")) {
            val result = runChild(scenario)
            assertNotEquals(0, result.exit, result.output)
            assertOriginalReport(result, scenario)
            assertEquals(1, result.output.lineSequence().count { it == "PREDECESSOR_ORIGINAL:$scenario" }, result.output)
            if (scenario == "predecessor-throws") {
                // JVM diagnostics name the handler failure, not necessarily its message (JDK-dependent).
                assertTrue(result.output.contains("java.lang.UnsupportedOperationException"), result.output)
            } else {
                assertEquals(1, result.output.lineSequence().count { it == "REENTRY_RETURNED" }, result.output)
                assertTrue(result.output.contains("java.lang.IllegalStateException: original-$scenario"), result.output)
            }
        }
    }

    @Test fun `closing SDK leaves later foreign default handler responsible for main failure`() {
        val result = runChild("closed-foreign")
        assertNotEquals(0, result.exit, result.output)
        assertEquals(0, result.requests.size, result.output)
        assertTrue(result.output.lineSequence().any { it == "FOREIGN_PRESERVED" }, result.output)
        assertEquals(1, result.output.lineSequence().count { it == "FOREIGN_ORIGINAL" }, result.output)
        assertTrue(result.output.contains("java.lang.IllegalStateException: original-closed-foreign"), result.output)
        assertTrue(result.output.contains("Caused by: java.lang.IllegalArgumentException: cause-closed-foreign"), result.output)
    }

    @Test fun `another JVM cannot purge or reopen a live store and can replay after orderly release`() {
        verifyCrossProcessOwnership(abrupt = false)
    }

    @Test fun `operating system releases a killed owner's store for unchanged replay`() {
        verifyCrossProcessOwnership(abrupt = true)
    }

    private fun verifyCrossProcessOwnership(abrupt: Boolean) {
        val classpath = checkNotNull(System.getProperty("raygun.test.classpath"))
        val bin = Path.of(System.getProperty("java.home"), "bin")
        val java = bin.resolve(if (Files.exists(bin.resolve("java.exe"))) "java.exe" else "java")
        val status = AtomicInteger(503)
        val requests = CopyOnWriteArrayList<Request>()
        val serverFailures = CopyOnWriteArrayList<Throwable>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/entries") { exchange ->
            try {
                exchange.use {
                    requests.add(Request(it.requestMethod, it.requestHeaders.getFirst("X-ApiKey"),
                        it.requestHeaders.getFirst("Content-Type"), it.requestBody.readBytes().toString(Charsets.UTF_8)))
                    it.sendResponseHeaders(status.get(), -1)
                }
            } catch (failure: Throwable) { serverFailures.add(failure) }
        }
        server.start()
        val endpoint = URI("http://127.0.0.1:${server.address.port}/entries")
        val storage = directory.resolve("owned-store")
        val output = directory.resolve("storage-owner.log")
        var child: Process? = null
        try {
            child = ProcessBuilder(java.toString(), "-Xmx64m", "-XX:-HeapDumpOnOutOfMemoryError", "-cp", classpath,
                "com.raygun.kotlin.UnhandledProcessFixture", "storage-owner", endpoint.toString(), storage.toString())
                .redirectErrorStream(true).redirectOutput(output.toFile()).start()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while ("STORE_HELD" !in Files.readString(output)) {
                assertTrue(child.isAlive && System.nanoTime() < deadline, Files.readString(output))
                Thread.sleep(10)
            }
            assertEquals(3, requests.size, "Owner must finish transient attempts before lock qualification")
            assertTrue(requests.all { it == requests.first() }, "Transient retries must preserve the original report")
            val report = Files.list(storage).use { paths -> paths.filter { it.toString().endsWith(".json") }.toList().single() }
            val original = Files.readAllBytes(report)
            val binding = Files.readAllBytes(storage.resolve(".owner"))
            val predecessor = Thread.getDefaultUncaughtExceptionHandler()
            assertFailsWith<IllegalStateException> { purgeStoredReports(storage) }
            assertFailsWith<IllegalStateException> {
                RaygunClient("process-test-dummy-key") {
                    this.endpoint = endpoint; persistenceDirectory = storage; captureUnhandledExceptions = true
                }
            }
            assertSame(predecessor, Thread.getDefaultUncaughtExceptionHandler())
            assertContentEquals(original, Files.readAllBytes(report))
            assertContentEquals(binding, Files.readAllBytes(storage.resolve(".owner")))
            assertEquals(3, requests.size, "Denied owners must not transmit")
            if (abrupt) child.destroyForcibly()
            else child.outputStream.bufferedWriter().use { it.write("release\n") }
            assertTrue(child.waitFor(5, TimeUnit.SECONDS), Files.readString(output))
            if (abrupt) assertNotEquals(0, child.exitValue()) else {
                assertEquals(0, child.exitValue(), Files.readString(output))
                assertTrue("STORE_RELEASED" in Files.readString(output))
            }
            status.set(202)
            val replacement = RaygunClient("process-test-dummy-key") {
                this.endpoint = endpoint; persistenceDirectory = storage; captureUnhandledExceptions = true
            }
            try {
                assertTrue(replacement.flushBlocking(5.seconds))
                assertEquals(4, requests.size)
                assertEquals(requests.first(), requests.last(), "Recovery must replay exact original bytes and routing")
                assertFalse(Files.exists(report))
            } finally { replacement.close(); assertTrue(replacement.awaitClosed(3.seconds)) }
            assertSame(predecessor, Thread.getDefaultUncaughtExceptionHandler())
            assertTrue(serverFailures.isEmpty(), "Loopback receiver failed: $serverFailures")
        } finally {
            child?.let { if (it.isAlive) { it.destroyForcibly(); it.waitFor(5, TimeUnit.SECONDS) } }
            server.stop(0)
        }
    }
}

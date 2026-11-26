package com.raygun.kotlin

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.io.TempDir

class RaygunClientTest {
    @TempDir lateinit var directory: Path

    private class Receiver(val reply: (HttpExchange, Int) -> Unit = { exchange, _ -> exchange.sendResponseHeaders(202, -1) }) : AutoCloseable {
        val bodies = CopyOnWriteArrayList<ByteArray>()
        val keys = CopyOnWriteArrayList<String>()
        val executor = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            this.executor = this@Receiver.executor
            createContext("/entries") { exchange ->
                exchange.use {
                    assertEquals("POST", it.requestMethod)
                    assertEquals("application/json", it.requestHeaders.getFirst("Content-Type"))
                    keys.add(it.requestHeaders.getFirst("X-ApiKey"))
                    bodies.add(it.requestBody.readBytes())
                    reply(it, bodies.size)
                }
            }
            start()
        }
        val endpoint = URI("http://127.0.0.1:${server.address.port}/entries")
        fun body(index: Int = 0): JsonObject = JsonParser.parseString(bodies[index].toString(Charsets.UTF_8)).asJsonObject
        override fun close() { server.stop(0); executor.shutdownNow() }
    }

    @Test fun `sends complete documented envelope without reflecting application objects`() {
        Receiver().use { receiver ->
            RaygunClient("dummy-key") { endpoint = receiver.endpoint; release = "1.2.3" }.use { client ->
                val at = Instant.parse("2026-11-25T23:00:00Z")
                assertEquals(CaptureResult.ACCEPTED, client.capture(ErrorInfo(
                    "sample.Outer", "outer", listOf(StackFrame("sample.Parser", "parse", "Parser.kt", 23, 7)),
                    mapOf("root" to true), ErrorInfo("sample.Inner", "inner",
                        listOf(StackFrame("sample.Reader", "read", "Reader.kt", 31, 2)), mapOf("cause" to 17))
                )) {
                    occurredOn = at
                    machineName = "explicit-machine"
                    groupingKey = "explicit-group"
                    tag("server")
                    user = RaygunUser("account", false, "sample@example.invalid", "Test User", "Test", "explicit-device")
                    customData = mapOf("nullable" to null, "nested" to listOf(true, 1.25, "雪😀\n\""))
                    request = RequestData("example.invalid", "/orders", "POST", "192.0.2.1",
                        mapOf("page" to "2"), mapOf("accepted" to true), mapOf("Content-Type" to "application/x-www-form-urlencoded"))
                    responseStatusCode = 500
                    responseStatusDescription = "Internal Server Error"
                    breadcrumbs = listOf(Breadcrumb(at, "Info", "manual", "sample", "opened", "View", "open", 19, mapOf("count" to 2)))
                    environment = EnvironmentData(
                        processorCount = 8, osVersion = "test", windowBoundsWidth = 800,
                        windowBoundsHeight = 600, browserWidth = 700, browserHeight = 500,
                        screenWidth = 1920, screenHeight = 1080, resolutionScale = 1.5,
                        colorDepth = 24, currentOrientation = "landscape", cpu = "arm64",
                        packageVersion = "7", architecture = "aarch64", deviceManufacturer = "sample",
                        model = "fixture", totalPhysicalMemory = 8192.0, availablePhysicalMemory = 4096.0,
                        totalVirtualMemory = 16384.0, availableVirtualMemory = 9000.0,
                        diskSpaceFree = listOf(123.5, 9.0), deviceName = "explicit-device",
                        locale = "en-NZ", utcOffset = 12.75, browser = "sample", browserName = "fixture",
                        browserVersion = "full user agent", platform = "fixtureOS"
                    )
                })
                assertTrue(client.flushBlocking(5.seconds))
                // Independent literal contract: check every value and reject missing/extra keys,
                // without deriving expected wire names or values from the SDK's mapper.
                assertEquals(JsonParser.parseString("""{
                    "occurredOn":"2026-11-25T23:00:00Z",
                    "details":{
                        "version":"1.2.3","machineName":"explicit-machine","groupingKey":"explicit-group",
                        "client":{"name":"raygun4Kotlin","version":"0.1.0-prototype",
                            "clientUrl":"https://github.com/MindscapeHQ/raygun4Kotlin"},
                        "tags":["server"],
                        "userCustomData":{"nullable":null,"nested":[true,1.25,"雪😀\n\""]},
                        "error":{
                            "className":"sample.Outer","message":"outer","data":{"root":true},
                            "stackTrace":[{"className":"sample.Parser","methodName":"parse",
                                "fileName":"Parser.kt","lineNumber":23,"columnNumber":7}],
                            "innerError":{
                                "className":"sample.Inner","message":"inner","data":{"cause":17},
                                "stackTrace":[{"className":"sample.Reader","methodName":"read",
                                    "fileName":"Reader.kt","lineNumber":31,"columnNumber":2}]
                            }
                        },
                        "request":{"hostName":"example.invalid","url":"/orders","httpMethod":"POST",
                            "iPAddress":"192.0.2.1","queryString":{"page":"2"},"form":{"accepted":true},
                            "headers":{"Content-Type":"application/x-www-form-urlencoded"}},
                        "response":{"statusCode":500,"statusDescription":"Internal Server Error"},
                        "user":{"identifier":"account","isAnonymous":false,"email":"sample@example.invalid",
                            "fullName":"Test User","firstName":"Test","uuid":"explicit-device"},
                        "breadcrumbs":[{"timeStamp":${at.toEpochMilli()},"level":"Info","type":"manual",
                            "category":"sample","message":"opened","className":"View","methodName":"open",
                            "lineNumber":19,"customData":{"count":2}}],
                        "environment":{
                            "processorCount":8,"osVersion":"test","windowBoundsWidth":800,"windowBoundsHeight":600,
                            "browser-Width":700,"browser-Height":500,"screen-Width":1920,"screen-Height":1080,
                            "resolutionScale":1.5,"color-Depth":24,"currentOrientation":"landscape","cpu":"arm64",
                            "packageVersion":"7","architecture":"aarch64","deviceManufacturer":"sample","model":"fixture",
                            "totalPhysicalMemory":8192,"availablePhysicalMemory":4096,"totalVirtualMemory":16384,
                            "availableVirtualMemory":9000,"diskSpaceFree":[123.5,9],"deviceName":"explicit-device",
                            "locale":"en-NZ","utcOffset":12.75,"browser":"sample","browserName":"fixture",
                            "browser-Version":"full user agent","platform":"fixtureOS"
                        }
                    }
                }"""), receiver.body())
                assertEquals(listOf("dummy-key"), receiver.keys.toList())
            }
        }
    }

    @Test fun `response context inherits or replaces as one object and filters can remove it`() {
        Receiver().use { receiver ->
            val snapshots = mutableListOf<Pair<Int?, String?>>()
            RaygunClient("dummy") {
                endpoint = receiver.endpoint
                defaultContext { responseStatusCode = 503; responseStatusDescription = "Default unavailable" }
                beforeManualSend = { event ->
                    val replacement = when (event.error.message) {
                        "clear" -> event.withContext {}
                        "replace" -> event.withContext { responseStatusDescription = "Replacement 雪😀" }
                        else -> event
                    }
                    snapshots.add(replacement.context.responseStatusCode to replacement.context.responseStatusDescription)
                    replacement
                }
            }.use { client ->
                assertEquals(CaptureResult.ACCEPTED, client.capture(Exception("inherit")))
                assertEquals(CaptureResult.ACCEPTED, client.capture(Exception("nulls")) {
                    responseStatusCode = null; responseStatusDescription = null
                })
                assertEquals(CaptureResult.ACCEPTED, client.capture(Exception("code")) { responseStatusCode = 418 })
                assertEquals(CaptureResult.ACCEPTED, client.capture(Exception("description")) {
                    responseStatusDescription = "Description only"
                })
                assertEquals(CaptureResult.ACCEPTED, client.capture(Exception("both")) {
                    responseStatusCode = 404; responseStatusDescription = "Not Found"
                })
                assertEquals(CaptureResult.ACCEPTED, client.capture(Exception("clear")))
                assertEquals(CaptureResult.ACCEPTED, client.capture(Exception("replace")))
                assertTrue(client.flushBlocking(5.seconds))
                assertEquals(listOf(
                    503 to "Default unavailable", 503 to "Default unavailable", 418 to null,
                    null to "Description only", 404 to "Not Found", null to null, null to "Replacement 雪😀",
                ), snapshots)
                val expected = listOf(
                    """{"statusCode":503,"statusDescription":"Default unavailable"}""",
                    """{"statusCode":503,"statusDescription":"Default unavailable"}""",
                    """{"statusCode":418}""", """{"statusDescription":"Description only"}""",
                    """{"statusCode":404,"statusDescription":"Not Found"}""",
                    null, """{"statusDescription":"Replacement 雪😀"}""",
                ).map { it?.let(JsonParser::parseString) }
                assertEquals(expected, receiver.bodies.indices.map { receiver.body(it).getAsJsonObject("details")["response"] })
            }
        }
    }

    @Test fun `manual filter ignores or rejects before storage and never runs for unhandled capture`() {
        Receiver().use { receiver ->
            val prior = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { _, _ -> }
            val calls = AtomicInteger()
            try {
                RaygunClient("dummy") {
                    endpoint = receiver.endpoint
                    persistenceDirectory = directory
                    captureUnhandledExceptions = true
                    beforeManualSend = { event ->
                        calls.incrementAndGet()
                        if ("throw" in event.context.tags) error("callback failure") else null
                    }
                }.use { client ->
                    assertEquals(CaptureResult.IGNORED, client.capture(Exception("ignored")))
                    assertEquals(CaptureResult.REJECTED, client.capture(Exception("rejected")) { tag("throw") })
                    assertTrue(Files.list(directory).use { paths -> paths.noneMatch { it.toString().endsWith(".json") } })
                    Thread.getDefaultUncaughtExceptionHandler().uncaughtException(Thread.currentThread(), Exception("unhandled"))
                    assertEquals(2, calls.get())
                    assertEquals(1, receiver.bodies.size)
                    assertEquals("unhandled", receiver.body().getAsJsonObject("details").getAsJsonObject("error")["message"].asString)
                }
            } finally { Thread.setDefaultUncaughtExceptionHandler(prior) }
        }
    }

    @Test fun `manual replacements are owned privacy filtered and do not restore default context`() {
        Receiver().use { receiver ->
            val nested = mutableListOf("original")
            val custom = mutableMapOf<String, Any?>("nested" to nested)
            val at = Instant.parse("2026-11-26T00:00:00Z")
            RaygunClient("dummy") {
                endpoint = receiver.endpoint
                includeExceptionMessages = false
                includeSourceFileNames = false
                defaultContext { tag("default"); userId = "default-user" }
                beforeManualSend = { event ->
                    assertNull(event.error.message)
                    assertEquals(listOf("default", "manual"), event.context.tags)
                    assertEquals("default-user", event.context.user?.identifier)
                    val replacement = event.withError(ErrorInfo("FilteredError", "SECRET", listOf(StackFrame(fileName = "SECRET.kt"))))
                        .withContext { customData = custom; tag("filtered") }
                    nested[0] = "changed"
                    assertNull(replacement.error.message)
                    replacement
                }
            }.use { client ->
                assertEquals(CaptureResult.ACCEPTED, client.capture(Exception("SECRET")) { occurredOn = at; tag("manual") })
                assertTrue(client.flushBlocking(5.seconds))
                val body = receiver.body()
                val details = body.getAsJsonObject("details")
                assertEquals(at.toString(), body["occurredOn"].asString)
                assertEquals("FilteredError", details.getAsJsonObject("error")["className"].asString)
                assertEquals(listOf("filtered"), details.getAsJsonArray("tags").map { it.asString })
                assertFalse(details.has("user"))
                assertEquals("original", details.getAsJsonObject("userCustomData").getAsJsonArray("nested")[0].asString)
                assertFalse(body.toString().contains("SECRET"))
            }
        }
    }

    @Test fun `receiving client reapplies recursive privacy to a retained foreign event before storage`() {
        val release = CountDownLatch(1)
        Receiver { exchange, _ -> release.await(3, TimeUnit.SECONDS); exchange.sendResponseHeaders(202, -1) }.use { receiver ->
            var retained: ManualEvent? = null
            RaygunClient("source-dummy") {
                endpoint = receiver.endpoint
                beforeManualSend = { event -> retained = event; null }
            }.use { source ->
                assertEquals(CaptureResult.IGNORED, source.capture(ErrorInfo(
                    "Borrowed", "SECRET-outer", listOf(StackFrame(fileName = "SECRET-outer.kt")),
                    innerError = ErrorInfo("Cause", "SECRET-inner", listOf(StackFrame(fileName = "SECRET-inner.kt"))),
                )))
            }
            val original = checkNotNull(retained)
            RaygunClient("receiving-dummy") {
                endpoint = receiver.endpoint
                persistenceDirectory = directory
                includeExceptionMessages = false
                includeSourceFileNames = false
                beforeManualSend = { original }
            }.use { target ->
                try {
                    assertEquals(CaptureResult.ACCEPTED, target.capture(ErrorInfo("Replaced")))
                    val stored = Files.list(directory).use { paths -> paths.filter { it.toString().endsWith(".json") }.toList().single() }
                    assertFalse(Files.readString(stored).contains("SECRET"))
                    release.countDown()
                    assertTrue(target.flushBlocking(3.seconds))
                    assertEquals(1, receiver.bodies.size)
                    assertEquals(listOf("receiving-dummy"), receiver.keys.toList())
                    assertFalse(receiver.body().toString().contains("SECRET"))
                    assertEquals("Borrowed", receiver.body().getAsJsonObject("details").getAsJsonObject("error")["className"].asString)
                    assertEquals("SECRET-outer", original.error.message, "Receiving privacy must not mutate the retained source event")
                    assertEquals("SECRET-inner.kt", original.error.innerError?.stackTrace?.single()?.fileName)
                } finally { release.countDown() }
            }
        }
    }

    @Test fun `context replacement removes context error data while preserving explicit error data`() {
        Receiver().use { receiver ->
            RaygunClient("dummy") {
                endpoint = receiver.endpoint
                defaultContext { errorData = mapOf("default-secret" to "remove", "collision" to "default") }
                beforeManualSend = { event ->
                    assertEquals("event", event.error.data["collision"])
                    event.withContext {}.also {
                        assertEquals(mapOf("explicit" to true, "collision" to "original"), it.error.data)
                    }
                }
            }.use { client ->
                assertEquals(CaptureResult.ACCEPTED, client.capture(ErrorInfo("Original", data = mapOf("explicit" to true, "collision" to "original"))) {
                    errorData = mapOf("event-secret" to "remove", "collision" to "event")
                })
                assertTrue(client.flushBlocking(5.seconds))
                assertEquals(JsonParser.parseString("""{"explicit":true,"collision":"original"}"""),
                    receiver.body().getAsJsonObject("details").getAsJsonObject("error").getAsJsonObject("data"))
            }
        }
    }

    @Test fun `diagnostic callback cannot recursively report or diagnose its own capture`() {
        Receiver().use { receiver ->
            lateinit var client: RaygunClient
            val calls = AtomicInteger()
            val nested = mutableListOf<CaptureResult>()
            client = RaygunClient("dummy") {
                endpoint = receiver.endpoint
                onDiagnostic = {
                    // Cap the callback so a missing guard fails without overflowing.
                    if (calls.incrementAndGet() < 3) {
                        nested.add(client.capture(ErrorInfo("")))
                        nested.add(client.capture(ErrorInfo("DiagnosticBridge")))
                    }
                }
            }
            client.use {
                assertEquals(CaptureResult.REJECTED, it.capture(ErrorInfo("")))
                assertEquals(1, calls.get())
                assertEquals(listOf(CaptureResult.REJECTED, CaptureResult.REJECTED), nested)
                assertTrue(it.flushBlocking(1.seconds))
                assertTrue(receiver.bodies.isEmpty())
            }
        }
    }

    @Test fun `manual filter recursion is rejected without rerunning the filter`() {
        Receiver().use { receiver ->
            lateinit var client: RaygunClient
            val calls = AtomicInteger()
            client = RaygunClient("dummy") {
                endpoint = receiver.endpoint
                beforeManualSend = { event ->
                    calls.incrementAndGet()
                    assertEquals(CaptureResult.REJECTED, client.capture(Exception("recursive")))
                    event
                }
            }
            client.use {
                assertEquals(CaptureResult.ACCEPTED, it.capture(Exception("outer")))
                assertTrue(it.flushBlocking(5.seconds))
                assertEquals(1, calls.get())
                assertEquals(1, receiver.bodies.size)
            }
        }
    }

    @Test fun `interrupted application callbacks reject without swallowing the caller interruption`() {
        for (kind in listOf("filter", "diagnostic")) {
            Receiver().use { receiver ->
                val entered = CountDownLatch(1)
                val release = CountDownLatch(1)
                val result = java.util.concurrent.atomic.AtomicReference<Pair<CaptureResult, Boolean>>()
                val client = RaygunClient("dummy") {
                    endpoint = receiver.endpoint
                    if (kind == "filter") beforeManualSend = { event ->
                        entered.countDown(); release.await(5, TimeUnit.SECONDS); event
                    }
                    else onDiagnostic = { entered.countDown(); release.await(5, TimeUnit.SECONDS); Unit }
                }
                val caller = Thread {
                    val captured = client.capture(ErrorInfo(if (kind == "filter") "InterruptedFilter" else ""))
                    result.set(captured to Thread.currentThread().isInterrupted)
                }.apply { start() }
                try {
                    assertTrue(entered.await(2, TimeUnit.SECONDS), kind)
                    caller.interrupt()
                    caller.join(2_000)
                    assertFalse(caller.isAlive, kind)
                    assertEquals(CaptureResult.REJECTED to true, result.get(), kind)
                    assertTrue(receiver.bodies.isEmpty(), kind)
                } finally {
                    release.countDown(); caller.interrupt(); caller.join(2_000)
                    client.close()
                    assertTrue(client.awaitClosed(3.seconds))
                }
            }
        }
    }

    @Test fun `diagnostic interruption cannot terminate retries or subsequent reporting`() {
        Receiver { exchange, attempt -> exchange.sendResponseHeaders(if (attempt == 1) 503 else 202, -1) }.use { receiver ->
            RaygunClient("dummy") {
                endpoint = receiver.endpoint
                onDiagnostic = { throw InterruptedException("diagnostic-only failure") }
            }.use { client ->
                assertEquals(CaptureResult.ACCEPTED, client.capture(IllegalStateException("retry")))
                assertTrue(client.flushBlocking(5.seconds), "Diagnostic failure must not terminate delivery")
                assertEquals(2, receiver.bodies.size)
                assertContentEquals(receiver.bodies[0], receiver.bodies[1])
                assertEquals(CaptureResult.ACCEPTED, client.capture(IllegalArgumentException("subsequent")))
                assertTrue(client.flushBlocking(5.seconds))
                assertEquals(3, receiver.bodies.size)
                assertEquals(IllegalArgumentException::class.java.name,
                    receiver.body(2).getAsJsonObject("details").getAsJsonObject("error")["className"].asString)
            }
        }
    }

    @Test fun `closing during a blocked filter rejects its late result without storage or delivery`() {
        Receiver().use { receiver ->
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val result = java.util.concurrent.atomic.AtomicReference<CaptureResult>()
            val client = RaygunClient("dummy") {
                endpoint = receiver.endpoint; persistenceDirectory = directory
                beforeManualSend = { event -> entered.countDown(); release.await(); event }
            }
            val capture = Thread { result.set(client.capture(Exception("late"))) }.apply { start() }
            try {
                assertTrue(entered.await(2, TimeUnit.SECONDS))
                client.close()
                release.countDown()
                capture.join(2000)
                assertFalse(capture.isAlive)
                assertEquals(CaptureResult.REJECTED, result.get())
                assertTrue(receiver.bodies.isEmpty())
                assertTrue(Files.list(directory).use { paths -> paths.noneMatch { it.toString().endsWith(".json") } })
            } finally { release.countDown(); client.close() }
        }
    }

    @Test fun `typed environment snapshots disks omits unavailable fields and rejects invalid measurements`() {
        Receiver().use { receiver ->
            RaygunClient("dummy") { endpoint = receiver.endpoint }.use { client ->
                val disks = mutableListOf(7.25, 12.5)
                val supplied = EnvironmentData(diskSpaceFree = disks, utcOffset = -3.5)
                disks[0] = 999.0
                assertEquals(CaptureResult.ACCEPTED, client.capture(Exception()) { environment = supplied })
                assertEquals(CaptureResult.ACCEPTED, client.capture(Exception()) { environment = EnvironmentData() })
                for (invalid in listOf(
                    EnvironmentData(processorCount = -1), EnvironmentData(screenWidth = -1),
                    EnvironmentData(totalPhysicalMemory = -0.5), EnvironmentData(resolutionScale = Double.NaN),
                    EnvironmentData(utcOffset = Double.POSITIVE_INFINITY), EnvironmentData(diskSpaceFree = listOf(-1.0)),
                )) assertEquals(CaptureResult.REJECTED, client.capture(Exception()) { environment = invalid })
                assertTrue(client.flushBlocking(5.seconds))
                assertEquals(2, receiver.bodies.size)
                assertEquals(JsonParser.parseString("""{"diskSpaceFree":[7.25,12.5],"utcOffset":-3.5}"""),
                    receiver.body().getAsJsonObject("details").getAsJsonObject("environment"))
                assertFalse(receiver.body(1).getAsJsonObject("details").has("environment"))
            }
        }
    }

    @Test fun `snapshots defaults and overrides user without leaking previous fields`() {
        Receiver().use { receiver ->
            lateinit var builder: ClientBuilder
            val defaultData = mutableMapOf<String, Any?>("retained" to "old", "nested" to mapOf("a" to 1))
            RaygunClient("dummy-key") {
                builder = this
                endpoint = receiver.endpoint
                defaultContext { user = RaygunUser("default", email = "private@example.invalid"); tag("one"); customData = defaultData }
            }.use { client ->
                defaultData["retained"] = "changed"
                builder.endpoint = URI("https://never-contact.invalid")
                client.capture(IllegalStateException("first")) { tag("one"); tag("two"); customData = mapOf("nested" to mapOf("b" to 2)) }
                client.capture(IllegalStateException("second")) { userId = "replacement" }
                client.capture(IllegalStateException("third")) { userId = null }
                assertTrue(client.flushBlocking(5.seconds))
                val first = receiver.body().getAsJsonObject("details")
                assertEquals("old", first.getAsJsonObject("userCustomData")["retained"].asString)
                assertEquals(setOf("b"), first.getAsJsonObject("userCustomData").getAsJsonObject("nested").keySet())
                assertEquals(listOf("one", "two"), first.getAsJsonArray("tags").map { it.asString })
                assertEquals("default", first.getAsJsonObject("user")["identifier"].asString)
                assertEquals(setOf("identifier"), receiver.body(1).getAsJsonObject("details").getAsJsonObject("user").keySet())
                assertFalse(receiver.body(2).getAsJsonObject("details").has("user"))
            }
        }
    }

    @Test fun `privacy removes messages and filenames recursively before disk and network`() {
        Receiver { exchange, _ -> exchange.sendResponseHeaders(503, -1) }.use { receiver ->
            RaygunClient("dummy-key") {
                endpoint = receiver.endpoint; persistenceDirectory = directory
                includeExceptionMessages = false; includeSourceFileNames = false
            }.use { client ->
                val cause = IllegalArgumentException("CAUSE_SECRET").apply { stackTrace = arrayOf(StackTraceElement("C", "m", "SECRET.kt", 2)) }
                val error = IllegalStateException("OUTER_SECRET", cause).apply { stackTrace = arrayOf(StackTraceElement("O", "m", "SECRET.kt", 3)) }
                assertEquals(CaptureResult.ACCEPTED, client.capture(error))
                val stored = Files.list(directory).use { it.filter { p -> p.toString().endsWith(".json") }.toList() }.single()
                val disk = Files.readString(stored)
                assertFalse(disk.contains("SECRET"))
                assertFalse(client.flushBlocking(5.seconds))
                assertEquals(3, receiver.bodies.size)
                receiver.bodies.forEach { assertContentEquals(Files.readAllBytes(stored), it) }
            }
        }
    }

    @Test fun `transient retries preserve bytes and terminal statuses never loop`() {
        val diagnostics = CopyOnWriteArrayList<String>()
        Receiver { exchange, attempt -> exchange.sendResponseHeaders(if (attempt == 1) 503 else 201, -1) }.use { receiver ->
            RaygunClient("dummy-key") { endpoint = receiver.endpoint; onDiagnostic = { diagnostics.add(it) } }.use { client ->
                client.capture(IllegalStateException("retry"))
                assertTrue(client.flushBlocking(5.seconds))
                assertEquals(2, receiver.bodies.size)
                assertContentEquals(receiver.bodies[0], receiver.bodies[1])
                assertEquals(listOf("Delivery not confirmed: HTTP 503 (retryable)"), diagnostics)
            }
        }
        for (status in listOf(400, 403, 413, 429, 204, 307)) {
            diagnostics.clear()
            Receiver { exchange, _ -> exchange.sendResponseHeaders(status, -1) }.use { receiver ->
                RaygunClient("dummy-key") { endpoint = receiver.endpoint; onDiagnostic = { diagnostics.add(it) } }.use { client ->
                    client.capture(IllegalStateException("secret-terminal-message"))
                    // Flush is pending-at-entry, so register while response is blocked below in a separate test.
                    client.flushBlocking(2.seconds)
                    assertEquals(1, receiver.bodies.size, "status $status")
                    assertEquals(listOf("Delivery not confirmed: HTTP $status (terminal)"), diagnostics)
                }
            }
        }
    }

    @Test fun `flush confirms its pending set and timeout does not cancel delivery`() {
        val entered = CountDownLatch(1)
        val finish = CountDownLatch(1)
        Receiver { exchange, _ -> entered.countDown(); finish.await(3, TimeUnit.SECONDS); exchange.sendResponseHeaders(202, -1) }.use { receiver ->
            RaygunClient("dummy-key") { endpoint = receiver.endpoint }.use { client ->
                assertTrue(client.flushBlocking(0.seconds))
                client.capture(IllegalStateException("wait"))
                assertTrue(entered.await(2, TimeUnit.SECONDS))
                assertFalse(client.flushBlocking(20.milliseconds))
                finish.countDown()
                assertTrue(client.flushBlocking(3.seconds))
                assertEquals(1, receiver.bodies.size)
            }
        }
    }

    @Test fun `unhandled lane bypasses blocked ordinary sender and delegates once`() {
        val entered = CountDownLatch(1)
        val finish = CountDownLatch(1)
        Receiver { exchange, n ->
            if (n == 1) { entered.countDown(); finish.await(4, TimeUnit.SECONDS) }
            exchange.sendResponseHeaders(202, -1)
        }.use { receiver ->
            val prior = Thread.getDefaultUncaughtExceptionHandler()
            val delegated = AtomicInteger()
            Thread.setDefaultUncaughtExceptionHandler { _, _ -> delegated.incrementAndGet() }
            try {
                RaygunClient("dummy-key") { endpoint = receiver.endpoint; captureUnhandledExceptions = true }.use { client ->
                    client.capture(IllegalStateException("ordinary"))
                    assertTrue(entered.await(2, TimeUnit.SECONDS))
                    val thread = Thread { throw IllegalStateException("unhandled") }.apply { start() }
                    thread.join(3000)
                    assertFalse(thread.isAlive)
                    assertEquals(1, delegated.get())
                    assertEquals(2, receiver.bodies.size)
                    assertEquals("unhandled", receiver.body(1).getAsJsonObject("details").getAsJsonObject("error")["message"].asString)
                    assertFailsWith<IllegalStateException> { RaygunClient("other") { captureUnhandledExceptions = true } }
                    finish.countDown()
                    assertTrue(client.flushBlocking(3.seconds))
                }
            } finally { finish.countDown(); Thread.setDefaultUncaughtExceptionHandler(prior) }
        }
    }

    @Test fun `expired unhandled extraction cannot start delivery after predecessor resumes`() {
        val reading = CountDownLatch(1)
        val release = CountDownLatch(1)
        val received = CountDownLatch(1)
        Receiver { exchange, _ -> received.countDown(); exchange.sendResponseHeaders(202, -1) }.use { receiver ->
            val prior = Thread.getDefaultUncaughtExceptionHandler()
            val delegated = AtomicInteger()
            Thread.setDefaultUncaughtExceptionHandler { _, _ -> delegated.incrementAndGet() }
            val client = RaygunClient("dummy") { endpoint = receiver.endpoint; captureUnhandledExceptions = true }
            try {
                val error = object : RuntimeException() {
                    override val message: String get() {
                        reading.countDown()
                        while (true) {
                            try { release.await(); return "late error" }
                            catch (_: InterruptedException) { /* Simulate a non-cooperative application accessor. */ }
                        }
                    }
                }
                val failing = Thread { throw error }.apply { start() }
                assertTrue(reading.await(1, TimeUnit.SECONDS))
                failing.join(3000)
                assertFalse(failing.isAlive)
                assertEquals(1, delegated.get())
                release.countDown()
                assertFalse(received.await(1, TimeUnit.SECONDS), "Expired extraction must not authorize a new upload")
            } finally {
                release.countDown()
                client.close()
                Thread.setDefaultUncaughtExceptionHandler(prior)
            }
        }
    }

    @Test fun `predecessor reentry delegates only once without recapturing`() {
        Receiver().use { receiver ->
            val prior = Thread.getDefaultUncaughtExceptionHandler()
            val delegated = AtomicInteger()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                if (delegated.incrementAndGet() == 1) Thread.getDefaultUncaughtExceptionHandler().uncaughtException(thread, error)
            }
            try {
                RaygunClient("dummy") { endpoint = receiver.endpoint; captureUnhandledExceptions = true }.use {
                    Thread.getDefaultUncaughtExceptionHandler().uncaughtException(Thread.currentThread(), IllegalStateException("reentry"))
                    assertEquals(1, delegated.get())
                    assertEquals(1, receiver.bodies.size)
                }
            } finally { Thread.setDefaultUncaughtExceptionHandler(prior) }
        }
    }

    @Test fun `close completion retains storage and hook ownership until stuck extraction returns`() {
        val reading = CountDownLatch(1)
        val release = CountDownLatch(1)
        Receiver().use { receiver ->
            val prior = Thread.getDefaultUncaughtExceptionHandler()
            val predecessor = Thread.UncaughtExceptionHandler { _, _ -> }
            Thread.setDefaultUncaughtExceptionHandler(predecessor)
            val client = RaygunClient("dummy") {
                endpoint = receiver.endpoint
                persistenceDirectory = directory
                captureUnhandledExceptions = true
            }
            val error = object : RuntimeException() {
                override val message: String get() {
                    reading.countDown()
                    while (true) try { release.await(); return "late" }
                    catch (_: InterruptedException) { /* Deliberately non-cooperative accessor. */ }
                }
            }
            val failing = Thread { throw error }
            try {
                failing.start()
                assertTrue(reading.await(1, TimeUnit.SECONDS))
                client.close()
                assertSame(predecessor, Thread.getDefaultUncaughtExceptionHandler())
                assertFalse(client.awaitClosed(20.milliseconds))
                assertFailsWith<java.nio.channels.OverlappingFileLockException> { purgeStoredReports(directory) }
                assertFailsWith<IllegalStateException> {
                    RaygunClient("dummy") { endpoint = receiver.endpoint; captureUnhandledExceptions = true }
                }
                release.countDown()
                failing.join(3000)
                assertFalse(failing.isAlive)
                assertTrue(client.awaitClosed(3.seconds))
                purgeStoredReports(directory)
                RaygunClient("new-key") {
                    endpoint = receiver.endpoint
                    persistenceDirectory = directory
                    captureUnhandledExceptions = true
                }.use { assertEquals(CaptureResult.ACCEPTED, it.capture(ErrorInfo("NextOwner"))); assertTrue(it.flushBlocking(3.seconds)) }
                assertEquals(1, receiver.bodies.size)
                assertEquals("NextOwner", receiver.body().getAsJsonObject("details").getAsJsonObject("error")["className"].asString)
            } finally {
                release.countDown()
                failing.join(3000)
                client.close()
                Thread.setDefaultUncaughtExceptionHandler(prior)
            }
        }
    }

    @Test fun `concurrent close completion permits replacement without retaining an old handler`() {
        val prior = Thread.getDefaultUncaughtExceptionHandler()
        val predecessor = Thread.UncaughtExceptionHandler { _, _ -> }
        Thread.setDefaultUncaughtExceptionHandler(predecessor)
        val executor = Executors.newSingleThreadExecutor()
        try {
            repeat(20) {
                val first = RaygunClient("unused-dummy") { captureUnhandledExceptions = true }
                val closing = executor.submit { first.close() }
                try {
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
                    while (!first.awaitClosed(20.milliseconds)) {
                        check(System.nanoTime() < deadline) { "Close did not complete" }
                        Thread.yield()
                    }
                    val next = RaygunClient("unused-dummy") { captureUnhandledExceptions = true }
                    try { closing.get(3, TimeUnit.SECONDS) }
                    finally { next.close(); assertTrue(next.awaitClosed(3.seconds)) }
                    assertSame(predecessor, Thread.getDefaultUncaughtExceptionHandler())
                } finally { first.close(); closing.get(3, TimeUnit.SECONDS) }
            }
        } finally {
            executor.shutdownNow()
            Thread.setDefaultUncaughtExceptionHandler(prior)
        }
    }

    @Test fun `automatic fatal and termination errors preserve predecessor without reporting`() {
        Receiver().use { receiver ->
            val prior = Thread.getDefaultUncaughtExceptionHandler()
            val delegated = AtomicInteger()
            Thread.setDefaultUncaughtExceptionHandler { _, _ -> delegated.incrementAndGet() }
            try {
                RaygunClient("dummy") { endpoint = receiver.endpoint; captureUnhandledExceptions = true }.use {
                    val handler = Thread.getDefaultUncaughtExceptionHandler()
                    handler.uncaughtException(Thread.currentThread(), ThreadDeath())
                    handler.uncaughtException(Thread.currentThread(), object : VirtualMachineError("synthetic") {})
                    assertEquals(2, delegated.get())
                    assertTrue(receiver.bodies.isEmpty())
                }
            } finally { Thread.setDefaultUncaughtExceptionHandler(prior) }
        }
    }

    @Test fun `replays sanitized exact bytes after restart and removes accepted files`() {
        val status = AtomicInteger(503)
        Receiver { exchange, _ -> exchange.sendResponseHeaders(status.get(), -1) }.use { receiver ->
            var stored: ByteArray
            val first = RaygunClient("dummy-key") { endpoint = receiver.endpoint; persistenceDirectory = directory }
            first.capture(IllegalStateException("offline")) { occurredOn = Instant.parse("2026-11-25T00:00:00Z") }
            assertFalse(first.flushBlocking(5.seconds))
            stored = receiver.bodies[0]
            first.close()
            status.set(202)
            openAfterClose(receiver.endpoint).use { next ->
                assertTrue(next.flushBlocking(5.seconds))
                assertEquals(4, receiver.bodies.size)
                assertContentEquals(stored, receiver.bodies.last())
                assertEquals(0, Files.list(directory).use { it.filter { p -> p.toString().endsWith(".json") }.count() })
            }
        }
    }

    private fun openAfterClose(endpoint: URI, apiKey: String = "dummy-key", configure: ClientBuilder.() -> Unit = {}): RaygunClient {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (true) {
            try { return RaygunClient(apiKey) { this.endpoint = endpoint; persistenceDirectory = directory; configure() } }
            catch (e: java.nio.channels.OverlappingFileLockException) {
                if (System.nanoTime() > deadline) throw e
                Thread.yield()
            }
        }
    }

    @Test fun `structured user clearing and mixed identity assignments use the final assignment`() {
        Receiver().use { receiver ->
            RaygunClient("dummy") {
                endpoint = receiver.endpoint
                defaultContext { user = RaygunUser("default", email = "old@example.invalid") }
            }.use { client ->
                client.capture(Exception()) { user = null }
                client.capture(Exception()) { user = RaygunUser("first", email = "first@example.invalid"); userId = "last" }
                client.capture(Exception()) { userId = "first"; user = null }
                assertTrue(client.flushBlocking(3.seconds))
                assertFalse(receiver.body(0).getAsJsonObject("details").has("user"))
                val user = receiver.body(1).getAsJsonObject("details").getAsJsonObject("user")
                assertEquals(setOf("identifier"), user.keySet())
                assertEquals("last", user["identifier"].asString)
                assertFalse(receiver.body(2).getAsJsonObject("details").has("user"))
            }
        }
    }

    @Test fun `missing ownership metadata never adopts existing reports`() {
        Files.writeString(directory.resolve("orphan.json"), """{"occurredOn":"2026-11-25T00:00:00Z","details":{"error":{"className":"orphan"}}}""")
        Receiver().use { receiver ->
            assertFailsWith<IllegalArgumentException> {
                RaygunClient("new-key") { endpoint = receiver.endpoint; persistenceDirectory = directory }
            }
            assertFalse(Files.exists(directory.resolve(".owner")))
            assertTrue(receiver.bodies.isEmpty())
        }
    }

    @Test fun `credential endpoint and privacy changes cannot replay a different owner's reports`() {
        Receiver { exchange, _ -> exchange.sendResponseHeaders(503, -1) }.use { receiver ->
            val first = RaygunClient("dummy-key") { endpoint = receiver.endpoint; persistenceDirectory = directory }
            first.capture(Exception("retained-secret"))
            first.flushBlocking(4.seconds)
            first.close()
            val before = receiver.bodies.size
            for (change in listOf<ClientBuilder.() -> Unit>(
                { includeExceptionMessages = false }, { includeSourceFileNames = false },
                { endpoint = URI("http://127.0.0.1:1/entries") }
            )) {
                assertFailsWith<IllegalArgumentException> { openAfterClose(receiver.endpoint, configure = change) }
            }
            assertFailsWith<IllegalArgumentException> { RaygunClient("new-key") { endpoint = receiver.endpoint; persistenceDirectory = directory } }
            assertEquals(before, receiver.bodies.size)
        }
    }

    @Test fun `corrupt stale and orphan temporary reports are removed before startup replay`() {
        Receiver().use { receiver ->
            val empty = RaygunClient("dummy-key") { endpoint = receiver.endpoint; persistenceDirectory = directory }
            empty.close()
            Files.writeString(directory.resolve("broken.json"), "not JSON")
            Files.writeString(directory.resolve("old.json"), """{"occurredOn":"2020-01-01T00:00:00Z","details":{"error":{"className":"Stale","stackTrace":[]}}}""")
            Files.setLastModifiedTime(directory.resolve("old.json"), java.nio.file.attribute.FileTime.from(Instant.now().minusSeconds(8 * 86400)))
            Files.writeString(directory.resolve(".report-unfinished.tmp"), "unfinished")
            val valid = """{"occurredOn":"2026-11-26T00:00:00Z","details":{"error":{"className":"Fixture","stackTrace":[]},"userCustomData":{"literal":"雪😀","escaped":"\uD83D\uDE00","literal😀":"key","escaped\uD83D\uDE00":"other"}}}"""
            Files.writeString(directory.resolve("recent.json"), valid)
            Files.writeString(directory.resolve("comment.json"), "/* not SDK JSON */$valid")
            Files.writeString(directory.resolve("duplicate.json"), valid.replace("\"className\":\"Fixture\"", "\"className\":\"First\",\"className\":\"Second\""))
            Files.writeString(directory.resolve("deep.json"), valid.replace("\"stackTrace\":[]", "\"stackTrace\":[],\"data\":{\"deep\":" + "[".repeat(100) + "0" + "]".repeat(100) + "}"))
            Files.write(directory.resolve("utf8.json"), valid.substringBefore("Fixture").toByteArray() +
                byteArrayOf(0xc3.toByte(), 0x28) + valid.substringAfter("Fixture").toByteArray())
            for ((name, escape) in listOf("high" to "\\uD800", "low" to "\\uDC00")) {
                Files.writeString(directory.resolve("$name-value.json"), valid.replace("Fixture", escape))
                Files.writeString(directory.resolve("$name-key.json"), valid.replace("\"literal\":", "\"bad$escape\":"))
            }
            openAfterClose(receiver.endpoint).use { next -> assertTrue(next.flushBlocking(1.seconds)) }
            assertEquals(1, receiver.bodies.size)
            assertEquals("Fixture", receiver.body().getAsJsonObject("details").getAsJsonObject("error")["className"].asString)
            assertContentEquals(valid.toByteArray(), receiver.bodies.single(), "Valid literal and escaped Unicode must replay unchanged")
            assertFalse(Files.exists(directory.resolve("broken.json")))
            assertFalse(Files.exists(directory.resolve("old.json")))
            assertFalse(Files.exists(directory.resolve(".report-unfinished.tmp")))
            for (name in listOf("comment", "duplicate", "deep", "utf8", "high-value", "low-value", "high-key", "low-key"))
                assertFalse(Files.exists(directory.resolve("$name.json")))
        }
    }

    @Test fun `startup overflow stays bounded and a full retained spool rejects until deliberately purged`() {
        val status = AtomicInteger(503)
        Receiver { exchange, _ -> exchange.sendResponseHeaders(status.get(), -1) }.use { receiver ->
            val seed = RaygunClient("dummy-key") { endpoint = receiver.endpoint; persistenceDirectory = directory }
            seed.close()
            assertTrue(seed.awaitClosed(3.seconds))
            repeat(65) { n ->
                Files.writeString(directory.resolve("retained-$n.json"),
                    """{"occurredOn":"2026-11-26T00:00:00Z","details":{"error":{"className":"Retained$n","stackTrace":[]}}}""")
            }
            val client = RaygunClient("dummy-key") { endpoint = receiver.endpoint; persistenceDirectory = directory }
            try {
                client.flushBlocking(10.seconds)
                assertEquals(64, receiver.bodies.size)
                val observed = receiver.bodies.indices.map {
                    receiver.body(it).getAsJsonObject("details").getAsJsonObject("error")["className"].asString
                }.toSet()
                assertEquals(64, observed.size)
                assertTrue((0..64).map { "Retained$it" }.containsAll(observed))
                assertEquals(64, Files.list(directory).use { it.filter { p -> p.toString().endsWith(".json") }.count() })
                assertEquals(CaptureResult.REJECTED, client.capture(ErrorInfo("StorageOverflow")))
                assertTrue(client.flushBlocking(0.seconds))
                assertEquals(64, receiver.bodies.size)
            } finally { client.close(); assertTrue(client.awaitClosed(3.seconds)) }
            purgeStoredReports(directory)
            status.set(202)
            RaygunClient("new-key") { endpoint = receiver.endpoint; persistenceDirectory = directory }.use { next ->
                assertEquals(CaptureResult.ACCEPTED, next.capture(ErrorInfo("AfterPurge")))
                assertTrue(next.flushBlocking(3.seconds))
                assertEquals(65, receiver.bodies.size)
                assertEquals("new-key", receiver.keys.last())
            }
        }
    }

    @Test fun `failed persistence write rejects without transmission and capture recovers after repair`() {
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.getFileStore(directory).supportsFileAttributeView("posix"))
        org.junit.jupiter.api.Assumptions.assumeFalse(System.getProperty("user.name") == "root")
        val permissions = Files.getPosixFilePermissions(directory)
        Receiver().use { receiver ->
            val client = RaygunClient("dummy") { endpoint = receiver.endpoint; persistenceDirectory = directory }
            try {
                Files.setPosixFilePermissions(directory, java.nio.file.attribute.PosixFilePermissions.fromString("r-x------"))
                try {
                    assertEquals(CaptureResult.REJECTED, client.capture(ErrorInfo("CannotPersist")))
                    assertTrue(client.flushBlocking(0.seconds))
                    assertTrue(receiver.bodies.isEmpty())
                } finally { Files.setPosixFilePermissions(directory, permissions) }
                assertEquals(CaptureResult.ACCEPTED, client.capture(ErrorInfo("AfterRepair")))
                assertTrue(client.flushBlocking(3.seconds))
                assertEquals(1, receiver.bodies.size)
                assertEquals("AfterRepair", receiver.body().getAsJsonObject("details").getAsJsonObject("error")["className"].asString)
            } finally {
                Files.setPosixFilePermissions(directory, permissions)
                client.close()
                assertTrue(client.awaitClosed(3.seconds))
            }
        }
    }

    @Test fun `accepted report with failed deletion retains bytes and may replay after restart`() {
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.getFileStore(directory).supportsFileAttributeView("posix"))
        org.junit.jupiter.api.Assumptions.assumeFalse(System.getProperty("user.name") == "root")
        val permissions = Files.getPosixFilePermissions(directory)
        val diagnostics = CopyOnWriteArrayList<String>()
        Receiver { exchange, attempt ->
            if (attempt == 1) Files.setPosixFilePermissions(directory, java.nio.file.attribute.PosixFilePermissions.fromString("r-x------"))
            exchange.sendResponseHeaders(202, -1)
        }.use { receiver ->
            val first = RaygunClient("dummy-key") {
                endpoint = receiver.endpoint; persistenceDirectory = directory
                onDiagnostic = { diagnostics.add(it) }
            }
            try {
                assertEquals(CaptureResult.ACCEPTED, first.capture(ErrorInfo("AcceptedButRetained")))
                assertTrue(first.flushBlocking(3.seconds))
                assertTrue(diagnostics.any { it.contains("replay may duplicate") })
                assertEquals(1, Files.list(directory).use { it.filter { p -> p.toString().endsWith(".json") }.count() })
            } finally {
                Files.setPosixFilePermissions(directory, permissions)
                first.close()
                assertTrue(first.awaitClosed(3.seconds))
            }
            openAfterClose(receiver.endpoint).use { next -> assertTrue(next.flushBlocking(3.seconds)) }
            assertEquals(2, receiver.bodies.size)
            assertContentEquals(receiver.bodies[0], receiver.bodies[1])
            assertEquals(0, Files.list(directory).use { it.filter { p -> p.toString().endsWith(".json") }.count() })
        }
    }

    @Test fun `delayed retry does not block a newly admitted ready report`() {
        val first = CountDownLatch(1)
        Receiver { exchange, attempt ->
            if (attempt == 1) { first.countDown(); exchange.sendResponseHeaders(503, -1) }
            else exchange.sendResponseHeaders(202, -1)
        }.use { receiver ->
            RaygunClient("dummy") { endpoint = receiver.endpoint }.use { client ->
                client.capture(IllegalStateException("first"))
                assertTrue(first.await(2, TimeUnit.SECONDS))
                client.capture(IllegalStateException("second"))
                assertTrue(client.flushBlocking(4.seconds))
                assertEquals(listOf("first", "second", "first"), receiver.bodies.indices.map {
                    receiver.body(it).getAsJsonObject("details").getAsJsonObject("error")["message"].asString
                })
            }
        }
    }

    @Test fun `cyclic throwable causes stop by identity without reversing frames`() {
        Receiver().use { receiver ->
            RaygunClient("dummy") { endpoint = receiver.endpoint }.use { client ->
                val outer = IllegalStateException("outer")
                val inner = IllegalArgumentException("inner")
                outer.initCause(inner); inner.initCause(outer)
                outer.stackTrace = arrayOf(StackTraceElement("Top", "first", "Top.kt", 17), StackTraceElement("Bottom", "second", null, -1))
                client.capture(outer)
                assertTrue(client.flushBlocking(3.seconds))
                val error = receiver.body().getAsJsonObject("details").getAsJsonObject("error")
                assertEquals("outer", error["message"].asString)
                assertEquals("inner", error.getAsJsonObject("innerError")["message"].asString)
                assertFalse(error.getAsJsonObject("innerError").has("innerError"))
                val frames = error.getAsJsonArray("stackTrace")
                assertEquals("Top", frames[0].asJsonObject["className"].asString)
                assertEquals(17, frames[0].asJsonObject["lineNumber"].asInt)
                assertEquals("Bottom", frames[1].asJsonObject["className"].asString)
                assertFalse(frames[1].asJsonObject.has("lineNumber"))
                val details = receiver.body().getAsJsonObject("details")
                for (field in listOf("request", "response", "environment", "user", "machineName", "breadcrumbs", "groupingKey")) assertFalse(details.has(field))
            }
        }
    }

    @Test fun `form and raw body respect distinct character and UTF8 byte limits`() {
        Receiver().use { receiver ->
            RaygunClient("dummy") { endpoint = receiver.endpoint }.use { client ->
                val prefix = "p".repeat(255)
                client.capture(Exception("x".repeat(4095) + "😀")) {
                    customData = mapOf(prefix + "a" to "left", prefix + "b" to "right")
                    request = RequestData(httpMethod = "POST", headers = mapOf("Content-Type" to "application/x-www-form-urlencoded; charset=UTF-8"),
                        form = mapOf("k".repeat(257) to "z".repeat(257), "flag" to true,
                            "nested" to mapOf("retained" to "n".repeat(300))))
                }
                client.capture(Exception()) {
                    request = RequestData(httpMethod = "POST", headers = mapOf("Content-Type" to "application/json"), rawData = "😀".repeat(1025))
                }
                val colliding = mapOf(prefix + "xa" to "left", prefix + "xb" to "right")
                assertEquals(CaptureResult.REJECTED, client.capture(ErrorInfo("AmbiguousCustomData")) { customData = colliding })
                assertEquals(CaptureResult.REJECTED, client.capture(ErrorInfo("AmbiguousForm")) {
                    request = RequestData(httpMethod = "POST", headers = mapOf("Content-Type" to "application/x-www-form-urlencoded"), form = colliding)
                })
                assertTrue(client.flushBlocking(3.seconds))
                assertEquals(2, receiver.bodies.size)
                val details = receiver.body().getAsJsonObject("details")
                assertEquals("left", details.getAsJsonObject("userCustomData")[prefix + "a"].asString)
                assertEquals("right", details.getAsJsonObject("userCustomData")[prefix + "b"].asString)
                assertEquals("x".repeat(4095), details.getAsJsonObject("error")["message"].asString)
                val request = details.getAsJsonObject("request")
                assertEquals("z".repeat(256), request.getAsJsonObject("form")["k".repeat(256)].asString)
                assertTrue(request.getAsJsonObject("form")["flag"].asBoolean)
                assertEquals("n".repeat(300), request.getAsJsonObject("form").getAsJsonObject("nested")["retained"].asString)
                val raw = receiver.body(1).getAsJsonObject("details").getAsJsonObject("request")["rawData"].asString
                assertEquals(4096, raw.toByteArray().size)
                assertEquals("😀".repeat(1024), raw)
            }
        }
    }

    @Test fun `malformed Unicode rejects capture instead of changing object keys or values`() {
        Receiver().use { receiver ->
            RaygunClient("dummy") { endpoint = receiver.endpoint; persistenceDirectory = directory }.use { client ->
                for (malformed in listOf("\uD800", "\uDC00")) {
                    assertEquals(CaptureResult.REJECTED, client.capture(ErrorInfo("InvalidKey")) {
                        customData = mapOf(malformed to "must-not-overwrite", "?" to "ordinary-question-mark")
                    })
                    assertEquals(CaptureResult.REJECTED, client.capture(ErrorInfo("InvalidValue", message = "before${malformed}after")))
                    assertEquals(CaptureResult.REJECTED, client.capture(ErrorInfo("InvalidBody")) {
                        request = RequestData(httpMethod = "POST", rawData = "before${malformed}after")
                    })
                }
                assertTrue(client.flushBlocking(3.seconds))
                assertTrue(receiver.bodies.isEmpty())
                Files.list(directory).use { paths -> assertFalse(paths.anyMatch { it.fileName.toString().endsWith(".json") }) }
                assertEquals(CaptureResult.ACCEPTED, client.capture(ErrorInfo("ValidUnicode", message = "雪😀?")) {
                    customData = mapOf("😀" to "supplementary", "?" to "literal")
                })
                assertTrue(client.flushBlocking(3.seconds))
                assertEquals(1, receiver.bodies.size)
                val details = receiver.body().getAsJsonObject("details")
                assertEquals("雪😀?", details.getAsJsonObject("error")["message"].asString)
                val data = details.getAsJsonObject("userCustomData")
                assertEquals("supplementary", data["😀"].asString)
                assertEquals("literal", data["?"].asString)
            }
        }
    }

    @Test fun `final UTF8 body budget accepts exactly 120000 and rejects the next byte`() {
        Receiver().use { receiver ->
            RaygunClient("dummy") { endpoint = receiver.endpoint }.use { client ->
                val at = Instant.parse("2026-11-25T00:00:00Z")
                val values = (0..28).associate { "k$it" to "x".repeat(4096) }.toMutableMap()
                values["k1"] = "😀".repeat(1024)
                values["k2"] = "\u0000".repeat(600)
                values["padding"] = ""
                // Only NUL needs escaping in these independently assembled fixture values.
                val independentJson = """{"occurredOn":"$at","details":{"userCustomData":{${values.entries.joinToString(",") { "\"${it.key}\":\"${it.value.replace("\u0000", "\\u0000")}\"" }}},"error":{"className":"E","stackTrace":[]},"client":{"name":"raygun4Kotlin","version":"0.1.0-prototype","clientUrl":"https://github.com/MindscapeHQ/raygun4Kotlin"}}}"""
                val padding = 120000 - independentJson.toByteArray().size
                assertTrue(padding in 1..4095)
                for (size in listOf(119999, 120000, 120001)) {
                    values["padding"] = "y".repeat(padding + size - 120000)
                    val result = client.capture(ErrorInfo("E")) { occurredOn = at; customData = values }
                    assertEquals(if (size <= 120000) CaptureResult.ACCEPTED else CaptureResult.REJECTED, result)
                }
                assertTrue(client.flushBlocking(4.seconds))
                assertEquals(listOf(119999, 120000), receiver.bodies.map { it.size })
                for (index in receiver.bodies.indices) {
                    val data = receiver.body(index).getAsJsonObject("details").getAsJsonObject("userCustomData")
                    assertEquals("😀".repeat(1024), data["k1"].asString)
                    assertEquals("\u0000".repeat(600), data["k2"].asString)
                }
            }
        }
    }

    @Test fun `grouping bounds and optional metadata are validated before admission`() {
        Receiver().use { receiver ->
            RaygunClient("dummy") { endpoint = receiver.endpoint }.use { client ->
                for (length in listOf(0, 1, 100, 101)) {
                    assertEquals(if (length in 1..100) CaptureResult.ACCEPTED else CaptureResult.REJECTED,
                        client.capture(ErrorInfo("E")) { groupingKey = "x".repeat(length) })
                }
                assertEquals(CaptureResult.REJECTED, client.capture(Exception()) { userId = " " })
                assertTrue(client.flushBlocking(3.seconds))
                assertEquals(listOf(1, 100), receiver.bodies.indices.map { receiver.body(it).getAsJsonObject("details")["groupingKey"].asString.length })
            }
        }
    }

    @Test fun `purge requires exclusive ownership and permits deliberate credential change`() {
        Receiver().use { receiver ->
            val client = RaygunClient("dummy-key") { endpoint = receiver.endpoint; persistenceDirectory = directory }
            assertFalse(client.awaitClosed(0.seconds))
            assertFailsWith<java.nio.channels.OverlappingFileLockException> { purgeStoredReports(directory) }
            client.close()
            assertTrue(client.awaitClosed(3.seconds))
            Files.writeString(directory.resolve("retained.json"), "synthetic")
            Files.writeString(directory.resolve(".report-partial.tmp"), "synthetic")
            Files.writeString(directory.resolve("unrelated.txt"), "preserve")
            purgeStoredReports(directory)
            assertFalse(Files.exists(directory.resolve("retained.json")))
            assertFalse(Files.exists(directory.resolve(".report-partial.tmp")))
            assertFalse(Files.exists(directory.resolve(".owner")))
            assertEquals("preserve", Files.readString(directory.resolve("unrelated.txt")))
            RaygunClient("different-key") { endpoint = receiver.endpoint; persistenceDirectory = directory }.use {
                assertTrue(it.flushBlocking(0.seconds))
            }
            assertTrue(receiver.bodies.isEmpty())
        }
    }

    @Test fun `concurrent capture keeps exactly the admitted reports without identity bleed`() {
        Receiver().use { receiver ->
            RaygunClient("dummy") { endpoint = receiver.endpoint }.use { client ->
                val pool = Executors.newFixedThreadPool(8)
                try {
                    val results = pool.invokeAll((0 until 240).map { n -> java.util.concurrent.Callable {
                        n to client.capture(ErrorInfo("Concurrent")) { userId = "account-$n"; customData = mapOf("n" to n) }
                    } }).map { it.get() }
                    val accepted = results.filter { it.second == CaptureResult.ACCEPTED }.map { it.first }.toSet()
                    assertTrue(accepted.isNotEmpty())
                    assertTrue(client.flushBlocking(10.seconds))
                    assertEquals(accepted.size, receiver.bodies.size)
                    val observed = receiver.bodies.indices.map { index ->
                        val details = receiver.body(index).getAsJsonObject("details")
                        val n = details.getAsJsonObject("userCustomData")["n"].asInt
                        assertEquals("account-$n", details.getAsJsonObject("user")["identifier"].asString)
                        n
                    }
                    assertEquals(accepted, observed.toSet())
                } finally { pool.shutdownNow() }
            }
        }
    }

    @Test fun `queue rejects capacity overflow without waiting for network and close revokes admission`() {
        val release = CountDownLatch(1)
        Receiver { exchange, _ -> release.await(4, TimeUnit.SECONDS); exchange.sendResponseHeaders(202, -1) }.use { receiver ->
            val client = RaygunClient("dummy") { endpoint = receiver.endpoint }
            try {
                repeat(64) { assertEquals(CaptureResult.ACCEPTED, client.capture(ErrorInfo("Queued"))) }
                assertEquals(CaptureResult.REJECTED, client.capture(ErrorInfo("Overflow")))
                assertFalse(client.flushBlocking(0.seconds))
                client.close()
                assertEquals(CaptureResult.REJECTED, client.capture(ErrorInfo("Closed")))
            } finally { client.close(); release.countDown() }
        }
    }

    @Test fun `redirects never forward the key to another endpoint`() {
        Receiver().use { destination ->
            Receiver { exchange, _ ->
                exchange.responseHeaders.add("Location", destination.endpoint.toString())
                exchange.sendResponseHeaders(307, -1)
            }.use { origin ->
                RaygunClient("dummy-secret") { endpoint = origin.endpoint }.use { client ->
                    client.capture(ErrorInfo("Redirect"))
                    client.flushBlocking(3.seconds)
                    assertEquals(1, origin.bodies.size)
                    assertTrue(destination.bodies.isEmpty())
                    assertTrue(destination.keys.isEmpty())
                }
            }
        }
    }

    @Test fun `status-only outcomes do not wait for fixed or chunked response completion`() {
        for (status in listOf(202, 403, 503)) for (length in listOf(10_000L, 0L)) {
            val scenario = "status=$status, length=$length"
            val release = CountDownLatch(1)
            val diagnostics = CopyOnWriteArrayList<String>()
            val storage = directory.resolve("$status-$length")
            Receiver { exchange, _ ->
                exchange.sendResponseHeaders(status, length)
                exchange.responseBody.write(byteArrayOf(1))
                exchange.responseBody.flush()
                release.await(10, TimeUnit.SECONDS)
            }.use { receiver ->
                val client = RaygunClient("dummy") {
                    endpoint = receiver.endpoint; persistenceDirectory = storage
                    onDiagnostic = { diagnostics.add(it) }
                }
                try {
                    assertEquals(CaptureResult.ACCEPTED, client.capture(ErrorInfo("NoBodyRead")), scenario)
                    val confirmed = client.flushBlocking(2.seconds)
                    if (status == 202) assertTrue(confirmed, scenario)
                    assertEquals(1L, release.count, "Body must remain incomplete: $scenario")
                    val attempts = if (status == 503) 3 else 1
                    assertEquals(attempts, receiver.bodies.size, scenario)
                    assertEquals(when (status) {
                        202 -> emptyList()
                        403 -> listOf("Delivery not confirmed: HTTP 403 (terminal)")
                        else -> List(3) { "Delivery not confirmed: HTTP 503 (retryable)" }
                    }, diagnostics, scenario)
                    val retained = Files.list(storage).use { paths -> paths.filter { it.toString().endsWith(".json") }.count() }
                    assertEquals(if (status == 503) 1L else 0L, retained, scenario)
                    receiver.bodies.forEach { assertContentEquals(receiver.bodies.first(), it, scenario) }
                } finally {
                    try {
                        client.close()
                        assertTrue(client.awaitClosed(3.seconds), scenario)
                    } finally { release.countDown() }
                }
            }
        }
    }

    @Test fun `invalid defaults or header credentials fail before storage or handler publication`() {
        val prior = Thread.getDefaultUncaughtExceptionHandler()
        assertFailsWith<IllegalArgumentException> {
            RaygunClient("unused-dummy") {
                captureUnhandledExceptions = true
                persistenceDirectory = directory
                defaultContext { customData = (1..40).associate { "field-$it" to "x".repeat(4096) } }
            }.use { }
        }
        assertSame(prior, Thread.getDefaultUncaughtExceptionHandler())
        assertTrue(Files.list(directory).use { it.findAny().isEmpty })
        for (invalid in listOf("credential-sentinel\u0000", "credential-sentinel\u007f", "credential-sentinel\r\n")) {
            val failure = assertFailsWith<IllegalArgumentException> {
                val client = RaygunClient(invalid) {
                    captureUnhandledExceptions = true
                    persistenceDirectory = directory
                }
                client.close()
                assertTrue(client.awaitClosed(3.seconds))
            }
            assertFalse(failure.message.orEmpty().contains("credential-sentinel"))
            assertSame(prior, Thread.getDefaultUncaughtExceptionHandler())
            assertTrue(Files.list(directory).use { it.findAny().isEmpty })
        }
    }

    @Test fun `rejects unsafe endpoint invalid JSON values oversized data and closed admission`() {
        assertFailsWith<IllegalArgumentException> { RaygunClient("dummy") { endpoint = URI("http://example.invalid/entries") } }
        Receiver().use { receiver ->
            val client = RaygunClient("dummy") { endpoint = receiver.endpoint }
            assertEquals(CaptureResult.REJECTED, client.capture(Exception()) { customData = mapOf("nan" to Double.NaN) })
            assertEquals(CaptureResult.REJECTED, client.capture(Exception()) { customData = mapOf("object" to Any()) })
            assertEquals(CaptureResult.REJECTED, client.capture(Exception()) { request = RequestData(httpMethod = "GET", rawData = "private") })
            assertEquals(CaptureResult.REJECTED, client.capture(Exception()) { request = RequestData(httpMethod = "POST", rawData = "private", headers = mapOf("content-type" to "TEXT/HTML")) })
            val cyclic = mutableListOf<Any?>(); cyclic.add(cyclic)
            assertEquals(CaptureResult.REJECTED, client.capture(Exception()) { customData = mapOf("cycle" to cyclic) })
            assertEquals(CaptureResult.REJECTED, client.capture(Exception()) { customData = (1..40).associate { "$it" to "x".repeat(4096) } })
            client.close(); client.close()
            assertEquals(CaptureResult.REJECTED, client.capture(Exception()))
            assertTrue(receiver.bodies.isEmpty())
        }
    }
}

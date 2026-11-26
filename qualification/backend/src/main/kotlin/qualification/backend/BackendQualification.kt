package qualification.backend

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.raygun.kotlin.*
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds

private const val DUMMY = "backend-qualification-dummy-not-a-real-key"
private const val MESSAGE = "Synthetic input \"demo\" café / 東京 / 😀\nC:\\fixtures"
private val TIME = Instant.parse("2026-11-25T01:02:03Z")
private val json = ObjectMapper()

private data class Fixture(
    val id: String,
    val site: Int = 12,
    val differentType: Boolean = false,
    val cause: Boolean = false,
    val privacy: Boolean = false,
    val noFrames: Boolean = false,
    val unknownLine: Boolean = false,
    val context: Boolean = false,
    val fullContext: Boolean = false,
    val group: String? = null,
    val hook: Boolean = false,
)

private fun error(f: Fixture): Throwable {
    val cause = if (f.cause) java.io.IOException("Synthetic inner").apply {
        stackTrace = arrayOf(
            StackTraceElement("example.DocumentReader", "readDocument", "DocumentReader.kt", 41),
            StackTraceElement("example.ImportKt", "importDocument", "Import.kt", 24),
        )
    } else null
    return (if (f.differentType) IllegalStateException(MESSAGE, cause)
        else IllegalArgumentException(MESSAGE, cause)).apply {
        stackTrace = if (f.noFrames) emptyArray() else arrayOf(
            StackTraceElement("example.ImportKt", "parseInput", "Import.kt", if (f.unknownLine) -1 else f.site),
        )
    }
}

private fun JsonNode.expect(path: String, value: Any?) {
    check(at(path) == json.valueToTree<JsonNode>(value)) { "Wire expectation failed at $path" }
}
private fun JsonNode.absent(path: String) {
    check(at(path).isMissingNode) { "Expected omission at $path" }
}

private fun verify(root: JsonNode, f: Fixture, before: Instant, after: Instant) {
    check(root.fieldNames().asSequence().toSet() == setOf("occurredOn", "details"))
    val instant = Instant.parse(root.at("/occurredOn").asText())
    check(root.at("/occurredOn").asText().endsWith("Z"))
    if (f.hook) check(instant >= before && instant <= after) else check(instant == TIME)
    root.expect("/details/client", mapOf(
        "name" to "raygun4Kotlin", "version" to "0.1.0-prototype",
        "clientUrl" to "https://github.com/MindscapeHQ/raygun4Kotlin",
    ))
    root.expect("/details/version", "backend-qualification-synthetic")
    if (f.fullContext) {
        // Literal expected wire values, independently parsed by Jackson. No SDK mapping helpers.
        check(root == json.readTree("""{
            "occurredOn":"2026-11-25T01:02:03Z",
            "details":{
                "client":{"name":"raygun4Kotlin","version":"0.1.0-prototype",
                    "clientUrl":"https://github.com/MindscapeHQ/raygun4Kotlin"},
                "version":"backend-qualification-synthetic","machineName":"synthetic-machine",
                "tags":["qualification","safe-context"],
                "userCustomData":{"operation":"import","attempt":1,
                    "label":"Synthetic input \"demo\" café / 東京 / 😀\nC:\\fixtures"},
                "error":{"className":"example.ExplicitFailure","message":"Synthetic explicit",
                    "data":{"outer":true,"synthetic":true},
                    "stackTrace":[{"className":"example.ImportKt","methodName":"parseInput",
                        "fileName":"Import.kt","lineNumber":12,"columnNumber":7}],
                    "innerError":{"className":"example.ExplicitCause","message":"Synthetic cause",
                        "data":{"inner":23},"stackTrace":[{"className":"example.DocumentReader",
                            "methodName":"readDocument","fileName":"DocumentReader.kt","lineNumber":41,"columnNumber":3}]}},
                "request":{"hostName":"example.invalid","url":"/synthetic-import","httpMethod":"POST",
                    "iPAddress":"192.0.2.42","queryString":{"page":"3"},"form":{"accepted":true,"name":"synthetic"},
                    "headers":{"Content-Type":"application/x-www-form-urlencoded"}},
                "response":{"statusCode":422,"statusDescription":"Unprocessable Content"},
                "user":{"identifier":"synthetic-user-42","isAnonymous":false,"email":"synthetic@example.invalid",
                    "fullName":"Synthetic User","firstName":"Synthetic","uuid":"synthetic-device"},
                "breadcrumbs":[{"timeStamp":${TIME.toEpochMilli()},"level":"Info","type":"manual",
                    "category":"qualification","message":"synthetic-start","className":"ImportView",
                    "methodName":"start","lineNumber":19,"customData":{"step":2}}],
                "environment":{"processorCount":2,"osVersion":"synthetic-os","windowBoundsWidth":800,
                    "windowBoundsHeight":600,"browser-Width":640,"browser-Height":480,"screen-Width":1920,
                    "screen-Height":1080,"resolutionScale":1.5,"color-Depth":24,"currentOrientation":"landscape",
                    "cpu":"synthetic-cpu","packageVersion":"7","architecture":"synthetic-arch",
                    "deviceManufacturer":"synthetic-manufacturer","model":"synthetic-model",
                    "totalPhysicalMemory":8192.0,"availablePhysicalMemory":4096.0,
                    "totalVirtualMemory":16384.0,"availableVirtualMemory":9000.0,"diskSpaceFree":[123.5,9.0],
                    "deviceName":"synthetic-device","locale":"en-NZ","utcOffset":-3.5,
                    "browser":"synthetic-browser","browserName":"synthetic-name",
                    "browser-Version":"synthetic full user agent","platform":"synthetic-platform"}
            }
        }""")) { "Complete explicit-payload wire contract failed" }
        return
    }
    val outer = "/details/error"
    root.expect("$outer/className", if (f.differentType) "java.lang.IllegalStateException" else "java.lang.IllegalArgumentException")
    if (f.privacy) root.absent("$outer/message") else root.expect("$outer/message", MESSAGE)
    val frames = root.at("$outer/stackTrace")
    check(frames.isArray && frames.size() == if (f.noFrames) 0 else 1)
    if (!f.noFrames) {
        root.expect("$outer/stackTrace/0/className", "example.ImportKt")
        root.expect("$outer/stackTrace/0/methodName", "parseInput")
        if (f.privacy) root.absent("$outer/stackTrace/0/fileName")
        else root.expect("$outer/stackTrace/0/fileName", "Import.kt")
        if (f.unknownLine) root.absent("$outer/stackTrace/0/lineNumber")
        else root.expect("$outer/stackTrace/0/lineNumber", f.site)
        root.absent("$outer/stackTrace/0/columnNumber")
    }
    if (f.cause) {
        val inner = "$outer/innerError"
        root.expect("$inner/className", "java.io.IOException")
        root.expect("$inner/stackTrace/0/className", "example.DocumentReader")
        root.expect("$inner/stackTrace/0/methodName", "readDocument")
        root.expect("$inner/stackTrace/0/lineNumber", 41)
        root.expect("$inner/stackTrace/1/className", "example.ImportKt")
        root.expect("$inner/stackTrace/1/methodName", "importDocument")
        root.expect("$inner/stackTrace/1/lineNumber", 24)
        check(root.at("$inner/stackTrace").size() == 2)
        if (f.privacy) {
            root.absent("$inner/message")
            root.absent("$inner/stackTrace/0/fileName")
            root.absent("$inner/stackTrace/1/fileName")
        } else {
            root.expect("$inner/message", "Synthetic inner")
            root.expect("$inner/stackTrace/0/fileName", "DocumentReader.kt")
            root.expect("$inner/stackTrace/1/fileName", "Import.kt")
        }
        root.absent("$inner/innerError")
    } else root.absent("$outer/innerError")
    if (f.group == null) root.absent("/details/groupingKey") else root.expect("/details/groupingKey", f.group)
    for (field in listOf("handled", "unhandled", "isUnhandled", "processFatal", "userId")) root.absent("/details/$field")
    if (f.context) {
        root.expect("/details/tags", listOf("qualification", "safe-context"))
        root.expect("/details/user", mapOf("identifier" to "synthetic-user-42", "isAnonymous" to false))
        root.expect("/details/userCustomData", mapOf("operation" to "import", "attempt" to 1, "label" to MESSAGE))
        root.expect("/details/error/data", mapOf("synthetic" to true))
        root.expect("/details/machineName", "synthetic-machine")
        root.expect("/details/request/httpMethod", "POST")
        root.expect("/details/request/url", "/synthetic-import")
        root.expect("/details/request/rawData", "synthetic-body")
        root.expect("/details/request/headers", mapOf("Content-Type" to "text/plain"))
        root.expect("/details/response/statusCode", 422)
        root.expect("/details/environment", mapOf("processorCount" to 2, "browser-Width" to 640, "utcOffset" to -3.5))
        root.expect("/details/breadcrumbs/0/timeStamp", TIME.toEpochMilli())
        root.expect("/details/breadcrumbs/0/message", "synthetic-start")
    } else {
        root.expect("/details/userCustomData", emptyMap<String, Any?>())
        for (field in listOf("tags", "user", "machineName", "request", "response", "environment", "breadcrumbs"))
            root.absent("/details/$field")
    }
}

private data class Observation(val bytes: ByteArray, val validTransport: Boolean)

fun main(args: Array<String>) {
    require(args.all { it == "--include-default-handler" } && args.distinct().size == args.size) {
        "Only --include-default-handler is supported. No live mode or endpoint override exists."
    }
    val sdkOrigin = RaygunClient::class.java.protectionDomain.codeSource.location.toString()
    println("Consumer runtime: ${Runtime.version()}; SDK origin: $sdkOrigin")
    val fixtures = listOf(
        Fixture("known-line-baseline"), Fixture("known-line-repeat"), Fixture("changed-site", site = 28),
        Fixture("changed-type", differentType = true), Fixture("changed-cause", cause = true),
        Fixture("recursive-privacy", cause = true, privacy = true), Fixture("no-frames", noFrames = true),
        Fixture("unknown-line", unknownLine = true), Fixture("safe-context", context = true),
        Fixture("all-fields-form", context = true, fullContext = true),
        Fixture("custom-group-a", group = "synthetic-override-control"),
        Fixture("custom-group-b", site = 28, differentType = true, group = "synthetic-override-control"),
    ) + if (args.isNotEmpty()) listOf(Fixture("default-handler", hook = true)) else emptyList()
    check(fixtures.size <= 13)
    val output = Path.of("build", "backend-results")
    Files.createDirectories(output)
    // Remove the old success marker first; a failed run must not leave a stale PASS manifest.
    Files.deleteIfExists(output.resolve("manifest.json"))
    val received = LinkedBlockingQueue<Observation>()
    val requests = AtomicInteger()
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/entries") { exchange ->
        try {
            val bytes = exchange.requestBody.use { it.readNBytes(120_001) }
            val valid = exchange.requestMethod == "POST" && exchange.requestURI.toString() == "/entries" &&
                exchange.requestHeaders.getFirst("X-ApiKey") == DUMMY &&
                exchange.requestHeaders.getFirst("Content-Type")?.substringBefore(';') == "application/json" &&
                listOf("Authorization", "Cookie").all { exchange.requestHeaders.getFirst(it) == null } &&
                bytes.size <= 120_000
            requests.incrementAndGet()
            received.add(Observation(bytes, valid))
            exchange.sendResponseHeaders(202, -1)
        } finally { exchange.close() }
    }
    val results = mutableListOf<Map<String, Any?>>()
    server.start()
    try {
        for (f in fixtures) {
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            val delegated = AtomicInteger()
            val predecessor = Thread.UncaughtExceptionHandler { _, _ -> delegated.incrementAndGet() }
            if (f.hook) Thread.setDefaultUncaughtExceptionHandler(predecessor)
            try {
                val client = RaygunClient(DUMMY) {
                    endpoint = URI("http://127.0.0.1:${server.address.port}/entries")
                    release = "backend-qualification-synthetic"
                    includeExceptionMessages = !f.privacy
                    includeSourceFileNames = !f.privacy
                    captureUnhandledExceptions = f.hook
                }
                val before = Instant.now()
                var admission = "not-applicable-default-handler"
                try {
                    if (f.hook) {
                        val thread = Thread({ throw error(f) }, "synthetic-hook-qualification")
                        thread.start()
                        thread.join(5_000)
                        check(!thread.isAlive && delegated.get() == 1) { "Hook did not delegate once" }
                    } else {
                        val configure: ReportContext.() -> Unit = {
                            occurredOn = TIME
                            groupingKey = f.group
                            if (f.context) {
                                tag("qualification"); tag("safe-context")
                                user = RaygunUser("synthetic-user-42", isAnonymous = false)
                                customData = mapOf("operation" to "import", "attempt" to 1, "label" to MESSAGE)
                                errorData = mapOf("synthetic" to true)
                                machineName = "synthetic-machine"
                                request = RequestData(httpMethod = "POST", url = "/synthetic-import",
                                    headers = mapOf("Content-Type" to "text/plain"), rawData = "synthetic-body")
                                responseStatusCode = 422
                                environment = EnvironmentData(processorCount = 2, browserWidth = 640, utcOffset = -3.5)
                                breadcrumbs = listOf(Breadcrumb(timeStamp = TIME, message = "synthetic-start"))
                                if (f.fullContext) {
                                    responseStatusDescription = "Unprocessable Content"
                                    user = RaygunUser("synthetic-user-42", false, "synthetic@example.invalid",
                                        "Synthetic User", "Synthetic", "synthetic-device")
                                    request = RequestData("example.invalid", "/synthetic-import", "POST", "192.0.2.42",
                                        mapOf("page" to "3"), mapOf("accepted" to true, "name" to "synthetic"),
                                        mapOf("Content-Type" to "application/x-www-form-urlencoded"))
                                    environment = EnvironmentData(
                                        processorCount = 2, osVersion = "synthetic-os", windowBoundsWidth = 800,
                                        windowBoundsHeight = 600, browserWidth = 640, browserHeight = 480,
                                        screenWidth = 1920, screenHeight = 1080, resolutionScale = 1.5, colorDepth = 24,
                                        currentOrientation = "landscape", cpu = "synthetic-cpu", packageVersion = "7",
                                        architecture = "synthetic-arch", deviceManufacturer = "synthetic-manufacturer",
                                        model = "synthetic-model", totalPhysicalMemory = 8192.0, availablePhysicalMemory = 4096.0,
                                        totalVirtualMemory = 16384.0, availableVirtualMemory = 9000.0,
                                        diskSpaceFree = listOf(123.5, 9.0), deviceName = "synthetic-device", locale = "en-NZ",
                                        utcOffset = -3.5, browser = "synthetic-browser", browserName = "synthetic-name",
                                        browserVersion = "synthetic full user agent", platform = "synthetic-platform",
                                    )
                                    breadcrumbs = listOf(Breadcrumb(TIME, "Info", "manual", "qualification", "synthetic-start",
                                        "ImportView", "start", 19, mapOf("step" to 2)))
                                }
                            }
                        }
                        val result = if (f.fullContext) client.capture(ErrorInfo(
                            "example.ExplicitFailure", "Synthetic explicit",
                            listOf(StackFrame("example.ImportKt", "parseInput", "Import.kt", 12, 7)), mapOf("outer" to true),
                            ErrorInfo("example.ExplicitCause", "Synthetic cause",
                                listOf(StackFrame("example.DocumentReader", "readDocument", "DocumentReader.kt", 41, 3)),
                                mapOf("inner" to 23)),
                        ), configure) else client.capture(error(f), configure)
                        admission = result.name
                        check(result == CaptureResult.ACCEPTED) { "Admission failed for ${f.id}" }
                        check(client.flushBlocking(5.seconds)) { "Local delivery unconfirmed for ${f.id}" }
                    }
                    val observation = requireNotNull(received.poll(5, TimeUnit.SECONDS)) { "Missing local observation for ${f.id}" }
                    check(observation.validTransport) { "Transport expectation failed for ${f.id}" }
                    val root = json.readTree(observation.bytes)
                    verify(root, f, before, Instant.now())
                    if (f.privacy) {
                        val text = observation.bytes.toString(Charsets.UTF_8)
                        check(listOf(MESSAGE, "Synthetic inner", "Import.kt", "DocumentReader.kt").none { it in text })
                    }
                    val hash = MessageDigest.getInstance("SHA-256").digest(observation.bytes)
                        .joinToString("") { "%02x".format(it.toInt() and 255) }
                    Files.write(output.resolve("${f.id}.json"), observation.bytes)
                    results.add(mapOf("fixtureId" to f.id, "sha256" to hash, "bytes" to observation.bytes.size,
                        "admission" to admission, "localObservation" to "PASS", "localHttpStatus" to 202,
                        "track" to if (f.group == null) "default-hasher-candidate" else "custom-grouping-control",
                        "backendAcceptance" to "NOT_RUN", "backendGroup" to "UNKNOWN"))
                } finally {
                    client.close()
                    check(client.awaitClosed(5.seconds)) { "SDK cleanup unconfirmed" }
                }
                if (f.hook) check(Thread.getDefaultUncaughtExceptionHandler() === predecessor)
            } finally {
                if (f.hook) Thread.setDefaultUncaughtExceptionHandler(previous)
            }
        }
        check(received.isEmpty() && requests.get() == fixtures.size) { "Unexpected duplicate/missing local request" }
        check(Files.readAllBytes(output.resolve("known-line-baseline.json")).contentEquals(
            Files.readAllBytes(output.resolve("known-line-repeat.json"))))
        val manifest = mapOf(
            "mode" to "loopback-only", "localResult" to "PASS", "sdkCoordinates" to "local.raygun.qualification:raygun-kotlin-jvm:0.0.0-local",
            "runtime" to mapOf("version" to Runtime.version().toString(), "vendor" to System.getProperty("java.vendor")),
            "sdkOrigin" to sdkOrigin,
            "fixtures" to results,
            "humanBackendQuestions" to listOf(
                "Is raygun4Kotlin recognized for JVM routing; which hasher/version applies?",
                "Are omitted unknown lineNumber, empty stackTrace and recursive message/fileName omission accepted and stored truthfully?",
                "For the baseline/repeat/site/type/cause/privacy pairs, what merge/split relations are approved?",
                "Do the two equal custom grouping keys group together independently of default hashing?",
                "Does stored raw data preserve supplied context, timestamp and causes? Record instance IDs and UI evidence after authorization.",
                "No classification field is emitted: is a supported handled/unhandled contract required? Hook observation is not process-fatal evidence.",
            ),
        )
        json.writerWithDefaultPrettyPrinter().writeValue(output.resolve("manifest.json").toFile(), manifest)
        println("PASS: ${results.size} synthetic SDK payloads observed locally; manifest: $output/manifest.json")
        println("Raygun acceptance/grouping NOT RUN. No credentials read; no live mode.")
    } finally { server.stop(0) }
}

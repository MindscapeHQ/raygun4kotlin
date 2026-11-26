package qualification

import com.raygun.kotlin.Breadcrumb
import com.raygun.kotlin.CaptureResult
import com.raygun.kotlin.ErrorInfo
import com.raygun.kotlin.EnvironmentData
import com.raygun.kotlin.RaygunClient
import com.raygun.kotlin.RaygunUser
import com.raygun.kotlin.RequestData
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.time.Duration.Companion.seconds

fun main() {
    println("Consumer runtime: ${Runtime.version()}; SDK origin: ${RaygunClient::class.java.protectionDomain.codeSource.location}")
    val received = ConcurrentLinkedQueue<String>()
    val failures = ConcurrentLinkedQueue<String>()
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/entries") { exchange ->
        try {
            if (exchange.requestMethod != "POST") failures.add("Expected POST")
            if (exchange.requestHeaders.getFirst("X-ApiKey") !in setOf(
                    "local-qualification-dummy-kotlin", "local-qualification-dummy-java",
                )) failures.add("Expected dummy credential")
            received.add(exchange.requestBody.use { it.readBytes().toString(Charsets.UTF_8) })
            exchange.sendResponseHeaders(202, -1)
        } finally {
            exchange.close()
        }
    }
    server.start()
    try {
        val endpoint = URI("http://127.0.0.1:${server.address.port}/entries")
        // Default factory argument is exercised without ever capturing to its default endpoint.
        RaygunClient(apiKey = "local-qualification-unused-default").use {
            it.close()
            check(it.awaitClosed(timeout = 3.seconds))
        }
        RaygunClient(apiKey = "local-qualification-dummy-kotlin") {
            this.endpoint = endpoint
            release = "kotlin-consumer"
            defaultContext { tag("published-default-context") }
            beforeManualSend = { event ->
                if ("drop" in event.context.tags) null else event.withError(event.error)
            }
        }.use { client ->
            check(client.capture(IllegalStateException("not-sent")) { tag("drop") } == CaptureResult.IGNORED)
            check(client.capture(error = IllegalArgumentException("kotlin-default-context")) == CaptureResult.ACCEPTED)
            check(client.capture(error = ErrorInfo(className = "ImportedQualificationError")) == CaptureResult.ACCEPTED)
            check(client.capture(error = IllegalStateException("kotlin-configured"), configure = {
                user = RaygunUser(identifier = "dummy-user")
                request = RequestData(httpMethod = "GET", url = "/qualification")
                breadcrumbs = listOf(Breadcrumb(message = "published-consumer"))
                customData = mapOf("qualification" to true)
                environment = EnvironmentData(utcOffset = 12.75, processorCount = 3)
                tag("named-arguments")
            }) == CaptureResult.ACCEPTED)
            check(client.flushBlocking(timeout = 10.seconds)) { "Kotlin Duration flush did not confirm delivery" }
            client.close()
            check(client.awaitClosed(timeout = 3.seconds))
        }
        JavaCaller.create(endpoint).use { client ->
            JavaCaller.capture(client)
            check(client.flushBlocking(timeout = 10.seconds)) { "Java-created client did not deliver" }
            client.close()
            check(client.awaitClosed(timeout = 3.seconds))
        }
        check(failures.isEmpty()) { failures.joinToString() }
        check(received.size == 4) { "Expected four local reports; got ${received.size}" }
        check(received.any { "kotlin-configured" in it && "dummy-user" in it })
        check(received.any { "java-published-artifact" in it })
        println("PASS: Kotlin DSL/default/named/Duration and Java callers delivered four reports to loopback only")
    } finally {
        server.stop(0)
    }
}

package qualification.ktor

import com.fasterxml.jackson.databind.ObjectMapper
import com.raygun.kotlin.CaptureResult
import com.raygun.kotlin.RaygunClient
import com.raygun.kotlin.ktor.RaygunKtorReporter
import com.sun.net.httpserver.HttpServer
import io.ktor.http.HttpStatusCode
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
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.time.Duration.Companion.seconds

private class CheckoutFailure : RuntimeException("synthetic private message", IllegalArgumentException("synthetic cause"))
private class ExpectedFailure : RuntimeException()
private fun failCheckout(): Nothing = throw CheckoutFailure()

fun main() {
    println("Consumer runtime: ${Runtime.version()}; SDK origin: ${RaygunClient::class.java.protectionDomain.codeSource.location}")
    println("Adapter origin: ${RaygunKtorReporter::class.java.protectionDomain.codeSource.location}")
    val payloads = ConcurrentLinkedQueue<ByteArray>()
    val receiverFailures = ConcurrentLinkedQueue<String>()
    val admissions = ConcurrentLinkedQueue<CaptureResult>()
    val ingestion = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    ingestion.createContext("/entries") { exchange -> exchange.use {
        if (it.requestMethod != "POST") receiverFailures.add("Expected POST")
        if (it.requestHeaders.getFirst("X-ApiKey") != "local-ktor-consumer-dummy") receiverFailures.add("Wrong dummy key")
        payloads.add(it.requestBody.use { body -> body.readBytes() })
        it.sendResponseHeaders(202, -1)
    } }
    ingestion.start()
    try {
        RaygunClient("local-ktor-consumer-dummy") {
            endpoint = URI("http://127.0.0.1:${ingestion.address.port}/entries")
            includeExceptionMessages = false
            includeSourceFileNames = false
        }.use { client ->
            val reporter = RaygunKtorReporter(client, maxInFlight = 3)
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(StatusPages) {
                    exception<CancellationException> { _, cancelled -> throw cancelled }
                    exception<ExpectedFailure> { call, _ -> call.respondText("expected", status = HttpStatusCode.UnprocessableEntity) }
                    exception<CheckoutFailure> { call, failure ->
                        admissions.add(reporter.capture(call, failure) {
                            tag("isolated-artifact")
                            responseStatusCode = 500
                        })
                        call.respondText("unavailable", status = HttpStatusCode.InternalServerError)
                    }
                }
                routing {
                    post("/unexpected") { failCheckout() }
                    post("/expected") { throw ExpectedFailure() }
                }
            }
            try {
                server.start(wait = false)
                val port = runBlocking { server.engine.resolvedConnectors().single().port }
                val http = HttpClient.newHttpClient()
                fun request(path: String) = http.send(
                    HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
                        .timeout(java.time.Duration.ofSeconds(5))
                        .POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString(),
                )
                check(request("/expected").statusCode() == 422)
                check(payloads.isEmpty())
                val response = request("/unexpected?private=never-collect")
                check(response.statusCode() == 500 && response.body() == "unavailable")
                check(request("/expected").statusCode() == 422)
                server.stop(100, 2_000)
                check(client.flushBlocking(5.seconds))
                check(admissions.toList() == listOf(CaptureResult.ACCEPTED))
                check(receiverFailures.isEmpty()) { receiverFailures.joinToString() }
                val event = ObjectMapper().readTree(payloads.single())["details"]
                check(event["error"]["className"].asText() == CheckoutFailure::class.java.name)
                check(event["error"]["stackTrace"][0]["methodName"].asText() == "failCheckout")
                val causes = generateSequence(event["error"]) { it["innerError"] }.toList()
                check(causes.last()["className"].asText() == IllegalArgumentException::class.java.name)
                causes.forEach { cause ->
                    check(!cause.has("message"))
                    cause["stackTrace"].forEach { check(!it.has("fileName")) }
                }
                check(event["request"]["httpMethod"].asText() == "POST")
                check(!event["request"].has("url"))
                check(event["response"]["statusCode"].asInt() == 500)
                check(event["tags"].single().asText() == "isolated-artifact")
                check(!event.toString().contains("never-collect"))
            } finally {
                server.stop(100, 2_000)
                client.close()
                check(client.awaitClosed(3.seconds))
            }
        }
        println("PASS: published adapter and transitive core; real CIO 422/500 policy, one private-context-safe original error, shutdown")
    } finally { ingestion.stop(0) }
}

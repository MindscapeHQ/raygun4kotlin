package com.raygun.samples.ktor

import com.raygun.kotlin.CaptureResult
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException

internal class CheckoutFailure(cause: Throwable) : RuntimeException("Synthetic checkout failure", cause)
private class InvalidOrder : RuntimeException("Synthetic invalid order")

// Throw at the application origin, not in the reporter: preserve the original type, stack and cause.
private fun failCheckout(): Nothing = throw CheckoutFailure(IllegalStateException("Synthetic stock failure"))

internal fun sampleServer(port: Int = 0, report: suspend (ApplicationCall, Throwable) -> CaptureResult) =
    embeddedServer(CIO, host = "127.0.0.1", port = port) { sampleModule(report) }

internal fun Application.sampleModule(report: suspend (ApplicationCall, Throwable) -> CaptureResult) {
    install(StatusPages) {
        // Never turn cancellation into a Raygun event or a replacement HTTP response.
        exception<CancellationException> { _, cancellation -> throw cancellation }
        exception<InvalidOrder> { call, _ ->
            call.respondText("Invalid synthetic order\n", status = HttpStatusCode.UnprocessableEntity)
        }
        // This selected application failure has ONE reporting owner. No catch-all Throwable
        // handler, global uncaught handler, or second route-level capture is installed.
        exception<CheckoutFailure> { call, failure ->
            report(call, failure) // Admission is not delivery; never expose details to the caller.
            call.respondText("Synthetic checkout unavailable\n", status = HttpStatusCode.InternalServerError)
        }
    }
    routing {
        get("/health") { call.respondText("ok\n") }
        post("/unexpected") { failCheckout() }
        post("/expected") { throw InvalidOrder() }
        post("/recovered") {
            val value = try {
                throw IOException("Synthetic cache miss")
            } catch (_: IOException) {
                "fallback"
            }
            call.respondText("$value\n")
        }
        post("/cancelled-child") {
            coroutineScope {
                val child = async<String> { throw CancellationException("Synthetic child cancellation") }
                val value = try {
                    child.await()
                } catch (cancellation: CancellationException) {
                    // Recover ONLY the child operation. If the request itself is cancelled,
                    // ensureActive rethrows instead of swallowing cancellation and responding.
                    currentCoroutineContext().ensureActive()
                    "child cancelled; request still active"
                }
                call.respondText("$value\n")
            }
        }
    }
}

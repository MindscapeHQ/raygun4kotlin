package com.raygun.samples

import com.raygun.kotlin.RaygunClient
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger

/** Only synthetic errors belong in these samples. Never print credentials or request bodies. */
class SampleEnvironment(live: Boolean) : AutoCloseable {
    private val received = AtomicInteger()
    private val ingestion: HttpServer?
    private val apiKey: String
    private val endpoint: URI?

    init {
        if (live) {
            apiKey = requireNotNull(System.getenv("RAYGUN_API_KEY")?.takeIf { it.isNotBlank() }) {
                "--live requires RAYGUN_API_KEY in the environment"
            }
            endpoint = null // Keep the SDK's real Raygun endpoint; no arbitrary URL override.
            ingestion = null
        } else {
            apiKey = "local-sample-key-not-a-credential"
            ingestion = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                createContext("/entries") { exchange ->
                    exchange.use {
                        if (it.requestMethod != "POST") {
                            it.sendResponseHeaders(405, -1)
                        } else {
                            // Consume without logging or retaining the payload or headers.
                            it.requestBody.use { body -> body.transferTo(java.io.OutputStream.nullOutputStream()) }
                            received.incrementAndGet()
                            it.sendResponseHeaders(202, -1)
                        }
                    }
                }
                start()
            }
            endpoint = URI("http://127.0.0.1:${ingestion.address.port}/entries")
        }
    }

    fun client(unhandled: Boolean = false) = RaygunClient(apiKey) {
        release = "kotlin-jvm-samples"
        captureUnhandledExceptions = unhandled
        includeExceptionMessages = false
        includeSourceFileNames = false
        defaultContext { tag("synthetic-sample") }
        this@SampleEnvironment.endpoint?.let { this.endpoint = it }
        // Do not log SDK diagnostic strings, which may contain delivery details.
        onDiagnostic = null
    }

    fun deliverySummary(flushed: Boolean): String =
        if (ingestion != null) {
            "Flush completed=$flushed; local ingestion requests=${received.get()} (dummy acceptance only)."
        } else {
            "Flush completed=$flushed; this is not proof of dashboard processing."
        }

    fun localRequests(): Int = received.get()

    /** Local-only verification seam; live mode never exposes an address. Snapshot before close. */
    fun localIngestionAddress(): InetSocketAddress? = ingestion?.address

    override fun close() {
        ingestion?.stop(0)
    }
}

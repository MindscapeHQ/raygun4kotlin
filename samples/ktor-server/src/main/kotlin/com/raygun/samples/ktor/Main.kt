package com.raygun.samples.ktor

import com.raygun.samples.SampleEnvironment
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CountDownLatch
import kotlin.time.Duration.Companion.seconds

fun main(args: Array<String>) {
    require(args.isEmpty()) { "Usage: no arguments (local synthetic ingestion only)" }
    SampleEnvironment(live = false).use { environment ->
        environment.client().use { client ->
            val server = sampleServer { failure ->
                // Static context only: no request URL, query, body, headers, cookies, IP or user.
                client.capture(failure) { tag("ktor-server"); responseStatusCode = 500 }
            }
            val stopped = CountDownLatch(1)
            val shutdown = Thread({
                try {
                    // Drain the engine before flushing; no new requests may enqueue reports.
                    server.stop(1_000, 5_000)
                    println(environment.deliverySummary(client.flushBlocking(5.seconds)))
                } finally {
                    try { client.close() } finally {
                        environment.close()
                        stopped.countDown()
                    }
                }
            }, "ktor-sample-shutdown")
            try {
                server.start(wait = false)
                Runtime.getRuntime().addShutdownHook(shutdown)
                val port = runBlocking { server.engine.resolvedConnectors().single().port }
                println("Ktor sample: http://127.0.0.1:$port; GET /health; POST /unexpected, /expected, /recovered, /cancelled-child")
                println("Local dummy ingestion only. Ctrl-C drains the engine, flushes, then closes the SDK.")
                stopped.await()
            } finally {
                server.stop(1_000, 5_000)
            }
        }
    }
}

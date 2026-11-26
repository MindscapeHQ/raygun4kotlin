package com.raygun.samples.server

import com.raygun.samples.SampleEnvironment
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.time.Duration.Companion.seconds

private fun HttpExchange.respond(status: Int, text: String) {
    use {
        val bytes = text.toByteArray(Charsets.UTF_8)
        responseHeaders.set("Content-Type", "text/plain; charset=utf-8")
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }
}

fun main(args: Array<String>) {
    val portArguments = args.filter { it.startsWith("--port=") }
    require(portArguments.size <= 1 && args.all { it == "--live" || it.startsWith("--port=") }) {
        "Usage: [--live] [--port=0..65535]"
    }
    val port = portArguments.singleOrNull()?.substringAfter('=')?.toInt() ?: 18081
    require(port in 0..65535) { "Port must be between 0 and 65535; 0 selects an unused port" }
    val environment = SampleEnvironment("--live" in args)
    val client = environment.client()
    val executor = Executors.newFixedThreadPool(2)
    val server = try {
        HttpServer.create(InetSocketAddress("127.0.0.1", port), 0)
    } catch (failure: Exception) {
        executor.shutdownNow()
        client.close()
        environment.close()
        throw failure
    }
    server.executor = executor
    server.createContext("/health") { exchange ->
        if (exchange.requestURI.path != "/health") exchange.respond(404, "Not found\n")
        else if (exchange.requestMethod != "GET") exchange.respond(405, "Use GET\n")
        else exchange.respond(200, "ok\n")
    }
    server.createContext("/error") { exchange ->
        if (exchange.requestURI.path != "/error") exchange.respond(404, "Not found\n")
        else if (exchange.requestMethod != "POST") exchange.respond(405, "Use POST\n")
        else {
            // Do not collect URL/query, body, headers, cookies, IP address, or user identity.
            val result = client.capture(IllegalStateException("Synthetic server error")) { tag("server") }
            exchange.respond(200, "Synthetic error admission=$result; not delivery confirmation.\n")
        }
    }
    val stopped = CountDownLatch(1)
    Runtime.getRuntime().addShutdownHook(Thread {
        try {
            server.stop(1)
            executor.shutdown()
            println(environment.deliverySummary(client.flushBlocking(5.seconds)))
        } finally {
            try {
                client.close()
                println("SDK ownership released=${client.awaitClosed(3.seconds)}")
            } finally {
                environment.close()
                stopped.countDown()
            }
        }
    })
    server.start()
    println("Sample listening on http://127.0.0.1:${server.address.port}; GET /health, POST /error; Ctrl-C to flush and stop.")
    stopped.await()
}

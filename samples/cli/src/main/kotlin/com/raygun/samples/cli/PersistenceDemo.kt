package com.raygun.samples.cli

import com.raygun.kotlin.CaptureResult
import com.raygun.kotlin.RaygunClient
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds

/** Two real child processes; no live credentials or production endpoint. */
internal fun persistenceDemo() {
    val directory = Files.createTempDirectory("raygun-kotlin-replay-")
    val status = AtomicInteger(503)
    val bodies = CopyOnWriteArrayList<ByteArray>()
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/entries") { exchange -> exchange.use {
        bodies.add(it.requestBody.readAllBytes())
        it.sendResponseHeaders(status.get(), -1)
    } }
    server.start()
    try {
        val endpoint = URI("http://127.0.0.1:${server.address.port}/entries")
        runChild("store-and-halt", directory, endpoint)
        val stored = Files.list(directory).use { paths -> paths.filter { it.toString().endsWith(".json") }.toList() }.single()
        val original = Files.readAllBytes(stored)
        status.set(202)
        val before = bodies.size
        runChild("replay", directory, endpoint)
        check(bodies.size == before + 1) { "Expected exactly one startup replay" }
        check(original.contentEquals(bodies.last())) { "Replay changed the original sanitized report" }
        check(!Files.exists(stored)) { "Accepted report was not removed" }
        println("Persistence verified: child halted without close; next process replayed identical bytes once; accepted file removed.")
    } finally {
        server.stop(0)
        Files.walk(directory).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
    }
}

private fun runChild(mode: String, directory: Path, endpoint: URI) {
    val child = ProcessBuilder(
        Path.of(System.getProperty("java.home"), "bin", "java").toString(),
        "-cp", System.getProperty("java.class.path"), "com.raygun.samples.cli.MainKt",
        "--persistence-child", mode, directory.toString(), endpoint.toString()
    ).inheritIO().start()
    try {
        check(child.waitFor(15, TimeUnit.SECONDS)) { "Persistence child exceeded its deadline" }
        check(child.exitValue() == 0) { "Persistence child failed" }
    } finally {
        if (child.isAlive) { child.destroyForcibly(); child.waitFor() }
    }
}

internal fun persistenceChild(mode: String, directory: Path, endpoint: URI) {
    require(mode in setOf("store-and-halt", "replay"))
    require(endpoint.scheme == "http" && endpoint.host == "127.0.0.1")
    val client = RaygunClient("local-persistence-dummy-key") {
        this.endpoint = endpoint
        persistenceDirectory = directory
        includeExceptionMessages = false
        includeSourceFileNames = false
    }
    if (mode == "store-and-halt") {
        check(client.capture(IllegalStateException("Synthetic persisted error")) == CaptureResult.ACCEPTED)
        check(!client.flushBlocking(5.seconds)) { "Fixture should reject delivery transiently" }
        // Intentionally bypass shutdown hooks and cleanup, after atomic storage finished.
        Runtime.getRuntime().halt(0)
    }
    try { check(client.flushBlocking(5.seconds)) { "Replay delivery was not confirmed" } }
    finally { client.close() }
}

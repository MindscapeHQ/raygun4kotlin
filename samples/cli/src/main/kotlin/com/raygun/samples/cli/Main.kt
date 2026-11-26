package com.raygun.samples.cli

import com.raygun.samples.SampleEnvironment
import java.nio.file.Path
import kotlin.time.Duration.Companion.seconds

fun main(args: Array<String>) {
    if (args.firstOrNull() == "--persistence-child") {
        require(args.size == 4)
        persistenceChild(args[1], Path.of(args[2]), java.net.URI(args[3]))
        return
    }
    if (args.firstOrNull() == "--replay-demo") {
        require(args.size == 1) { "Replay demo is local-only" }
        persistenceDemo()
        return
    }
    require(args.all { it in setOf("--live", "--uncaught", "--uncaught-child") }) {
        "Usage: [--live] [--uncaught] | --replay-demo"
    }
    if ("--uncaught" in args) {
        // Isolate the process-wide default uncaught exception handler from the parent.
        val command = mutableListOf(
            Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-cp", System.getProperty("java.class.path"),
            "com.raygun.samples.cli.MainKt", "--uncaught-child"
        )
        if ("--live" in args) command += "--live"
        check(ProcessBuilder(command).inheritIO().start().waitFor() == 0) { "Child failed" }
        return
    }
    SampleEnvironment("--live" in args).use { environment ->
        val client = environment.client(unhandled = "--uncaught-child" in args)
        try {
            if ("--uncaught-child" in args) {
                Thread({ throw IllegalStateException("Synthetic uncaught CLI error") }, "sample-child-worker")
                    .apply { start(); join() }
                println("Uncaught worker finished; no synchronous admission result is available.")
            } else {
                val result = client.capture(IllegalStateException("Synthetic handled CLI error")) {
                    tag("cli")
                    userId = "synthetic-user"
                    customData = mapOf("scenario" to "manual")
                }
                println("Admission=$result (not delivery confirmation).")
            }
            println(environment.deliverySummary(client.flushBlocking(5.seconds)))
        } finally {
            client.close()
        }
    }
}

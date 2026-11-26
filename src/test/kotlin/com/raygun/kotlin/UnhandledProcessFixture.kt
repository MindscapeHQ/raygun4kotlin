package com.raygun.kotlin

import java.net.URI
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds

/** Real JVM entry point; uncaught scenarios deliberately do not catch/flush main's failure. */
object UnhandledProcessFixture {
    @JvmStatic
    fun main(args: Array<String>) {
        require(args.size in 2..3)
        val scenario = args[0]
        require((args.size == 3) == (scenario in setOf("persist-main", "withheld-main", "replay", "storage-owner")))
        val target = URI(args[1])
        require(target.scheme == "http" && target.host == "127.0.0.1" && target.path == "/entries")
        val original = IllegalStateException("original-$scenario", IllegalArgumentException("cause-$scenario"))
        val mainThread = Thread.currentThread()
        Thread.setDefaultUncaughtExceptionHandler(null)
        val diagnosticFailure = AssertionError("diagnostic-only-failure")
        val diagnosticDelegated = CountDownLatch(1)
        val applicationDelegated = CountDownLatch(1)
        val diagnosticCalls = AtomicInteger()
        if (scenario == "diagnostic-error") Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            check(thread !== mainThread)
            if (error === diagnosticFailure) {
                check(diagnosticCalls.incrementAndGet() == 1)
                println("SDK_FAILURE_DELEGATED")
                diagnosticDelegated.countDown()
            } else {
                check(error === original && thread.name == "raygun-sender")
                println("APPLICATION_FAILURE_DELEGATED")
                applicationDelegated.countDown()
            }
        }

        if (scenario == "predecessor-throws" || scenario == "predecessor-reenters") {
            val calls = AtomicInteger()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                check(calls.incrementAndGet() == 1) { "predecessor invoked recursively" }
                check(thread === mainThread && error === original) { "predecessor lost original failure" }
                println("PREDECESSOR_ORIGINAL:$scenario")
                if (scenario == "predecessor-throws") {
                    throw UnsupportedOperationException("predecessor-only-failure")
                }
                Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(
                    thread, IllegalArgumentException("reentry-only-failure")
                )
                println("REENTRY_RETURNED")
                error.printStackTrace(System.err)
            }
        }

        val client = RaygunClient("process-test-dummy-key") {
            endpoint = target
            captureUnhandledExceptions = true
            if (args.size == 3) persistenceDirectory = Path.of(args[2])
            if (scenario == "diagnostic-error") onDiagnostic = { throw diagnosticFailure }
        }
        println("INSTALLED:$scenario")
        when (scenario) {
            "diagnostic-error" -> {
                check(client.capture(ErrorInfo("OriginalRequest")) == CaptureResult.ACCEPTED)
                check(diagnosticDelegated.await(5, TimeUnit.SECONDS))
                val afterExit = client.capture(ErrorInfo("AfterSenderExit"))
                println("AFTER_SENDER_EXIT:$afterExit")
                check(afterExit == CaptureResult.REJECTED)
                // A matching name does not make an application-owned thread an SDK worker.
                val application = Thread({ throw original }, "raygun-sender")
                application.start()
                application.join(5_000)
                check(!application.isAlive && applicationDelegated.count == 0L)
                check(diagnosticCalls.get() == 1)
                client.close()
                check(client.awaitClosed(3.seconds))
                println("SDK_FAILURE_BOUNDARY_VERIFIED")
            }
            "storage-owner" -> {
                check(client.capture(original) == CaptureResult.ACCEPTED)
                check(!client.flushBlocking(5.seconds))
                println("STORE_HELD")
                System.out.flush()
                // The parent verifies cross-process exclusion before releasing or killing us.
                check(readln() == "release")
                client.close()
                check(client.awaitClosed(3.seconds))
                println("STORE_RELEASED")
            }
            "oversized-context" -> client.use {
                // Small shared input expands to more than 36 MB after JSON escaping.
                val escaped = "\u0000".repeat(4096)
                repeat(3) {
                    check(client.capture(ErrorInfo("Oversized")) {
                        customData = (0 until 1500).associate { "field-$it" to escaped }
                    } == CaptureResult.REJECTED)
                }
                // Shared oversized strings must not expand into a large normalized tree either.
                val longValue = "x".repeat(8192)
                val shared = (0 until 1500).associate { "field-$it" to longValue }
                check(client.capture(ErrorInfo("OversizedTree")) {
                    breadcrumbs = List(32) { Breadcrumb(customData = shared) }
                } == CaptureResult.REJECTED)
                // Reject a wide form before copying/truncating every shared value.
                val wideForm = (0 until 150_000).associate { "field-$it" to longValue }
                check(client.capture(ErrorInfo("OversizedForm")) {
                    request = RequestData(httpMethod = "POST",
                        headers = mapOf("Content-Type" to "application/x-www-form-urlencoded"), form = wideForm)
                } == CaptureResult.REJECTED)
                check(client.capture(ErrorInfo("AfterOversized")) == CaptureResult.ACCEPTED)
                check(client.flushBlocking(3.seconds))
                println("OVERSIZE_REJECTED_VALID_DELIVERED")
            }
            "main", "persist-main", "withheld-main", "predecessor-throws", "predecessor-reenters" -> throw original
            "replay" -> {
                check(client.flushBlocking(5.seconds))
                client.close()
                check(client.awaitClosed(3.seconds))
                println("REPLAY_CONFIRMED")
            }
            "consuming-thread" -> {
                val consumed = AtomicInteger()
                val worker = Thread({ throw original }, "consuming-worker")
                worker.uncaughtExceptionHandler = Thread.UncaughtExceptionHandler { thread, error ->
                    check(thread === worker && error === original) { "per-thread handler lost original failure" }
                    consumed.incrementAndGet()
                    println("CONSUMED_ORIGINAL")
                }
                worker.start()
                worker.join(5_000)
                check(!worker.isAlive && consumed.get() == 1)
                // No close/flush: an erroneous default capture must not be hidden by cancellation.
                println("MAIN_RETURNED")
            }
            "closed-foreign" -> {
                val foreign = Thread.UncaughtExceptionHandler { thread, error ->
                    check(thread === mainThread && error === original) { "foreign handler lost original failure" }
                    println("FOREIGN_ORIGINAL")
                    error.printStackTrace(System.err)
                }
                Thread.setDefaultUncaughtExceptionHandler(foreign)
                client.close()
                check(Thread.getDefaultUncaughtExceptionHandler() === foreign) { "close replaced foreign handler" }
                println("FOREIGN_PRESERVED")
                throw original
            }
            else -> error("Unknown process scenario: $scenario")
        }
    }
}

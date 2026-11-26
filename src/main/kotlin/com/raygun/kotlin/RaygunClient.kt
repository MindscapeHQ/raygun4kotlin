package com.raygun.kotlin

import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import java.time.Duration as JavaDuration
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.time.Duration

/** JVM prototype. All workers are daemon threads; applications own orderly flushing. */
public class RaygunClient private constructor(
    private val apiKey: String,
    private val config: ClientConfig,
    defaults: ReportContext,
) : AutoCloseable {
    private class Pending(val bytes: ByteArray, var path: Path?, val replay: Boolean = false, var offered: Boolean = true) {
        val created = System.nanoTime()
        var ready = created
        var attempts = 0
        var result: Boolean? = null
    }
    // Object is intentional: this monitor uses JVM wait/notify, unavailable on Kotlin Any.
    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
    private val monitor = Object()
    private val payload = Payload(config, defaults)
    private val pending = linkedSetOf<Pending>()
    private val requests = ConcurrentHashMap.newKeySet<CompletableFuture<*>>()
    private val http: HttpClient
    private val spool = config.persistenceDirectory?.let {
        Spool(it, "$apiKey\n${config.endpoint}\n${config.includeExceptionMessages}\n${config.includeSourceFileNames}")
    }
    private var closed = false
    private var closeActionsFinished = false
    private var workerDone = false
    private var hookAttempt: UnhandledAttempt? = null
    private var preparing = 0
    private var cleanupStarted = false
    private var cleanupFinished = false
    private var cleanupSucceeded = false
    private var flushBusy = false
    private var installed = false
    private var previous: Thread.UncaughtExceptionHandler? = null
    private val handling = ThreadLocal<Boolean>()
    private val filtering = ThreadLocal<Boolean>()
    private val diagnosing = ThreadLocal<Boolean>()
    private class UnhandledAttempt {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        var expired = false // Protected by monitor, together with close/start authorization.
        var started = false
    }
    private val crashExecutor = ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, LinkedBlockingQueue()) { job ->
        sdkThread("raygun-unhandled") { job.run() }
    }
    private val hook = Thread.UncaughtExceptionHandler { thread, error ->
        if (handling.get() == true) return@UncaughtExceptionHandler
        handling.set(true)
        try {
            try {
                if (sdkWorker.get() != true && error !is CancellationException && error !is ThreadDeath && error !is VirtualMachineError) {
                    captureUnhandled(error)
                }
            } finally {
                val predecessor = previous
                if (predecessor != null) predecessor.uncaughtException(thread, error)
                else if (!(error is ThreadDeath && Runtime.version().feature() < 20)) {
                    System.err.print("Exception in thread \"${thread.name}\" ")
                    error.printStackTrace(System.err)
                }
            }
        } finally {
            handling.remove()
        }
    }
    private val worker = sdkThread("raygun-sender") { runWorker() }

    private fun sdkThread(name: String, task: () -> Unit): Thread = Thread({
        // Keep the marker through uncaught dispatch; the JVM clears it when this thread exits.
        sdkWorker.set(true)
        task()
    }, name).apply { isDaemon = true }

    init {
        try {
            http = HttpClient.newBuilder().connectTimeout(JavaDuration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER).build()
            spool?.load()?.forEach { (path, bytes) -> pending.add(Pending(bytes, path, replay = true)) }
            if (config.captureUnhandledExceptions) synchronized(hookOwnership) {
                check(owner == null) { "Another Raygun client owns unhandled reporting" }
                check(crashExecutor.prestartCoreThread()) { "Could not start Raygun unhandled worker" }
                previous = Thread.getDefaultUncaughtExceptionHandler()
                Thread.setDefaultUncaughtExceptionHandler(hook)
                check(Thread.getDefaultUncaughtExceptionHandler() === hook) { "Could not install Raygun handler" }
                owner = this
                installed = true
            }
            worker.start()
        } catch (failure: Throwable) {
            if (installed) synchronized(hookOwnership) {
                if (Thread.getDefaultUncaughtExceptionHandler() === hook) Thread.setDefaultUncaughtExceptionHandler(previous)
                if (owner === this) owner = null
            }
            crashExecutor.shutdownNow()
            spool?.close()
            throw failure
        }
    }

    public fun capture(error: Throwable): CaptureResult = capture(error) {}

    public fun capture(error: Throwable, configure: ReportContext.() -> Unit): CaptureResult {
        val capturedAt = java.time.Instant.now()
        val context = ReportContext().apply(configure)
        return captureManual { payload.prepare(error, context, capturedAt) }
    }

    public fun capture(error: ErrorInfo): CaptureResult = capture(error) {}

    public fun capture(error: ErrorInfo, configure: ReportContext.() -> Unit): CaptureResult {
        val capturedAt = java.time.Instant.now()
        val context = ReportContext().apply(configure)
        return captureManual { payload.prepare(error, context, capturedAt) }
    }

    private fun captureManual(prepare: () -> ManualEvent): CaptureResult {
        if (filtering.get() == true || diagnosing.get() == true || synchronized(monitor) { closed || workerDone }) return CaptureResult.REJECTED
        return try {
            val original = prepare()
            val filter = config.beforeManualSend
            val event = if (filter == null) original else {
                filtering.set(true)
                try { filter(original) } finally { filtering.remove() }
            }
            if (event == null) CaptureResult.IGNORED else admit(payload.encode(event))
        } catch (failure: Exception) {
            if (failure is InterruptedException) Thread.currentThread().interrupt()
            diagnostic("Report rejected: invalid context, filter failure, capture failure, or payload limit")
            CaptureResult.REJECTED
        }
    }

    private fun admit(bytes: ByteArray): CaptureResult {
        val event = Pending(bytes, null, offered = false)
        synchronized(monitor) {
            if (closed || workerDone || pending.size >= 64) return CaptureResult.REJECTED
            pending.add(event)
            preparing++
        }
        return try {
            // Persistence is synchronous opt-in I/O, but never holds lifecycle/hook monitors.
            event.path = spool?.save(bytes)
            synchronized(monitor) {
                event.offered = true
                monitor.notifyAll()
            }
            CaptureResult.ACCEPTED
        } catch (_: Exception) {
            synchronized(monitor) { event.result = false; pending.remove(event); monitor.notifyAll() }
            diagnostic("Report rejected: persistence failed")
            CaptureResult.REJECTED
        } finally {
            synchronized(monitor) { preparing-- }
            releaseIfFinished()
        }
    }

    /** Waits only for ordinary/replayed reports pending at entry, not future or hook reports. */
    public fun flushBlocking(timeout: Duration): Boolean {
        require(timeout.isFinite() && !timeout.isNegative())
        val start = System.nanoTime()
        val budget = timeout.inWholeNanoseconds
        synchronized(monitor) {
            val snapshot = pending.filter { it.offered }
            if (snapshot.isEmpty()) return true
            if (flushBusy) return false
            flushBusy = true
            try {
                while (snapshot.any { it.result == null }) {
                    val remaining = budget - (System.nanoTime() - start)
                    if (remaining <= 0 || closed) return false
                    try { TimeUnit.NANOSECONDS.timedWait(monitor, remaining) }
                    catch (_: InterruptedException) { Thread.currentThread().interrupt(); return false }
                }
                return snapshot.all { it.result == true }
            } finally {
                flushBusy = false
            }
        }
    }

    /**
     * Waits after [close] for active SDK work and storage/handler ownership release.
     * Returns false before close, on timeout/interruption, or if storage cleanup fails.
     * Does not flush, recall transmitted bytes, or certify physical HTTP resource cleanup.
     * Call off UI/event-loop threads before purging or reopening the storage directory.
     */
    public fun awaitClosed(timeout: Duration): Boolean {
        require(timeout.isFinite() && !timeout.isNegative())
        val start = System.nanoTime()
        val budget = timeout.inWholeNanoseconds
        synchronized(monitor) {
            if (!closed) return false
            while (!cleanupFinished) {
                val remaining = budget - (System.nanoTime() - start)
                if (remaining <= 0) return false
                try { TimeUnit.NANOSECONDS.timedWait(monitor, remaining) }
                catch (_: InterruptedException) { Thread.currentThread().interrupt(); return false }
            }
            return cleanupSucceeded
        }
    }

    override fun close() {
        synchronized(monitor) {
            if (closed) return
            closed = true
            pending.forEach { it.result = false }
            pending.clear()
            monitor.notifyAll()
        }
        synchronized(hookOwnership) {
            if (installed && Thread.getDefaultUncaughtExceptionHandler() === hook) Thread.setDefaultUncaughtExceptionHandler(previous)
        }
        requests.forEach { it.cancel(true) }
        worker.interrupt()
        crashExecutor.shutdown()
        // Worker completion alone must not publish ownership release before handler restoration.
        synchronized(monitor) { closeActionsFinished = true }
        releaseIfFinished()
    }

    private fun runWorker() {
        try {
            while (true) {
                val event = synchronized(monitor) {
                    while (true) {
                        if (closed) return
                        val first = pending.filter { it.offered }.minByOrNull { it.ready }
                        if (first == null) monitor.wait()
                        else {
                            val delay = first.ready - System.nanoTime()
                            if (delay <= 0) return@synchronized first
                            TimeUnit.NANOSECONDS.timedWait(monitor, delay)
                        }
                    }
                    @Suppress("UNREACHABLE_CODE") error("unreachable")
                }
                event.attempts++
                val outcome = if (System.nanoTime() - event.created >= TimeUnit.SECONDS.toNanos(28)) Outcome.RETRY
                    else transmit(event.bytes)
                // Slow disk cleanup must not hold the lifecycle monitor either.
                if (outcome != Outcome.RETRY) removeStored(event.path)
                synchronized(monitor) {
                    if (closed) continue
                    val retry = outcome == Outcome.RETRY && !event.replay && event.attempts < 3 &&
                        System.nanoTime() - event.created < TimeUnit.SECONDS.toNanos(25)
                    if (retry) event.ready = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(
                        (250L shl (event.attempts - 1)) + Random.nextLong(100)
                    ) else {
                        // Retain only transient failures for the next application launch.
                        event.result = outcome == Outcome.ACCEPTED
                        pending.remove(event)
                        monitor.notifyAll()
                    }
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            synchronized(monitor) {
                workerDone = true
                pending.forEach { it.result = false }
                pending.clear()
                monitor.notifyAll()
            }
            releaseIfFinished()
        }
    }

    private enum class Outcome { ACCEPTED, RETRY, TERMINAL }

    private fun transmit(bytes: ByteArray, attempt: UnhandledAttempt? = null): Outcome {
        var response: HttpResponse<java.io.InputStream>? = null
        var future: CompletableFuture<HttpResponse<java.io.InputStream>>? = null
        try {
            val remaining = if (attempt == null) TimeUnit.SECONDS.toNanos(2) else attempt.deadline - System.nanoTime()
            if (remaining <= 0) return Outcome.RETRY
            val request = HttpRequest.newBuilder(config.endpoint).timeout(JavaDuration.ofNanos(remaining))
                .header("X-ApiKey", apiKey).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(bytes)).build()
            // Claim permission immediately before invoking transport, never after late extraction.
            // Close/expiry after this claim can cancel but cannot recall transmitted bytes.
            if (!mayStart(attempt)) return Outcome.RETRY
            future = http.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream())
            requests.add(future)
            // A body handed off after cancellation must still be closed.
            if (synchronized(monitor) { closed }) { future.cancel(true); return Outcome.RETRY }
            val wait = if (attempt == null) remaining else attempt.deadline - System.nanoTime()
            if (wait <= 0) return Outcome.RETRY
            response = future.get(wait, TimeUnit.NANOSECONDS)
            val status = response.statusCode()
            val outcome = when (status) {
                201, 202 -> Outcome.ACCEPTED
                in 500..599, 408 -> Outcome.RETRY
                else -> Outcome.TERMINAL
            }
            if (outcome != Outcome.ACCEPTED) {
                diagnostic("Delivery not confirmed: HTTP $status (${if (outcome == Outcome.RETRY) "retryable" else "terminal"})")
            }
            return outcome
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return Outcome.RETRY
        } catch (_: Exception) {
            diagnostic("Delivery not confirmed: transport failure")
            return Outcome.RETRY
        } finally {
            // Always register ownership cleanup before cancellation, even if get() timed out
            // just as response headers completed. No body content is needed by this SDK.
            future?.whenComplete { late, _ ->
                if (late != null) try { late.body().close() } catch (_: Exception) { diagnostic("Response cleanup failed") }
            }
            future?.cancel(true)
            if (future != null) requests.remove(future)
            try { response?.body()?.close() } catch (_: Exception) { diagnostic("Response cleanup failed") }
        }
    }

    private fun captureUnhandled(error: Throwable) {
        val capturedAt = java.time.Instant.now()
        val attempt = UnhandledAttempt()
        synchronized(monitor) { if (closed || hookAttempt != null) return; hookAttempt = attempt }
        try {
            val job = crashExecutor.submit {
                try {
                    synchronized(monitor) {
                        if (!mayStart(attempt) || hookAttempt !== attempt) return@submit
                        attempt.started = true
                    }
                    val bytes = payload.encode(error, ReportContext(), capturedAt)
                    if (!mayStart(attempt)) return@submit
                    val path = try { spool?.save(bytes) } catch (_: Exception) {
                        diagnostic("Unhandled persistence failed; attempting volatile delivery")
                        null
                    }
                    val outcome = transmit(bytes, attempt)
                    if (outcome != Outcome.RETRY) removeStored(path)
                } catch (_: Exception) { diagnostic("Unhandled report not confirmed") }
                finally {
                    synchronized(monitor) { if (hookAttempt === attempt) hookAttempt = null }
                    releaseIfFinished()
                }
            }
            try { job.get(maxOf(0, attempt.deadline - System.nanoTime()), TimeUnit.NANOSECONDS) }
            catch (_: InterruptedException) { Thread.currentThread().interrupt() }
            catch (_: Exception) { /* No application diagnostic callback on the failing thread. */ }
            finally {
                synchronized(monitor) {
                    attempt.expired = true
                    // A cancelled queued callable never enters its finally. A running one owns
                    // its slot until actual return, even if cancellation says it is done.
                    if (!attempt.started && hookAttempt === attempt) hookAttempt = null
                }
                job.cancel(true)
                releaseIfFinished()
            }
        } catch (_: Exception) {
            synchronized(monitor) { if (hookAttempt === attempt) hookAttempt = null }
            releaseIfFinished()
        }
    }

    private fun mayStart(attempt: UnhandledAttempt?): Boolean = synchronized(monitor) {
        !closed && (attempt == null || (!attempt.expired && System.nanoTime() < attempt.deadline))
    }

    private fun removeStored(path: Path?) {
        if (path != null) try { spool?.remove(path) } catch (_: Exception) {
            diagnostic("Stored report cleanup failed; replay may duplicate")
        }
    }

    private fun releaseIfFinished() {
        val finished = synchronized(monitor) {
            if (closed && closeActionsFinished && workerDone && hookAttempt == null && preparing == 0 && !cleanupStarted) {
                cleanupStarted = true
                true
            } else false
        }
        if (finished) {
            sdkThread("raygun-cleanup") {
                var succeeded = false
                try { spool?.close(); succeeded = true }
                catch (_: Exception) { diagnostic("Persistence cleanup failed") }
                synchronized(hookOwnership) { if (owner === this) owner = null }
                synchronized(monitor) {
                    cleanupSucceeded = succeeded
                    cleanupFinished = true
                    monitor.notifyAll()
                }
            }.start()
        }
    }

    private fun diagnostic(message: String) {
        if (diagnosing.get() == true) return
        diagnosing.set(true)
        try { config.onDiagnostic?.invoke(message) }
        catch (_: InterruptedException) {
            // Restore application-caller interruption without letting an application
            // logging failure permanently stop the SDK's delivery or cleanup workers.
            if (sdkWorker.get() != true) Thread.currentThread().interrupt()
        }
        catch (_: Exception) { /* A diagnostic must not replace the report outcome. */ }
        finally { diagnosing.remove() }
    }

    internal companion object {
        private val hookOwnership = Any()
        private val sdkWorker = ThreadLocal<Boolean>()
        private var owner: RaygunClient? = null
        fun create(apiKey: String, config: ClientBuilder): RaygunClient = RaygunClient(apiKey, ClientConfig(config), config.defaults)
    }
}

public fun RaygunClient(apiKey: String, configure: ClientBuilder.() -> Unit = {}): RaygunClient {
    require(apiKey.isNotBlank() && '\r' !in apiKey && '\n' !in apiKey) { "A valid API key is required" }
    val config = ClientBuilder().apply(configure)
    require(config.release == null || config.release!!.isNotBlank())
    val endpoint = config.endpoint
    require(endpoint.userInfo == null && endpoint.fragment == null && endpoint.query == null)
    require(endpoint.host != null && (endpoint.scheme == "https" ||
        (endpoint.scheme == "http" && endpoint.host in setOf("localhost", "127.0.0.1", "[::1]")))) {
        "Endpoint must use HTTPS (loopback HTTP is allowed for tests)"
    }
    try { HttpRequest.newBuilder(endpoint).header("X-ApiKey", apiKey) }
    catch (_: IllegalArgumentException) {
        // Validate before storage/hook ownership; JDK header errors can include the key.
        throw IllegalArgumentException("A valid API key is required")
    }
    return RaygunClient.create(apiKey, config)
}

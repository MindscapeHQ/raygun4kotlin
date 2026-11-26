package com.raygun.kotlin.ktor

import com.raygun.kotlin.CaptureResult
import com.raygun.kotlin.RaygunClient
import com.raygun.kotlin.ReportContext
import com.raygun.kotlin.RequestData
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.httpMethod
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext

/**
 * Reports at an application-owned Ktor exception boundary without owning HTTP responses or [client].
 * Share one instance across requests. At most [maxInFlight] captures can be preparing or dispatched;
 * excess calls reject immediately rather than queueing suspended requests. Default: 8.
 *
 * This is not an automatic exception observer. Call it once from a selected StatusPages handler;
 * expected/recovered failures need not be reported. Stop/drain the server before flushing and
 * closing the client. The reporter owns no background scope, executor, or shutdown hook.
 */
public class RaygunKtorReporter(
    private val client: RaygunClient,
    maxInFlight: Int = 8,
) {
    private val permits = Semaphore(maxInFlight)

    /**
     * Snapshots the request method and event time, then captures on [Dispatchers.IO].
     * No URL/path, query, headers, body, cookies, IP, or user identity is collected automatically.
     * [configure] runs on IO: capture any allowed request-scoped values before calling this method,
     * and use only owned values in the callback, not a live [ApplicationCall] or thread-local state.
     * It can override the snapshotted request/time just like an ordinary core capture callback.
     *
     * Returns core admission, not remote acceptance. Ordinary reporting exceptions reject without
     * replacing application response handling; JVM errors are not contained. Supplied cancellation
     * failures, caller-job cancellation and cancellation escaping core capture propagate. The core
     * still contains projection/filter exceptions as rejection, including a filter's locally thrown
     * cancellation while the caller job remains active. Cancellation can race with admission:
     * do not retry on cancellation assuming no report was admitted. Bounded concurrency does not
     * impose a hard deadline on application callbacks, throwable accessors, or disk I/O.
     */
    public suspend fun capture(
        call: ApplicationCall,
        failure: Throwable,
        configure: ReportContext.() -> Unit = {},
    ): CaptureResult {
        if (failure is CancellationException) throw failure
        currentCoroutineContext().ensureActive()
        if (!permits.tryAcquire()) return CaptureResult.REJECTED
        try {
            val method = call.request.httpMethod.value.take(16)
            val capturedAt = Instant.now()
            return withContext(Dispatchers.IO) {
                currentCoroutineContext().ensureActive()
                client.capture(failure) {
                    request = RequestData(httpMethod = method)
                    occurredOn = capturedAt
                    configure()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            return CaptureResult.REJECTED
        } finally {
            permits.release()
        }
    }
}

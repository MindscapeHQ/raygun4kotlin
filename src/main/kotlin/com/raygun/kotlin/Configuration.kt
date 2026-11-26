package com.raygun.kotlin

import java.net.URI
import java.nio.file.Path
import java.time.Instant

/** Admission is not a promise of remote acceptance, durability, or dashboard visibility. */
public enum class CaptureResult { ACCEPTED, IGNORED, REJECTED }

public class ClientBuilder internal constructor() {
    public var release: String? = null
    public var captureUnhandledExceptions: Boolean = false
    public var includeExceptionMessages: Boolean = true
    public var includeSourceFileNames: Boolean = true
    /** HTTPS only, except loopback HTTP for development fixtures. Redirects are never followed. */
    public var endpoint: URI = URI("https://api.raygun.com/entries")
    /** Opt-in private directory; sanitize before storage. One active client owns a directory. */
    public var persistenceDirectory: Path? = null
    /** Manual reports only: return the event/replacement to continue, or null to ignore. */
    public var beforeManualSend: ((ManualEvent) -> ManualEvent?)? = null
    /** Logging only; do not block. Same-thread capture back into this client is rejected. */
    public var onDiagnostic: ((String) -> Unit)? = null
    internal val defaults = ReportContext()
    public fun defaultContext(configure: ReportContext.() -> Unit) { defaults.configure() }
}

/** Per-report builder. Values are copied at capture, never reflected or automatically collected. */
public class ReportContext internal constructor() {
    internal var userAssigned = false
    public var userId: String?
        get() = user?.identifier
        set(value) { user = value?.let { RaygunUser(it) } }
    public var user: RaygunUser? = null
        set(value) { field = value; userAssigned = true }
    public var customData: Map<String, Any?> = emptyMap()
    public var errorData: Map<String, Any?> = emptyMap()
    public var groupingKey: String? = null
    public var machineName: String? = null
    public var request: RequestData? = null
    public var responseStatusCode: Int? = null
    /** Explicit response context, not a description of the ingestion outcome. */
    public var responseStatusDescription: String? = null
    /** Explicit typed environment fields; no automatic host/device collection. */
    public var environment: EnvironmentData? = null
    public var breadcrumbs: List<Breadcrumb> = emptyList()
    /** Useful for an explicitly supplied historical event; defaults to capture time in UTC. */
    public var occurredOn: Instant? = null
    internal val tags = linkedSetOf<String>()
    public fun tag(value: String) { tags.add(value) }
}

public class RaygunUser(
    public val identifier: String,
    public val isAnonymous: Boolean? = null,
    public val email: String? = null,
    public val fullName: String? = null,
    public val firstName: String? = null,
    public val uuid: String? = null,
)

public class RequestData(
    public val hostName: String? = null,
    public val url: String? = null,
    public val httpMethod: String? = null,
    public val ipAddress: String? = null,
    public val queryString: Map<String, Any?> = emptyMap(),
    public val form: Map<String, Any?> = emptyMap(),
    public val headers: Map<String, Any?> = emptyMap(),
    public val rawData: String? = null,
)

public class Breadcrumb(
    public val timeStamp: Instant = Instant.now(),
    public val level: String? = null,
    public val type: String? = null,
    public val category: String? = null,
    public val message: String? = null,
    public val className: String? = null,
    public val methodName: String? = null,
    public val lineNumber: Int? = null,
    public val customData: Map<String, Any?> = emptyMap(),
)

/** Explicit imported/manual error. Supports per-cause data and columns absent from JVM Throwable. */
public class ErrorInfo(
    public val className: String,
    public val message: String? = null,
    public val stackTrace: List<StackFrame> = emptyList(),
    public val data: Map<String, Any?> = emptyMap(),
    public val innerError: ErrorInfo? = null,
)

public class StackFrame(
    public val className: String? = null,
    public val methodName: String? = null,
    public val fileName: String? = null,
    public val lineNumber: Int? = null,
    public val columnNumber: Int? = null,
)

internal class ClientConfig(builder: ClientBuilder) {
    val release = builder.release
    val captureUnhandledExceptions = builder.captureUnhandledExceptions
    val includeExceptionMessages = builder.includeExceptionMessages
    val includeSourceFileNames = builder.includeSourceFileNames
    val endpoint = builder.endpoint
    val persistenceDirectory = builder.persistenceDirectory
    val beforeManualSend = builder.beforeManualSend
    val onDiagnostic = builder.onDiagnostic
}

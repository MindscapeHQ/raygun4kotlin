package com.raygun.kotlin

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.time.Instant
import java.util.Collections

/**
 * A bounded, privacy-filtered manual report, without a live Throwable or application objects.
 * Return this event to continue, null to ignore, or a replacement from [withError] or [withContext].
 * Replacements are validated and the receiving client's privacy policy is applied again.
 */
public class ManualEvent private constructor(
    root: JsonObject,
    private val includeExceptionMessages: Boolean,
    private val includeSourceFileNames: Boolean,
    baseError: JsonObject,
    contextErrorData: JsonObject,
) {
    private val root = root.deepCopy()
    private val baseError = baseError.deepCopy()
    private val contextErrorData = contextErrorData.deepCopy()
    public val occurredOn: Instant get() = Instant.parse(root["occurredOn"].asString)
    public val error: ErrorInfo get() = snapshotError(root.getAsJsonObject("details").getAsJsonObject("error"))
    public val context: ReportSnapshot get() = ReportSnapshot.create(root.getAsJsonObject("details"))

    /** Replace the error without changing occurrence time or explicit context. */
    public fun withError(error: ErrorInfo): ManualEvent = transformer().replaceError(this, error)

    /**
     * Replace optional context, not merge it with defaults. Unspecified fields are removed.
     * The error, application version and SDK identity remain unchanged. A supplied occurrence
     * time replaces the original; otherwise the original occurrence time is preserved.
     */
    public fun withContext(configure: ReportContext.() -> Unit): ManualEvent =
        transformer().replaceContext(this, ReportContext().apply(configure))

    @JvmSynthetic internal fun ownedRoot(): JsonObject = root.deepCopy()
    @JvmSynthetic internal fun ownedBaseError(): JsonObject = baseError.deepCopy()
    @JvmSynthetic internal fun ownedContextErrorData(): JsonObject = contextErrorData.deepCopy()

    // Retained events own only JSON values and privacy flags, never client callbacks or defaults.
    private fun transformer(): Payload = Payload(null, includeExceptionMessages, includeSourceFileNames, ReportContext())

    internal companion object {
        @JvmSynthetic fun create(root: JsonObject, messages: Boolean, files: Boolean, baseError: JsonObject, data: JsonObject): ManualEvent =
            ManualEvent(root, messages, files, baseError, data)
    }
}

/** Read-only context projected from an owned event. Containers cannot mutate the event. */
public class ReportSnapshot private constructor(private val details: JsonObject) {
    public val tags: List<String> get() = Collections.unmodifiableList(
        details.getAsJsonArray("tags")?.map { it.asString } ?: emptyList(),
    )
    public val customData: Map<String, Any?> get() = snapshotObject(details.getAsJsonObject("userCustomData"))
    public val user: RaygunUser? get() = details.getAsJsonObject("user")?.let {
        RaygunUser(it["identifier"].asString, it["isAnonymous"]?.asBoolean,
            it.string("email"), it.string("fullName"), it.string("firstName"), it.string("uuid"))
    }
    public val groupingKey: String? get() = details.string("groupingKey")
    public val machineName: String? get() = details.string("machineName")
    public val responseStatusCode: Int? get() = details.getAsJsonObject("response")?.get("statusCode")?.asInt
    public val responseStatusDescription: String? get() = details.getAsJsonObject("response")?.string("statusDescription")
    public val request: RequestData? get() = details.getAsJsonObject("request")?.let {
        RequestData(it.string("hostName"), it.string("url"), it.string("httpMethod"), it.string("iPAddress"),
            snapshotObject(it.getAsJsonObject("queryString")), snapshotObject(it.getAsJsonObject("form")),
            snapshotObject(it.getAsJsonObject("headers")), it.string("rawData"))
    }
    /** Explicit wire-key environment values; configure typed fields through EnvironmentData. */
    public val environment: Map<String, Any?> get() = snapshotObject(details.getAsJsonObject("environment"))
    public val breadcrumbs: List<Breadcrumb> get() = Collections.unmodifiableList(
        details.getAsJsonArray("breadcrumbs")?.map {
            val b = it.asJsonObject
            Breadcrumb(Instant.ofEpochMilli(b["timeStamp"].asLong), b.string("level"), b.string("type"),
                b.string("category"), b.string("message"), b.string("className"), b.string("methodName"),
                b["lineNumber"]?.asInt, snapshotObject(b.getAsJsonObject("customData")))
        } ?: emptyList(),
    )

    internal companion object {
        @JvmSynthetic fun create(details: JsonObject): ReportSnapshot = ReportSnapshot(details)
    }
}

private fun JsonObject.string(name: String): String? = get(name)?.asString

private fun snapshotError(error: JsonObject): ErrorInfo = ErrorInfo(
    error["className"].asString, error.string("message"),
    Collections.unmodifiableList(error.getAsJsonArray("stackTrace").map {
        val f = it.asJsonObject
        StackFrame(f.string("className"), f.string("methodName"), f.string("fileName"),
            f["lineNumber"]?.asInt, f["columnNumber"]?.asInt)
    }), snapshotObject(error.getAsJsonObject("data")), error.getAsJsonObject("innerError")?.let(::snapshotError),
)

private fun snapshotObject(value: JsonObject?): Map<String, Any?> = Collections.unmodifiableMap(
    value?.entrySet()?.associate { (key, item) -> key to snapshotValue(item) } ?: emptyMap(),
)

private fun snapshotValue(value: JsonElement): Any? = when {
    value.isJsonNull -> null
    value.isJsonObject -> snapshotObject(value.asJsonObject)
    value.isJsonArray -> Collections.unmodifiableList(value.asJsonArray.map(::snapshotValue))
    value.asJsonPrimitive.isBoolean -> value.asBoolean
    value.asJsonPrimitive.isNumber -> value.asNumber
    else -> value.asString
}

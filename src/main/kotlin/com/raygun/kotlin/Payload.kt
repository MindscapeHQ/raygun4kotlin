package com.raygun.kotlin

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.stream.JsonWriter
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.nio.charset.CodingErrorAction
import java.time.Instant
import java.util.IdentityHashMap

internal const val MAX_BYTES = 120_000
private val payloadJson = GsonBuilder().serializeNulls().disableHtmlEscaping().create()

internal class Payload(
    private val release: String?,
    private val includeExceptionMessages: Boolean,
    private val includeSourceFileNames: Boolean,
    defaults: ReportContext,
) {
    constructor(config: ClientConfig, defaults: ReportContext) : this(
        config.release, config.includeExceptionMessages, config.includeSourceFileNames, defaults,
    )
    // Snapshot mutable application containers before starting workers or publishing the hook.
    private val defaults = context(defaults).also { serialize(it) }

    fun encode(error: Throwable, report: ReportContext, capturedAt: Instant): ByteArray =
        encode(prepare(error, report, capturedAt))

    fun prepare(error: Throwable, report: ReportContext, capturedAt: Instant): ManualEvent =
        envelope(throwable(error, IdentityHashMap(), 0), report, capturedAt)

    fun prepare(error: ErrorInfo, report: ReportContext, capturedAt: Instant): ManualEvent =
        envelope(explicitError(error, 0), report, capturedAt)

    fun replaceError(event: ManualEvent, error: ErrorInfo): ManualEvent {
        val root = event.ownedRoot()
        val baseError = explicitError(error, 0)
        val data = event.ownedContextErrorData()
        root.getAsJsonObject("details").add("error", withContextData(baseError, data))
        return checkedEvent(root, baseError, data)
    }

    fun replaceContext(event: ManualEvent, report: ReportContext): ManualEvent {
        val root = event.ownedRoot()
        val details = root.getAsJsonObject("details")
        details.keySet().filter { it !in setOf("error", "client", "version") }.toList().forEach(details::remove)
        val replacement = context(report)
        val data = replacement.remove("data")?.asJsonObject ?: JsonObject()
        val baseError = event.ownedBaseError()
        details.add("error", withContextData(baseError, data))
        replacement.entrySet().forEach { (key, value) -> details.add(key, value) }
        report.occurredOn?.let { root.addProperty("occurredOn", it.toString()) }
        return checkedEvent(root, baseError, data)
    }

    private fun withContextData(baseError: JsonObject, data: JsonObject): JsonObject = baseError.deepCopy().apply {
        val merged = getAsJsonObject("data") ?: JsonObject()
        data.entrySet().forEach { (key, value) -> merged.add(key, value) }
        if (merged.size() > 0) add("data", merged)
    }

    fun encode(event: ManualEvent): ByteArray {
        val root = event.ownedRoot()
        fun applyPrivacy(error: JsonObject) {
            if (!includeExceptionMessages) error.remove("message")
            if (!includeSourceFileNames) error.getAsJsonArray("stackTrace").forEach { it.asJsonObject.remove("fileName") }
            error.getAsJsonObject("innerError")?.let(::applyPrivacy)
        }
        applyPrivacy(root.getAsJsonObject("details").getAsJsonObject("error"))
        return serialize(root)
    }

    private fun checkedEvent(root: JsonObject, baseError: JsonObject, contextErrorData: JsonObject): ManualEvent {
        serialize(root) // Bound the owned event before exposing it to application callbacks.
        return ManualEvent.create(root, includeExceptionMessages, includeSourceFileNames, baseError, contextErrorData)
    }

    private fun serialize(root: JsonObject): ByteArray {
        val bytes = ByteArrayOutputStream()
        val limited = object : OutputStream() {
            override fun write(value: Int) {
                require(bytes.size() < MAX_BYTES)
                bytes.write(value)
            }
            override fun write(values: ByteArray, offset: Int, length: Int) {
                require(length <= MAX_BYTES - bytes.size())
                bytes.write(values, offset, length)
            }
        }
        // Reject malformed UTF-16 rather than silently changing values or object keys.
        val encoder = Charsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
        // Enforce the encoded-byte budget while writing, before materializing a large string.
        val writer = JsonWriter(OutputStreamWriter(limited, encoder))
        payloadJson.toJson(root, writer)
        writer.close() // Finish encoding, including a possible trailing unpaired surrogate.
        return bytes.toByteArray()
    }

    private fun envelope(errorObject: JsonObject, report: ReportContext, capturedAt: Instant): ManualEvent {
        val event = context(report)
        val details = defaults.deepCopy()
        for ((key, value) in event.entrySet()) details.add(key, value)
        val tags = JsonArray()
        val seen = linkedSetOf<String>()
        for (source in listOf(defaults, event)) source.getAsJsonArray("tags")?.forEach {
            if (seen.add(it.asString)) tags.add(it)
        }
        if (tags.size() > 0) details.add("tags", tags)
        for (name in listOf("userCustomData", "data")) {
            val merged = defaults.getAsJsonObject(name)?.deepCopy() ?: JsonObject()
            event.getAsJsonObject(name)?.entrySet()?.forEach { (key, value) -> merged.add(key, value) }
            if (merged.size() > 0) details.add(name, merged)
        }
        // A null assignment clears identity. A per-report structured user replaces defaults too.
        if (report.userAssigned && report.userId == null && report.user == null) details.remove("user")
        val contextData = details.remove("data")?.asJsonObject ?: JsonObject()
        details.add("error", withContextData(errorObject, contextData))
        release?.let { details.addProperty("version", it) }
        details.add("client", JsonObject().apply {
            addProperty("name", "raygun4Kotlin")
            addProperty("version", SDK_VERSION)
            addProperty("clientUrl", "https://github.com/MindscapeHQ/raygun4Kotlin")
        })
        val root = JsonObject().apply {
            addProperty("occurredOn", (report.occurredOn ?: capturedAt).toString())
            add("details", details)
        }
        return checkedEvent(root, errorObject, contextData)
    }

    private fun context(value: ReportContext): JsonObject = JsonObject().apply {
        value.userId?.let { require(it.isNotBlank()) }
        val user = value.user ?: value.userId?.let { RaygunUser(it) }
        user?.let { u ->
            require(u.identifier.isNotBlank())
            add("user", JsonObject().apply {
                addProperty("identifier", text(u.identifier))
                u.isAnonymous?.let { addProperty("isAnonymous", it) }
                field("email", u.email); field("fullName", u.fullName)
                field("firstName", u.firstName); field("uuid", u.uuid)
            })
        }
        if (value.tags.isNotEmpty()) add("tags", JsonArray().apply {
            value.tags.take(32).forEach { add(text(it, 256)) }
        })
        add("userCustomData", json(value.customData))
        add("data", json(value.errorData))
        value.groupingKey?.let { require(it.length in 1..100); addProperty("groupingKey", it) }
        field("machineName", value.machineName)
        if (value.responseStatusCode != null || value.responseStatusDescription != null) {
            add("response", JsonObject().apply {
                value.responseStatusCode?.let { status ->
                    require(status in 100..599)
                    addProperty("statusCode", status)
                }
                field("statusDescription", value.responseStatusDescription)
            })
        }
        value.request?.let { r -> add("request", JsonObject().apply {
            val contentType = (r.headers.entries.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value as? String)
                ?.substringBefore(';')?.trim()?.lowercase()
            require(r.form.isEmpty() || (r.httpMethod.equals("POST", ignoreCase = true) && contentType == "application/x-www-form-urlencoded"))
            require(r.rawData == null || (r.httpMethod != null && !r.httpMethod.equals("GET", ignoreCase = true) &&
                contentType != "text/html" && contentType != "application/x-www-form-urlencoded"))
            field("hostName", r.hostName); field("url", r.url); field("httpMethod", r.httpMethod)
            field("iPAddress", r.ipAddress)
            add("queryString", json(r.queryString))
            add("form", json(r.form, topLevelStringLimit = 256))
            add("headers", json(r.headers))
            r.rawData?.let { raw -> addProperty("rawData", utf8Prefix(raw, 4096)) }
        }) }
        value.environment?.let { environment ->
            val fields = environmentFields(environment)
            if (fields.isNotEmpty()) add("environment", json(fields))
        }
        if (value.breadcrumbs.isNotEmpty()) add("breadcrumbs", JsonArray().apply {
            value.breadcrumbs.takeLast(32).forEach { b -> add(JsonObject().apply {
                addProperty("timeStamp", b.timeStamp.toEpochMilli())
                field("level", b.level); field("type", b.type); field("category", b.category)
                field("message", b.message); field("className", b.className)
                field("methodName", b.methodName); b.lineNumber?.let { addProperty("lineNumber", it) }
                add("customData", json(b.customData))
            }) }
        })
    }

    private fun environmentFields(value: EnvironmentData): Map<String, Any?> {
        val fields = mapOf(
            "processorCount" to value.processorCount, "osVersion" to value.osVersion,
            "windowBoundsWidth" to value.windowBoundsWidth, "windowBoundsHeight" to value.windowBoundsHeight,
            "browser-Width" to value.browserWidth, "browser-Height" to value.browserHeight,
            "screen-Width" to value.screenWidth, "screen-Height" to value.screenHeight,
            "resolutionScale" to value.resolutionScale, "color-Depth" to value.colorDepth,
            "currentOrientation" to value.currentOrientation, "cpu" to value.cpu,
            "packageVersion" to value.packageVersion, "architecture" to value.architecture,
            "deviceManufacturer" to value.deviceManufacturer, "model" to value.model,
            "totalPhysicalMemory" to value.totalPhysicalMemory, "availablePhysicalMemory" to value.availablePhysicalMemory,
            "totalVirtualMemory" to value.totalVirtualMemory, "availableVirtualMemory" to value.availableVirtualMemory,
            "diskSpaceFree" to value.diskSpaceFree, "deviceName" to value.deviceName,
            "locale" to value.locale, "utcOffset" to value.utcOffset, "browser" to value.browser,
            "browserName" to value.browserName, "browser-Version" to value.browserVersion, "platform" to value.platform,
        ).filterValues { it != null }
        fields.forEach { (name, field) ->
            if (field is Number && name != "utcOffset") require(field.toDouble() >= 0)
        }
        value.diskSpaceFree?.forEach { require(it >= 0 && it.isFinite()) }
        return fields
    }

    private fun throwable(error: Throwable, seen: IdentityHashMap<Throwable, Boolean>, depth: Int): JsonObject {
        seen[error] = true
        return JsonObject().apply {
            addProperty("className", text(error.javaClass.name))
            if (includeExceptionMessages) error.message?.let { addProperty("message", text(it)) }
            add("stackTrace", JsonArray().apply {
                error.stackTrace.take(64).forEach { frame -> add(JsonObject().apply {
                    addProperty("className", text(frame.className))
                    addProperty("methodName", text(frame.methodName))
                    if (frame.lineNumber >= 0) addProperty("lineNumber", frame.lineNumber)
                    if (includeSourceFileNames) field("fileName", frame.fileName)
                }) }
            })
            error.cause?.let { cause ->
                if (depth < 7 && !seen.containsKey(cause)) add("innerError", throwable(cause, seen, depth + 1))
            }
        }
    }

    private fun explicitError(error: ErrorInfo, depth: Int): JsonObject = JsonObject().apply {
        require(error.className.isNotBlank())
        addProperty("className", text(error.className))
        if (includeExceptionMessages) field("message", error.message)
        if (error.data.isNotEmpty()) add("data", json(error.data))
        add("stackTrace", JsonArray().apply {
            error.stackTrace.take(64).forEach { frame -> add(JsonObject().apply {
                field("className", frame.className); field("methodName", frame.methodName)
                if (includeSourceFileNames) field("fileName", frame.fileName)
                frame.lineNumber?.let { require(it >= 0); addProperty("lineNumber", it) }
                frame.columnNumber?.let { require(it >= 0); addProperty("columnNumber", it) }
            }) }
        })
        if (depth < 7) error.innerError?.let { add("innerError", explicitError(it, depth + 1)) }
    }

    private fun JsonObject.field(name: String, value: String?) { value?.let { addProperty(name, text(it)) } }
}

internal fun text(value: String, limit: Int = 4096): String {
    val end = minOf(limit, value.length)
    val safe = if (end > 0 && end < value.length && value[end - 1].isHighSurrogate()) end - 1 else end
    return value.substring(0, safe)
}

internal fun utf8Prefix(value: String, bytes: Int): String {
    var end = 0
    var size = 0
    while (end < value.length) {
        val chars = Character.charCount(value.codePointAt(end))
        val next = value.substring(end, end + chars).toByteArray(Charsets.UTF_8).size
        if (size + next > bytes) break
        size += next
        end += chars
    }
    return value.substring(0, end)
}

/** Accepts JSON values without reflection; bounds root-map string values during traversal. */
internal fun json(value: Any?, topLevelStringLimit: Int = 4096): JsonElement {
    var nodes = 0
    var textUnits = 0
    val seen = IdentityHashMap<Any, Boolean>()
    fun boundedText(value: String, limit: Int = 4096): String {
        val result = text(value, limit)
        // UTF-16 units are a lower bound on this string's encoded JSON bytes. Reject
        // impossible payloads before copying a large intermediate context tree.
        require(result.length <= MAX_BYTES - textUnits)
        textUnits += result.length
        return result
    }
    fun encode(v: Any?, depth: Int): JsonElement {
        require(++nodes <= 2048 && depth <= 8)
        return when (v) {
            null -> JsonNull.INSTANCE
            is String -> JsonPrimitive(boundedText(v, if (depth == 1) topLevelStringLimit else 4096))
            is Boolean -> JsonPrimitive(v)
            is Byte, is Short, is Int, is Long -> JsonPrimitive(v as Number)
            is Float -> { require(v.isFinite()); JsonPrimitive(v) }
            is Double -> { require(v.isFinite()); JsonPrimitive(v) }
            is Map<*, *> -> {
                require(seen.put(v, true) == null)
                val result = JsonObject()
                v.forEach { (key, item) ->
                    require(key is String)
                    val name = boundedText(key, 256)
                    require(!result.has(name)) { "Object keys collide after truncation" }
                    result.add(name, encode(item, depth + 1))
                }
                seen.remove(v)
                result
            }
            is List<*> -> {
                require(seen.put(v, true) == null)
                val result = JsonArray()
                v.forEach { result.add(encode(it, depth + 1)) }
                seen.remove(v)
                result
            }
            else -> throw IllegalArgumentException("Only JSON-compatible values are supported")
        }
    }
    return encode(value, 0)
}

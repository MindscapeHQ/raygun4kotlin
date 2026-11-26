package com.raygun.kotlin

import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** Private, bounded, at-least-once replay; not an fsync/power-loss durability guarantee. */
internal class Spool(private val directory: Path, identity: String) : AutoCloseable {
    private val channel: FileChannel
    private val lock: java.nio.channels.FileLock
    private var closed = false

    init {
        require(!Files.isSymbolicLink(directory)) { "Persistence directory cannot be a symbolic link" }
        Files.createDirectories(directory)
        privatePermissions(directory, "rwx------")
        val lockPath = directory.resolve(".lock")
        require(!Files.isSymbolicLink(lockPath))
        channel = FileChannel.open(lockPath, CREATE, WRITE, NOFOLLOW_LINKS)
        try {
            privatePermissions(lockPath, "rw-------")
            lock = channel.tryLock() ?: error("Persistence directory is already in use")
            val owner = directory.resolve(".owner")
            val hash = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray())
                .joinToString("") { "%02x".format(it) }
            require(!Files.isSymbolicLink(owner))
            if (Files.exists(owner)) require(Files.size(owner) == 64L && Files.readString(owner) == hash) {
                "Persistence directory has a different endpoint, API key, or privacy policy; purge it explicitly first"
            } else {
                Files.newDirectoryStream(directory, "*.json").use {
                    require(!it.iterator().hasNext()) { "Reports without ownership metadata require explicit purge" }
                }
                Files.writeString(owner, hash, java.nio.file.StandardOpenOption.CREATE_NEW)
                privatePermissions(owner, "rw-------")
            }
        } catch (failure: Throwable) {
            channel.close()
            throw failure
        }
    }

    @Synchronized fun load(): List<Pair<Path, ByteArray>> {
        check(!closed)
        val result = mutableListOf<Pair<Path, ByteArray>>()
        Files.newDirectoryStream(directory).use { paths ->
            for (path in paths) {
                if (path.fileName.toString().endsWith(".tmp")) { Files.deleteIfExists(path); continue }
                if (!path.fileName.toString().endsWith(".json") || !Files.isRegularFile(path, NOFOLLOW_LINKS)) continue
                if (Files.size(path) !in 1..MAX_BYTES.toLong() ||
                    Files.getLastModifiedTime(path).toInstant().isBefore(Instant.now().minus(Duration.ofDays(7))) ||
                    result.size >= 64) {
                    Files.deleteIfExists(path)
                } else {
                    val bytes = Files.newInputStream(path, NOFOLLOW_LINKS).use { it.readNBytes(MAX_BYTES + 1) }
                    val valid = try {
                        require(bytes.size in 1..MAX_BYTES)
                        validateStoredReport(bytes)
                        true
                    } catch (_: Exception) { false }
                    if (valid) result.add(path to bytes) else Files.deleteIfExists(path)
                }
            }
        }
        return result
    }

    @Synchronized fun save(bytes: ByteArray): Path {
        check(!closed)
        Files.newDirectoryStream(directory, "*.json").use { require(it.count() < 64) { "Persistence capacity reached" } }
        val target = directory.resolve("${UUID.randomUUID()}.json")
        val temp = Files.createTempFile(directory, ".report-", ".tmp")
        try {
            privatePermissions(temp, "rw-------")
            Files.write(temp, bytes)
            // Fail rather than silently claim atomic storage on an unsupported filesystem.
            Files.move(temp, target, ATOMIC_MOVE)
            return target
        } finally { Files.deleteIfExists(temp) }
    }

    @Synchronized fun remove(path: Path) { if (!closed) Files.deleteIfExists(path) }

    @Synchronized override fun close() {
        if (closed) return
        closed = true
        try { lock.release() } finally { channel.close() }
    }
}

/** Strict, bounded validation precedes tree parsing; stored bytes are replayed unchanged. */
private fun validateStoredReport(bytes: ByteArray) {
    val source = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    JsonReader(StringReader(source)).use { reader ->
        reader.strictness = Strictness.STRICT
        var nodes = 0
        fun value(depth: Int) {
            require(depth <= 24 && ++nodes <= 64_000)
            when (reader.peek()) {
                JsonToken.BEGIN_OBJECT -> {
                    reader.beginObject()
                    val keys = hashSetOf<String>()
                    while (reader.hasNext()) {
                        val name = reader.nextName()
                        // Valid UTF-8 source can still contain malformed UTF-16 via JSON escapes.
                        name.encodeToByteArray(throwOnInvalidSequence = true)
                        require(keys.add(name))
                        value(depth + 1)
                    }
                    reader.endObject()
                }
                JsonToken.BEGIN_ARRAY -> {
                    reader.beginArray()
                    while (reader.hasNext()) value(depth + 1)
                    reader.endArray()
                }
                JsonToken.STRING -> reader.nextString().encodeToByteArray(throwOnInvalidSequence = true)
                JsonToken.NUMBER -> require(reader.nextString().toDouble().isFinite())
                JsonToken.BOOLEAN -> reader.nextBoolean()
                JsonToken.NULL -> reader.nextNull()
                else -> error("Invalid stored JSON")
            }
        }
        value(0)
        require(reader.peek() == JsonToken.END_DOCUMENT)
    }
    val root = JsonParser.parseString(source).asJsonObject
    require(root["occurredOn"].asJsonPrimitive.isString)
    Instant.parse(root["occurredOn"].asString)
    val error = root.getAsJsonObject("details").getAsJsonObject("error")
    require(error["className"].asJsonPrimitive.isString && error["className"].asString.isNotBlank())
    require(error["stackTrace"].isJsonArray)
}

private fun privatePermissions(path: Path, mode: String) {
    if (Files.getFileStore(path).supportsFileAttributeView("posix")) {
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(mode))
    }
}

/**
 * Deletes retained SDK reports and their identity binding before opting into replay again.
 * Stop/close clients first; this fails while another client still owns the directory.
 * In-flight or already accepted network requests cannot be recalled.
 */
public fun purgeStoredReports(directory: Path) {
    require(!Files.isSymbolicLink(directory))
    if (!Files.exists(directory)) return
    val lockPath = directory.resolve(".lock")
    require(!Files.isSymbolicLink(lockPath))
    FileChannel.open(lockPath, CREATE, WRITE, NOFOLLOW_LINKS).use { channel ->
        val lock = channel.tryLock() ?: error("Persistence directory is already in use")
        lock.use {
            Files.newDirectoryStream(directory).use { paths ->
                for (path in paths) {
                    val name = path.fileName.toString()
                    if (name == ".owner" || name.endsWith(".json") || name.endsWith(".tmp")) Files.deleteIfExists(path)
                }
            }
        }
    }
}

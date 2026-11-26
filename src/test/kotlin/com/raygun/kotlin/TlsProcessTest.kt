package com.raygun.kotlin

import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsParameters
import com.sun.net.httpserver.HttpsServer
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir

@Timeout(60)
class TlsProcessTest {
    @TempDir lateinit var directory: Path

    @Test fun `TLS accepts a trusted loopback certificate and rejects untrusted or wrong host`() {
        TlsProcessFixture.verify(
            Path.of(System.getProperty("java.home"), "bin", "java"), directory,
            checkNotNull(System.getProperty("raygun.test.classpath")),
        )
    }
}

/** Also runs against the packaged runtime, with packaged SDK/dependency JARs on its classpath. */
object TlsProcessFixture {
    @JvmStatic fun main(args: Array<String>) {
        if (args.firstOrNull() == "--verify-runtime") {
            require(args.size == 3)
            verify(Path.of(args[1]), Path.of(args[2]), System.getProperty("java.class.path"))
            return
        }
        require(args.size == 2)
        val endpoint = URI(args[0])
        require(endpoint.scheme == "https" && endpoint.host in setOf("127.0.0.1", "localhost"))
        RaygunClient("tls-fixture-dummy") { this.endpoint = endpoint }.use { client ->
            check(client.capture(ErrorInfo("TlsFixture")) == CaptureResult.ACCEPTED)
            check(client.flushBlocking(5.seconds) == args[1].toBooleanStrict())
            client.close()
            check(client.awaitClosed(3.seconds))
        }
        println("TLS_EXPECTATION_MET:${args[1]}")
    }

    fun verify(java: Path, directory: Path, classpath: String) {
        Files.createDirectories(directory)
        val store = directory.resolve("loopback.p12")
        val password = "synthetic-fixture-only"
        val keytool = Path.of(System.getProperty("java.home"), "bin", "keytool")
        val keyLog = directory.resolve("keytool.log")
        val generator = ProcessBuilder(keytool.toString(), "-genkeypair", "-alias", "loopback",
            "-keyalg", "EC", "-groupname", "secp256r1", "-sigalg", "SHA256withECDSA",
            "-dname", "CN=fixture.invalid", "-ext", "SAN=IP:127.0.0.1", "-validity", "2",
            "-storetype", "PKCS12", "-keystore", store.toString(), "-storepass", password,
            "-keypass", password, "-noprompt")
            .redirectErrorStream(true).redirectOutput(keyLog.toFile()).start()
        try {
            check(generator.waitFor(15, TimeUnit.SECONDS)) { "Certificate generation timed out" }
            check(generator.exitValue() == 0) { Files.readString(keyLog) }
        } finally { if (generator.isAlive) generator.destroyForcibly().waitFor(5, TimeUnit.SECONDS) }
        val keys = KeyStore.getInstance("PKCS12").apply {
            Files.newInputStream(store).use { load(it, password.toCharArray()) }
        }
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(keys, password.toCharArray())
        }
        val context = SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, null) }
        val executor = Executors.newCachedThreadPool { job -> Thread(job, "tls-fixture").apply { isDaemon = true } }
        val requests = CopyOnWriteArrayList<String>()
        val server = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = executor
        server.httpsConfigurator = object : HttpsConfigurator(context) {
            override fun configure(parameters: HttpsParameters) {
                parameters.setSSLParameters(context.defaultSSLParameters.apply { protocols = arrayOf("TLSv1.3") })
            }
        }
        server.createContext("/entries") { exchange ->
            exchange.use {
                check(it.requestMethod == "POST")
                check(it.requestHeaders.getFirst("X-ApiKey") == "tls-fixture-dummy")
                requests.add(it.requestBody.readBytes().toString(Charsets.UTF_8))
                it.sendResponseHeaders(202, -1)
            }
        }
        server.start()
        try {
            for (scenario in listOf("trusted", "untrusted", "wrong-host")) {
                val trusted = scenario != "untrusted"
                val accepted = scenario == "trusted"
                val host = if (scenario == "wrong-host") "localhost" else "127.0.0.1"
                val command = mutableListOf(java.toString(), "-Xmx64m", "-XX:-HeapDumpOnOutOfMemoryError")
                if (trusted) command.addAll(listOf("-Djavax.net.ssl.trustStore=$store",
                    "-Djavax.net.ssl.trustStorePassword=$password", "-Djavax.net.ssl.trustStoreType=PKCS12"))
                command.addAll(listOf("-cp", classpath, "com.raygun.kotlin.TlsProcessFixture",
                    "https://$host:${server.address.port}/entries", accepted.toString()))
                val log = directory.resolve("$scenario.log")
                val child = ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start()
                try {
                    check(child.waitFor(12, TimeUnit.SECONDS)) { "TLS child timed out: $scenario" }
                    val output = Files.readString(log)
                    check(child.exitValue() == 0 && "TLS_EXPECTATION_MET:$accepted" in output) { "$scenario: $output" }
                    check(requests.size == 1) { "$scenario: expected only the trusted request, got ${requests.size}" }
                    println("TLS $scenario: expected acceptance=$accepted; observed requests=${requests.size}")
                } finally { if (child.isAlive) child.destroyForcibly().waitFor(5, TimeUnit.SECONDS) }
            }
            check(requests.single().contains("TlsFixture"))
            println("PASS: TLS 1.3 EC certificate, trusted delivery, untrusted/wrong-host rejection")
        } finally { server.stop(0); executor.shutdownNow() }
    }
}

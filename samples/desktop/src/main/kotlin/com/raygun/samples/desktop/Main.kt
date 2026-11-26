package com.raygun.samples.desktop

import com.raygun.kotlin.CaptureResult
import com.raygun.samples.SampleEnvironment
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.awt.image.BufferedImage
import java.net.ConnectException
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JFrame
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.SwingUtilities
import kotlin.time.Duration.Companion.seconds

/** Both the UI and offscreen verifier call these actions; delivery work never runs on the EDT. */
private class Actions(private val environment: SampleEnvironment) : AutoCloseable {
    private val client = environment.client(unhandled = true)
    var flushed = false
        private set

    fun handled(): CaptureResult = client.capture(IllegalStateException("Synthetic desktop handled error")) {
        tag("desktop")
        customData = mapOf("scenario" to "handled-button")
    }

    fun background(): Thread = Thread({
        throw IllegalStateException("Synthetic desktop background error")
    }, "sample-background-worker").apply { start() }

    fun flush(): String {
        check(!SwingUtilities.isEventDispatchThread()) { "Flush must run off the EDT" }
        flushed = client.flushBlocking(5.seconds)
        return environment.deliverySummary(flushed)
    }

    override fun close() {
        check(!SwingUtilities.isEventDispatchThread()) { "Close must run off the EDT" }
        client.close()
        check(client.awaitClosed(5.seconds)) { "SDK ownership release exceeded five seconds" }
    }
}

/** The normal application and native verifier share this frame and its actual close listener. */
private class SampleWindow(private val actions: Actions, private val environment: SampleEnvironment) {
    val panel = SamplePanel(actions)
    val frame = JFrame("Raygun Kotlin/JVM sample")
    val shutdownFinished = CountDownLatch(1)
    var shutdownStarts = 0
        private set
    @Volatile var shutdownFailure: Throwable? = null
        private set

    init {
        check(SwingUtilities.isEventDispatchThread())
        frame.apply {
            defaultCloseOperation = JFrame.DO_NOTHING_ON_CLOSE
            contentPane = panel
            addWindowListener(object : WindowAdapter() {
                override fun windowClosing(event: WindowEvent) {
                    if (shutdownStarts != 0) return
                    shutdownStarts++
                    panel.handledButton.isEnabled = false
                    panel.backgroundButton.isEnabled = false
                    panel.status.text = "Flushing off the event dispatch thread…"
                    Thread({
                        try {
                            try { println(actions.flush()) } finally {
                                try { actions.close() } finally { environment.close() }
                            }
                        } catch (failure: Throwable) {
                            shutdownFailure = failure
                            System.err.println("Desktop shutdown failed: ${failure.javaClass.simpleName}")
                        } finally {
                            SwingUtilities.invokeLater {
                                try { dispose() } finally { shutdownFinished.countDown() }
                            }
                        }
                    }, "sample-shutdown").start()
                }
            })
            pack()
            setLocationRelativeTo(null)
            isVisible = true
        }
    }
}

private class SamplePanel(private val actions: Actions) : JPanel(BorderLayout(8, 16)) {
    val status = JLabel("Ready: synthetic errors only; admission is not delivery.")
    val handledButton = JButton("Capture handled error")
    val backgroundButton = JButton("Throw background error")
    var lastWorker: Thread? = null
        private set

    init {
        border = BorderFactory.createEmptyBorder(20, 20, 20, 20)
        preferredSize = Dimension(880, 180)
        add(JLabel("Raygun Kotlin/JVM — local dummy ingestion by default"), BorderLayout.NORTH)
        add(JPanel().apply { add(handledButton); add(backgroundButton) }, BorderLayout.CENTER)
        add(status, BorderLayout.SOUTH)
        handledButton.addActionListener {
            status.text = "Admission=${actions.handled()} (not delivery confirmation)."
        }
        backgroundButton.addActionListener {
            lastWorker = actions.background()
            status.text = "Background error launched; uncaught admission result is unavailable."
        }
    }

    fun render(path: Path) {
        check(SwingUtilities.isEventDispatchThread())
        setSize(preferredSize)
        doLayout()
        components.filterIsInstance<JPanel>().forEach { it.doLayout() }
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        image.createGraphics().let { graphics ->
            try { printAll(graphics) } finally { graphics.dispose() }
        }
        check(ImageIO.write(image, "png", path.toFile())) { "PNG writer unavailable" }
    }
}

private fun verify(output: Path) {
    Files.createDirectories(output)
    SampleEnvironment(false).use { environment ->
        Actions(environment).use { actions ->
            lateinit var panel: SamplePanel
            SwingUtilities.invokeAndWait {
                panel = SamplePanel(actions)
                panel.render(output.resolve("desktop-ready.png"))
                panel.handledButton.doClick()
                check(panel.status.text.contains("ACCEPTED")) { "Handled capture not accepted" }
                panel.render(output.resolve("desktop-handled.png"))
                panel.backgroundButton.doClick()
                panel.render(output.resolve("desktop-background.png"))
            }
            // Join the actual worker created by the button before flushing its capture.
            checkNotNull(panel.lastWorker).join()
            val delivery = actions.flush()
            check(environment.localRequests() == 2) { "Expected two local ingestion requests" }
            SwingUtilities.invokeAndWait {
                panel.status.text = delivery
                panel.render(output.resolve("desktop-flushed.png"))
            }
            println("Offscreen actions verified: handled admission ACCEPTED; two local requests; four PNG states.")
            println(delivery)
        }
    }
}

private fun requireLocalWindowVerification(args: Array<String>) {
    require(args.size == 2 && !args[1].startsWith("--")) {
        "Usage: --verify-window <explicit-output-directory> (local only; no additional arguments)"
    }
    require(System.getenv("RAYGUN_API_KEY") == null) {
        "Native verification rejects RAYGUN_API_KEY; unset it before running"
    }
    check(!GraphicsEnvironment.isHeadless()) {
        "Native verification requires a graphics display; use --verify for headless panel verification"
    }
}

/** A supervisor proves natural process exit as well as the child's in-process assertions. */
private fun verifyWindow(output: Path) {
    Files.createDirectories(output)
    val log = output.resolve("desktop-window-child.log")
    val child = ProcessBuilder(
        Path.of(System.getProperty("java.home"), "bin", "java").toString(),
        "-cp", System.getProperty("java.class.path"),
        "com.raygun.samples.desktop.MainKt", "--verify-window-child", output.toAbsolutePath().toString(),
    ).redirectErrorStream(true).redirectOutput(log.toFile()).start()
    try {
        check(child.waitFor(30, TimeUnit.SECONDS)) {
            "Native verification child did not exit within 30 seconds; see $log"
        }
        check(child.exitValue() == 0 && Files.readString(log).contains("NATIVE_WINDOW_VERIFIED")) {
            "Native verification child failed (exit=${child.exitValue()}); see $log"
        }
        println("Native window verified: both actions, two dummy reports, duplicate close protection, bounded off-EDT shutdown, SDK ownership release, disposal, ingestion closure, and natural child exit. Log: $log")
    } finally {
        if (child.isAlive) {
            child.destroyForcibly()
            check(child.waitFor(5, TimeUnit.SECONDS)) { "Could not terminate failed verification child" }
        }
    }
}

private fun verifyWindowChild(output: Path) {
    Files.createDirectories(output)
    val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
    val environment = SampleEnvironment(false)
    val ingestionAddress = checkNotNull(environment.localIngestionAddress())
    val actions = Actions(environment)
    lateinit var window: SampleWindow
    var windowCreated = false
    try {
        Socket().use { it.connect(ingestionAddress, 1_000) }
        SwingUtilities.invokeAndWait {
            window = SampleWindow(actions, environment)
            windowCreated = true
            check(window.frame.isShowing && window.frame.isDisplayable) { "Native frame was not shown" }
            window.panel.render(output.resolve("desktop-window-ready.png"))
            window.panel.handledButton.doClick()
            check(window.panel.status.text.contains("ACCEPTED")) { "Handled button was not accepted" }
            window.panel.backgroundButton.doClick()
        }
        checkNotNull(window.panel.lastWorker).let { worker ->
            worker.join(5_000)
            check(!worker.isAlive) { "Background button worker exceeded five seconds" }
        }
        SwingUtilities.invokeAndWait {
            window.panel.render(output.resolve("desktop-window-actions.png"))
            repeat(2) { window.frame.dispatchEvent(WindowEvent(window.frame, WindowEvent.WINDOW_CLOSING)) }
            check(window.shutdownStarts == 1) { "Duplicate close started multiple shutdowns" }
            check(!window.panel.handledButton.isEnabled && !window.panel.backgroundButton.isEnabled) {
                "Close did not disable both actions"
            }
            window.panel.render(output.resolve("desktop-window-closing.png"))
        }
        check(window.shutdownFinished.await(15, TimeUnit.SECONDS)) { "Window shutdown exceeded 15 seconds" }
        window.shutdownFailure?.let { throw IllegalStateException("Native shutdown failed", it) }
        check(actions.flushed) { "Bounded off-EDT flush failed" }
        check(environment.localRequests() == 2) { "Expected exactly two dummy loopback reports" }
        check(Thread.getDefaultUncaughtExceptionHandler() === previousHandler) { "SDK handler was not restored" }
        // A fresh unhandled-reporting client proves the previous SDK released its global ownership.
        Actions(environment).use { }
        SwingUtilities.invokeAndWait {
            check(!window.frame.isDisplayable && !window.frame.isShowing) { "Window was not disposed" }
            check(window.shutdownStarts == 1)
        }
        val listenerClosed = try {
            Socket().use { it.connect(ingestionAddress, 1_000) }
            false
        } catch (_: ConnectException) { true }
        check(listenerClosed) { "Local ingestion listener still accepts connections after shutdown" }
        println("NATIVE_WINDOW_VERIFIED: two requests; flush=true; SDK ownership released; frame disposed; ingestion listener refused connection")
    } finally {
        // Also clean up a failed assertion. The supervisor still rejects missing success or a hung child.
        try { actions.close() } finally {
            environment.close()
            if (windowCreated) SwingUtilities.invokeAndWait { window.frame.dispose() }
        }
    }
}

fun main(args: Array<String>) {
    if (args.firstOrNull() in setOf("--verify-window", "--verify-window-child")) {
        requireLocalWindowVerification(args)
        if (args[0] == "--verify-window") verifyWindow(Path.of(args[1]))
        else verifyWindowChild(Path.of(args[1]))
        return
    }
    if (args.firstOrNull() == "--verify") {
        require(args.size == 2) { "Usage: --verify <explicit-output-directory> (local only)" }
        System.setProperty("java.awt.headless", "true")
        verify(Path.of(args[1]))
        return
    }
    require(args.all { it == "--live" }) { "Usage: [--live] | --verify <output-directory> | --verify-window <output-directory>" }
    check(!GraphicsEnvironment.isHeadless()) { "Use --verify <output-directory> in headless environments" }
    val environment = SampleEnvironment("--live" in args)
    val actions = Actions(environment)
    SwingUtilities.invokeLater {
        SampleWindow(actions, environment)
    }
}

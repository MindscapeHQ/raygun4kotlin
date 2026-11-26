# JVM desktop exception-reporting boundaries

Research date: **25 November 2026**. User-confirmed scope: **Kotlin/JVM first, manual and unhandled reporting, and eventual KMP**. This note evaluates the **agent-proposed, provisional JDK 17+ / built-in HTTP / no mandatory coroutine dependency baseline**; those runtime and dependency choices are not user-confirmed requirements. This note does not change earlier compatibility notes, define the provider's JVM-hook implementation, or promise native crash collection. Examples use an application-supplied `report: (Throwable) -> Unit`; this stands for the eventual bounded, nonthrowing reporting entry point, not an implemented API.

Evidence pins: OpenJDK **17.0.17**, JavaFX **17.0.17+1**, Compose Desktop implementation **1.9.0**, independently inspected Skiko **0.9.30**, and kotlinx.coroutines **1.10.2**. These are reproducible implementation samples, **not a claim that these are today's latest toolkit releases or that this Compose tag resolves that Skiko version**. Current packaging documentation is dated 24 November 2026; runtime conclusions below remain explicitly version-scoped.

## 1. Which desktop exceptions reach JVM handlers, and which require explicit integration?

### Takeaway

Offer manual reporting plus ordinary JVM unhandled integration, but describe desktop coverage by **exception ownership**, not by a list of UI brands. Toolkit dispatch can invoke a thread handler without terminating the UI thread; other failures are retained, consumed, or logged before any JVM default handler can see them.

### Cited Findings

#### Swing / AWT on OpenJDK 17.0.17

- The EDT catches ordinary dispatch `Throwable` and explicitly invokes its own `getUncaughtExceptionHandler().uncaughtException(this, e)`. `ThreadDeath` and interruption take separate paths. This is a dispatch-loop callback, not evidence that the process is exiting. Source: [EventDispatchThread.java, lines 181–223](https://github.com/openjdk/jdk17u/blob/30ef840c3736270330fc0a26849c2456406facfe/src/java.desktop/share/classes/java/awt/EventDispatchThread.java#L181-L223).
- `invokeAndWait` is a different ownership boundary: its invocation event catches and retains the thrown object; the calling thread receives an `InvocationTargetException`. A caller that handles or ignores this exception prevents it becoming an unhandled EDT report. Sources: [InvocationEvent.java, lines 304–322](https://github.com/openjdk/jdk17u/blob/30ef840c3736270330fc0a26849c2456406facfe/src/java.desktop/share/classes/java/awt/event/InvocationEvent.java#L304-L322), [EventQueue.java, lines 1350–1372](https://github.com/openjdk/jdk17u/blob/30ef840c3736270330fc0a26849c2456406facfe/src/java.desktop/share/classes/java/awt/EventQueue.java#L1350-L1372), [public EventQueue API](https://docs.oracle.com/en/java/javase/17/docs/api/java.desktop/java/awt/EventQueue.html).
- `SwingWorker.doInBackground` failures are observable through `get()` as `ExecutionException`; `done()` runs on the EDT and its default implementation does nothing. Therefore a failure retained in an unexamined worker result is not equivalent to a thrown EDT event failure. Application seam: inspect `get()` in `done()`, report its cause once, and treat cancellation/interruption separately. Source: [SwingWorker JDK 17 API](https://docs.oracle.com/en/java/javase/17/docs/api/java.desktop/javax/swing/SwingWorker.html).

#### JavaFX 17

- The public `Application` contract forwards unhandled FX application-thread exceptions from event dispatch, animation timelines, and other application-thread code to that thread's handler. It separately specifies launcher failures: construction, `init`, `start`, and `stop` errors can make `Application.launch` throw `RuntimeException`. `init` runs on the launcher thread; `start` and `stop` run on the FX thread. Source: [Application Javadoc, Threading / launch / lifecycle](https://openjfx.io/javadoc/17/javafx.graphics/javafx/application/Application.html).
- The pinned launcher catches and stores constructor/init/start/stop failures rather than simply letting them escape each original thread. It subsequently wraps launch failures, subject to preloader error notification. Install reporting before launching if launch errors matter; observing only a handler installed in `start()` misses earlier construction/init failure. Sources: [LauncherImpl.java, lines 783–872](https://github.com/openjdk/jfx17u/blob/9f701b568e16f17e4456281a69eeb9e543037e54/modules/javafx.graphics/src/main/java/com/sun/javafx/application/LauncherImpl.java#L783-L872), [lines 875–908](https://github.com/openjdk/jfx17u/blob/9f701b568e16f17e4456281a69eeb9e543037e54/modules/javafx.graphics/src/main/java/com/sun/javafx/application/LauncherImpl.java#L875-L908).
- This is not an “all JavaFX failures” promise. For example, the pinned `UploadingPainter` catches `Throwable`, marks rendering errored, and prints to stderr. A JVM handler cannot capture a throwable that this path consumes. Source: [UploadingPainter.java, lines 185–188](https://github.com/openjdk/jfx17u/blob/9f701b568e16f17e4456281a69eeb9e543037e54/modules/javafx.graphics/src/main/java/com/sun/javafx/tk/quantum/UploadingPainter.java#L185-L188).
- `javafx.concurrent.Task` exposes failure through its FAILED state, `exception`, and `onFailed` event, not through a blanket background-thread crash promise. Those observable properties and handlers belong to the FX application thread. Source: [Task Javadoc](https://openjfx.io/javadoc/17/javafx.graphics/javafx/concurrent/Task.html).

Minimal explicit **application-owned** JavaFX integration for a retained background failure:

```kotlin
// Existing JavaFX application; report must return promptly and must not throw.
fun observeFailure(task: javafx.concurrent.Task<*>, report: (Throwable) -> Unit) {
    task.addEventHandler(javafx.concurrent.WorkerStateEvent.WORKER_STATE_FAILED) {
        task.exception?.let(report)
    }
}
```

Using `addEventHandler` rather than replacing `onFailed` permits the application's existing property handler to remain. The example reports the retained task failure; it neither restarts the task nor reports normal cancellation. Observe at one owner boundary, not in both `call()` and this handler. This follows the [Task failure event/property contract](https://openjfx.io/javadoc/17/javafx.graphics/javafx/concurrent/Task.html); it is not a claim of full JavaFX coverage.

#### Compose Desktop 1.9.0 / Skiko boundary

- There is an actual public, but **`ExperimentalComposeUiApi`**, integration seam: `LocalWindowExceptionHandlerFactory` / `WindowExceptionHandlerFactory`. Its documented purpose covers frame rendering, events, and background Compose operations, with handlers on the UI thread. In this pin, the default handler asynchronously schedules an error dialog and window-closing event, then rethrows the original throwable. A decorator that reports and then delegates may consequently produce both an explicit report and an eventual JVM-handler report. Source: [WindowExceptionHandlerFactory.desktop.kt, lines 10–44](https://github.com/JetBrains/compose-multiplatform-core/blob/4825aaa600fc00a1382201fef7599d6a3355c3c5/compose/ui/ui/src/desktopMain/kotlin/androidx/compose/ui/window/WindowExceptionHandlerFactory.desktop.kt#L10-L44).
- The pinned Compose container installs its own coroutine exception context, routing its handler to the window handler or throwing when none is present. Scene event/render mediation likewise forwards caught failures to the configured window handler. These are concrete toolkit-owned paths, not a reason to assume an arbitrary application `CoroutineExceptionHandler` overrides all Compose work. Sources: [ComposeContainer, lines 144–151](https://github.com/JetBrains/compose-multiplatform-core/blob/4825aaa600fc00a1382201fef7599d6a3355c3c5/compose/ui/ui/src/desktopMain/kotlin/androidx/compose/ui/scene/ComposeContainer.desktop.kt#L144-L151), [lines 536–540](https://github.com/JetBrains/compose-multiplatform-core/blob/4825aaa600fc00a1382201fef7599d6a3355c3c5/compose/ui/ui/src/desktopMain/kotlin/androidx/compose/ui/scene/ComposeContainer.desktop.kt#L536-L540), [ComposeSceneMediator, around lines 380–387](https://github.com/JetBrains/compose-multiplatform-core/blob/4825aaa600fc00a1382201fef7599d6a3355c3c5/compose/ui/ui/src/desktopMain/kotlin/androidx/compose/ui/scene/ComposeSceneMediator.desktop.kt#L380-L387).
- In independently inspected Skiko 0.9.30, `inDrawScope` ignores `CancellationException`; it catches `RenderException`, logs, and attempts another rendering API. Not all render failures escape to Compose or JVM handlers. Source: [SkiaLayer.awt.kt, lines 610–624](https://github.com/JetBrains/skiko/blob/9c46d5cc56edcd25581fe13abae30b33a061dd37/skiko/src/awtMain/kotlin/org/jetbrains/skiko/SkiaLayer.awt.kt#L610-L624).
- Coroutine ownership remains material: children delegate failures to parents; supervised `launch` can use a root-style exception handler; `async` retains its own failure in `Deferred` (and can also fail a non-supervisor parent). Cancellation is not an ordinary uncaught error. A handler cannot recover the completed coroutine. Source: [kotlinx.coroutines 1.10.2 CoroutineExceptionHandler contract, lines 52–95](https://github.com/Kotlin/kotlinx.coroutines/blob/5f8900478a8e20c073145b1608fbc71fe3d7378b/kotlinx-coroutines-core/common/src/CoroutineExceptionHandler.kt#L52-L95).

Minimal **version-specific, application-owned** Compose integration example, choosing an explicit close-window policy instead of the default dialog-and-rethrow policy:

```kotlin
// In an existing Compose Desktop application; no provider toolkit dependency.
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@androidx.compose.runtime.Composable
fun ReportedWindows(report: (Throwable) -> Unit, content: @androidx.compose.runtime.Composable () -> Unit) {
    val factory = androidx.compose.ui.window.WindowExceptionHandlerFactory { window ->
        androidx.compose.ui.window.WindowExceptionHandler { failure ->
            report(failure)
            javax.swing.SwingUtilities.invokeLater {
                window.dispatchEvent(java.awt.event.WindowEvent(
                    window, java.awt.event.WindowEvent.WINDOW_CLOSING
                ))
            }
        }
    }
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.window.LocalWindowExceptionHandlerFactory provides factory,
        content = content
    )
}
```

Place this around the application's `Window` declarations, not only inside already-created window content; the pinned [SwingWindow creation/update path installs that factory's handler](https://github.com/JetBrains/compose-multiplatform-core/blob/4825aaa600fc00a1382201fef7599d6a3355c3c5/compose/ui/ui/src/desktopMain/kotlin/androidx/compose/ui/awt/SwingWindow.desktop.kt#L104-L125). It **intentionally consumes this callback after requesting window closure**: no default dialog/rethrow, no assurance that a corrupted composition can continue, and no assurance an application's close policy accepts the request. This is only appropriate when the application owns a reliable close-window policy. The [handler's own contract](https://github.com/JetBrains/compose-multiplatform-core/blob/4825aaa600fc00a1382201fef7599d6a3355c3c5/compose/ui/ui/src/skikoMain/kotlin/androidx/compose/ui/window/WindowExceptionHandler.kt#L9-L24) says nonfatal failures may be ignored but usually recommends rethrowing after observation. Preserve the default behavior instead only with a tested duplicate-report policy. This is illustrative consumer code derived from the [pinned factory seam/default policy](https://github.com/JetBrains/compose-multiplatform-core/blob/4825aaa600fc00a1382201fef7599d6a3355c3c5/compose/ui/ui/src/desktopMain/kotlin/androidx/compose/ui/window/WindowExceptionHandlerFactory.desktop.kt#L10-L44), not an SDK helper, compiled sample, or universal coroutine interception recipe.

### Inferences

- **Recommended launch coverage statement:** manually supplied JVM throwables, plus failures that actually reach the installed JVM handler chain; toolkit-specific retained/caught failures require application observation. Do not label every callback “process-fatal,” stop the shared reporter after one EDT failure, or force application termination. The EDT forwarding source above proves why thread-handler invocation alone is insufficient evidence of process death.
- Use existing public seams only: JVM handlers, SwingWorker completion observation, `invokeAndWait` caller catch, JavaFX Task failure events / explicit `Application.launch` boundary, and Compose's version-qualified window factory. Do not intercept stderr, patch toolkit internals, push a global EventQueue merely for coverage, or add mandatory Swing/JavaFX/Compose/coroutines dependencies to the provider.
- Prefer documented application snippets at launch. Reopen optional JavaFX/Compose integration modules only when confirmed customers repeatedly need the same adapter and its version matrix can be maintained; an experimental Compose hook should not become a mandatory core API dependency. A toolkit module would automate a documented seam, not extend coverage to consumed failures or native OS faults.
- For launch-boundary manual capture, either consume the exception under an application-owned exit policy or let the JVM handler own it. “Catch, report, rethrow” with global reporting can duplicate; any deduplication belongs in the separately designed hook/report policy, not in a proliferation of desktop adapters.
- Native graphics code being present does not make a JVM throwable reporter a signal/minidump collector. Skiko render exceptions translated into Kotlin/Java objects differ from native memory corruption that aborts the VM; the latter has no JVM-handler or shutdown-hook delivery guarantee ([Runtime abort contract](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/Runtime.html#addShutdownHook(java.lang.Thread))).

### Gaps

- Customer UI frameworks, versions, coroutine ownership, and existing handler policies are unknown. The implementation pins establish concrete cases, not a tested support matrix for every later release or vendor fork. Validate the actual Compose/Skiko dependency pair before publishing toolkit claims.
- The examples are research illustrations, not compiled/verified snippets. Root composition, in-window composition, event callbacks, `LaunchedEffect`, remembered scopes, user supervisors, and retained `Deferred` need distinct fixtures; this research does not claim one seam sees all of them.
- Raygun backend categorization, duplicate identity, symbolication, and native dump ingestion are outside this assignment. No OS-fault collection promise follows from these findings.

## 2. How should desktop lifetime, packaging, and shutdown affect reporting?

### Takeaway

Initialize before UI launch, and close at the application's actual end—not when a Swing launcher `main` returns. Prefer explicit bounded drain during an application-owned quit sequence; a JVM shutdown hook is only a short, best-effort fallback, never the UI lifecycle or a guaranteed network-delivery window.

### Cited Findings

- JVM normal shutdown occurs after the last non-daemon thread exits, or through `System.exit`. Hooks run concurrently in unspecified order; they should finish quickly, avoid UI interaction and dependence on services already shutting down, and can deadlock if they depend on the EDT. `halt` bypasses hooks; external termination/native abort provides no guarantee they run. Source: [JDK 17 Runtime: addShutdownHook / halt](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/Runtime.html#addShutdownHook(java.lang.Thread)).
- In the inspected JDK, EDT creation explicitly sets daemon false. AWT auto-shutdown tracks peers, native toolkit work, and busy dispatch threads; its blocker keeps AWT alive until its shutdown conditions hold. Returning from a Swing bootstrap `main` therefore does not mean “all windows are closed” or “reporter may be closed.” Sources: [EventQueue.java, EDT construction around lines 1110–1130](https://github.com/openjdk/jdk17u/blob/30ef840c3736270330fc0a26849c2456406facfe/src/java.desktop/share/classes/java/awt/EventQueue.java#L1110-L1130), [AWTAutoShutdown.java, lines 39–63](https://github.com/openjdk/jdk17u/blob/30ef840c3736270330fc0a26849c2456406facfe/src/java.desktop/share/classes/sun/awt/AWTAutoShutdown.java#L39-L63).
- JavaFX has an explicit lifecycle: `Platform.exit`, or closing the last window with implicit exit enabled, reaches `stop`; direct `System.exit` does not call `stop`. JavaFX must not be used after toolkit termination or from a shutdown hook. `launch` blocks until application exit. Source: [JavaFX 17 Application lifecycle and launch](https://openjfx.io/javadoc/17/javafx.graphics/javafx/application/Application.html).
- Compose 1.9.0 `application` defaults `exitProcessOnExit = true`, uses `runBlocking` around `awaitApplication`, then invokes `exitProcess(0)`. To execute code after normal application completion, explicitly select `exitProcessOnExit = false`; otherwise an ordinary post-call cleanup block is not a reliable normal-exit path. Source: [Application.desktop.kt, lines 99–121](https://github.com/JetBrains/compose-multiplatform-core/blob/4825aaa600fc00a1382201fef7599d6a3355c3c5/compose/ui/ui/src/desktopMain/kotlin/androidx/compose/ui/window/Application.desktop.kt#L99-L121).
- Compose desktop distributions are bundled JVM applications built using `jpackage`/`jlink`, not Kotlin/Native binaries. Necessary JDK modules must be included explicitly; `suggestModules` uses static `jdeps` and may be incomplete. `run` uses a full runtime, while `runDistributable` exercises the packaged image. Current documentation requires packaging JDK 17 or later. Source: [Native distributions, dated 24 November 2026](https://kotlinlang.org/docs/multiplatform/compose-native-distribution.html).

### Inferences

- **Ownership:** the application owns reporter lifetime. A Swing app should keep it in application scope and trigger finalization from its quit controller, not `use { SwingUtilities.invokeLater { ... } }`. JavaFX can coordinate quit before `Platform.exit`, with `stop` as final cleanup; avoid blocking FX shutdown on a network flush. Compose can use `application(exitProcessOnExit = false) { ... }` followed by an explicit deadline-limited drain on the returning launcher thread, then nonblocking close. A root exception still needs the launch/hook policy, not only normal-exit cleanup.
- **Shutdown order:** stop new application work, request bounded drain off the EDT/FX thread while services are still alive, then close the reporter and exit. A shutdown hook may perform an independent short fallback but must never wait for a UI callback, ask for consent, or wait indefinitely for DNS/network/disk. Do not make `close()` secretly flush without bound; a non-daemon owned worker can otherwise keep a supposedly closed desktop app alive. These are lifecycle recommendations derived from the Runtime/UI contracts, not a claim that Java HTTP cancellation stops all wire activity.
- **Packaging instruction if the provisional built-in HTTP baseline is adopted:** document `compose.desktop { application { nativeDistributions { modules("java.net.http") } } }` and test it in the produced image. Swing/Compose also need their UI runtime modules; modular JavaFX apps need their `javafx.*` modules and exports. Do not assume `java.net.http` is present just because local Gradle `run` worked. Missing-module linkage may prevent the reporter itself loading, so this cannot be “fixed” by its own error reporting. Sources: [Compose packaging](https://kotlinlang.org/docs/multiplatform/compose-native-distribution.html), [JavaFX module requirements](https://openjfx.io/javadoc/17/javafx.graphics/javafx/application/Application.html).

### Gaps

- Actual customer quit policies, tray-only modes, window hiding versus disposal, forced process-exit behavior, security/sandbox permissions, and packaged JDK vendors are unknown. Do not prescribe one lifecycle helper for all desktop apps.
- No builds, packaged images, network requests, or lifecycle runtime tests were performed. HTTP executor ownership, independently bounded unhandled lane, timeouts/cancellation, and JVM hook chaining are owned by the other design work; desktop integration must use those contracts, not invent a second sender.

## 3. Should desktop persistence ship at launch, and how can the boundaries be verified?

### Takeaway

Recommend **desktop spool as a focused follow-up**, not a prerequisite for the manual+unhandled JVM launch, unless a named launch customer requires offline/restart survival. If promoted to launch, require an explicitly configured application-private directory and consent-aware replay with bounded storage; do not turn this into a delivery framework or promise that enqueue means crash-durable delivery.

### Cited Findings

- macOS recommends Application Support for application support files, with different paths for sandboxed versus nonsandboxed apps; the latter normally uses `~/Library/Application Support`. Application Support can participate in backups, whereas caches are purgeable. Apple's guidance prefers system directory APIs over hard-coded displayed paths. Source: [Apple: Using the file system effectively](https://developer.apple.com/documentation/foundation/using-the-file-system-effectively) (accessed 25 November 2026; publication date not exposed).
- Windows identifies `FOLDERID_LocalAppData` as per-user; the documented default corresponds to `%LOCALAPPDATA%`, but actual paths may differ through redirection. Packaged Windows `ApplicationData` stores are not a generic facility for unpackaged desktop JVM apps. Sources: [Knownfolderid](https://learn.microsoft.com/en-us/windows/win32/shell/knownfolderid), [Store and retrieve app data](https://learn.microsoft.com/en-us/windows/apps/develop/data/store-and-retrieve-app-data) (accessed 25 November 2026; dates not relied upon).
- XDG Base Directory Specification **0.8, 8 May 2021** defines `XDG_STATE_HOME` (default `$HOME/.local/state`) for restart-persistent state such as logs; environment paths must be absolute. Cache data is explicitly nonessential; runtime-directory data must not survive reboot/logout. The spec requires handling failures creating/writing directories, not assuming persistence is always possible. Source: [XDG Base Directory Specification](https://specifications.freedesktop.org/basedir-spec/latest/).
- Shutdown hooks cannot establish durable delivery after every crash: forced termination/native abort can skip hooks entirely. Source: [JDK 17 Runtime contract](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/Runtime.html#addShutdownHook(java.lang.Thread)).

### Inferences

#### Smallest optional persistence policy

- Let the host supply its already-resolved per-user application data/state subdirectory. macOS Application Support, Windows LocalAppData, and Linux XDG state are reasonable location policies for a host application; **do not add a native path-resolution dependency just to guess a directory**. Never default to installation directory, current working directory, classpath resources, or a shared temp directory. “App-private” here means appropriate ownership/access controls, not magical encryption or isolation from every other process running as the same user.
- Consent is a host policy, not a crash-time modal dialog. Establish permission **before capture/storage**, and establish permission for **upload/replay** before loading/sending an old spool. If policy allows capture before upload consent, make that deliberate and documented. Start replay only after persisted consent, application/environment destination, and identity policy are loaded—not merely when the client constructor runs. Old events must retain their capture-time application version/context; do not stamp another signed-in user's identity onto them.
- On revocation, stop new capture/upload as appropriate, stop queued replay, and provide a way to discard stored reports; already-transmitted bytes cannot be recalled. Apply redaction before serialization to disk. Document retention/size limits and that spool files may contain personal data and enter OS backups. These are proposed privacy requirements, not legal advice or claims that the directory specifications themselves require a Raygun consent workflow.
- If implemented, keep one bounded internal spool: explicit opt-in directory, count/byte/age limits with safe defaults, versioned records, bounded record reads, partial-file/corruption handling, controlled retry, and deletion only under the agreed delivery-success policy. Define cross-process ownership or reject sharing a spool directory; desktop apps can launch twice. Treat unwritable/full disk as a diagnostic/drop or documented memory-only fallback—not a recursive exception report or crash. Do not expose queue/worker/event-delivery internals to consumers.
- A memory enqueue followed by abrupt exit may never reach disk. Writing before declaring a record persisted reduces that window but can block on filesystem operations; atomic rename alone is not a universal power-loss durability guarantee. Do not advertise “all crashes saved offline” or a strict disk deadline without separate filesystem design and tests. Normal bounded capture, explicit flush, and crash-path persistence are different promises.
- **Launch choice:** ship honest best-effort in-memory delivery, explicit lifecycle guidance, and diagnostic reasons for rejected/dropped reports; defer disk persistence until a concrete offline desktop need makes the additional privacy, replay, and corruption behavior worthwhile. Reopen if a launch customer needs reports after restarting from an offline crash, rather than merely retrying while the app stays open. Do not publish the in-memory launch as durable offline support.

#### Proposed verification fixtures — design only, not executed

Use forked processes so a thrown main/UI failure, `System.exit`, or hung quit cannot kill the test runner. Record callback thread, throwable identity/cause, number of capture attempts, continued UI liveness, bounded completion, stderr, and child-process exit status. Use a local controlled HTTP endpoint, never live ingestion. If the provisional JDK 17 floor is adopted, run that baseline image and each explicitly claimed newer JDK/toolkit pair on macOS, Windows, and Linux where that toolkit is shipped.

| Fixture | Required observation / negative control | Evidence motivating it |
| --- | --- | --- |
| AWT `invokeLater` callback and Swing action listener throw, then post another event | Handler sees escaping failure; later event can still run; reporter remains usable; preserve application handler behavior | [EDT loop](https://github.com/openjdk/jdk17u/blob/30ef840c3736270330fc0a26849c2456406facfe/src/java.desktop/share/classes/java/awt/EventDispatchThread.java#L181-L223) |
| AWT `invokeAndWait` callback throws; caller catches wrapper | Caller receives retained cause; no assumed EDT-unhandled capture; explicit manual observation reports once | [invokeAndWait](https://github.com/openjdk/jdk17u/blob/30ef840c3736270330fc0a26849c2456406facfe/src/java.desktop/share/classes/java/awt/EventQueue.java#L1350-L1372) |
| SwingWorker failure, cancellation, and ignored result | Only deliberately observed failure is promised; cancellation not recorded as a crash | [SwingWorker](https://docs.oracle.com/en/java/javase/17/docs/api/java.desktop/javax/swing/SwingWorker.html) |
| JavaFX constructor/init/start/stop each fail in separate child; ordinary action/timeline fails | Distinguish launch wrapper/cause from application-thread forwarding; initialization order and preloader path explicit | [Application](https://openjfx.io/javadoc/17/javafx.graphics/javafx/application/Application.html), [launcher](https://github.com/openjdk/jfx17u/blob/9f701b568e16f17e4456281a69eeb9e543037e54/modules/javafx.graphics/src/main/java/com/sun/javafx/application/LauncherImpl.java#L783-L908) |
| JavaFX Task failure versus cancellation; a deliberately caught/logged toolkit path | Task failure observation captures once; cancellation and consumed rendering errors do not become false “default hook covers all” claims | [Task](https://openjfx.io/javadoc/17/javafx.graphics/javafx/concurrent/Task.html), [UploadingPainter](https://github.com/openjdk/jfx17u/blob/9f701b568e16f17e4456281a69eeb9e543037e54/modules/javafx.graphics/src/main/java/com/sun/javafx/tk/quantum/UploadingPainter.java#L185-L188) |
| Compose root composition / window composition / input / effect / remembered-scope launch / supervised launch / unawaited async | Record actual owner for every case and toolkit pair; test factory absent, consuming, and delegating; no assumed universal capture or duplicate suppression | [window factory](https://github.com/JetBrains/compose-multiplatform-core/blob/4825aaa600fc00a1382201fef7599d6a3355c3c5/compose/ui/ui/src/desktopMain/kotlin/androidx/compose/ui/window/WindowExceptionHandlerFactory.desktop.kt#L10-L44), [coroutine ownership](https://github.com/Kotlin/kotlinx.coroutines/blob/5f8900478a8e20c073145b1608fbc71fe3d7378b/kotlinx-coroutines-core/common/src/CoroutineExceptionHandler.kt#L52-L95) |
| Swallowing per-thread/toolkit/application handler | No report is promised for an error that never reaches the installed boundary; manual reporting remains available | Ownership boundaries in question 1 |
| Swing bootstrap main returns with window still open; hide versus dispose; FX implicit exit false; Compose exitProcess true/false | Client remains usable while application alive; final close does not prolong JVM life; post-application cleanup only on supported path | [AWT auto-shutdown](https://github.com/openjdk/jdk17u/blob/30ef840c3736270330fc0a26849c2456406facfe/src/java.desktop/share/classes/sun/awt/AWTAutoShutdown.java#L39-L63), [Compose application](https://github.com/JetBrains/compose-multiplatform-core/blob/4825aaa600fc00a1382201fef7599d6a3355c3c5/compose/ui/ui/src/desktopMain/kotlin/androidx/compose/ui/window/Application.desktop.kt#L99-L121) |
| Packaged image, with and without `java.net.http`; release/minified image | Positive image loads and reports; omitted-module image is a packaging failure, not a silently working reporter; inspect actual bundled modules | [distribution guide](https://kotlinlang.org/docs/multiplatform/compose-native-distribution.html) |
| Quit during stalled delivery; concurrent callback while normal queue full; shutdown hook with UI unavailable | No UI deadlock, bounded wait, no non-daemon leak, unhandled lane not starved; delivery guarantee stays best-effort | [Runtime lifecycle constraints](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/Runtime.html#addShutdownHook(java.lang.Thread)); sender-specific guarantees require its own tests |
| Optional spool: no writable directory, full disk, truncated/oversized record, second process, offline restart | Defined nonthrowing degradation; bounded files/replay; no corrupted record crash or replay storm | Proposed spool requirements; [XDG write-failure requirements](https://specifications.freedesktop.org/basedir-spec/latest/) |
| Optional spool: unknown/denied/revoked consent, account switch, destination change | No premature capture/storage/upload; correct discard and capture-time context; prevent replay to wrong account/application | Proposed privacy requirements, not existing SDK guarantees |
| Abrupt external termination / native VM abort | Previously persisted records may survive; no new JVM callback or last-second persistence guarantee | [Runtime abort limits](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/Runtime.html#addShutdownHook(java.lang.Thread)) |

### Gaps

- Desktop/customer deployment share, offline frequency, mandatory persistence requirements, allowed local retention, consent basis, backup exclusions, and sandbox packaging are not known. The follow-up recommendation assumes offline durability is useful rather than a contracted launch requirement.
- Filesystem durability, ACLs/encryption, migration, duplicate delivery after uncertain HTTP completion, and replay-to-Raygun acceptance require separate implementation/contract review if persistence is approved. No filesystem or HTTP behavior was tested here.
- No runtime implementation, builds, tests, live ingestion, or external service writes were performed. Only this note is the assigned workspace output.

#### Local clones

- OpenJDK `openjdk/jdk17u`, `jdk-17.0.17-ga`, commit `30ef840c3736270330fc0a26849c2456406facfe`: `/tmp/amp-librarian/openjdk__jdk17u`.
- OpenJFX `openjdk/jfx17u`, `17.0.17+1`, commit `9f701b568e16f17e4456281a69eeb9e543037e54`: `/tmp/amp-librarian/openjdk__jfx17u`.
- JetBrains `compose-multiplatform-core`, `v1.9.0`, commit `4825aaa600fc00a1382201fef7599d6a3355c3c5`: `/tmp/amp-librarian/JetBrains__compose-multiplatform-core`.
- JetBrains `compose-multiplatform`, `v1.9.0`, commit `451e6fa07786c0c33289a1338593cff52248bfa5`: `/tmp/amp-librarian/JetBrains__compose-multiplatform` (packaging reference checkout; current official guide cited above takes precedence for current packaging advice).
- JetBrains `skiko`, `v0.9.30`, commit `9c46d5cc56edcd25581fe13abae30b33a061dd37`: `/tmp/amp-librarian/JetBrains__skiko`.
- Kotlin `kotlinx.coroutines`, `1.10.2`, commit `5f8900478a8e20c073145b1608fbc71fe3d7378b`: `/tmp/amp-librarian/Kotlin__kotlinx.coroutines`.

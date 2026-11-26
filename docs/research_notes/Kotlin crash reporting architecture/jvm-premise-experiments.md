# JVM premise experiments — standard library only

## Scope and result

Observed on this machine on **2026-11-25 UTC**. These are disposable, standalone Java experiments, **not a Raygun implementation, SDK qualification, or an ingestion test**. They check premises behind the proposal. No Kotlin, Raygun classes, real credentials, external endpoints, toolkit integrations, native crashes, or SDK synchronization were exercised.

The useful results are:

1. A default uncaught handler sees only failures dispatched to it. Consuming per-thread and group handlers exclude it; `ExecutorService.submit` retains the failure instead. An ordinary failing worker does not necessarily end the process.
2. Null-default terminal handling is observably version-dependent: the installed Temurin 17 suppresses `ThreadDeath` output; the installed JetBrains 21 prints it. Ordinary worker exceptions print on both.
3. Ordinary `Throwable` instances can form indirect cause cycles and repeated/shared suppressed references. Identity-aware traversal is needed without invoking a hostile-input scenario.
4. Built-in HTTP defaults do not follow redirects. Explicitly enabling redirects forwarded a dummy custom API-key header across local ports, while stripping `Authorization` on these updates. A generic “authorization is protected” assumption is insufficient for custom credentials.
5. A 200 ms request timeout expired for delayed response headers but did **not** bound subsequent response-body consumption. This includes `BodyHandlers.discarding()`: its future remained pending after an external 800 ms wait while the body continued. A request timeout alone is not the proposed SDK's delivery/lifetime bound.

These findings support the proposal's existing narrow hook coverage and explicit HTTP cleanup gates. They do not establish that its workers, cancellation, close, deadlines, or fallback implementation work.

## Environment and exact command inventory

The installed tools were inspected before the probes. No tools were installed, no system configuration was changed, and no satellite was used. The shell's `java`/`javac` select JetBrains 21; the baseline probes explicitly selected Temurin 17 as well.

| Label | Vendor and runtime output | Compiler | Home |
| --- | --- | --- | --- |
| `temurin17` | Eclipse Adoptium; `17.0.21.1+2`; vendor version `Temurin-17.0.21.1+2`; version date `2026-11-17` | `javac 17.0.21.1` | `/Library/Java/JavaVirtualMachines/temurin-17.jdk/Contents/Home` |
| `jbr21` | JetBrains s.r.o.; `21.0.11+10-b1163.116`; vendor version `JBR-21.0.11+10-1163.116-nomod`; version date `2026-04-21` | `javac 21.0.11` | `/Users/kaikoenig/Library/Java/JavaVirtualMachines/jbr-21.0.11/Contents/Home` |

Both reported `os.arch = aarch64` and `os.version = 26.7.2`. These are the installed tools' own reported versions, not an inferred upstream release matrix. Both homes contain `lib/src.zip`.

Commands, run from `/Users/kaikoenig/code/raygun/raygun4Kotlin`:

```sh
/usr/libexec/java_home -V
java -XshowSettings:properties -version
javac -version
'/Library/Java/JavaVirtualMachines/temurin-17.jdk/Contents/Home/bin/java' -XshowSettings:properties -version
'/Library/Java/JavaVirtualMachines/temurin-17.jdk/Contents/Home/bin/javac' -version
git check-ignore .amp/in/jvm-premise-probes

'/Library/Java/JavaVirtualMachines/temurin-17.jdk/Contents/Home/bin/javac' --release 17 --add-modules jdk.httpserver -d .amp/in/jvm-premise-probes/classes .amp/in/jvm-premise-probes/StandardPremises.java .amp/in/jvm-premise-probes/HttpPremises.java
python3 .amp/in/jvm-premise-probes/run.py
```

`java_home` registered exactly these two homes. The ignore check printed `.amp/in/jvm-premise-probes`; no ignore file was edited. Compilation exited **0**, with no compiler diagnostics. The same compilation command was repeated after each of two HTTP-probe refinements, also exit **0**.

The initial Python runner used `subprocess.run(command, capture_output=True, text=True, timeout=12)` for each child. Its exact child command vector was:

```text
[JAVA, "--add-modules", "jdk.httpserver", "-cp",
 "/Users/kaikoenig/code/raygun/raygun4Kotlin/.amp/in/jvm-premise-probes/classes",
 CLASS, *ARGUMENTS]
```

The following table specifies every invocation, without abbreviating any executable or argument value:

| `JAVA` | `CLASS` / `ARGUMENTS`, in execution order |
| --- | --- |
| `/Library/Java/JavaVirtualMachines/temurin-17.jdk/Contents/Home/bin/java` | `StandardPremises null-group`; `StandardPremises default`; `StandardPremises per-thread`; `StandardPremises group-consuming`; `StandardPremises thread-death`; `StandardPremises main-uncaught`; `StandardPremises executor`; `StandardPremises throwable`; `HttpPremises` with no arguments |
| `/Users/kaikoenig/Library/Java/JavaVirtualMachines/jbr-21.0.11/Contents/Home/bin/java` | The same nine invocations, in the same order |

Two subsequent inline Python runs each invoked `HttpPremises` once on each executable, using the identical command vector and 12-second child timeout. The first strengthened the body test to require a newly generated byte after the request deadline; the second additionally recorded credential presence at the redirect source. Neither changed standard exception probes. Thus there were **22 child JVM invocations: 20 exit 0 and two deliberate child-main failures exit 1**. No child hit the harness timeout. All uncaught probes ran inside these children, never in the parent tool process.

Scratch sources, classes, runner, and logs were removed after recording the results. The command inventory describes the actual experiment, not files promised to remain available. The method snippets below preserve the discriminating operations.

## Source expectations, separate from observations

The following expectations come from the Java API/source, not from extrapolating successful probe output into an SDK contract:

| Question | Source-derived expectation |
| --- | --- |
| Default handler coverage | The JVM dispatches to the thread's handler; absent an explicit handler, this is its group. Ordinary group handling reaches parent groups and eventually the default handler. A consuming custom handler need not forward. The default-handler API specifically warns against forwarding back to `ThreadGroup`, because that can recurse. [S1, S2] |
| Null default | Root-group handling prints an ordinary uncaught throwable. The installed 17 implementation excludes `ThreadDeath`; installed 21 does not. This is a versioned implementation difference, not a portable promise about every vendor. [S2] |
| Submitted task | `FutureTask.run` catches `Throwable` and stores exceptional completion. A plain `execute` task escaping `ThreadPoolExecutor.runWorker` is rethrown after `afterExecute`. Therefore these two calls should not be expected to have the same default-handler outcome. [S3] |
| Throwable graph | The direct self-cause/self-suppression checks do not reject every indirect cycle or repeated identity. Array-returning accessors copy arrays, not the referenced Throwable graph. [S4] |
| Redirects | A builder without explicit redirect configuration uses `Redirect.NEVER`. “Safe to enable redirects with a custom secret header” does not follow from that API. [S5] |
| Request timeout | The API says “If the response is not received within the specified timeout.” This wording is insufficient evidence of a complete response-body transfer deadline across body handlers. Slow headers and an unfinished body therefore need distinct probes. [S6] |

The installed HTTP redirect-filter and response-timer internals were also inspected **after observing the results**, as an independent mechanism cross-check. Their agreement is not a pre-recorded prediction and is not an API guarantee for all updates. [S7, S8]

### Source references

- **S1 — Thread dispatch and recursion:** [OpenJDK 17u `Thread.java`, pinned commit `30ef840c3736270330fc0a26849c2456406facfe`, lines 1927–1941](https://github.com/openjdk/jdk17u/blob/30ef840c3736270330fc0a26849c2456406facfe/src/java.base/share/classes/java/lang/Thread.java#L1927-L1941), and [lines 1987–2017](https://github.com/openjdk/jdk17u/blob/30ef840c3736270330fc0a26849c2456406facfe/src/java.base/share/classes/java/lang/Thread.java#L1987-L2017). Read from the existing local checkout `/tmp/amp-librarian/openjdk__jdk17u`, whose revision was verified with `git rev-parse HEAD`. This earlier 17u source is not represented as the exact installed Temurin update.
- **S2 — Exact installed fallback:** Temurin 17 `lib/src.zip`, `java.base/java/lang/ThreadGroup.java:1075–1087`; JetBrains 21 `lib/src.zip`, the same member at `688–699`. The 17 branch is `else if (!(e instanceof ThreadDeath))`; the 21 branch is unconditional `else` terminal printing.
- **S3 — Exact installed executor behavior:** Temurin 17 `lib/src.zip`, `java.base/java/util/concurrent/FutureTask.java:261–270` and `java.base/java/util/concurrent/ThreadPoolExecutor.java:1133–1140`.
- **S4 — Throwable identity and copies:** [Pinned OpenJDK 17u `Throwable.java`, `initCause` around 460](https://github.com/openjdk/jdk17u/blob/30ef840c3736270330fc0a26849c2456406facfe/src/java.base/share/classes/java/lang/Throwable.java#L460-L470), [`getStackTrace` around 830](https://github.com/openjdk/jdk17u/blob/30ef840c3736270330fc0a26849c2456406facfe/src/java.base/share/classes/java/lang/Throwable.java#L830-L832), and [`addSuppressed`/`getSuppressed` around 1060–1108](https://github.com/openjdk/jdk17u/blob/30ef840c3736270330fc0a26849c2456406facfe/src/java.base/share/classes/java/lang/Throwable.java#L1060-L1108).
- **S5 — Default redirect policy:** Temurin 17 `lib/src.zip`, `java.net.http/java/net/http/HttpClient.java:140–148,276–287,392–399`; [Java 17 HttpClient API](https://docs.oracle.com/en/java/javase/17/docs/api/java.net.http/java/net/http/HttpClient.html).
- **S6 — Timeout wording:** Temurin 17 `lib/src.zip`, `java.net.http/java/net/http/HttpRequest.java:192–207`; [Java 17 request builder API](https://docs.oracle.com/en/java/javase/17/docs/api/java.net.http/java/net/http/HttpRequest.Builder.html#timeout(java.time.Duration)).
- **S7 — Redirect header mechanism:** Temurin 17 `lib/src.zip`, `java.net.http/jdk/internal/net/http/HttpRequestImpl.java:149–159` checks scheme/raw authority; `java.net.http/jdk/internal/net/http/common/Utils.java:155–165` excludes `Authorization`, `Cookie`, `Origin`, `Referer`, `Host`. It does not list `X-ApiKey`.
- **S8 — Timer mechanism:** Temurin 17 `lib/src.zip`, `java.net.http/jdk/internal/net/http/MultiExchange.java:413–416,431–465`: register a response timer, then cancel it in the response/error chain, before full body completion. This explains why merely using `discarding()` does not produce a full-transfer deadline.

Installed-source command form, used without extracting or changing archives:

```sh
unzip -p /Library/Java/JavaVirtualMachines/temurin-17.jdk/Contents/Home/lib/src.zip java.base/java/lang/ThreadGroup.java | nl -ba | sed -n '1060,1095p'
unzip -p /Users/kaikoenig/Library/Java/JavaVirtualMachines/jbr-21.0.11/Contents/Home/lib/src.zip java.base/java/lang/ThreadGroup.java | nl -ba | sed -n '675,707p'
unzip -p /Library/Java/JavaVirtualMachines/temurin-17.jdk/Contents/Home/lib/src.zip java.net.http/jdk/internal/net/http/MultiExchange.java | nl -ba | sed -n '403,475p'
```

## Exception dispatch and process lifetime

Each mode below starts a fresh JVM. Except `main-uncaught`, the child's main thread joins the test worker and reports its state. The default/group/per-thread counters count only deliberately installed trivial observer callbacks, not an SDK. The group override deliberately consumes; the ordinary group uses standard inherited behavior.

Output below is common to both runtimes unless specified. All `same=true` observations compare object identity with the original thrown object.

| Mode | Observed stdout / counts | stderr | Child exit |
| --- | --- | --- | --- |
| `null-group` | `defaultNull=true handlerIsGroup=true`; `AFTER_JOIN workerAlive=false mainAlive=true defaults=0 groups=0 perThread=0` | Exactly one `IllegalStateException: worker-probe` stack, prefixed `Exception in thread "probe-worker"` | 0 |
| `default` | `defaultNull=false handlerIsGroup=true`; `DEFAULT thread=probe-worker same=true`; after join `defaults=1 groups=0 perThread=0` | Empty | 0 |
| `per-thread` | `defaultNull=false handlerIsGroup=false`; `PER_THREAD thread=probe-worker same=true`; after join `defaults=0 groups=0 perThread=1` | Empty | 0 |
| `group-consuming` | `defaultNull=false handlerIsGroup=true`; `GROUP thread=probe-worker same=true`; after join `defaults=0 groups=1 perThread=0` | Empty | 0 |
| `thread-death` | `defaultNull=true handlerIsGroup=true`; `AFTER_JOIN workerAlive=false mainAlive=true defaults=0 groups=0 perThread=0` | Temurin 17: empty. JetBrains 21: exactly one `java.lang.ThreadDeath` stack, prefixed `Exception in thread "probe-worker"` | 0 |
| `main-uncaught` | `MODE=main-uncaught`, followed by deliberately throwing from child main, with null default | Exactly one `IllegalStateException: main-probe` stack, prefixed `Exception in thread "main"` | **1** |

The three callback modes also reported `workerAlive=false mainAlive=true` after joining. No callback invoked process exit. This distinguishes worker death from the case where child main fails and there is no application worker keeping the process alive. It does not establish how an arbitrary desktop/server application terminates.

Initial harness elapsed milliseconds, including child startup/exit, in the table's mode order: Temurin 17 `62,52,50,50,38,41`; JetBrains 21 `48,60,65,66,50,53`. These are observations, not latency benchmarks or guaranteed bounds.

### `submit` versus `execute`

The same single-thread executor first accepts a submitted failing Runnable and then an executed failing Runnable. `Future.get` observes the submitted failure; an installed trivial default callback counts escaped failures. A subsequent task's thread name checks worker reuse/replacement. On **both** runtimes, exact substantive stdout was:

```text
SUBMIT causeSame=true forwarded=0
SUBMIT workerReused=true
EXECUTE_DEFAULT thread=pool-1-thread-1 same=true
EXECUTE observed=true forwarded=1 workerReplaced=true
EXECUTOR terminated=true
```

Both children exited **0**, stderr empty; elapsed 52 ms on 17 and 64 ms on 21. This tests the standard single-thread executor factory's task wrapping, not all executor/framework implementations. It does not show that an ignored Future is reportable by a default hook.

## Throwable graph observations

The discriminator uses only ordinary exception objects and public APIs:

```java
Throwable a = new Exception("A"), b = new Exception("B");
Throwable shared = new Exception("shared");
a.initCause(b);
b.initCause(a);
a.addSuppressed(shared);
a.addSuppressed(shared);
b.addSuppressed(shared);
```

Both runtimes printed:

```text
CAUSE cycle=true
SUPPRESSED count=2 duplicateIdentity=true sharedAcrossNodes=true
SUPPRESSED arrayIsolated=true
STACK arrayIsolated=true
SELF_CAUSE rejected=IllegalArgumentException
SELF_SUPPRESSED rejected=IllegalArgumentException
```

For `arrayIsolated`, the probe replaced an element in the array returned by `getSuppressed()` or `getStackTrace()` and checked that a subsequent accessor still returned the original element. Both children exited **0**, stderr empty; elapsed 34 ms on 17 and 41 ms on 21.

Implication: traversal should use identity and finite graph/frame budgets, and should define repeated-reference/cycle trimming deterministically. The array results do **not** prove an immutable graph, atomic snapshot, harmless overridden accessors, or safety under concurrent mutation. None of those cases was tested.

## Local HTTP experiments

Two `com.sun.net.httpserver.HttpServer` instances bind explicitly to `127.0.0.1` with ephemeral **different ports**. This exercises ordinary local HTTP/1.1, not TLS, DNS, or a remote service. Requests carry only dummy literal values `X-ApiKey: LOCAL_DUMMY_NOT_A_KEY` and `Authorization: Bearer LOCAL_DUMMY_NOT_A_CREDENTIAL`. No authenticator or cookie handler is configured. A two-second connect timeout is set, but connection timeout behavior is not the discriminator.

### Redirects and auth challenge

Final-run substantive output was identical on both runtimes:

```text
DEFAULT redirects=NEVER authenticator=false cookieHandler=false
SOURCE xApiKey=true authorization=true
REDIRECT_DEFAULT status=302 sourceHits=1 targetHits=0
SOURCE xApiKey=true authorization=true
TARGET xApiKey=true authorization=false
REDIRECT_NORMAL status=200 sourceHits=2 targetHits=1
AUTH_CHALLENGE status=401 hits=1
```

`sourceHits` is cumulative across two redirect requests. The first client uses the default policy; the second explicitly sets `followRedirects(HttpClient.Redirect.NORMAL)`. Recording headers at both endpoints rules out explaining the missing target `Authorization` by never having sent it initially. The Basic challenge endpoint receives one credential-free request and returns `WWW-Authenticate: Basic realm="local-probe"`; the client returns 401 without a configured-authenticator retry.

Implication: explicitly retaining `NEVER` is a small, defensible credential policy. Do **not** describe the result as “the JDK forwards all auth headers” or “the JDK strips all credentials.” It forwarded the custom key header and stripped `Authorization` for this cross-port redirect. Different hosts, TLS transitions, other status codes, POST replay, proxy authentication, configured authenticators, and cookies were not tested.

### Slow headers versus body completion

Each request below has `.timeout(Duration.ofMillis(200))`:

| Case | Server/client discriminator | Final Temurin 17 observation | Final JetBrains 21 observation |
| --- | --- | --- | --- |
| Slow headers | Server waits 1,200 ms before sending headers; client uses blocking `send` and `discarding()` | `HttpTimeoutException` at 201 ms | `HttpTimeoutException` at 201 ms |
| Streaming body | Server sends headers and `x`, waits on a latch; client reads `x`, sleeps 500 ms, then releases server to generate **new** `y`; client uses `ofInputStream()` | Headers 200 at 5 ms; `firstByte=x newByteAfterDeadline=true` at 508 ms | Headers 200 at 3 ms; `firstByte=x newByteAfterDeadline=true` at 506 ms |
| Discarding unfinished body | Server sends headers then one chunk every 40 ms, without EOF during the observation window; client uses `sendAsync(..., discarding())` and separately waits with `future.get(800, MILLISECONDS)` | Future still pending after request timeout, at 803 ms; `cancelRequested=true` | Future still pending after request timeout, at 801 ms; `cancelRequested=true` |

The streaming probe's core ordering is:

```java
// Server: after sending response headers and x, await the client latch;
// only then write and flush y. The latch has its own 2-second safeguard.
HttpResponse<InputStream> response = client.send(requestWith200msTimeout,
        HttpResponse.BodyHandlers.ofInputStream());
try (InputStream in = response.body()) {
    int firstByte = in.read();
    Thread.sleep(500);
    streamRelease.countDown();
    boolean newByteAfterDeadline = in.read() == 'y';
}
```

This specifically avoids mistaking bytes already buffered before the deadline for continuing transfer after it. The initial probe only read after sleeping and was weaker on that point; it was **not** treated as sufficient evidence. The first strengthened follow-up observed new `y` at 506/508 ms on 17/21 respectively, with header arrival at 3 ms on both. The final run reproduced the result and added source-header recording.

The discard server has a six-second safeguard and is stopped earlier by cleanup: “unfinished” describes the measured window, not a literally infinite experiment. Its 800 ms `TimeoutException` is from the **probe application's future wait**, not an `HttpTimeoutException` from the request or a timeout of the child JVM. `cancel(true)` returned true; this does not measure when physical socket/selector work ended or prove cancellation cannot leave lingering internal work.

All six HTTP child runs exited **0**, stderr empty, and printed `SERVER handlersTerminated=true` after stopping both servers and shutting down the owned server-handler executor. Their complete-child elapsed times were:

| Round | Temurin 17 | JetBrains 21 | Loopback source → target ports |
| --- | --- | --- | --- |
| Initial | 2,098 ms | 2,076 ms | `54340→54341`; `54347→54348` |
| Strengthened streaming | 2,099 ms | 2,084 ms | `54393→54394`; `54403→54404` |
| Source headers also recorded | 2,093 ms | 2,070 ms | `54465→54466`; `54472→54473` |

No earlier run contradicted the final policy observations. The changes improved what the experiment discriminated, rather than selecting a favorable timing result.

## Implications for the plan, and what remains untested

### Retain or sharpen these contracts

- **Unhandled is required, not universal.** Keep first-release manual and default-hook capture. Document that consuming thread/group handlers, retained Futures, and caught framework failures are outside that hook. These observations do not justify dropping the required unhandled feature or adding invasive thread rewriting.
- **Do not equate an uncaught worker failure with whole-process fatality.** Keep capture classification separate from process-exit claims. A main-thread child failure with no other application work is a distinct release test from an ordinary worker failure in a continuing application.
- **Null default needs terminal fallback, not group redispatch.** Source supports the recursion warning; the probes establish baseline output, not a proposed replacement handler's correctness. Add the installed 21 observation to the existing version-specific fallback evidence; don't claim vendor-wide behavior from two runtimes.
- **Keep identity-aware, bounded graph extraction.** These are valid ordinary Throwable graphs, not merely adversarial customization. No additional hostile-input machinery is justified by these probes alone.
- **Keep redirects explicitly disabled, including custom key headers.** The cross-port observation supplies direct evidence for the proposal's existing credential isolation requirement.
- **A request timeout is not the whole HTTP budget.** Maintain bounded response handling and cancellation/closure on every status, including accepted/error responses with unfinished bodies. Do not substitute `discarding()` for that requirement or release a physical single-flight reservation solely because an external waiter timed out. Actual transport cleanup/isolation must still be tested in the eventual implementation.

The current report already says request/cancellation timeouts do not prove physical termination and warns that discarding can wait for EOF. These experiments strengthen that caveat rather than requiring a new transport architecture. No report edits were made.

### Not established by this work

- No Raygun event classification, wire payload, ingestion acceptance, deduplication, queue/retry/flush semantics, hook ownership, predecessor chaining/reentrancy, or close/start/expiry races were implemented or tested.
- No two-second **SDK** hook-wait bound, physical slot reclamation, bounded native/JDK work, or process-exit delivery guarantee was measured. The 12-second harness timeout is only an experiment safeguard.
- No overridden or concurrently mutated Throwable getters, massive graphs, allocation failure, `VirtualMachineError`, OS/native fatal crash, shutdown-hook ordering, forced kill, or low-resource reliability was exercised. The explicit `ThreadDeath` probe is not an OS-crash simulation.
- No Kotlin/coroutine cancellation or exception propagation, Swing/JavaFX/Compose, servlet framework, Android, Apple, Wasm, KMP binding, Kotlin metadata, artifact ABI, or consumer compilation was checked.
- No TLS/certificate verification, proxy, DNS stall, stalled upload, connection reuse, HTTP/2, transparent network retry, authentication negotiation, or cancellation-resource timing was checked. Two successful local clients do not prove ordinary/hook lane isolation.
- No desktop persistence/recovery, spool/privacy policy, loss rate, real customer runtime reach, performance benchmark, or production compatibility matrix was evaluated. Useful optional desktop persistence remains a product decision; this work neither makes it mandatory nor removes it.

## Evidence identity and cleanup

The following SHA-256 identifiers were recorded before deleting scratch artifacts. They identify the exact disposable inputs/logs used, not a claim that those deleted files remain retrievable:

| Artifact | SHA-256 |
| --- | --- |
| `StandardPremises.java` | `e44ec7d7e1c3bc9febd77e06d0cc348269276d2d019b947de9690e542e9314ad` |
| Initial `HttpPremises.java` | `4fc1ba47cdcf687ff3b82b30c41bb34bbd2f66646953298be3440be4adbfccba` |
| Gated-body `HttpPremises.java` | `4612a96ac30f2819711973e8567b002447b9350ee7abe4276bcd39fb15ca92da` |
| Final `HttpPremises.java` | `331d0519a0c27c3745d48c3bb2b04f0dca1c1cec90f0bb0d1f8e1328ec60cec0` |
| Initial 18-child `observations.txt` | `59f650126dc6eac70d86906474f66f51281372e2ec5b1f6f9bd8a354d01a5160` |
| Two-child `http-followup.txt` | `8b20179ada65507aac483fc089fd72855d92fcb2b6bbeefdb7717eb67a30013a` |
| Two-child `http-final.txt` | `194521512fad2fc638af12fea30124b6a23eea0cd65cc07cb9837d8f49116531` |

All children were synchronously reaped. Each HTTP child stopped its two owned local servers and terminated its owned handler executor. Cleanup removed only `.amp/in/jvm-premise-probes/`, then checked its absence and checked for remaining `StandardPremises`/`HttpPremises` Java processes. No matching child process remained. This note is the only durable output of these experiments; no other report, note, sibling checkout, Git configuration, system setup, or external service was changed.

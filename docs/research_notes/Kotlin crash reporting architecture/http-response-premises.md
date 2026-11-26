# Status-only HTTP response premises

## Decision and scope

**Prefer built-in `BodyHandlers.ofInputStream()` and immediate stream close, without reading the body, for a status-only response policy.** The installed Java 17/21 API explicitly supports receiving the response before the body completes and closing instead of reading to EOF. All measured cases below support that simple primitive. There is no evidence here that ignoring a response body requires a custom `BodySubscriber` or a separate body-draining/timer framework.

This is a **premise check, not SDK validation or an ingestion test**. It does not prove a hard upper bound on `close()`, cancellation, internal resource reclamation, thread execution, or process exit. Retain request/connect budgets and the proposal's ordinary lifecycle ownership/cancellation rules. This recommendation removes a reason to wait for the body, not every possible source of blocking.

Experiments ran on **2026-11-25 UTC**, using disposable generic Java and raw loopback sockets only. No Raygun classes, real credentials, external network, tool installation, SDK build, native crash, or production action was involved. The earlier experiment note and main report were not edited.

## Installed environment and commands

Rechecked before these probes:

| Runtime | Exact installed version | Compiler | Executable |
| --- | --- | --- | --- |
| Eclipse Adoptium Temurin 17 | `17.0.21.1+2`, vendor version `Temurin-17.0.21.1+2` | `javac 17.0.21.1` | `/Library/Java/JavaVirtualMachines/temurin-17.jdk/Contents/Home/bin/java` |
| JetBrains JBR 21 | `21.0.11+10-b1163.116`, vendor version `JBR-21.0.11+10-1163.116-nomod` | `javac 21.0.11` | `/Users/kaikoenig/Library/Java/JavaVirtualMachines/jbr-21.0.11/Contents/Home/bin/java` |

These are the same aarch64 runtimes as the earlier note. The shell default is JBR 21; both were selected explicitly for child runs. Commands were executed from `/Users/kaikoenig/code/raygun/raygun4Kotlin`:

```sh
java -version
javac -version
'/Library/Java/JavaVirtualMachines/temurin-17.jdk/Contents/Home/bin/java' -version
'/Library/Java/JavaVirtualMachines/temurin-17.jdk/Contents/Home/bin/javac' -version
git check-ignore .amp/in/http-response-probes

'/Library/Java/JavaVirtualMachines/temurin-17.jdk/Contents/Home/bin/javac' --release 17 -d .amp/in/http-response-probes/classes .amp/in/http-response-probes/ResponsePremises.java
```

The ignore check printed `.amp/in/http-response-probes`; no ignore rule was changed. Compilation exited **0**, with no diagnostics. It was repeated once, with identical compiler arguments and exit 0, after adding direct blocking-send cases and richer cancellation observations.

Two inline `python3 - <<'PY'` runners used `subprocess.run(cmd, capture_output=True, text=True, timeout=12)` and recorded the exact command vector, exit, stdout, stderr, and child wall time. The command vector for **every** invocation was:

```text
[JAVA, "-cp",
 "/Users/kaikoenig/code/raygun/raygun4Kotlin/.amp/in/http-response-probes/classes",
 "ResponsePremises", *CASE]
```

`JAVA` takes the full executable values above. Within each round, Temurin runs all cases first, then JBR runs the same cases:

```python
# Initial round: 20 children, these argument lists on each runtime.
cases = [["fixed", "202"], ["chunked", "202"], ["fixed", "201"],
         ["fixed", "400"], ["fixed", "429"], ["fixed", "500"],
         ["empty", "204"], ["timeout"], ["concurrent"], ["cancel-pending"]]

# Follow-up: 6 children, these argument lists on each runtime.
cases = [["blocking-fixed", "202"], ["blocking-chunked", "202"], ["cancel-pending"]]
```

Thus **26 child JVMs ran, all exit 0, all stderr empty, none reaching the 12-second harness limit**. The harness limit was a safeguard, not a measured bound on the selected primitive. The follow-up did not replace unfavorable results: it directly checked blocking `send` and investigated a cancellation-state observation from the initial round.

## Discriminating method

### Raw server, not HttpServer buffering

Each child starts one `ServerSocket` bound explicitly to `127.0.0.1` on an ephemeral port. A daemon acceptor and daemon connection handlers serve independent sockets. Each handler consumes the complete small request, including its five-byte `probe` body, before sending any response. The client explicitly uses HTTP/1.1, `ProxySelector.of(null)` (no proxy), `Redirect.NEVER`, a two-second connect timeout, and only the dummy header `X-ApiKey: LOCAL_DUMMY_NOT_A_KEY`.

The raw handler writes and **flushes** one of these exact response forms:

```text
HTTP/1.1 202 Probe\r\nContent-Length: 100000\r\nConnection: keep-alive\r\n\r\n
```

For `fixed`, there is **no body byte and no server EOF** until the client closes/cancels or the experiment ends. Other fixed-status cases substitute `201`, `400`, `429`, or `500` in that status line. This distinguishes header availability from receiving even the first body byte.

```text
HTTP/1.1 202 Probe\r\nTransfer-Encoding: chunked\r\nConnection: keep-alive\r\n\r\n
1\r\nx\r\n
```

For `chunked`, the first chunk is flushed, but no terminating zero chunk or server EOF is sent. Application code does not read the first chunk. Some bytes may already reach JDK buffers: “no body reads” does not mean “zero bytes received by the HTTP implementation.”

For `empty` and every `/next` request, the server sends `HTTP/1.1 204 Probe\r\nConnection: close\r\n\r\n` and closes normally, with no body or `Content-Length` header. `timeout` and `cancel-pending` consume the request but send **no response headers at all**.

### Client operations and observations

- Initial fixed/chunked/empty cases call `sendAsync(..., ofInputStream())`, then `future.get(3, SECONDS)`. After recording the status, they try `future.cancel(true)` on the **already completed** response future, then immediately call `response.body().close()` without a read. This distinguishes completed-future cancellation from body ownership.
- Follow-up `blocking-fixed` and `blocking-chunked` call blocking `client.send(..., ofInputStream())`, record status, then immediately close the body. There is no future or custom subscriber in these cases.
- After closing the primary body, each case sends a second request on the **same client** to `/next`, receives 204, and closes its stream. Request timeout is two seconds except the deliberate no-header timeout (250 ms) and pending-cancel request (three seconds).
- `concurrent` uses blocking `send` for a fixed-length 202, leaves its unread stream **open for 350 ms**, verifies that the server has not observed peer closure, then sends `/next` using the same client **before closing the first stream**. This is stronger than merely starting a separate client, but does not test SDK lane scheduling.
- `cancel-pending` waits until the server has consumed the request, then cancels the pending `sendAsync` future before any headers. Its follow-up also records cancellation call duration and terminal future state.
- For an unfinished response, the server waits for a read on the request-side socket after having consumed the request body. A subsequent `-1` is recorded as **peer EOF**, before server teardown. The observation wait is 1,800 ms; the socket read safeguard is three seconds. An EOF is evidence of this socket's peer shutdown, not proof that every JDK resource or task has terminated.

Measurements use `System.nanoTime()`. **Headers return** is elapsed since immediately before request/send initiation; **close** is the duration of the direct `InputStream.close()` call; **peer EOF** is elapsed since flushing headers (or since consuming the request when headers are withheld). These clocks have different origins and must not be subtracted as if they were one end-to-end timeline. **Child exit** is Python wall time including process startup, fixture/client construction, requests, cleanup, and JVM termination—not an isolated JDK shutdown latency.

## Results: response availability and immediate close

All table times except child exit are **microseconds**, preserved as observed rather than rounded into a claimed bound. “Peer” is EOF before fixture teardown, except 204 where the fixture itself closed normally. “Next” is the second request's header-return time; its status was always 204.

| Runtime | Initial case | Headers return µs | Body close µs | Peer EOF after headers µs | Next µs | Child exit ms |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Temurin 17 | fixed 202 | 33,281 | 4,824 | 11,475 | 1,529 | 527 |
| Temurin 17 | chunked 202 | 33,659 | 868 | 6,310 | 1,909 | 517 |
| Temurin 17 | fixed 201 | 35,269 | 3,504 | 8,756 | 1,493 | 541 |
| Temurin 17 | fixed 400 | 33,633 | 3,990 | 10,049 | 1,830 | 541 |
| Temurin 17 | fixed 429 | 30,530 | 3,555 | 8,907 | 1,495 | 512 |
| Temurin 17 | fixed 500 | 32,222 | 3,464 | 8,670 | 1,608 | 540 |
| Temurin 17 | empty 204 | 30,992 | 5 | Server closed | 1,253 | 503 |
| JBR 21 | fixed 202 | 35,283 | 6,019 | 12,624 | 1,573 | 558 |
| JBR 21 | chunked 202 | 36,481 | 943 | 6,940 | 1,903 | 552 |
| JBR 21 | fixed 201 | 32,544 | 4,372 | 9,925 | 1,686 | 538 |
| JBR 21 | fixed 400 | 33,343 | 5,166 | 11,648 | 1,698 | 537 |
| JBR 21 | fixed 429 | 34,218 | 5,693 | 12,534 | 1,565 | 545 |
| JBR 21 | fixed 500 | 52,344 | 8,875 | 16,025 | 1,651 | 553 |
| JBR 21 | empty 204 | 29,649 | 7 | Server closed | 1,740 | 526 |

In all 14 initial response cases, exact completed-future output was `CANCEL_COMPLETED result=false cancelled=false`. Cancellation of that completed future is **not** the body cleanup primitive. Stream close returned without waiting for the absent body or chunk terminator. All nonempty-status sockets then showed peer EOF before fixture teardown. Every case accepted exactly two TCP connections for its two requests; incomplete-response connections were not reused in this setup.

Direct **blocking-send** follow-up:

| Runtime | Case | Headers return µs | Body close µs | Peer EOF after headers µs | Next µs | Child exit ms |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Temurin 17 | fixed 202 | 40,934 | 4,229 | 10,188 | 1,544 | 539 |
| Temurin 17 | chunked 202 | 31,351 | 890 | 5,498 | 1,490 | 489 |
| JBR 21 | fixed 202 | 36,939 | 3,812 | 9,679 | 2,020 | 568 |
| JBR 21 | chunked 202 | 34,654 | 944 | 6,585 | 2,938 | 536 |

These four cases also showed peer EOF and a successful next request before teardown. The selected body handler therefore does not require adding a coroutine runtime or asynchronous public core merely to obtain the status without EOF.

**Classification observation:** 201/202/400/429/500 were returned as their ordinary integer status codes using the same body-ignore path. 400/429/500 did not become transport exceptions merely because of status, and their incomplete bodies did not have to be read to obtain that status. 204 was likewise observable. This experiment does **not** implement an application retry/success classifier or establish which status means Raygun service acceptance. In particular, it does not make every 2xx successful or prove remote ingestion from a locally manufactured 202.

## Results: absent headers, cancellation, independent request

### Headers never arrive

| Runtime | Request timeout | Observed exception / elapsed µs | Peer EOF since request consumed µs | Next µs | Child exit ms |
| --- | --- | --- | ---: | ---: | ---: |
| Temurin 17 | 250 ms | `HttpTimeoutException` / 257,125 | 230,346 | 6,840 | 772 |
| JBR 21 | 250 ms | `HttpTimeoutException` / 257,556 | 223,703 | 4,310 | 402 |

No response body handle existed to close. Both observed peer EOF before teardown and the subsequent 204 request succeeded. Measured timeout overshoot is included; the configured duration is not an exact scheduling deadline.

### Cancel before headers

Initial-round output was `CANCEL_PENDING result=true cancelled=false` on **both** runtimes. Peer EOF was observed 3,496 µs (17) / 556 µs (21) after request consumption; next requests returned in 3,740 / 3,378 µs; children exited in 539 / 559 ms.

The follow-up recorded terminal completion rather than assuming `isCancelled()` alone describes every cancellation path:

| Runtime | `cancel(true)` / `isCancelled()` | Cancel call µs | Terminal result of `join()` | Peer EOF µs | Next µs | Child exit ms |
| --- | --- | ---: | --- | ---: | ---: | ---: |
| Temurin 17 | `true` / `true` | 877 | `CancellationException`, no cause | 420 | 3,399 | 552 |
| JBR 21 | `true` / `false` | 980 | `CompletionException`, cause `CancellationException` | 614 | 4,989 | 536 |

Both follow-ups reported `done=true exceptional=true`. Cancellation-call completion occurred 31,998 µs / 34,341 µs after send initiation. The difference from initial Temurin output is retained, not treated as a failing check to suppress. Installed `MinimalFuture.cancel` first asks the exchange to cancel, then calls `super.cancel`; asynchronous exceptional completion can race that latter call. This explains why an exchange-cancellation result and `isCancelled()` are not interchangeable evidence of physical completion. No runtime-wide deterministic exception-wrapping claim is made.

### Held first response, second request before close

| Runtime | First 202 headers µs | Before second request | Second 204 headers µs | First body close µs | First peer EOF after headers µs | Child exit ms |
| --- | ---: | --- | ---: | ---: | ---: | ---: |
| Temurin 17 | 35,840 | After 350 ms, `peerClosed=false` | 5,097 | 6,704 | 370,407 | 908 |
| JBR 21 | 33,423 | After 350 ms, `peerClosed=false` | 6,158 | 8,108 | 381,739 | 884 |

The fixture logged the held response on connection 1 and the second request on connection 2. The second request completed **while the first unread body was still open**, then the first stream was closed and peer EOF observed. Thus an unfinished HTTP/1.1 response does not intrinsically serialize every request on this default client. This does not qualify the proposed ordinary/hook lanes, global resource-exhaustion behavior, connection-pool limits, HTTP/2 stream cancellation, or the case where the **first send has not returned headers**.

## Versioned source cross-check

API documentation/source for Temurin 17 was inspected before the first probes; corresponding JBR 21 source and deeper implementation details were inspected afterward. The following references are members of the **installed** runtimes' `lib/src.zip` archives, not an unverified latest upstream branch:

| Evidence | Temurin 17 member / lines | JBR 21 member / lines |
| --- | --- | --- |
| `ofInputStream` handler returns after complete headers, body need not be fully received | `java.net.http/java/net/http/HttpResponse.java:612–628` | Same member; subscriber contract below inspected directly |
| Response available immediately after headers; either read EOF **or close**; early close may prevent connection reuse | Same member `1164–1185` | Same member `1178–1193` |
| Stream `getBody()` returns an already-completed stage before body reception | `java.net.http/jdk/internal/net/http/ResponseSubscribers.java:430–436` | Same implementation family; close path directly inspected |
| Stream `close()` marks closed, detaches subscription under synchronization, then calls subscription cancellation; no EOF-draining loop | Same member `634–653` | Same member `639–658` |
| If stream is closed before subscription arrives, `onSubscribe` cancels it | Same member `540–573` | Not separately inspected in this follow-up |
| Pending future cancellation attempts exchange cancellation, with no exact timing guarantee and potentially asynchronous resource release | `java.net.http/java/net/http/HttpClient.java:611–627` | Same member `697–713` |
| Implementation first cancels the exchange, then attempts future cancellation | `java.net.http/jdk/internal/net/http/common/MinimalFuture.java:103–109`; `jdk/internal/net/http/MultiExchange.java:275–298` | `MinimalFuture.java:103–109` inspected; no separate MultiExchange comparison |

The close implementation's subscription cancellation happens **after** releasing its short synchronized state-update block. That is evidence against an intentional wait-for-EOF implementation, not proof that the downstream cancellation call cannot block or that a caller can impose a hard deadline on it.

Exact installed-source read forms included:

```sh
unzip -p /Library/Java/JavaVirtualMachines/temurin-17.jdk/Contents/Home/lib/src.zip java.net.http/java/net/http/HttpResponse.java | nl -ba | sed -n '1154,1189p'
unzip -p /Library/Java/JavaVirtualMachines/temurin-17.jdk/Contents/Home/lib/src.zip java.net.http/jdk/internal/net/http/ResponseSubscribers.java | nl -ba | sed -n '420,455p;540,612p'
unzip -p /Users/kaikoenig/Library/Java/JavaVirtualMachines/jbr-21.0.11/Contents/Home/lib/src.zip java.net.http/java/net/http/HttpResponse.java | nl -ba | sed -n '1178,1201p'
```

Versioned public references corresponding to those API contracts: [Java 17 `BodyHandlers.ofInputStream`](https://docs.oracle.com/en/java/javase/17/docs/api/java.net.http/java/net/http/HttpResponse.BodyHandlers.html#ofInputStream()), [Java 17 `BodySubscribers.ofInputStream`](https://docs.oracle.com/en/java/javase/17/docs/api/java.net.http/java/net/http/HttpResponse.BodySubscribers.html#ofInputStream()), [Java 21 `BodySubscribers.ofInputStream`](https://docs.oracle.com/en/java/javase/21/docs/api/java.net.http/java/net/http/HttpResponse.BodySubscribers.html#ofInputStream()). The actual cross-check used local archives; no external network was used for these experiments.

## Smallest planning consequence and limits

1. **Use a status-only response primitive:** receive with `ofInputStream`, obtain status/needed headers, immediately close the stream in structured cleanup, and never parse/drain/log the body. This is a supported public primitive, not hand-built reactive infrastructure. A generic expression of the operation is `response = client.send(request, ofInputStream()); status = response.statusCode(); response.body().close()` with guaranteed cleanup if intervening code fails. This is descriptive pseudocode, not an SDK implementation.
2. **Separate pending exchange and returned body ownership.** Before headers, request timeout or the existing lifecycle cancellation path can act on the pending operation. After headers, the stream must be closed; canceling an already completed response future is ineffective in the observed cases. The actual implementation must still make this ownership handoff race-safe and keep cleanup failures observable. This experiment does not implement that handoff.
3. **Do not introduce a custom body subscriber or extra body timer merely to ignore a body.** No application body read waits for EOF in the selected path. If later qualification demonstrates a problematic close/cancel case, revisit that case specifically. Neither a custom subscriber nor a timer automatically provides stronger physical-cancellation guarantees.
4. **Retain honest bounds.** All measured primary body closes returned in 5–8,875 µs; this small sample is not an SLA. Keep any physical task reservation until the task actually finishes, including its cleanup. Caller wait expiry alone cannot certify termination. Pending headers, DNS, TLS, upload, scheduling stalls, and resource exhaustion remain separate tests.
5. **Do not let a local status probe decide product acceptance/retry semantics.** The chosen service contract determines whether receiving a particular valid status is enough. Preserve the distinction between observed status, cleanup result, and actual remote service acceptance; in particular, do not invent a body-dependent success requirement or silently retry an already accepted event merely to recover cleanup.

No measured close hung or waited for server EOF; there is therefore no empirical reason here to replace this primitive. Conversely, API/source and these local observations are insufficient to promise close always returns by a fixed deadline.

Not tested: TLS, proxies, DNS, large/stalled request upload, malicious headers, HTTP/2, read/close concurrency, cancellation exactly racing header delivery, repeated-close behavior, global shutdown races, many simultaneous responses, connection reuse under completed bodies, memory/FD pressure, low-resource failure, another vendor/update, or actual ingestion. The unfinished bodies were deliberately held until peer closure with bounded fixture safeguards, not observed forever. Server peer EOF does not prove all client-side internal tasks/resources were synchronously reclaimed.

## Evidence identity and cleanup

SHA-256 values recorded before scratch removal:

| Disposable artifact | SHA-256 |
| --- | --- |
| Initial `ResponsePremises.java` | `71534583d9a10afebf07a116fabd661ccf493158db1553116e3817432da70532` |
| Follow-up `ResponsePremises.java` | `897f76e303732542c077b5dea2d7fd48d727f640a7a212fb0147f93f8baca61d` |
| Initial 20-child `observations.json` | `fd3b5460b7a8e399f048e588e7a5d00f5378ac7df5d13e8f17591d19c73f14cb` |
| Six-child `followup.json` | `0389736226e83a97c4b4f3cdb7c39759a07ba345a6c4a17af2f31aa89fa6778c` |

Every child printed `ACCEPTED_CONNECTIONS=2` and `CLEANUP handlersTerminated=true acceptorAlive=false`. All child processes were reaped. Server observations above were collected **before** fixture teardown, not produced by forcibly closing the fixture afterward. Scratch Java/classes/logs under `.amp/in/http-response-probes/` were removed; no matching Java child or listener on the recorded probe ports remained. This note is the only durable output.

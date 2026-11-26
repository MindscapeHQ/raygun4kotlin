# Oracle initial assessment: Raygun Kotlin Crash Reporting

Status: initial architectural review, not the final plan or approval to implement. This review is an input to the requested iterative planning window of at least two hours; it does not claim that window has elapsed. No provider implementation, dependency installation, builds, or runtime experiments were performed.

## Does Kotlin need another wire implementation?

### Takeaway

Do not approve a universal Kotlin SDK yet. Start with a product decision and adapter feasibility tests: Kotlin-facing integration over existing platform providers is the default hypothesis, not a requirement to preserve their behavior. A new protocol implementation needs a demonstrated target or capability gap, not merely a Kotlin package name.

### Cited findings

- The Java client already accepts `Throwable`, tags, and custom data, builds a message, and serializes/posts it. Its `sendUnhandled` adds an unhandled tag; that method alone does not install a runtime handler. Its send path performs the network call directly and exposes an integer status. These are usable seams, but not evidence of a complete Kotlin product or crash-durability guarantee. [Java client, lines 90–219](file:///Users/kaikoenig/code/raygun/raygun4java/core/src/main/java/com/mindscapehq/raygun4java/core/RaygunClient.java#L90-L219)
- The Android provider is already written in Kotlin. Its public `send` methods delegate to `CrashReporting`, whose ordinary path launches work and enqueues a report. A second Kotlin-written Android transport would duplicate existing responsibility unless it solves a measured deficiency. [Android client, lines 140–206](file:///Users/kaikoenig/code/raygun/raygun4android/provider/src/main/java/com/raygun/raygun4android/RaygunClient.kt#L140-L206); [Android reporting, lines 103–129](file:///Users/kaikoenig/code/raygun/raygun4android/provider/src/main/java/com/raygun/raygun4android/CrashReporting.kt#L103-L129)
- Reusing Android is not free: its provider depends on AppCompat, Gson, OkHttp, Timber, and WorkManager and declares Android SDK requirements. Assess these costs explicitly rather than importing them into non-Android JVM consumers. [Android build, lines 27–86](file:///Users/kaikoenig/code/raygun/raygun4android/provider/build.gradle.kts#L27-L86)
- Apple has a KSCrash installation and report sink as well as HTTP delivery. Its handled `NSException` path supplies `callStackSymbols` or the current native stack to `reportUserException`. Wrapping a Kotlin exception in `NSException` therefore does not, by itself, establish preservation of the original Kotlin throw site or cause tree. [Apple installation, lines 27–61](file:///Users/kaikoenig/code/raygun/raygun4apple/Sources/Raygun/RaygunCrashInstallation.m#L27-L61); [Apple exception path, lines 231–264](file:///Users/kaikoenig/code/raygun/raygun4apple/Sources/Raygun/RaygunClient.m#L231-L264)
- JS exposes manual `send`, attaches TraceKit reporting, and separately attaches an unhandled-promise-rejection listener. These are concrete browser integration seams, not evidence of Kotlin/Wasm compatibility. [JS reporting, lines 186–263](file:///Users/kaikoenig/code/raygun/raygun4js/src/raygun.js#L186-L263); [JS rejection handling, lines 454–478](file:///Users/kaikoenig/code/raygun/raygun4js/src/raygun.js#L454-L478)
- Flutter's public path accepts a supplied stack or constructs a current stack before calling its reporting layer. A cross-platform reporting facade can thus exist without demonstrating automatic OS crash capture; a successful send method is not sufficient architectural precedent. [Flutter public API, lines 59–118](file:///Users/kaikoenig/code/raygun/raygun4flutter/lib/raygun4flutter.dart#L59-L118)

Source snapshots inspected: Java `4e39e85a4a1dde3697e70200e611664557fc794e`; Android `a8557c6ceb085b98e54380309b035f0b56b7acf2`; Apple `2068d478f21ed1dec98f90bb60de07f4b708067c`; Flutter `2aedfc117394401d837019129218809b133afea2`; JS `728503e312644514853137ad4343e9f82a3d2541`. File links refer to the local checkouts inspected, not necessarily published packages. Separate researchers must establish release applicability and authoritative API compliance.

### Inferences

The following are competing proposals, not descriptions of implemented behavior:

| Minimal architecture | Appropriate product | Principal cost or rejection criterion |
| --- | --- | --- |
| A. Documentation and targeted improvements in existing providers | Kotlin/JVM or Android customers whose actual gap is examples, coroutine guidance, or API ergonomics | No separate artifact to market; fails if common-source consumption is a validated requirement |
| B. Separate Kotlin platform adapters, with no shared runtime initially | Idiomatic JVM API over Java, Android integration over Android, later browser integration over JS | Dependency and semantic differences remain visible; reject a delegate that cannot preserve stack fidelity, privacy, lifecycle, or the required delivery contract |
| C. Small Kotlin Multiplatform facade with platform backends | Customers need to call reporting from `commonMain`, initially across a narrow named set such as Android and Apple | Common API can overpromise unsupported behavior; Apple interop and exception conversion require proof; do not make every platform implement every capability |
| D. Fresh Kotlin reporting implementation for one proven gap | An underserved runtime, or a delegate whose repair is more expensive than replacement | Own serialization, delivery, retry, storage, security, migration, and maintenance for that target; a common wire model still does not supply common crash capture |

Provisional preference: A if discoverability/ergonomics is the problem; B if a distinct supported Kotlin API adds value; C only if common-source integration is required. Keep D available for a specific failed adapter, rather than interpreting one failure as justification to replace every provider.

Decide using these gates, in order:

1. **Customer and runtime:** name the first application and its runtime, not just the language. Android, JVM servers, and an Android/iOS shared library are different products.
2. **Capability and correctness:** require original error location, classification, context, privacy filtering, and delivery semantics. Grade every provider against that contract; parity is not a passing grade.
3. **Repair versus replacement:** identify missing seams and estimate a contained upstream fix before proposing a second stack. Sharing a wire format does not require sharing an implementation.
4. **Operational ownership:** assign who diagnoses duplicate/lost reports, releases delegate updates, tests backend compatibility, and maintains target-specific tooling.
5. **Consumer cost:** compare dependency size, compiler metadata compatibility, Gradle/Xcode/npm integration, minimum platform versions, initialization cost, and migration burden using actual consumer builds.

Required product capabilities proposed for the first supported target: truthful capture coverage; useful original stack and cause information within defined limits; app version and explicit user/context attachment; bounded resource use; privacy filtering before persistence and upload; diagnosable reporting failures; and an explicit acceptance/durability/delivery contract. Product must confirm this contract before scope is frozen.

Accidental inherited design to avoid making requirements: global singleton configuration, an integer/`void` send result, arbitrary-object reflection serialization, copying another provider's dependency stack, RUM coupling, live mutable global context, automatically collecting every available identifier, and matching every legacy feature. Reuse working internals selectively; do not freeze them into a new common API.

### Gaps

- Is the request driven by Kotlin server adoption, Android discoverability, common-source mobile code, Compose Multiplatform, browser code, or a contractual target list? No demand evidence was supplied.
- Does the product need a new package, or would documented existing support plus provider improvements satisfy it? What measurable outcome justifies a new maintenance surface?
- Which delegate versions are actually released, supported, and acceptable to consumers? Local source quality and compatibility are not release evidence.
- Can each delegate accept an explicit normalized error/stack, disable overlapping automatic hooks, apply privacy controls before caching, and expose sufficient delivery diagnostics? Source researchers should verify these seams rather than infer them from method names.

## What can each target truthfully promise about crashes?

### Takeaway

Specify capture and delivery independently, per runtime. Handled exceptions, unhandled language exceptions, and OS/native fatal failures need separate contracts and separate tests; neither HTTP posting nor a common `Throwable` facade establishes all three.

### Cited findings

- Kotlin's coroutine guide distinguishes root `launch` failures from `async` failures retained for `await`; child handling propagates to parents, supervision changes behavior, and ordinary cancellation is ignored by exception handlers. A `CoroutineExceptionHandler` is not a universal observer of coroutine failures. [Kotlin coroutine exception handling](https://kotlinlang.org/docs/exception-handling.html)
- Kotlin/Native's documented hook runs when an uncaught exception reaches a Kotlin boundary, returns the previous hook when installed, and gives the hook control of subsequent processing. The documentation recommends `terminateWithUnhandledException` for consistent terminating behavior. This establishes a language-boundary facility, not a general signal/Mach crash handler. The retrieved API page labels this API experimental; verify against the selected compiler version. [Kotlin/Native unhandled exception hook](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.native/set-unhandled-exception-hook.html)
- Android separates ordinary asynchronous reporting from an unhandled path that attempts local persistence on a daemon thread and joins it with a default 2,000 ms bound. Its uncaught handler delegates to the prior handler in `finally`. That is a useful separation to test, not proof that all crash-time work completes safely. [Android crash persistence, lines 157–197](file:///Users/kaikoenig/code/raygun/raygun4android/provider/src/main/java/com/raygun/raygun4android/CrashReporting.kt#L157-L197); [Android handler, lines 230–271](file:///Users/kaikoenig/code/raygun/raygun4android/provider/src/main/java/com/raygun/raygun4android/CrashReporting.kt#L230-L271)
- The same Android crash payload builder invokes the configurable before-send callback and collects environment/network/context information. Handler reuse must therefore test callback stalls, allocation failure, and dependency behavior under crash conditions; a timeout is not a proof that these dependencies are safe. [Android payload building, lines 131–154 and 199–227](file:///Users/kaikoenig/code/raygun/raygun4android/provider/src/main/java/com/raygun/raygun4android/CrashReporting.kt#L131-L227)
- Apple updates KSCrash user information when context changes, rather than relying only on HTTP-time enrichment. This is a relevant context-snapshot pattern, not evidence of Kotlin/Native frame fidelity. [Apple crash context, lines 400–426](file:///Users/kaikoenig/code/raygun/raygun4apple/Sources/Raygun/RaygunClient.m#L400-L426)

### Inferences

Proposed coverage boundaries for research and product sign-off:

| Runtime | Handled errors | Unhandled language errors | OS/native fatal failures |
| --- | --- | --- | --- |
| JVM, excluding Android | Evaluate direct Java delegation first | Explicit thread/framework integration; coroutine semantics documented separately | Out of initial scope; no promise for VM aborts or process termination |
| Android | Evaluate existing Android client first | Reuse one verified handler owner; test coroutine and lifecycle boundaries | Separate native/NDK capability decision; Kotlin hooks are not an NDK crash reporter |
| Kotlin/JS browser | Verify generated exception conversion to JS provider | Browser errors and rejection events require target-specific tests | Browser/renderer termination is not ordinary JS error capture |
| Kotlin/JS Node | Separate product decision from browser JS | Evaluate Node-specific integration, not browser globals | Native process failures are separate |
| Kotlin/Native Apple | Prove explicit stack/cause conversion before declaring an adapter sufficient | Prove language hook composition and termination behavior | Prefer a validated Apple crash backend; verify symbolication, overlap, and termination interaction |
| Kotlin/Native Linux/Windows | Explicitly unsupported until demand and feasibility are established | Separate runtime-specific evaluation | Do not imply Apple backend portability |
| Wasm | Experimental feasibility only if demanded | Establish host, exception representation, stack extraction, and runtime/toolchain versions first | Do not equate a Wasm trap with recoverable Kotlin exception reporting |

These entries are recommended boundaries, not verified support claims. Browser-hosted Wasm and non-browser WASI must not be grouped under one unchecked support badge.

Reliability acceptance criteria proposed for every selected backend:

- **Preserve failure semantics:** do not swallow an exception or convert a fatal exit into apparent recovery. Preserve prior handlers, define install/uninstall ownership, and prevent recursive SDK reporting.
- **One capture owner:** define what happens when application code reports then rethrows, coroutine handling forwards to a thread hook, or a Kotlin/Native hook precedes a native abort report. Prefer ownership rules over broad time-window deduplication that could discard genuinely repeated errors.
- **Separate normal and failing-process paths:** asynchronous HTTP is acceptable for an explicitly documented normal path; a fatal path needs bounded minimal capture and, where supported, durable replay. Do not promise capture of forced kill, arbitrary OOM, or power loss.
- **Bound hostile input:** cap stack depth, causes, suppressed errors, breadcrumbs, custom-data size, and recursion. Decide how cycles, invalid values, callback failure, full disks, and corrupt cached reports behave.
- **Snapshot context:** define whether metadata is captured when the API is called, when the queue runs, or when a stored report retries. Avoid attributing an old crash to the user logged in after restart.
- **State delivery truthfully:** distinguish accepted in memory, persisted locally, and accepted by the service. Do not retrofit a durable-return promise onto a delegate that only enqueues asynchronously. Retry policy needs explicit treatment of permanent failures and ambiguous outcomes; do not claim exactly-once delivery.
- **Make privacy architectural:** filter before disk as well as network, isolate credentials/endpoints across cached reports, define retention and opt-out deletion, and avoid payload/credential leakage in diagnostics.
- **Prove usability in release builds:** stack presence is not enough. Verify source maps, Android obfuscation mapping, and Apple symbols/build identifiers with the actual toolchain and Raygun UI.

### Gaps

- The authoritative API researcher must settle error classification, payload limits, grouping inputs, client identity, endpoint configuration, retry responses, and symbolication requirements. Do not adopt a sibling provider's serialized choices as the specification.
- The Kotlin constraints researcher must verify supported compiler/runtime combinations, JS error representation, Native hook interaction, and Wasm facilities. This review deliberately does not assert a universal conversion mechanism.
- Product must define whether offline durability is required for handled events and what latency/retention budgets apply. A crash-reporting label alone does not resolve those choices.

## What evidence should change the recommendation before a phased rollout?

### Takeaway

Use the remaining iterative planning window to falsify adapter viability and narrow the first supported runtime set. Approve an end-to-end target slice only after the capture-to-dashboard and failure-semantics checks are specified; add platforms through independent gates rather than a universal launch promise.

### Cited findings

- Java exposes message-building, serialization, callbacks, and direct sending in one client, which supplies concrete seams for an adapter assessment but also exposes synchronous delivery semantics to investigate. [Java client, lines 149–235](file:///Users/kaikoenig/code/raygun/raygun4java/core/src/main/java/com/mindscapehq/raygun4java/core/RaygunClient.java#L149-L235)
- Android already has published-consumer compatibility constraints and a separate Kotlin API/language version configuration. Merely building an SDK with a recent compiler is not the relevant compatibility check for its consumers. [Android agent guidance](file:///Users/kaikoenig/code/raygun/raygun4android/AGENTS.md); [Android compiler configuration, lines 57–64](file:///Users/kaikoenig/code/raygun/raygun4android/provider/build.gradle.kts#L57-L64)
- Apple manual exception reporting passes native symbols to KSCrash, while JS manual reporting computes a JS stack. Those different seams make original-location preservation the decisive adapter test, not the ability to invoke a method from Kotlin. [Apple manual reporting](file:///Users/kaikoenig/code/raygun/raygun4apple/Sources/Raygun/RaygunClient.m#L244-L258); [JS manual reporting](file:///Users/kaikoenig/code/raygun/raygun4js/src/raygun.js#L245-L254)

### Inferences

The following are proposed validation spikes for later execution, not experiments completed in this review:

1. **Adapter fidelity spike:** for the chosen first runtime, capture a known throw site with nested causes, custom context, and non-ASCII text through the proposed delegate. Compare the payload and Raygun UI with a direct provider baseline. Failure means repair or reject that seam; it does not automatically justify a universal wire stack.
2. **Coroutine semantics spike:** cover root `launch`, awaited and unawaited `async`, child failure, supervised failure, explicit handling/rethrow, cancellation, and a prior thread handler. Record report count, handled/unhandled classification, and whether application behavior changes. Expected zero reports is a necessary control, not a missing feature.
3. **Fatal lifecycle spike:** in a separate child process or real test application, trigger an uncaught language exception offline, observe handler delegation and exit, restart, and inspect replay. Test blocked/throwing callbacks, full/unwritable storage, and capture timeout. Native fatal crash tests are separate and run only for a backend that explicitly claims them.
4. **Apple boundary spike, only if Apple is selected:** compare a handled Kotlin error, an unhandled Kotlin boundary error, and an independent native fatal crash. Check original Kotlin location, cause preservation, fatal exit behavior, duplicate capture, symbols, and context after restart. Reject a bridge that merely reports its own conversion stack.
5. **Browser or Wasm spike, only if selected:** validate a production/minified build with source maps, generated Kotlin errors, rejection handling, and host termination controls. Test Wasm separately from JS; a compiling interop call is not a passing result.
6. **Delivery and consumer spike:** exercise a controllable local endpoint with success, authentication rejection, payload rejection, transient failure, throttling where specified by the API, timeout, and ambiguous disconnection. Build real consumers on the oldest proposed toolchains; measure dependency and initialization cost. Verify privacy filtering before disk, replay retention, and absence of secrets in logs.

Proposed phases, each leaving an independently usable product:

1. **Finish discovery and decision record.** Obtain customer priorities and merge the three researchers' findings. Produce a runtime-by-capture support table, delegate acceptance scorecard, and explicit product contract. Exit: choose A/B/C/D for the first slice with named reasons and rejected assumptions.
2. **Validate one thin end-to-end slice.** Choose JVM if server Kotlin is the demand, Android if Android integration is the demand, or Android/Apple together only if common-source mobile reporting is the demand. Define regression fixtures before changing delegates. Exit: original error reaches the dashboard, privacy and classification are correct, and the consumer can integrate with supported tooling.
3. **Harden only promised capture paths.** Add lifecycle, persistence, concurrency, quota, handler-composition, and release-symbolication checks for the selected backend. Exit: measured acceptance and loss boundaries match documentation; unsupported failure classes are explicit.
4. **Pilot and stabilize.** Validate with representative customers, publish migration/coexistence guidance and diagnostics, and establish who owns delegate releases and incident triage. Exit: no unexplained duplicate/lost-event behavior in the pilot, and reproducible consumer verification is part of CI.
5. **Expand by evidence.** Add another backend only when a customer requirement and a passing target-specific spike justify its maintenance cost. Introduce a shared wire implementation only where demonstrated duplication or failed delegation makes it worthwhile. JS, non-Apple Native, and Wasm are not automatic follow-on commitments.

Proposed use of the overall two-hour planning window: spend the first review cycle reconciling source/API/runtime research; the next cycle challenge adapter seams, failure semantics, and product assumptions; then revise the scope and acceptance matrix before issuing a final plan. The coordinator should track actual elapsed time, run additional review cycles as needed, and not substitute this initial note for the requested planning duration. Do not spend that window implementing a preferred architecture before its premise is established.

### Gaps

Questions to resolve after research, in priority order:

1. Which real customer and runtime combination defines the first release, and must reporting be callable from `commonMain`?
2. Is the product promise manual error reporting, automatic unhandled language reporting, OS/native fatal capture, or an explicitly selected combination?
3. What does a successful report call mean, and what offline/crash-time durability is required?
4. Which provider deficiencies violate required behavior, which can be repaired upstream, and which are merely stylistic differences?
5. Can Apple and JS preserve original Kotlin error identity and location through supported public seams? Can all selected providers compose hooks without altering termination or doubling reports?
6. What are the supported Kotlin/compiler/platform/tooling versions, and who owns their ongoing test matrix?
7. What data collection is permitted by default, how is pre-persistence filtering enforced, and what retention/opt-out guarantees are required?
8. Is there an actual Wasm or non-Apple Native customer? If not, record those targets as out of scope rather than designing speculative portability layers.

Assumptions made for this initial review: crash reporting is the only requested product, not RUM/APM; no runtime is contractually required until product confirms it; sibling repositories are evidence to evaluate, not standards to reproduce; this file is the only requested repository change. No architecture is approved for implementation by this note.

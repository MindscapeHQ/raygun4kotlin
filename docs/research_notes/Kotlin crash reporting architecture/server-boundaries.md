# JVM server-framework exception ownership

Research date: **25 November 2026**. User-confirmed requirements: **Kotlin/JVM manual+unhandled reporting in the first release, Kotlin-first UX, future KMP separately**. Runtime floor, HTTP implementation, coroutine dependency policy, SDK method names, and backend handled/unhandled fields are not user-confirmed here. This note researches application integration, not provider implementation.

Version scope: **Ktor 3.6.1**, commit `26cc0037c9f671bbd090633aa2880badb7045855`; **Spring Framework 7.0.8**, commit `9e8cea3ef8ae02efb7956b071cd7bbef7c22cb82`, for both MVC and WebFlux; coroutine semantics from **kotlinx.coroutines 1.10.2**. Ktor's current release page lists 3.6.1, dated **30 October 2026** ([release documentation](https://ktor.io/docs/releases.html)). Spring 7.0 is a supported production line in the [official versions policy](https://github.com/spring-projects/spring-framework/wiki/Spring-Framework-Versions); 7.0.8 is a representative reproducible implementation pin, **not a recommendation to deploy an old patch**. Spring's rolling reference pages currently identify 7.0.10; source claims below use the inspected 7.0.8 pin. Recheck supported patches and security advisories when building customer fixtures.

## 1. Where do server failures belong, and what can the JVM default handler miss?

### Takeaway

“Unhandled request failure” usually means **not recovered by the application's request policy**, not an exception that terminates a JVM thread. Capture these through the ordinary manual SDK entry point at one framework/application error boundary; retain the JVM unhandled hook for genuinely escaping thread failures, without claiming it catches all requests.

### Cited Findings

#### Ktor call ownership and recovery

- Ktor's `CallFailed` hook wraps downstream call processing in `coroutineScope`, catches `Throwable`, invokes the registered handler, and rethrows automatically if the response is not sent. A handler that returns after a sent response can suppress propagation; a handler that explicitly throws preserves propagation of that failure. This is not a process/thread-death hook. [CommonHooks.kt, lines 33–56](https://github.com/ktorio/ktor/blob/26cc0037c9f671bbd090633aa2880badb7045855/ktor-server/ktor-server-core/common/src/io/ktor/server/application/hooks/CommonHooks.kt#L33-L56); [official custom-plugin hook documentation](https://ktor.io/docs/server-custom-plugins.html).
- `StatusPages` itself uses `CallFailed`. It selects the nearest matching exception handler, marks the call, and runs that handler; when none matches, it throws the cause. Status-based handling is separate. Its `unhandled { ... }` callback is a **fallback for unhandled calls**, not a universal uncaught-exception callback. [StatusPages.kt, lines 34–110](https://github.com/ktorio/ktor/blob/26cc0037c9f671bbd090633aa2880badb7045855/ktor-server/ktor-server-plugins/ktor-server-status-pages/common/src/io/ktor/server/plugins/statuspages/StatusPages.kt#L34-L110), [lines 179–185](https://github.com/ktorio/ktor/blob/26cc0037c9f671bbd090633aa2880badb7045855/ktor-server/ktor-server-plugins/ktor-server-status-pages/common/src/io/ktor/server/plugins/statuspages/StatusPages.kt#L179-L185); [StatusPages documentation, dated 30 October 2026](https://ktor.io/docs/server-status-pages.html).
- The engine pipeline catches failures from application execution and routes them to failure handling/logging. It maps known request exceptions to 400/404/413/415 and timeouts to 504; otherwise it uses 500. It will not replace an already committed/sent response. Therefore ordinary failed requests can be handled without ever escaping to a JVM thread handler. [DefaultEnginePipeline.kt, lines 35–47](https://github.com/ktorio/ktor/blob/26cc0037c9f671bbd090633aa2880badb7045855/ktor-server/ktor-server-core/common/src/io/ktor/server/engine/DefaultEnginePipeline.kt#L35-L47), [lines 69–114](https://github.com/ktorio/ktor/blob/26cc0037c9f671bbd090633aa2880badb7045855/ktor-server/ktor-server-core/common/src/io/ktor/server/engine/DefaultEnginePipeline.kt#L69-L114).
- Ktor's application scope has a `SupervisorJob` linked to its parent. Its default coroutine exception-handler implementation logs rather than rethrowing, excluding cancellation and `IOException`. Do not assume every engine/version installs exactly the same context, or that the JVM global hook supersedes it. [Application.kt, lines 131–137](https://github.com/ktorio/ktor/blob/26cc0037c9f671bbd090633aa2880badb7045855/ktor-server/ktor-server-core/common/src/io/ktor/server/application/Application.kt#L131-L137), [DefaultUncaughtExceptionHandler.kt, lines 12–33](https://github.com/ktorio/ktor/blob/26cc0037c9f671bbd090633aa2880badb7045855/ktor-server/ktor-server-core/common/src/io/ktor/server/engine/DefaultUncaughtExceptionHandler.kt#L12-L33).

#### Spring MVC: resolution is not thread failure

- `DispatcherServlet` tries the ordered `HandlerExceptionResolver` chain and stops at the first non-null result. An empty `ModelAndView` means handled without a view; null means continue; if all return null, the exception is rethrown toward the Servlet container. `@ExceptionHandler` / `@ControllerAdvice` participate via `ExceptionHandlerExceptionResolver`. [DispatcherServlet.java, lines 1207–1255](https://github.com/spring-projects/spring-framework/blob/9e8cea3ef8ae02efb7956b071cd7bbef7c22cb82/spring-webmvc/src/main/java/org/springframework/web/servlet/DispatcherServlet.java#L1207-L1255), [HandlerExceptionResolver contract, lines 35–52](https://github.com/spring-projects/spring-framework/blob/9e8cea3ef8ae02efb7956b071cd7bbef7c22cb82/spring-webmvc/src/main/java/org/springframework/web/servlet/HandlerExceptionResolver.java#L35-L52), [official MVC exception documentation](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-servlet/exceptionhandlers.html).
- `afterCompletion` is not an all-controller-errors observer: after successful resolver handling, MVC explicitly calls it with a null exception. A filter surrounding `chain.doFilter` also cannot catch an exception already resolved inside MVC. Conversely, errors raised in an outer Servlet filter are not automatically MVC-controller-advice errors. [DispatcherServlet.java, lines 1022–1061](https://github.com/spring-projects/spring-framework/blob/9e8cea3ef8ae02efb7956b071cd7bbef7c22cb82/spring-webmvc/src/main/java/org/springframework/web/servlet/DispatcherServlet.java#L1022-L1061); [MVC exception scope](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-servlet/exceptionhandlers.html).
- MVC async processing releases the original filter/servlet thread while the response stays open. `Callable` exceptions and `DeferredResult.setErrorResult(exception)` return through an **ASYNC redispatch** and normal exception resolution. `OncePerRequestFilter` defaults to skipping subsequent ASYNC and ERROR dispatches; “once per request” is not a guarantee of observing an entire cross-thread request lifetime. [official async lifecycle and error documentation](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-ann-async.html), [OncePerRequestFilter.java, lines 188–217](https://github.com/spring-projects/spring-framework/blob/9e8cea3ef8ae02efb7956b071cd7bbef7c22cb82/spring-web/src/main/java/org/springframework/web/filter/OncePerRequestFilter.java#L188-L217).

#### Spring WebFlux: observe an error signal, not just a method throw

- `WebHttpHandlerBuilder` discovers ordered `WebFilter` and `WebExceptionHandler` beans. It constructs a filtering handler **inside** exception handling, with the HTTP adapter outside both. Consequently, a filter may see an error that a later outer exception handler will recover; a filter cannot see an error already recovered inside its downstream publisher. [WebHttpHandlerBuilder.java, lines 174–189](https://github.com/spring-projects/spring-framework/blob/9e8cea3ef8ae02efb7956b071cd7bbef7c22cb82/spring-web/src/main/java/org/springframework/web/server/adapter/WebHttpHandlerBuilder.java#L174-L189), [lines 424–431](https://github.com/spring-projects/spring-framework/blob/9e8cea3ef8ae02efb7956b071cd7bbef7c22cb82/spring-web/src/main/java/org/springframework/web/server/adapter/WebHttpHandlerBuilder.java#L424-L431).
- The exception-handler chain converts synchronous throws to `Mono.error` and applies each handler through `onErrorResume`. Once a handler completes normally, subsequent handlers receive no error. Controller/result handling can recover errors even earlier through `DispatchExceptionHandler`. [ExceptionHandlingWebHandler.java, lines 73–87](https://github.com/spring-projects/spring-framework/blob/9e8cea3ef8ae02efb7956b071cd7bbef7c22cb82/spring-web/src/main/java/org/springframework/web/server/handler/ExceptionHandlingWebHandler.java#L73-L87), [DispatcherHandler.java, lines 160–177](https://github.com/spring-projects/spring-framework/blob/9e8cea3ef8ae02efb7956b071cd7bbef7c22cb82/spring-webflux/src/main/java/org/springframework/web/reactive/DispatcherHandler.java#L160-L177); [official WebFlux exception chain](https://docs.spring.io/spring-framework/reference/web/webflux/reactive-spring.html).
- The adapter handles unresolved errors by attempting a 500 response; after commitment it can recognize/log a disconnect or propagate the original error to the server. A stream can therefore fail after a 200 and partial body have already been written. [HttpWebHandlerAdapter.java, lines 358–381](https://github.com/spring-projects/spring-framework/blob/9e8cea3ef8ae02efb7956b071cd7bbef7c22cb82/spring-web/src/main/java/org/springframework/web/server/adapter/HttpWebHandlerAdapter.java#L358-L381).
- Reactor's `doOnError` observes and then propagates an error signal; `onErrorResume` substitutes another publisher. `doFinally` includes cancellation, which is distinct from an `onError` signal. Source: [Mono 3.8.6 API: doOnError, onErrorResume, doFinally](https://projectreactor.io/docs/core/3.8.6/api/reactor/core/publisher/Mono.html). This is a versioned operator-contract reference, not a claim that every customer resolves Reactor 3.8.6.

#### Coroutines, executors, and scheduled work

- Children normally delegate failure to parents; installing `CoroutineExceptionHandler` in a request child does not make it a local catch. A supervised `launch` can use its own handler; `async` retains failure in `Deferred` and may also cancel an ordinary non-supervisor parent. The exception handler is last resort, after failure, not recovery. Cancellation exceptions are normally ignored. [CoroutineExceptionHandler.kt, lines 52–95](https://github.com/Kotlin/kotlinx.coroutines/blob/5f8900478a8e20c073145b1608fbc71fe3d7378b/kotlinx-coroutines-core/common/src/CoroutineExceptionHandler.kt#L52-L95), [Supervisor.kt, lines 14–24](https://github.com/Kotlin/kotlinx.coroutines/blob/5f8900478a8e20c073145b1608fbc71fe3d7378b/kotlinx-coroutines-core/common/src/Supervisor.kt#L14-L24).
- `ExecutorService.submit` / `FutureTask` retain computational exceptions; even `ThreadPoolExecutor.afterExecute` does not receive them in its throwable parameter. A never-observed failed `Future` can therefore be invisible to the default thread handler. Observe the task's failure at its application owner or inspect the completed future, preserving the cause and treating cancellation separately. [JDK 17 ThreadPoolExecutor: afterExecute](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html).
- JDK periodic scheduled execution suppresses later executions after a thrown failure, retaining that failure for `Future.get`; `ScheduledThreadPoolExecutor` even wraps `execute` work as scheduled futures. Spring's task error utility instead defaults to **log and suppress for repeating tasks**, and log and propagate for one-shot tasks. A generic wrapper that catches and swallows or rethrows differently can change whether the next run occurs. [JDK 17 ScheduledThreadPoolExecutor](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/concurrent/ScheduledThreadPoolExecutor.html), [Spring TaskUtils.java, lines 41–80 and 89–110](https://github.com/spring-projects/spring-framework/blob/9e8cea3ef8ae02efb7956b071cd7bbef7c22cb82/spring-context/src/main/java/org/springframework/scheduling/support/TaskUtils.java#L41-L110).

### Inferences

- A server integration should manually capture an **unexpected failure escaping the selected recovery boundary**, even though the framework subsequently generates an error response and the worker remains alive. This is separate from deciding what Raygun ingestion calls “handled,” “unhandled,” or “fatal.” Do not route a request error through `Thread.getDefaultUncaughtExceptionHandler()` merely to get a backend classification, and do not mark a JVM process as dying when the framework is serving a 500.
- Report neither every 4xx nor every thrown business exception. Authentication/validation/not-found, successful fallback/retry, expected request timeout, shutdown cancellation, and client disconnect need explicit application policy. A returned 500 with no throwable is a status/operational signal, not automatically a crash report; do not fabricate a throwable/stack from the observer. Unexpected backend timeouts can still merit a report when the application declares them faults—do not blanket-ignore all timeout/IO exceptions.
- Exclude routine `CancellationException` at these request observers and preserve propagation. Do not use `runBlocking`, `NonCancellable`, detached `GlobalScope`, or a replacement supervisor to prolong a request merely for delivery. An application-level background job has its own owner; it is not automatically a request child, and its handler must not retain a dead request object.
- Exactly one capture owner is an integration policy, not a magical property of manual capture. Choose the existing error responder, one observation-only boundary, or an intentionally configured logging bridge. Do not install all three and expect the SDK to infer that different wrappers/log records mean the same incident.

### Gaps

- Customer engines, Spring Boot versions, resolver/filter ordering, security filters, request cancellation settings, custom advice, logging adapters, and scheduler configuration are unknown. Framework pins establish mechanisms, not a tested coverage matrix for every engine/Boot combination.
- Ktor's release documentation establishes a current stable release, not a contractual long-term maintenance SLA. Spring support status is line-level; production deployments need current patch/advisory review.
- Backend handled/unhandled/fatal classification is outside this assignment. A framework-level “unhandled” label must not be assumed to map to a particular ingestion field.

## 2. What is the smallest safe application-owned integration?

### Takeaway

Document short integration recipes rather than shipping mandatory framework modules. Keep reporting **non-suspending, prompt, thread-safe, and nonthrowing**, pass the original throwable, and leave response generation, propagation, cancellation, and lifecycle ownership with the application/framework.

### Cited Findings

- Ktor `CallFailed` is explicitly a public plugin hook, while `StatusPages` already owns exception-to-response mapping. The source establishes why installing another observer at an arbitrary pipeline nesting position can either miss recovered exceptions or see errors before another owner recovers them. [public hooks documentation](https://ktor.io/docs/server-custom-plugins.html), [CallFailed implementation](https://github.com/ktorio/ktor/blob/26cc0037c9f671bbd090633aa2880badb7045855/ktor-server/ktor-server-core/common/src/io/ktor/server/application/hooks/CommonHooks.kt#L33-L56), [StatusPages implementation](https://github.com/ktorio/ktor/blob/26cc0037c9f671bbd090633aa2880badb7045855/ktor-server/ktor-server-plugins/ktor-server-status-pages/common/src/io/ktor/server/plugins/statuspages/StatusPages.kt#L90-L110).
- MVC's `extendHandlerExceptionResolvers` is called after defaults are installed; configuring a replacement resolver list instead can remove defaults. This makes a **tail observer returning null** an actual non-response-owning seam for exceptions that earlier resolvers did not resolve. [WebMvcConfigurationSupport.java, lines 975–1018](https://github.com/spring-projects/spring-framework/blob/9e8cea3ef8ae02efb7956b071cd7bbef7c22cb82/spring-webmvc/src/main/java/org/springframework/web/servlet/config/annotation/WebMvcConfigurationSupport.java#L975-L1018).
- Ktor exposes application stop-preparing/stopping/stopped events, including public monitor subscriptions; Spring `SmartLifecycle` supplies ordered/asynchronous stop with a completion callback and reverse phase order at shutdown. [Ktor lifecycle documentation](https://ktor.io/docs/server-events.html), [DefaultApplicationEvents.kt, lines 53–72](https://github.com/ktorio/ktor/blob/26cc0037c9f671bbd090633aa2880badb7045855/ktor-server/ktor-server-core/common/src/io/ktor/server/application/DefaultApplicationEvents.kt#L53-L72), [Spring SmartLifecycle contract](https://github.com/spring-projects/spring-framework/blob/9e8cea3ef8ae02efb7956b071cd7bbef7c22cb82/spring-context/src/main/java/org/springframework/context/SmartLifecycle.java#L20-L65).

### Inferences

#### Ktor example: observation only, original exception preserved

**Illustrative and uncompiled.** This application already has an explicit predicate for unexpected server faults; it excludes expected 4xx/business/disconnect failures. `report` denotes the planned SDK's ordinary manual capture operation, with no invented framework-specific SDK type. Install this **once** as the owner of errors escaping its downstream call pipeline; do not also capture these in StatusPages, a route catch/rethrow, or a logging appender.

```kotlin
import io.ktor.server.application.*
import io.ktor.server.application.hooks.CallFailed
import kotlin.coroutines.cancellation.CancellationException

fun Application.observeRequestFailures(
    report: (Throwable) -> Unit,
    isUnexpectedServerFault: (Throwable) -> Boolean
) {
    val observer = createApplicationPlugin("UnexpectedRequestFailures") {
        on(CallFailed) { _, failure ->
            if (failure !is CancellationException && isUnexpectedServerFault(failure)) {
                report(failure) // prompt/nonthrowing enqueue; no flush or network await
            }
            throw failure // same object; no replacement response or accidental swallowing
        }
    }
    install(observer)
}
```

This intentionally rethrows even when a response is already sent: observation must not convert an escaping late failure into success by returning from `CallFailed`. The hook's own source only automatically rethrows when `isSent` is false. The snippet writes no response and never exposes `failure.message` to the client ([source](https://github.com/ktorio/ktor/blob/26cc0037c9f671bbd090633aa2880badb7045855/ktor-server/ktor-server-core/common/src/io/ktor/server/application/hooks/CommonHooks.kt#L45-L54)). It cannot see exceptions recovered inside a route/inner plugin, detached jobs, or failures outside the call pipeline; install/nesting order must be verified with the actual application's StatusPages and engine. This is a propagation-preserving observer, not a universal classifier.

**Simpler when an application already has a centralized unexpected-error StatusPages fallback:** insert `report(originalCause)` into that existing fallback, after its cancellation/expected-error decisions and before its existing response logic. Keep its current specific mappings and committed-response behavior; do not install the example observer as another owner. Do not copy the documentation's `$cause` response body into a production example: it can expose exception details. `StatusPages.status(500)` or `unhandled` is not a substitute for observing the original exception.

#### Spring MVC concept: tail resolver, not catch-all advice replacing policy

**Illustrative and uncompiled.** Add this behavior to the application's existing MVC configuration; the functions are application-supplied and must be nonthrowing. The tail resolver observes, returns null, and lets MVC/container policy continue unchanged.

```kotlin
import org.springframework.web.servlet.HandlerExceptionResolver
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import kotlin.coroutines.cancellation.CancellationException

class RequestFailureObservation(
    private val report: (Throwable) -> Unit,
    private val isUnexpectedServerFault: (Throwable) -> Boolean
) : WebMvcConfigurer {
    override fun extendHandlerExceptionResolvers(
        resolvers: MutableList<HandlerExceptionResolver>
    ) {
        resolvers.add(HandlerExceptionResolver { _, _, _, failure ->
            if (failure !is CancellationException && isUnexpectedServerFault(failure)) {
                report(failure)
            }
            null // not handled: do not return an empty ModelAndView
        })
    }
}
```

This sees failures after preceding resolvers have declined them. It deliberately misses faults that existing `@ControllerAdvice` resolves—even if that advice sends 500. If the existing advice is the application's unexpected-error owner, put manual capture **there instead**, preserving its response/cause handling. Do not add broad `@ExceptionHandler(Throwable::class)` solely for reporting: resolving there can override default status handling and change recovery. A tail resolver's “unresolved” is relative to its chain position, not a promise that no later top-level resolver/container will handle it ([resolver contract and invocation](https://github.com/spring-projects/spring-framework/blob/9e8cea3ef8ae02efb7956b071cd7bbef7c22cb82/spring-webmvc/src/main/java/org/springframework/web/servlet/DispatcherServlet.java#L1223-L1255)).

**Precise lifecycle boundary:** this hook runs on the dispatch resolving the exception, including the later async dispatch for supported MVC async results—not necessarily the original request thread. An exception in a filter before MVC, an independent producer task, or a failure never delivered to `DeferredResult` is not promised. Rendering/writing can fail after exception resolution; this observer is not a complete Servlet-container error collector. A catch/rethrow filter may cover a separately selected outer boundary, but needs explicit REQUEST/ASYNC/ERROR dispatch mapping and capture ownership to avoid redispatch duplicates; adding it indiscriminately is not the simplest recipe ([async lifecycle](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-ann-async.html)).

#### WebFlux adaptation and streaming caveat

- Do not wrap only `chain.filter(exchange)` in synchronous `try/catch`: failures can occur later on subscription. An application-owned observation shape is `Mono.defer { chain.filter(exchange) }.doOnError { original -> reportIfUnexpected(original) }`, with a **nonthrowing** callback; return that publisher to the framework. Do not call `subscribe()` or `block()`, add `onErrorResume { Mono.empty() }`, or fabricate a response just to report. Observation preserves the original error signal; recovery does not ([Reactor operator contracts](https://projectreactor.io/docs/core/3.8.6/api/reactor/core/publisher/Mono.html)).
- That WebFilter shape is **not automatically the final report owner**: an outer WebExceptionHandler may still recover an expected error. Prefer capture inside an existing unexpected-error responder. Where no catch-all responder consumes it, an application can use an ordered tail `WebExceptionHandler` that reports then returns `Mono.error(original)`; a successful earlier handler makes this tail invisible. In Boot, inspect the actual configured fallback/order rather than assuming such a tail will see 500-producing faults. The source's ordered `onErrorResume` chain is the discriminator ([handler chain](https://github.com/spring-projects/spring-framework/blob/9e8cea3ef8ae02efb7956b071cd7bbef7c22cb82/spring-web/src/main/java/org/springframework/web/server/handler/ExceptionHandlingWebHandler.java#L73-L87)).
- Report only terminal failures at the chosen recovery boundary, not every failed attempt before `retry`/fallback. Multiple subscriptions/retries can cause multiple observer callbacks. A plain reactive cancel signal does not carry a throwable; a transport error can. Avoid global Reactor dropped-error hooks as the default launch integration: they lack a guaranteed request owner/context and are not the same as endpoint error observation.
- Once a streaming response is committed, reporting must not reset status, write a second error body, retry the stream, or swallow its terminal failure. Preserve normal server propagation/connection termination. Disconnected-client IO errors and actual application stream failures require distinct policy/tests ([adapter committed-response path](https://github.com/spring-projects/spring-framework/blob/9e8cea3ef8ae02efb7956b071cd7bbef7c22cb82/spring-web/src/main/java/org/springframework/web/server/adapter/HttpWebHandlerAdapter.java#L358-L381), [MVC emitter disconnect/async handling](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-ann-async.html)).

#### Shared simplicity, privacy, logging, and shutdown policy

- **One owner:** choose direct capture at the final unexpected-error decision. Keep normal framework logging, but do not configure the logging bridge to recapture the same event. If the application instead chooses a logging bridge as sole capture owner, specify logger/level/throwable selection and exclusions; ERROR log count is not request-failure count. Ktor logs expected IO/request failures at DEBUG while other failures use ERROR; Spring repeating jobs can log-and-suppress failures. A bridge also needs recursion suppression for the reporter's own diagnostics. These observations follow the [Ktor logging policy](https://github.com/ktorio/ktor/blob/26cc0037c9f671bbd090633aa2880badb7045855/ktor-server/ktor-server-core/common/src/io/ktor/server/engine/DefaultEnginePipeline.kt#L117-L140) and [Spring scheduler policy](https://github.com/spring-projects/spring-framework/blob/9e8cea3ef8ae02efb7956b071cd7bbef7c22cb82/spring-context/src/main/java/org/springframework/scheduling/support/TaskUtils.java#L41-L110); they are not an endorsement of a particular logging SDK.
- **Cause and context:** pass the original throwable, not `Throwable(message)`, a formatted stack string, or only its deepest cause. Preserve causal/suppressed chains for the SDK's bounded snapshot. If unwrapping `ExecutionException` at its owner, retain the relationship/context rather than discarding it silently. Snapshot only allowlisted immutable values while the request is alive: e.g. a validated generated correlation identifier and route template. Do not retain request/exchange objects, assume ThreadLocal identity survives async/reactive hops, or set mutable global “current user/request” fields across concurrent calls.
- **Full request collection is opt-in and not a launch default.** Do not read/replay bodies, wrap streams, or copy cookies, authorization, raw URL/query, headers, session attributes, forwarded addresses, or arbitrary MDC by default. Even exception messages/causes can contain secrets: the planned SDK's redaction/size-limit contract must cover them; this is not a verified implementation feature. Keep application identity opt-in and never send exception details in the HTTP response merely because reporting was added. A logging bridge can import sensitive URL details already present in log records; the [Spring adapter's formatting includes query](https://github.com/spring-projects/spring-framework/blob/9e8cea3ef8ae02efb7956b071cd7bbef7c22cb82/spring-web/src/main/java/org/springframework/web/server/adapter/HttpWebHandlerAdapter.java#L333-L342).
- **Lifecycle:** keep the SDK in application scope. Stop accepting requests/jobs, allow bounded in-flight completion, request deadline-limited drain while the reporter's transport/executor still exists, then close. No flush, HTTP await, or disk guarantee belongs inside a request error callback/event-loop task. Ktor monitor events permit lifecycle coordination, but an already cancelled application scope is not a reliable place to launch final drain work. Spring should use the existing application's destruction/lifecycle ordering, optionally `SmartLifecycle` when asynchronous stop is already needed; complete its callback even on timeout. Verify order with the host's graceful shutdown configuration rather than inventing a framework-independent phase number ([Ktor lifecycle](https://ktor.io/docs/server-events.html), [Spring lifecycle ordering](https://github.com/spring-projects/spring-framework/blob/9e8cea3ef8ae02efb7956b071cd7bbef7c22cb82/spring-context/src/main/java/org/springframework/context/SmartLifecycle.java#L20-L65)).

### Gaps

- Examples are intentionally illustrative and **uncompiled**; no framework dependencies or SDK methods were added. Predicates require the application's actual error taxonomy; a universal `status >= 500` or `Throwable !is CancellationException` classifier is not sufficient.
- **No new framework-specific SDK API gap is demonstrated.** Ordinary manual capture with original throwable and per-report immutable/redacted context, plus prompt/nonthrowing admission, is sufficient for these seams. If the planned API lacks those generic properties, that is a core contract gap to resolve, not evidence for Ktor/Spring modules. Backend classification options and generic flush/close semantics still need their existing owners' decisions.
- Optional framework convenience modules can follow confirmed customer repetition and tested version support; they do not expand capture to swallowed errors automatically. Logging bridge behavior, duplicate suppression across owners, and request extraction are not verified provider features here.

## 3. Which tests distinguish honest coverage from duplicates or altered application behavior?

### Takeaway

Test **capture-attempt counts of zero versus one**, original cause identity, unchanged response/cancellation behavior, and clean lifecycle—not just that an endpoint returns 500. These are proposed fixtures, not executed tests or delivery guarantees.

### Cited Findings

- Ktor observes a failure before its engine maps a response; MVC stops resolution at the first handler; WebFlux uses ordered recovery publishers. These source boundaries explain why response status alone cannot prove which reporting path ran. [Ktor failure mapping](https://github.com/ktorio/ktor/blob/26cc0037c9f671bbd090633aa2880badb7045855/ktor-server/ktor-server-core/common/src/io/ktor/server/engine/DefaultEnginePipeline.kt#L69-L114), [MVC resolver loop](https://github.com/spring-projects/spring-framework/blob/9e8cea3ef8ae02efb7956b071cd7bbef7c22cb82/spring-webmvc/src/main/java/org/springframework/web/servlet/DispatcherServlet.java#L1223-L1255), [WebFlux recovery loop](https://github.com/spring-projects/spring-framework/blob/9e8cea3ef8ae02efb7956b071cd7bbef7c22cb82/spring-web/src/main/java/org/springframework/web/server/handler/ExceptionHandlingWebHandler.java#L73-L87).
- Future retention, coroutine ownership, and streaming/disconnect paths are independently documented, so a route-only test cannot establish background/streaming coverage. [JDK FutureTask/submit distinction](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html), [coroutine ownership](https://github.com/Kotlin/kotlinx.coroutines/blob/5f8900478a8e20c073145b1608fbc71fe3d7378b/kotlinx-coroutines-core/common/src/CoroutineExceptionHandler.kt#L52-L95), [MVC async/streaming](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-ann-async.html).

### Inferences

Use an application-owned recording capture function for boundary tests and, later, a controlled local HTTP receiver for SDK integration. **Counts below mean capture attempts**, not successful ingestion or exactly-once network delivery. Test Ktor's actual selected engine, MVC in a real Servlet container as well as framework tests, and WebFlux with its real server adapter. Simulate termination in forked processes only. Test the application's actual resolver/plugin/filter/logging order, not only isolated hooks.

| Fixture | Expected count / discriminator | Semantic assertion |
| --- | --- | --- |
| Unexpected synchronous route/controller exception escaping chosen recovery boundary | **1** with direct owner; **0** for JVM-default-only negative control when framework handles it | Same original failure/cause; same existing 500/error body policy; worker/server still alive |
| Expected validation/not-found/auth/business exception mapped to 4xx | **0** | Existing status/body/security handling unchanged; no catch-all reporter replaces it |
| Recovered retry/fallback returns success | **0** at final owner | No per-attempt reports unless explicitly separate operational policy |
| Explicit `respond(500)` / `ResponseEntity.status(500)` / normal reactive 500 completion, no throwable | **0** automatic throwable captures | No fabricated stack; any status alert is a separate feature |
| Route/service catches, manually captures, then rethrows to selected observer | Correct configuration **1** total; deliberate double-owner negative control exposes **2** | Remove lower-level capture or choose it as sole owner; do not claim implicit SDK deduplication |
| Existing StatusPages/advice handles unexpected fault | **1** if that handler is selected owner; **0** at outer/tail-only observer if recovery consumed it | Demonstrates coverage limit; adding tail observer does not see every handled 500 |
| MVC `Callable` throws / DeferredResult receives error | **1** on resolving ASYNC dispatch | No premature close at initial filter return; REQUEST/ASYNC/ERROR redispatch not counted repeatedly |
| Servlet filter before MVC throws; error redispatch | **0** from MVC-only observer; **1** only if a separately chosen outer owner covers it | No claim that advice covers pre-MVC filters; no repeated capture during container error page processing |
| WebFlux deferred error versus synchronous filter throw | **1** at selected owner for each qualifying error | Subscriber sees original error; no additional subscription, blocking, or empty-success recovery |
| Reactive publisher error recovered before observer / outer handler recovers after filter | **0** at downstream terminal owner for recovered business failure | Exposes filter placement and premature reporting; validate Boot fallback order |
| Request timeout, client disconnect, application shutdown cancellation | **0** for expected policy; separately classified unexpected backend timeout **1** | Cancellation still propagates; no extra work detached to save report; no blanket IO suppression |
| Coroutine child `launch`, supervisor `launch`, and supervised unawaited `async` fail | **1** at their selected request/job owner; unobserved retained async may be **0** | Child handler is not a local catch; async parent propagation and retention tested separately |
| `submit` failure with ignored Future | **0** JVM-hook-only; **1** when explicit task/future owner observes it | Preserve original cause; cancellation is **0**; do not block on unfinished/healthy periodic future |
| JDK periodic task throws versus Spring repeating scheduled task | **1** when scheduler/job owner configured | JDK subsequent executions remain suppressed; Spring suppress/continue policy remains as configured |
| Streaming response writes prefix, then application producer fails | **1** at selected reachable stream/async owner; explicitly document any unobserved adapter path | No response reset or second body; prefix/status and connection failure behavior unchanged |
| Streaming write fails because client disconnected | **0** expected-disconnect capture | Do not duplicate producer/async-listener/container observations; no application retry of committed stream |
| Logging bridge disabled versus enabled alongside direct observer | Direct-only **1**; deliberate dual-owner configuration detects **2** | Choose one owner; reporter diagnostics do not recursively capture themselves |
| Concurrent requests carry different context; malicious URLs/headers/body | **1** per qualifying incident; **0** secret fields | No cross-request user/context bleed; no request object retained; bodies never consumed by observer |
| Reporter queue full/closed or diagnostic callback fails | **1** capture attempt for the qualifying failure; **0** admissions if rejected, recorded separately | Reporting must not replace original cause, status, cancellation, or propagation |
| Graceful stop while requests/jobs fail, stalled receiver | **1** per qualifying failure before cutoff, bounded drain outcome | No request-callback flush, event-loop block, non-daemon leak, or lifecycle deadlock |

### Gaps

- **No SDK implementation, builds, runtime tests, external service writes, or live ingestion were performed.** No snippets are claimed to compile; no capture/delivery count has been measured. Only this note is the assigned workspace output; sibling notes are unchanged.
- The actual SDK report/context/diagnostic/flush contract must be plugged into fixtures later. Counts cannot establish network exactly-once delivery, native fault capture, or backend classification correctness.

#### Local clones

- `ktorio/ktor`, tag `3.6.1`, commit `26cc0037c9f671bbd090633aa2880badb7045855`: `/tmp/amp-librarian/ktorio__ktor__3.6.1`. The conventional `/tmp/amp-librarian/ktorio__ktor` path already contained a non-Git tree; it was left untouched.
- `spring-projects/spring-framework`, tag `v7.0.8`, commit `9e8cea3ef8ae02efb7956b071cd7bbef7c22cb82`: `/tmp/amp-librarian/spring-projects__spring-framework`.
- `Kotlin/kotlinx.coroutines`, tag `1.10.2`, commit `5f8900478a8e20c073145b1608fbc71fe3d7378b`: `/tmp/amp-librarian/Kotlin__kotlinx.coroutines` (existing checkout reused for scoped reads).

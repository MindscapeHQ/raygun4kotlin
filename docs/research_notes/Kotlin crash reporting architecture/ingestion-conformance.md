# JVM ingestion conformance and acceptance

Planning only. Read against [Draft 5 architecture](../../reports/Kotlin%20crash%20reporting%20architecture.md) and [API contract research](api-contract.md). No SDK, local transport harness, or authorized backend tests have been executed here. Only the two illustrative JSON blocks below have been syntax-checked; they are not ingestion-tested.

**Evidence baseline:** [Official ingestion reference](https://raygun.com/documentation/product-guides/crash-reporting/api/) and [troubleshooting](https://raygun.com/documentation/product-guides/crash-reporting/troubleshooting/) were re-fetched for this follow-up. The ingestion contract is prose plus an annotated example, **not an official JSON Schema**. The separate [v3 OpenAPI JSON](https://api.raygun.com/v3/raygun-openapi-spec.json) governs management operations, not `/entries`. Fields below are selected directly from the ingestion reference, independently of provider serializers.

## Local versus authorized-backend validation matrix

**L** means a future local normalization/serialization or mock-transport test. **B** means an explicitly authorized test in a disposable Raygun application; do not run merely because this note lists it. **U** means separate UI/grouping qualification. A successful L test cannot establish B or U. Except for the stated JSON syntax check, all evidence is pending.

| Case | L acceptance | B / U acceptance and dependency |
| --- | --- | --- |
| Baseline wire contract | Assert HTTPS production destination `https://api.raygun.com/entries`, POST, `X-ApiKey`, JSON content type, exact lower-camel-case keys. In a local harness use a dummy key and explicitly configured test endpoint. No PAT, Basic auth, cookies, or key query parameter. | B: accept baseline, preserve supplied error/client/version/frame data. Endpoint/header, required timestamp/details/error and line-number requirement are already published; no internal discovery needed to implement the baseline. [Reference](https://raygun.com/documentation/product-guides/crash-reporting/api/) |
| UTC captured time | Fixed clock: throwable constructed at T0, capture invoked/observed at T1, send/retry at T2/T3. `occurredOn` equals T1 in UTC with `Z`, independent of local timezone. Serialize once; retries/replay retain that instant. Test offset conversion and second rollover. | B: displayed event time corresponds to supplied instant. Capture-time choice is SDK policy for a saved throwable, not a server rule. Whole-second UTC form is published; fractional precision need not block initial implementation. [Reference](https://raygun.com/documentation/product-guides/crash-reporting/api/) |
| Outer error and cause | Outer exception remains `details.error`; its immediate cause is `innerError`, then that cause's cause. Each node owns its own top-first frame array. No reversal, flattening, fabricated frames, or aggregate/suppressed array. | B: nested cause preserved; U: original location remains useful. Cause shape/order is published. Suppressed summaries can be omitted until a representation is agreed; no launch dependency on inventing one. [Reference](https://raygun.com/documentation/product-guides/crash-reporting/api/) |
| Kotlin top-level frame | Preserve observed generated JVM class such as `example.ImportKt`, method `parseInput`, `Import.kt`, and line 12; no rewriting into an invented source class. Fixture below is synthetic, not compiler evidence. | U: useful filename/line/method and expected grouping under the selected hasher. Kotlin client/hasher routing needs confirmation; baseline JSON frame keys do not. [Grouping](https://raygun.com/documentation/product-guides/crash-reporting/error-grouping/) |
| Unknown location / frameless | Derive independent variants: positive line; omitted `lineNumber`; explicit null; raw unknown `-1`; raw native-method `-2`; explicit `0`; `stackTrace: []`; omitted stack; null stack. These are qualification inputs, **not all supported outputs**. Never claim `0` means unknown without an agreed rule. Preserve truthful source location locally; isolate unsupported wire choices behind mapping. | B: record status and stored representation for each, not merely 2xx. P0: select one truthful unknown-line and no-frame policy. Public prose requires line numbers but defines no sentinel; missing/null/empty equivalence is not established. [Reference](https://raygun.com/documentation/product-guides/crash-reporting/api/) |
| Messages and filenames | Default retains bounded message and original filename. Test null-message/unknown-file separately from privacy opt-outs. With opt-outs omit `message` at **every error node** and `fileName` at **every frame**, rather than null/empty substitutes. Verify secrets absent from error data, context, diagnostics, retry bytes and any optional spool too. | B: absent message/filename accepted without server reconstruction; U: assess expected loss of display/grouping usefulness. P0 clarification is narrow absent-field acceptance; docs say other fields can be empty, which is not an exact omission rule. No need to wait for a global nullability schema. [Reference](https://raygun.com/documentation/product-guides/crash-reporting/api/) |
| Tags/context/user | Tags serialize as strings only; reject/normalize unsupported inputs locally, never stringify arbitrary objects. Test context replacement/union according to SDK policy. Public `userId` maps to `details.user.identifier`, **not a wire `userId`**. Unset inherits defaults; explicit null clears inherited user and omits the entire `user` object; no defaults means omission. Test next request has no identity bleed. No automatic anonymous/device identity. | B: string tags and explicit identifier preserved; absence is no supplied user, not deletion of historical users. `isAnonymous: true` is only deliberate anonymous identity. Docs already identify tags and user identifier; SDK inherit/clear semantics are local, not backend P0. [Reference](https://raygun.com/documentation/product-guides/crash-reporting/api/) |
| Encoded size | Candidate cap: final uncompressed UTF-8 JSON body **≤120,000 bytes** after policy/escaping. Generate valid fixtures exactly 119,999 / 120,000 / 120,001 bytes by varying an allowed custom string; count final bytes, not source-string length. First two fit the size gate; last must be reduced and revalidated or rejected before admission, never sent over cap. Include nested causes/envelope overhead. | B: authorized bounded candidate near 120,000, not an unsolicited 413/load probe. Published maximum is 128 KB; 120,000 is an SDK safety margin below both common byte interpretations. Exact server limit need not block this candidate cap. Other field-specific limits may still matter. [Reference](https://raygun.com/documentation/product-guides/crash-reporting/api/) |
| Unicode / JSON escaping | Round-trip quote, backslash, newline/tab, accented text, CJK and supplementary emoji through an independent JSON parser. Count actual UTF-8 output including escapes; no split surrogate pairs or truncated JSON. For malformed input choose/test a documented local replacement/rejection policy. ASCII escaping versus literal Unicode may change byte length, not intended string value. | B: decoded stored values match synthetic safe input. This is serializer correctness first, not a need for Raygun to certify every Unicode code point. [JSON ingestion](https://raygun.com/documentation/product-guides/crash-reporting/api/) |
| Handled / unhandled | Same owned wire mapping and privacy policy; independently prove manual capture versus default-hook observation and once-only prior-handler delegation. Neither path implies process termination. No guessed `handled`, `unhandled`, `isUnhandled`, or `processFatal` field. | P0 if UI classification is a launch claim: exact field/path/type/default and supported Kotlin identity. No such classification field appears in the published ingestion example. Hook capture can be implemented before the answer; backend-visible classification cannot be claimed. [Reference](https://raygun.com/documentation/product-guides/crash-reporting/api/) |
| Response acceptance | Mock `201` and `202`, empty body and `{}`; mark transport acceptance without mandatory body parsing. Proposed general 2xx acceptance must be an explicit client policy, including behavior for other 2xx, not a claimed server guarantee. Never call timeout accepted. | B: record actual status/body for one safe fixture and confirm accepted semantics internally if needed. Reference says `202`; troubleshooting says `201`. Supporting both avoids blocking implementation on that discrepancy; neither proves UI persistence/grouping. [Reference](https://raygun.com/documentation/product-guides/crash-reporting/api/), [troubleshooting](https://raygun.com/documentation/product-guides/crash-reporting/troubleshooting/) |
| Redirects / credentials | Mock 301/302/303/307/308 to same and other hosts plus HTTPS→HTTP. Proposed runtime policy: no automatic redirects and no forwarding key-bearing request; report nonacceptance without rapid retry. Disable inherited cookie/auth/hidden retry behavior where possible. | No redirect experiment with real keys needed. Published direct HTTPS endpoint makes redirect refusal a conservative security choice; troubleshoot's curl `-L` is not a requirement to forward credentials. Management PAT authentication is separate. [Reference](https://raygun.com/documentation/product-guides/crash-reporting/api/), [management auth](https://raygun.com/documentation/product-guides/raygun-api/) |
| Transient retry / replay | Mock `503` then `202`, all failures, connect failure and response lost after receiver recorded bytes. Ordinary candidate: ≤3 SDK attempts/30 seconds with jitter; unhandled lane one attempt. Each reuses exact sanitized bytes/time. Optional spool replay has one attempt per launch, finite retention/caps, no fresh-event retry-loop nesting. Verify delete failure/response loss can duplicate, no fourth ordinary attempt or false success. | Proposed loss policy, not Raygun-prescribed schedule. `400`/`403`/`413` are terminal for unchanged payloads; `429` may mean expired/monthly quota, so no blind short retry. P1 clarification for ingestion throttle hints/idempotency; do not import management quotas. No deliberate production fault injection. [Reference](https://raygun.com/documentation/product-guides/crash-reporting/api/), [spike protection](https://raygun.com/documentation/product-guides/crash-reporting/spike-protection/), [restart guidance](https://raygun.com/documentation/product-guides/crash-reporting/troubleshooting/) |

### Keep three qualification tracks separate

1. **L: SDK and transport conformance.** Owned snapshot, mapping, privacy, byte boundaries, response/retry/redirect decisions, lifecycle and child-process hook behavior. Mock acceptance is only proof of the SDK's policy. Use independent JSON parsing/assertions rather than comparing output to an existing provider serializer.
2. **B/U: authorized ingestion and grouping.** A small agreed fixture set in a designated app, with timestamp, payload hash, actual HTTP result, instance identifier, raw-data comparison and UI evidence. Check same-site repeat, changed throw site, same message/different exception, changed cause, and privacy variants against backend-approved expected group relations. Run without `groupingKey` for default hasher qualification; a separate 1–100-character override control tests only the custom-key path. Exact grouping is provider/data/hasher-version dependent. [Grouping guide](https://raygun.com/documentation/product-guides/crash-reporting/error-grouping/), [grouping-key constraint](https://raygun.com/documentation/product-guides/crash-reporting/api/)
3. **Management symbol uploads: deferred, separately authorized.** PAT-scoped release tooling for source maps/ProGuard/R8/dSYM/Breakpad, never runtime ingestion-key tests. Upload success is not proof of retracing/symbolication or grouping. Unobfuscated JVM launch does not depend on this track. Before a future symbol claim, qualify a real build/artifact/version or image identity end to end. [OpenAPI](https://api.raygun.com/v3/raygun-openapi-spec.json), [Android mappings](https://raygun.com/documentation/language-guides/android/crash-reporting/proguard/), [Apple symbols](https://raygun.com/documentation/language-guides/apple/crash-reporting/advanced-setup/)

## Illustrative payload fixtures

**Both payloads are unverified illustrative fixtures, not server-certified golden JSON, not an official schema, and not proof of Kotlin compiler output.** Names, source positions, client version and capture instants are synthetic. In actual tests inject the clock at capture/observation; do not post these historical timestamps verbatim. No API key belongs in a payload. Use a separately supplied ingestion header only during an authorized test.

### Small JVM baseline

This is a deliberately small useful baseline, not a claim about the absolute minimum accepted JSON. `details.client.name` is a **proposed identity awaiting agreement**, not a registered identifier. `clientUrl` identifies the intended source repository, not evidence that a release exists. Error, frame and client fields follow the [official example](https://raygun.com/documentation/product-guides/crash-reporting/api/).

```json
{
  "occurredOn": "2026-11-25T01:02:03Z",
  "details": {
    "client": {
      "name": "raygun4Kotlin",
      "version": "0.0.0-conformance",
      "clientUrl": "https://github.com/MindscapeHQ/raygun4Kotlin"
    },
    "error": {
      "className": "java.lang.IllegalArgumentException",
      "message": "Input is empty",
      "stackTrace": [
        {
          "lineNumber": 12,
          "className": "example.ImportKt",
          "fileName": "Import.kt",
          "methodName": "parseInput"
        }
      ]
    }
  }
}
```

No column is invented for JVM frames. No user, machine, device identifier, environment platform discriminator, grouping override or handled flag is synthesized. Environment values may be omitted under the documented optional-environment rule. Absence of enrichment does not prevent implementing a useful known-location baseline. [Reference](https://raygun.com/documentation/product-guides/crash-reporting/api/)

### Nested cause with explicit context

The outer wrapper is `IllegalStateException`; `IOException` is its cause, not a second unrelated event. The frame arrays are separately ordered top-first. Release `details.version` is independent of SDK `client.version`. Tags are strings; custom values use a flat object to avoid assuming unsupported deep custom structures. User identifier is deliberately supplied, not auto-collected. All these field meanings come from the [ingestion reference](https://raygun.com/documentation/product-guides/crash-reporting/api/).

```json
{
  "occurredOn": "2026-11-25T01:02:04Z",
  "details": {
    "version": "1.2.3",
    "client": {
      "name": "raygun4Kotlin",
      "version": "0.0.0-conformance",
      "clientUrl": "https://github.com/MindscapeHQ/raygun4Kotlin"
    },
    "error": {
      "className": "java.lang.IllegalStateException",
      "message": "Import failed for \"demo\"",
      "stackTrace": [
        {
          "lineNumber": 28,
          "className": "example.ImportKt",
          "fileName": "Import.kt",
          "methodName": "importDocument"
        }
      ],
      "innerError": {
        "className": "java.io.IOException",
        "message": "Read failed\nPath: C:\\fixtures\\demo.txt",
        "stackTrace": [
          {
            "lineNumber": 41,
            "className": "example.DocumentReader",
            "fileName": "DocumentReader.kt",
            "methodName": "readDocument"
          },
          {
            "lineNumber": 24,
            "className": "example.ImportKt",
            "fileName": "Import.kt",
            "methodName": "importDocument"
          }
        ]
      }
    },
    "tags": ["desktop", "import", "conformance"],
    "user": {
      "identifier": "synthetic-user-42",
      "isAnonymous": false
    },
    "userCustomData": {
      "operation": "import",
      "attempt": 1,
      "label": "café / 東京 / 😀"
    }
  }
}
```

Create the matrix variants by removing/replacing exact fields, not by treating this JSON as immutable golden output. For explicit `userId = null`, remove `details.user` entirely; do not emit `identifier: null` or the previous identifier. For opt-outs remove both `message` properties and all three `fileName` properties, including the repeated cause caller frame. For no-frame variants preserve the exception/cause identities but vary their frame arrays independently. Null versus omission variants are backend probes until qualified, not permission to manufacture unavailable location information.

## Prioritized questions for internal engineering

Do not send this list automatically. Ask the ingestion/grouper owner for short answers or a pointer to a current validator/fixture; ask SDK engineering to own the local policy. **P0 here means a narrow release-contract decision, not a prohibition on implementing the documented baseline.** One approved fixture/result can replace speculation, but a backend test alone cannot establish every deployment's contract.

| Priority / owner | Brief question with exact uncertain fields | Why / safe progress before answer |
| --- | --- | --- |
| P0 — ingestion/grouper | Is `details.client.name = "raygun4Kotlin"` recognized for JVM? If not, what truthful name and optional platform field/path/value should be used, and which hasher/version should qualify it? Is backend registration required? | Identity/routing/grouping launch gate. Use the candidate locally; do not impersonate Java/Android or insert guessed `environment.platform = "Kotlin"`. Client fields are documented; routing is not. |
| P0 — ingestion | For unavailable `details.error.stackTrace[*].lineNumber`, which of omission/null/`-1`/`-2`/`0` is accepted and semantically correct? For a throwable with no frames, should `stackTrace` be `[]`, omitted, or another representation? Does the same rule apply recursively under `innerError`? | Determines truthful behavior for real JVM exceptions without locations. Public docs require a line but define no sentinel. Implement positive-line baseline and local variants now; never fabricate a real-looking frame. |
| P0 — ingestion/privacy | Are omitted `details.error.message` and every `innerError.message`, and omitted `stackTrace[*].fileName` on all nodes, accepted? If not, what non-sensitive representation is required? | Strict omission is a promised privacy behavior. Null/empty acceptance alone would not answer this. Build omission policy and leakage tests now; confirm before claiming backend-qualified opt-outs. |
| P0 conditional — ingestion/product | Is handled/unhandled classification supported for Kotlin/JVM, and what exact JSON path, scalar type, accepted values and missing default control it? Is it ingestion metadata or solely client/UI logic? | Required answer only for backend-visible classification claims. Manual plus unhandled **capture** remains required independently. Do not guess `handled`/`isUnhandled`, equate hook observation with process-fatal, or ship a false UI claim. |
| Release qualification — grouper | For the agreed identity/hasher, should same-site repeat, changed site, changed exception type, and changed inner cause merge or split? Can you give one expected group relation per pair? | Lets U tests assert something falsifiable rather than "looks reasonable." Wire normalization does not wait for a complete hashing algorithm. Custom grouping remains opt-in. |
| P1 — ingestion | Is success `201`, `202`, or both? Are any other 2xx nonaccepting? Is there a body contract clients must inspect? | Resolve conflicting official pages; supporting documented 201/202 locally is not blocked. Accepted transport is still distinct from displayed/processed event. |
| P1 — ingestion | Beyond published 128 KB, what per-string/frame/cause/tag limits apply to a ≤120,000-byte request? Is there a lower enforced limit relevant to this bounded candidate? | Ask about the chosen candidate, not demand a universal schema before coding. Size margin handles the KB ambiguity; SDK budgets are independent safeguards, not certified server maxima. |
| P1 — ingestion/operations | What distinguishes quota/expired-plan `429` from transient throttling: response code/body/header, `Retry-After` units? Any supported idempotency key/path or replay/event-age cutoff? | Refines conservative retry/retention. Current proposal tolerates loss/duplicates and avoids rapid quota retries; no exactly-once claim. Management rate-limit headers are not evidence for ingestion. |
| Deferred — ingestion | May `details.userCustomData` carry a bounded namespaced suppressed/truncation summary; are nested objects supported, and does any key affect grouping? | Omit suppressed summaries initially if unanswered. Core `innerError` support is already published; no need to block on an optional extension. |
| Deferred — symbol pipeline | Before obfuscated JVM or non-JVM support: which provider identity/version or image UUID/build ID and upload contract selects retracing/symbolication? | Not a JVM unobfuscated-launch blocker. Keep PAT symbol uploads and Native/JS/Wasm qualification separate. |

### What is not an internal-confirmation blocker

The public docs already establish the direct HTTPS endpoint, ingestion-key header, UTC occurrence format, root `details`/error shape, recursive cause semantics, top-first frames, string tags, user identifier, client identity fields, optional environment values, custom grouping length, published body ceiling, and basic failure meanings. Implement those now. Local inherit/clear behavior, capture-time freezing, valid JSON escaping, bounded queues, 120,000-byte candidate cap, retry attempt budgets and credential-safe redirect refusal are SDK decisions that can be tested without internal permission. [Ingestion reference](https://raygun.com/documentation/product-guides/crash-reporting/api/)

**Remaining true backend contract gates:** agreed truthful identity/routing and selected grouping qualification; unknown-line/frameless representation; recursive message/filename omission acceptance; and exact classification mapping **if** that UI feature is claimed. Actual integration evidence also requires separately authorized B/U runs. Generic maximum-limit discovery, optional suppressed context, idempotency enhancements and future symbol pipelines should not hold the documented known-location JVM baseline hostage.

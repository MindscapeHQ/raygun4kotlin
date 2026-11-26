# Raygun Crash Reporting ingestion contract for a Kotlin provider

Research date: November 25, 2026. Scope: public API contracts and official documentation, not provider implementations or Kotlin mechanics. No ingestion requests, authenticated requests, uploads, or external writes were made. Recommendations below are design inferences, not claims about undocumented server behavior.

## Which specification governs ingestion, and what is the payload contract?

### Takeaway

Use the official Crash Reporting API Reference as the public ingestion contract: HTTPS `POST https://api.raygun.com/entries`, authenticated with `X-ApiKey`. That reference is **prose plus an annotated JSON-like example**, not JSON Schema or OpenAPI. Raygun separately publishes a genuine OpenAPI 3.0.3 specification for its v3 management API; that specification does not define `/entries` ingestion.

### Cited Findings

- **Canonical ingestion documentation:** [Crash Reporting API Reference](https://raygun.com/documentation/product-guides/crash-reporting/api/). It explicitly describes manual publishing and creating a provider, JSON operations over HTTPS, the `/entries` endpoint, and the `X-ApiKey` header containing the application's Crash Reporting API key. The documented key location is Crash Reporting application settings. This is not Bearer/PAT authentication. — [API reference](https://raygun.com/documentation/product-guides/crash-reporting/api/)
- **Format and authority:** The ingestion page provides comments, placeholders such as unquoted `number`, explanatory notes, status codes, and a change log. Its example is therefore not directly parseable JSON, a machine-readable schema, or a complete set of validation rules. Its visible change log ends on September 7, 2017; this does not establish that the entire page has been unchanged since then. — [API reference](https://raygun.com/documentation/product-guides/crash-reporting/api/)
- **Separate machine-readable specification:** The management guide links [Swagger UI](https://api.raygun.com/v3/swagger/index.html), which identifies [the JSON specification](https://api.raygun.com/v3/raygun-openapi-spec.json). Direct inspection returned `openapi: 3.0.3` and server `https://api.raygun.com/v3`. Its path collection contains no `/entries` endpoint. It contains error-instance *read* models, but those are not an ingestion request schema. — [Management guide](https://raygun.com/documentation/product-guides/raygun-api/); [OpenAPI JSON](https://api.raygun.com/v3/raygun-openapi-spec.json)
- **Required fields, narrowly stated:** The ingestion notes explicitly require `occurredOn`; the `400` explanation emphasizes both `occurredOn` and top-level `details`. The notes say there must be at least one `details.error` and its stack trace must have its line number set; other fields can be empty. The example represents `details.error` as **one object**, not an array, and `stackTrace` as an array. The prose is not precise about empty-stack acceptance or a minimum number of frames. — [API reference, status codes and notes](https://raygun.com/documentation/product-guides/crash-reporting/api/)
- **Occurrence timestamp:** `occurredOn` is an ISO 8601 UTC date-time string, with documented shape `YYYY-MM-DDTHH:MM:SSZ`, for example `2015-09-08T01:55:28Z`. This is the time of the error, not a documented server-assigned timestamp. — [API reference](https://raygun.com/documentation/product-guides/crash-reporting/api/)
- **Exception/cause representation:** `details.error` contains `className`, `message`, `data` (an object), `stackTrace` (an array), and `innerError` (another error object with the same properties, representing the cause of the containing error). This is a recursive cause chain; the reference does not define an aggregate-cause or suppressed-exception array. — [API reference](https://raygun.com/documentation/product-guides/crash-reporting/api/)
- **Frame representation:** A frame has numeric `lineNumber`, numeric `columnNumber`, and `className`, `fileName`, and `methodName` strings in the example. The first frame should be highest on the stack. The note requires the line number to be set, but does not define a range or sentinel for unknown/native frames. — [API reference](https://raygun.com/documentation/product-guides/crash-reporting/api/)
- **Casing:** The canonical example uses `occurredOn`, `details`, `error`, `innerError`, `stackTrace`, and `lineNumber`. Preserve unusual published spellings such as `request.iPAddress`, breadcrumb `timeStamp`, and environment `browser-Width`, `browser-Height`, `screen-Width`, `screen-Height`, `color-Depth`, and `browser-Version`. The prose itself also writes `OccurredOn`, `stacktrace`, and `linenumber`; this is not an explicit case-insensitivity guarantee. — [API reference](https://raygun.com/documentation/product-guides/crash-reporting/api/)

The reference documents the following additional payload groups. Except where noted, these are documented enrichment fields rather than a formally enumerated `required` set; the reference says fields other than the required error/line-number information can be empty. — [API reference](https://raygun.com/documentation/product-guides/crash-reporting/api/)

| Location | Documented fields and semantics |
| --- | --- |
| `details` | `machineName` identifies the machine; `version` is the application version; `groupingKey` is a client-defined override, 1–100 characters, ideally a hash. |
| `details.client` | `name` is the SDK/library name; `version` is the SDK/library version; `clientUrl` identifies where the SDK can be viewed or downloaded. This version is distinct from `details.version`. |
| `details.tags` | Array of strings, searchable and filterable in the dashboard. |
| `details.userCustomData` | Object of custom data attached to the instance, described as searchable. This is distinct from `details.error.data`. |
| `details.request` | `hostName`, `url` (path in the example), `httpMethod`, `iPAddress`; objects `queryString`, `form`, and `headers`; `rawData` is a string containing the raw request body. Intended for web contexts. |
| `details.response` | `statusCode`, the application's HTTP response status, not the ingestion response status. |
| `details.user` | `identifier`, boolean `isAnonymous`, `email`, `fullName`, `firstName`, `uuid`. Set at least `identifier` when providing user properties. Use `isAnonymous: true` for a user who is not logged in, distinct from no supplied user information. `uuid` is described as device-dependent. |
| `details.environment` | Every property is explicitly optional; unavailable values can be omitted or null. See the field list below. |
| `details.breadcrumbs` | Array of breadcrumb objects; `timeStamp` is required for a breadcrumb and is milliseconds since the Unix epoch. Other documented fields: `level`, `type`, `category`, `message`, `className`, `methodName`, `lineNumber`, `customData`. |

All rows above derive from the [annotated ingestion payload and notes](https://raygun.com/documentation/product-guides/crash-reporting/api/).

- **Environment field inventory:** `processorCount`, `osVersion`, `windowBoundsWidth`, `windowBoundsHeight`, `browser-Width`, `browser-Height`, `screen-Width`, `screen-Height`, `resolutionScale`, `color-Depth`, `currentOrientation`, `cpu`, `packageVersion`, `architecture`, `deviceManufacturer`, `model`, `totalPhysicalMemory`, `availablePhysicalMemory`, `totalVirtualMemory`, `availableVirtualMemory`, `diskSpaceFree`, `deviceName`, `locale`, `utcOffset`, `browser`, `browserName`, `browser-Version`, `platform`. Memory is documented in MB, disk space as an array in GB, and UTC offset in hours. `platform` is described as OS name, with `Win32` as the example, and is not a documented Kotlin backend discriminator. — [API reference](https://raygun.com/documentation/product-guides/crash-reporting/api/)
- **Breadcrumb literals contain a conflict:** The comment lists levels `Debug`, `Info`, `Warning`, `Error`, but the example sends `"info"`. Types are listed as `manual`, `navigation`, `click-event`, `request`, `console`. No formal enum or case-tolerance rule is provided. — [API reference](https://raygun.com/documentation/product-guides/crash-reporting/api/)
- **Grouping:** Default grouping uses exception type and stack information, including class, method, and location. Provider-specific hashers and message-only grouping exist; hasher versions are configurable in application settings. Custom `groupingKey` overrides default grouping. The guide says a hasher is assigned based on supplied data, but does not define the routing algorithm. — [Error grouping](https://raygun.com/documentation/product-guides/crash-reporting/error-grouping/); [API reference](https://raygun.com/documentation/product-guides/crash-reporting/api/)

### Inferences

- Plan explicit wire names rather than letting serializer naming conventions choose the API shape. Use the canonical lower-camel-case example for the initial contract, and retain raw numeric frame locations and recursive cause information. Do not describe a newly authored local validation schema as Raygun's schema.
- Send truthful SDK identity (`details.client`) separately from application version and runtime/OS environment. Choose a Kotlin SDK name only after Raygun confirms whether a new name affects provider recognition, grouping, or symbolication; do not impersonate an existing provider solely to obtain undocumented behavior.
- Keep custom grouping opt-in. A default Kotlin-specific hash would bypass the server grouping policy and could fragment or merge groups in ways the documentation does not specify.

### Gaps

- No public ingestion JSON Schema or OpenAPI definition was found in the official sources reviewed. The narrow adjacent-checkout search of Java/Android schema/specification filenames and Java/Android/Go README links found no replacement ingestion schema. This is not proof that no internal schema exists.
- Required-versus-optional semantics are incomplete: absent versus null versus empty strings, empty stack traces, frameless errors, maximum cause depth, cyclic causes, suppressed exceptions, stack truncation, unknown line/column sentinels, negative values, integer widths, and fractional timestamp precision are not specified.
- No public registry of accepted `client.name` or platform values, provider negotiation header, Kotlin-specific identity, platform routing rule, or hasher-selection contract was found. Android, JVM, JS, and Native recognition must be confirmed with Raygun.
- No general guarantees were found for unknown fields, nested custom-data types, serialization of arbitrary objects, maximum tag counts/lengths, user field lengths, or maximum breadcrumb count in the ingestion reference. Do not turn SDK-specific restrictions into global ingestion rules.

## What transport limits, responses, and retry behavior are documented?

### Takeaway

The ingestion reference documents `202`, `400`, `403`, `413`, and `429`, with a 128 KB body limit. It does not publish a complete ingestion retry protocol. In particular, the management API's fixed request quotas and rate-limit headers must not be silently applied to `/entries`.

### Cited Findings

| Ingestion response | Published meaning |
| --- | --- |
| `202` | Message accepted. |
| `400` | Bad message / JSON could not be parsed; check required fields, especially `occurredOn` and `details`. |
| `403` | Invalid `X-ApiKey`. |
| `413` | Payload exceeds maximum JSON size of 128 KB. |
| `429` | Monthly plan limit exceeded or plan expired. |

This status table is from the [ingestion API reference](https://raygun.com/documentation/product-guides/crash-reporting/api/), not the v3 management API.

- **Body and request-data limits:** Maximum body size is 128 KB; larger bodies are discarded. The documentation requests form names and values be truncated to 256 characters each and `request.rawData` to 4,096 bytes. Raw data is intended for non-GET requests whose content type is neither `text/html` nor `application/x-www-form-urlencoded`. Form data is described for POST requests with `application/x-www-form-urlencoded`. — [API reference](https://raygun.com/documentation/product-guides/crash-reporting/api/)
- **Success conflict:** The troubleshooting guide says an empty `{}` **201** response means a test report reached Raygun, whereas the ingestion reference says **202** accepted. Troubleshooting also illustrates PascalCase payload fields (`OccurredOn`, `Details`, `Error`, `StackTrace`, `LineNumber`) rather than the API reference's lower camel case. This is documentary conflict, not live verification of either status or casing behavior. — [Troubleshooting](https://raygun.com/documentation/product-guides/crash-reporting/troubleshooting/); [API reference](https://raygun.com/documentation/product-guides/crash-reporting/api/)
- **Crash recovery guidance:** Troubleshooting says a mobile provider endeavors to resend an error on the next app start when the app crashes before the event can be sent. It does not define queue size, durability, attempt count, or backoff. — [Troubleshooting](https://raygun.com/documentation/product-guides/crash-reporting/troubleshooting/)
- **Ingestion spike protection is separate:** Eligible usage-based plans can reject excess error events for the remainder of a minute. The documented limit is `max(50, 5 * maximum per-minute error process rate from 7 days ago or yesterday)`, using yesterday before a week of history exists. The page describes events as dropped, with acceptance resuming each following minute; it does not state an HTTP status or retry header for those drops. — [Spike protection](https://raygun.com/documentation/product-guides/crash-reporting/spike-protection/)
- **Management quotas, not established ingestion quotas:** The v3 management guide documents 10 calls/second, 600/minute, 10,000/day, with `X-Rate-Limit-Limit`, `X-Rate-Limit-Remaining`, `X-Rate-Limit-Reset`, and `429`. It instructs clients to use those headers to determine when another call can succeed. That guide uses Bearer PAT authentication, unlike ingestion. — [Raygun API management guide](https://raygun.com/documentation/product-guides/raygun-api/)
- **Endpoint history:** The ingestion change log explicitly records the move from `api.raygun.io` to `api.raygun.com` on February 20, 2016. A still-published JavaScript proxy guide says its provider defaults to `api.raygun.io` and lists `.io/entries` and `.io/events`. This is an endpoint inconsistency; the ingestion reference is the clearer authority for a new generic provider. — [API reference](https://raygun.com/documentation/product-guides/crash-reporting/api/); [JavaScript advanced setup](https://raygun.com/documentation/language-guides/javascript/advanced-setup/)
- **Legacy payload changes:** The ingestion change log removes old `context` in favor of `user.uuid` (May 28, 2015) and replaces `request.httpStatusCode` with `response.statusCode` (November 6, 2013). Avoid resurrecting those legacy fields. The example still contains `/documentation/integrations/api` as a sample client URL; a GET following `https://raygun.com/documentation/integrations/api/` reached `https://raygun.com/404` with HTTP 200 during this research. Do not treat that historical path as the canonical API specification. — [API reference](https://raygun.com/documentation/product-guides/crash-reporting/api/); [historical URL](https://raygun.com/documentation/integrations/api/)

### Inferences

- Proposed policy, not a Raygun guarantee: treat successful 2xx responses as transport acceptance without requiring a response body; do not retry accepted reports. This accommodates the published 201/202 discrepancy but must be validated before release.
- Proposed policy: do not repeatedly retry unchanged `400`, `403`, or `413` payloads. Surface bounded diagnostics without leaking the API key or payload. Handle oversized payloads locally before sending; measure encoded bytes rather than character count. Use a conservative safety margin below the documented 128 KB until the exact unit is confirmed.
- Proposed policy: transient network failures and 5xx responses can use bounded exponential backoff with jitter and finite retention. A timeout after sending has an ambiguous outcome, so retries can duplicate events. No idempotency mechanism is documented.
- Do not interpret every ingestion `429` as a one-minute wait. The ingestion reference explicitly includes month-long quota/expired-plan cases. Stop rapid retries, honor `Retry-After` if actually supplied as a defensive HTTP behavior, and establish a documented Raygun policy before finalizing long-term retention or retry timing.
- Keep source-map/symbol uploads in build/deployment tooling with separate credentials; the running provider only needs its ingestion key. Do not embed PATs, external access tokens, or account passwords in a distributed SDK.

### Gaps

- No ingestion-specific numerical requests-per-second quota, rate-limit header guarantee, `Retry-After` guarantee, retry schedule, retryable-status list, timeout, event-age limit, deduplication key, or exactly-once promise was found. Spike protection's wire-level behavior is unspecified.
- `128KB` is not clarified as 128,000 versus 131,072 bytes, nor whether compression affects the limit. Accepted compression, transfer encoding, batching, content-encoding, and maximum frame counts are not defined by the ingestion page. Set JSON content type as conventional practice; troubleshooting explicitly uses `Content-Type: application/json`, but the ingestion header section itself lists only `X-ApiKey`.
- HTTPS is explicit. TLS version/cipher policy should be checked independently before implementation; this note does not infer a security baseline from dated language-provider examples.

## How do source maps, JVM mappings, and Native symbols fit the contract?

### Takeaway

Ingestion and symbol upload are separate contracts with separate credentials. The **live v3 OpenAPI JSON contains PAT-authenticated symbol-upload endpoints that the language guides do not describe**. Treat these as a material current-versus-legacy documentation gap, not evidence that a generic Kotlin payload automatically supports every symbolication pipeline.

### Cited Findings

#### Current machine-readable symbol-upload contract

The following operations were read directly from the [v3 OpenAPI JSON](https://api.raygun.com/v3/raygun-openapi-spec.json). All use the base `https://api.raygun.com/v3` and `Authorization: Bearer <PAT>`; multipart field names below preserve the specification's casing. These are **symbol upload limits, not the 128 KB ingestion limit**. — [OpenAPI JSON](https://api.raygun.com/v3/raygun-openapi-spec.json)

| Operation | Multipart fields and behavior | Required PAT scope |
| --- | --- | --- |
| `PUT /applications/{application-identifier}/source-maps` | Required binary `file` and URI `uri`; returns source-map metadata with `200`; documented failures include `400`, `401`, `403`, `404`, `422`, `429`. | `cr.source-maps:write` |
| `POST /applications/{application-identifier}/symbols/js` | Required `url` and binary `file`; source map, minified JS, or original source; replaces an existing file for a URL; request up to 100 MB. Returns `Status` and `Message`. | `cr.source-maps:write` |
| `POST /applications/{application-identifier}/symbols/js/bulk` | Required `urlmap` (JSON-array string of filename/URL pairs) and binary ZIP `file`; names matched without folders; up to 1,000 ZIP entries, 128 MB unzipped, 65 MB per file, 100 MB request. HTTP `200` can contain `PartialSuccess` and `FailureReasons`. | `cr.source-maps:write` |
| `POST /applications/{application-identifier}/symbols/proguard` | Required binary `File` (`.txt`); optional `Version`, `Overwrite`, also accepted as query parameters when absent from form. Without `Version`, filename minus `.txt` determines version. Existing mapping is retained unless `Version` is supplied and `Overwrite` is true. Up to 2001 MB request. Success is JSON boolean `true`; `400`/`500` can be plain text. | `cr.symbols:write` |
| `POST /applications/{application-identifier}/symbols/dsym` | Required binary ZIP `DsymFile`; Mach-O files in `Contents/Resources/DWARF` stored by UUID; request up to 2001 MB. HTTP `200` may be `Status: Failure`, so inspect the body. | `cr.symbols:write` |
| `POST /applications/{application-identifier}/symbols/breakpad` | Required binary `SymbolFile` (`.sym`, portable PDB, or Windows PDB); request up to 2001 MB. HTTP `200` may be `Status: Failure`, so inspect the body. | `cr.symbols:write` |

Every row is from the [current OpenAPI JSON path definitions and referenced request bodies](https://api.raygun.com/v3/raygun-openapi-spec.json). The `/symbols/*` descriptions explicitly say they preserve the corresponding Raygun app endpoint's forms and responses while changing the URL and authentication to PAT. The dSYM, ProGuard, and Breakpad operations list `401`, `403`, `404`, and `413` alongside their operation-specific responses. They do not all list `429`; absence from an operation's table is not proof that throttling is impossible. — [OpenAPI JSON](https://api.raygun.com/v3/raygun-openapi-spec.json)

#### JavaScript source maps

- Raygun can fetch publicly available source maps automatically; the source-map center can configure an authentication header for retrieval from private hosting. Manual uploads must use the correct URL corresponding to the minified JS file. The source-map guide documents the PAT-based `PUT .../source-maps` operation above, but does not describe the additional `/symbols/js` operations present in the live specification. — [Source maps](https://raygun.com/documentation/language-guides/javascript/crash-reporting/source-maps/); [OpenAPI JSON](https://api.raygun.com/v3/raygun-openapi-spec.json)
- Stack-frame filenames/URLs and uploaded asset URLs must match. Mobile JS deployments may normalize device-specific file paths before sending. The guide says uploaded files can take up to 30 minutes to be used, provides manual reprocessing, and limits source snippet insertion to maps referencing fewer than 50 source files. — [Source maps](https://raygun.com/documentation/language-guides/javascript/crash-reporting/source-maps/)
- The source-map mobile example uses PascalCase `Details.Error.StackTrace.FileName`, unlike the generic ingestion example. This is evidence of differing published examples, not a general casing guarantee for a new Kotlin provider. — [Source maps](https://raygun.com/documentation/language-guides/javascript/crash-reporting/source-maps/); [API reference](https://raygun.com/documentation/product-guides/crash-reporting/api/)

#### JVM/Android ProGuard and R8

- The Android guide supports mapping files from both ProGuard and R8, generated per build. Mapping selection uses Android `versionName`, not an arbitrary build number. It documents preserving `LineNumberTable` and discusses `SourceFile`; renaming source files to `SourceFile` sacrifices original filename resolution according to that guide. These are Android-provider instructions, not proof of identical support for arbitrary server-JVM or Kotlin-specific metadata. — [ProGuard and R8](https://raygun.com/documentation/language-guides/android/crash-reporting/proguard/)
- The language guide still documents `POST https://app.raygun.com/upload/proguardsymbols/{application-id}` with lowercase form fields `file`, `version`, optional `overwrite=true`; authentication is account credentials/Basic or query `authToken=<EXTERNAL_ACCESS_TOKEN>`. It describes `200`, missing-auth `302`, validation `400`, bad-credentials/access `401`, and bad-path/app `404`. Manual uploads use a filename of `<versionName>.txt`; existing versions require explicit overwrite or deletion. Reports received before a mapping upload can be manually reprocessed. — [ProGuard and R8](https://raygun.com/documentation/language-guides/android/crash-reporting/proguard/)
- Compared with that guide, the current v3 spec adds a PAT route, explicitly spells form fields `File`, `Version`, `Overwrite`, and permits filename-based version inference when `Version` is absent. Do not merge these into a single imagined endpoint contract. — [OpenAPI JSON](https://api.raygun.com/v3/raygun-openapi-spec.json); [Android guide](https://raygun.com/documentation/language-guides/android/crash-reporting/proguard/)

#### Native/Apple and Breakpad

- Apple reports require the matching build's dSYM for symbolication. Binary-image UUIDs in the report must match uploaded dSYM UUIDs. The guide mentions inspecting `binaryImages` in raw reports but does not provide a complete native-ingestion schema. Reports can be reprocessed after the dSYM is uploaded. — [Apple advanced setup](https://raygun.com/documentation/language-guides/apple/crash-reporting/advanced-setup/)
- The Apple guide documents the older upload URL `POST https://app.raygun.com/dashboard/{application-id}/settings/symbols?authToken=<EXTERNAL_ACCESS_TOKEN>` with multipart `DsymFile` containing a ZIP. The v3 spec provides the PAT-based `/symbols/dsym` route and describes compatibility with app `POST /upload/symbols`, a different app URL from the language guide. Neither source states the older URL has stopped working. — [Apple advanced setup](https://raygun.com/documentation/language-guides/apple/crash-reporting/advanced-setup/); [OpenAPI JSON](https://api.raygun.com/v3/raygun-openapi-spec.json)
- C++/Breakpad documentation describes minidumps rather than generic JSON frames, with ingestion to `https://api.raygun.com/entries/breakpad?apikey=<API_KEY>`. Symbols can be PDB or Breakpad SYM. Its older upload route is `POST https://app.raygun.com/upload/breakpadsymbols/{application-id}`, multipart `SymbolFile`, Basic authentication or an external access token query parameter. The guide says ZIP symbol uploads are unsupported and files must be uploaded individually. The v3 spec adds the PAT-based `/symbols/breakpad` route. — [C++ installation](https://raygun.com/documentation/language-guides/cpp/crash-reporting/installation/); [OpenAPI JSON](https://api.raygun.com/v3/raygun-openapi-spec.json)

### Inferences

- For build tooling, prefer planning against the live v3 PAT specification over embedding legacy account credentials, but verify endpoint availability, PAT scope issuance, and response handling in a separate authorized integration phase. Public specification retrieval establishes the published contract, not successful deployment behavior.
- Keep four pipelines distinct: readable JVM stack frames, JVM/Android obfuscation mappings, JS source maps, and Native address/minidump symbolication. A source-map upload is not a ProGuard mapping upload; neither supplies the Apple binary-image/UUID data required for dSYM matching.
- Preserve application version exactly for mapping correlation and preserve JS asset URLs exactly for source-map lookup. Native reports require matching module/build identity, not merely `details.version`.
- Kotlin/Native handled exceptions with readable frames and fatal native crashes are different integration problems. The generic `/entries` example alone is insufficient evidence to promise Native fatal-crash capture or server symbolication.

### Gaps

- No Kotlin/Native-specific Raygun public ingestion schema, supported native crash-report format, binary-image field schema, native address representation, or guaranteed Kotlin/Native DWARF compatibility was found. Apple dSYM support does not prove that a Kotlin-only JSON payload can use the Apple symbolication pipeline.
- No evidence was found that Java server applications automatically receive Android ProGuard/R8 retracing, or that Kotlin inline/suspend/compiler-generated frames are handled identically. Confirm provider recognition, version matching, R8 mapping-version support, and any required discriminator with Raygun before promising this.
- The live OpenAPI symbol operations are more extensive than both the management guide's endpoint list and rendered/search-indexed Swagger results. They have no revision identifier in these findings. Re-fetch the canonical JSON when implementing; do not use search snippets as the schema source or silently assume the older prose is exhaustive.
- The public docs do not settle processing order between JVM retracing and grouping for a new Kotlin identity. They also do not provide a universal symbolication status/retry protocol for ingestion. Any release acceptance criteria must verify grouping and readable frames in Raygun with explicit authorization, without converting this research task into live ingestion testing.

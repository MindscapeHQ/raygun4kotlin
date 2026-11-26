# Prototype ingestion API coverage

The prototype models the complete **canonical generic JSON ingestion example**, not the separate management API or every native crash format. The [official Crash Reporting API](https://raygun.com/documentation/product-guides/crash-reporting/api/) and [troubleshooting](https://raygun.com/documentation/product-guides/crash-reporting/troubleshooting/) were freshly read during this build. They provide annotated examples and prose, not an ingestion OpenAPI or formal JSON Schema. The earlier [API research](api-contract.md) remains the detailed source inventory.

Rechecked both official pages against the public models, wire encoder and received-payload tests on November 26, 2026. Every field in the main `/entries` reference is representable. The candidate also represents `response.statusDescription` from the troubleshooting example through `responseStatusDescription`. This is **field coverage, not complete backend conformance**: no live acceptance/grouping qualification has run, and the service's consumption/display of the additional description is unverified. Do not shorten this result to an unqualified claim of full API support.

## Representation and local evidence

All paths below are representable by the SDK. `RaygunClientTest` sends synthetic reports to a loopback receiver and parses the received JSON. No field is backend-qualified yet. Optional data is supplied explicitly; supporting a field does not authorize collecting it automatically.

The SDK's all-fields test now compares the entire received envelope with independently specified JSON, including distinct outer/cause frames. The standalone [artifact qualification consumer](../../../qualification/backend/README.md) also passes an explicit-error/form fixture checked independently with Jackson: all user, breadcrumb and environment values, per-cause data and frame columns are asserted, not only field counts. Its separate raw-body and custom-grouping controls cover mutually exclusive alternatives. All 13 loopback fixtures pass with the optional handler enabled; backend results remain `NOT_RUN`/`UNKNOWN`.

| Wire group | Public source and exact fields | Local evidence |
| --- | --- | --- |
| Envelope | `ReportContext.occurredOn` or capture-time UTC → `occurredOn`; `details` object | Explicit time fixture; retry/replay preserve encoded bytes |
| Details | `machineName`, `groupingKey`, `version`, `tags`, `userCustomData` | All-fields fixture; grouping range validation; default-context union/replacement |
| Client | SDK-controlled `name`, `version`, `clientUrl` | Truthful prototype identity, not an existing provider impersonation |
| Error and each `innerError` | `ErrorInfo.className`, `message`, `data`, `stackTrace`, recursive `innerError`; Throwable convenience conversion | Outer/cause order, per-cause data, cycles, bounded leading frames and privacy omissions |
| Every frame | `StackFrame.lineNumber`, `columnNumber`, `className`, `fileName`, `methodName` | Explicit line/column fixture; original JVM frame order; no invented unknown-line sentinel |
| Request | `RequestData.hostName`, `url`, `httpMethod`, `ipAddress` → **`iPAddress`**, `queryString`, `form`, `headers`, `rawData` | Exact unusual IP key; boolean form value; separate form/raw-body variants |
| Response | `responseStatusCode` → `details.response.statusCode`; `responseStatusDescription` → `details.response.statusDescription` | Explicit code/description form one optional object, replaced together rather than mixing unrelated defaults; application context is distinct from ingestion acceptance |
| User | `RaygunUser.identifier`, `isAnonymous`, `email`, `fullName`, `firstName`, `uuid` | Six-field fixture; inherit/whole-user replace/explicit-null clear; no generated identity |
| Every breadcrumb | `Breadcrumb.timeStamp`, `level`, `type`, `category`, `message`, `className`, `methodName`, `lineNumber`, `customData` | Epoch-millisecond timestamp and all nine members |
| Environment | `ReportContext.environment`, using exact documented keys below | Explicit 28-field fixture including fractional numbers and disk arrays; no automatic collector |

The 28 optional environment keys are:

```text
processorCount, osVersion, windowBoundsWidth, windowBoundsHeight,
browser-Width, browser-Height, screen-Width, screen-Height,
resolutionScale, color-Depth, currentOrientation, cpu, packageVersion,
architecture, deviceManufacturer, model, totalPhysicalMemory,
availablePhysicalMemory, totalVirtualMemory, availableVirtualMemory,
diskSpaceFree, deviceName, locale, utcOffset, browser, browserName,
browser-Version, platform
```

Memory values are MB; disk-space array values are GB; UTC offset is hours. `browser-Version` is described as a full user-agent string, despite its name. `EnvironmentData` provides all 28 named nullable fields and copies the disk-space list. Encoding rejects nonfinite measurements and negative counts/sizes; finite negative UTC offsets remain valid. These are local SDK validation choices, not a formal Raygun server schema or automatic collection policy.

## Constraints and transport

- Grouping overrides require 1–100 characters. No default client grouping override is invented.
- Form names/string values are capped at 256 characters. Forms require POST plus form URL-encoded content type. Raw data excludes GET, HTML and form content types; it is capped at 4,096 UTF-8 bytes without splitting supplementary characters. The form example's boolean is preserved rather than forced to string.
- Final JSON is capped at **120,000 UTF-8 bytes**, an SDK margin below the documented **128 KB** maximum. Local cases exercise 119,999, 120,000 and 120,001 bytes. The UTF-8 writer enforces the limit during serialization rather than allocating the full oversized JSON string first; a 64 MB child-JVM regression verifies escaped-input rejection followed by successful valid capture. No serialized JSON is byte-truncated.
- All ordinary JSON values are explicitly encoded: primitives, finite numbers, null, lists and string-keyed maps. Unsupported/cyclic/over-budget input rejects the report; no arbitrary reflection or object stringification.
- Production uses HTTPS POST `/entries`, `X-ApiKey`, and JSON content type. Loopback HTTP is permitted for fixtures. Redirects are disabled.
- 201 and 202 are explicit prototype acceptance statuses because the reference and troubleshooting disagree. Response bodies are not required. 408/5xx and transport failures are transient; other statuses, including quota/expired-plan 429, are not rapidly retried.
- Retries and SDK-owned startup replay preserve sanitized bytes and timestamps. Ambiguous outcomes may duplicate events. Local HTTP acceptance does not prove Raygun storage, grouping or dashboard visibility.

## Deliberate exclusions and unresolved service behavior

The management `/v3` OpenAPI is not the `/entries` schema. PAT-authenticated management operations and source-map/ProGuard/R8/dSYM/Breakpad symbol uploads remain build/deployment tooling, outside this runtime SDK. Native minidumps and platform-specific recorder formats are not implied by generic JVM ingestion.

The canonical example does not define handled/unhandled flags, a suppressed-error array, or native image/address metadata. None is invented. Troubleshooting additionally shows `response.statusDescription`; the candidate now represents this explicit optional string without automatically deriving a reason phrase or inventing a status code. The [.NET response model](https://github.com/MindscapeHQ/raygun4net/blob/69c1b80cd1b175b17e486cb8c76a7cac5fa40fa3/Mindscape.Raygun4Net.Core/Messages/RaygunResponseMessage.cs) also exposes it. Neither that implementation nor the example proves service requiredness, description-only acceptance, or display semantics. Earlier prototype and comparison reports record the omission at their audited checkpoints; this coverage record and the release checklist describe the current candidate.

Backend qualification still needs a dedicated authorized Raygun application: Kotlin client identification/hasher routing and grouping, missing/native line numbers and frameless reports, recursive message/filename omission, breadcrumb level casing, nested custom values, fractional timestamps/offsets, hostname normalization, exact body units and event-age/replay behavior. Full local representation is not a claim that undocumented variants are accepted.

## Review findings incorporated

Oracle's source review found three concrete risks: adopting existing reports when ownership metadata was missing; replay under a changed privacy policy; and structured `user = null` retaining default identity. The implementation now refuses orphan adoption, binds storage to key/endpoint/privacy flags, and tracks whole-user assignment. Public regression scenarios cover these behaviors.

Storage is SDK-owned, opt-in plaintext with an exclusive directory lock, atomic rename, finite capacity/retention, current-policy binding and explicit purge. POSIX permissions, synchronous I/O and absent fsync/encryption guarantees are described in the [SDK README](../../../README.md#persistence-and-privacy). These are SDK choices, not requirements imposed by the Raygun ingestion reference.

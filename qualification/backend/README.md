# Standalone JVM ingestion qualification consumer

This consumer records **actual SDK HTTP output to loopback**, parses it independently
with Jackson, and checks explicit wire expectations. It does not contact Raygun.
Local HTTP 202 is a harness response, not evidence of Raygun acceptance, storage,
classification, routing or grouping. Real backend qualification remains unauthorized.

## Run locally

Prerequisites: JDK 17, access to Gradle plugin/Maven repositories for build dependencies,
and the provisional SDK publication already present in `build/qualification-repository`.
Coordinate **serialized Gradle execution** with other work in this checkout.
The parent qualification procedure `qualification/qualify-local-artifact.sh` can create
that publication; this consumer neither publishes nor includes the SDK project.

From the repository root:

```sh
./gradlew -p qualification/backend --no-daemon --no-parallel --max-workers=1 \
  --console=plain -Pkotlin.compiler.execution.strategy=in-process clean run
```

To additionally observe the opt-in JVM default handler:

```sh
./gradlew -p qualification/backend --no-daemon --no-parallel --max-workers=1 \
  --console=plain -Pkotlin.compiler.execution.strategy=in-process \
  clean run --args='--include-default-handler'
```

Both commands must finish successfully and print `PASS`. Inspect
`qualification/backend/build/backend-results/manifest.json` and the adjacent synthetic
payloads. The manifest lists fixture IDs, SHA-256 of exact received bytes, byte counts,
manual admission or hook non-applicability, local observation, and separate unanswered
backend questions. It also records the actual runtime version/vendor and loaded SDK JAR
origin. Add `-PrunJava=21` or `-PrunJava=25` to select either runtime instead of the default
17; the build and selected runtime JDKs must be installed and discoverable to Gradle.
The release rehearsal executes all three. Every backend result remains `NOT_RUN`/`UNKNOWN`.
An assertion failure exits nonzero and no completed manifest is written; partial payload
files are not successful evidence. `clean` removes earlier outputs, including an optional
hook payload left by an earlier run. The runner deletes an old manifest before capturing.

The separate settings resolve only
`local.raygun.qualification:raygun-kotlin-jvm:0.0.0-local` from the fixed local Maven
repository, never `mavenLocal()`, source sets, project dependencies or `includeBuild`.
`verifyArtifact`, a prerequisite of `run`, checks the resolved module/version, artifact
location and absence of project substitution on compile and runtime classpaths.
Kotlin and Jackson dependencies resolve normally from Maven Central. Missing publication
is a failure, not permission to fall back to SDK source or another repository.

## Fixtures and assertions

All error messages, class names, filenames and positions are deliberately synthetic.
The assigned JVM frames exercise the public `capture(Throwable)` mapping; they are not
evidence of Kotlin compiler stack layout. The all-fields fixture additionally exercises
`capture(ErrorInfo)` with explicit per-cause data and frame columns. Manual occurrence
times are fixed for byte reproducibility; the hook timestamp is checked against its
actual capture window. There are twelve manual fixtures and one optional hook fixture.

| Fixture ID | Local expectation / later backend question |
| --- | --- |
| `known-line-baseline`, `known-line-repeat` | Identical bytes and positive line 12; later confirm same group. |
| `changed-site` | Only synthetic top frame line becomes 28; obtain approved split/merge relation. |
| `changed-type` | Same message/site, `IllegalStateException` instead of `IllegalArgumentException`. |
| `changed-cause` | Outer retained; immediate `IOException` cause has two independently ordered frames. |
| `recursive-privacy` | Same nested shape; all error messages and all frame filenames omitted, not null/empty. |
| `no-frames` | Truthful empty `stackTrace`, no fabricated location. |
| `unknown-line` | Raw JVM line -1 maps to omitted `lineNumber`, not a sentinel or invented zero. |
| `safe-context` | Explicit tags, synthetic user, Unicode/escaped custom data, error data, machine, request, response, environment and breadcrumb. |
| `all-fields-form` | Complete independently asserted JSON envelope: explicit errors/causes/columns, all six user fields, full form request, response code/description, all nine breadcrumb fields and all 28 environment fields. Raw-body and grouping alternatives remain separate fixtures. |
| `custom-group-a`, `custom-group-b` | Same bounded explicit key across changed type/site; separate controls, never default-hasher evidence. |
| `default-handler` (opt-in) | One child thread throws, predecessor delegates once, handler ownership restores; no process-fatal claim. |

The oracle asserts the envelope, UTC occurrence time, candidate client identity/version,
release, exact class/method/file/line values, cause order, recursive omission, string tags,
`details.user.identifier` (not `userId`), safe Unicode round-trip, and selected explicit
context wire keys including `browser-Width`. It checks that optional context is absent
from unrelated reports (the prototype emits an empty `userCustomData` object),
that no grouping override contaminates default-hasher candidates,
and that no guessed handled/fatal field is added. The prototype client version expectation
is intentionally pinned: a deliberate SDK identity change requires reviewing this oracle.
The all-fields fixture compares the entire received tree with a literal expected payload,
so missing, additional or misassigned fields fail rather than passing a key-count check.

The listener checks POST `/entries`, JSON content type, dummy `X-ApiKey`, no authorization
or cookie headers, body size at most 120,000 bytes, and one local request per fixture.
Each client closes and must confirm SDK cleanup. The runner does not enable persistence,
implement retry loops, alter SDK retry policy, or log headers/body/credentials. This is a
targeted fixture set: full main-reference field representation does not establish every
value, boundary, retry, transport, lifecycle race or platform. Use the SDK test suite for
those local checks. The additional `response.statusDescription` from Raygun's troubleshooting
example is represented and asserted locally; backend consumption/display is not established.

## Credential and approval boundary

There is **no live mode**, endpoint flag, credential flag, environment-key lookup or
management API integration. Unknown arguments (including `--live`) fail before starting
the listener. Every SDK instance receives a hard-coded dummy credential and an explicit
`http://127.0.0.1:<ephemeral-port>/entries` endpoint, even if `RAYGUN_API_KEY` exists.
Only synthetic JSON bodies and their hashes are persisted. No key is placed in a payload
or manifest. Build dependency downloads are not ingestion traffic.

Do not repoint this harness or post its historical fixed-time payloads to production.
A later backend run needs a **separately reviewed and explicitly authorized** procedure:

1. Obtain written approval for a designated disposable application's label, ingestion-key
   scope, at most these 13 synthetic fixtures, and a single execution window. Agree on
   candidate client routing/hasher/version and expected pairwise grouping relations first.
2. Review a separate bounded sender before execution. Require explicit `--live` and an
   additional confirmation flag, the designated application label and a nonblank
   `RAYGUN_API_KEY`. Fix the endpoint to `https://api.raygun.com/entries`; disallow endpoint
   overrides and redirects. Use no management token, spool, automated retry loop or
   logging of keys, headers or bodies. Generate current approved occurrence timestamps.
3. Send each approved fixture once. Record fixture ID, exact sent-body hash and size,
   timestamp, HTTP status and safe observation metadata. Transport acceptance alone is
   not success; never treat a timeout as acceptance or blindly resend an uncertain result.
4. Have an authorized person inspect stored instances/raw data and UI grouping. Record
   instance/group identifiers and evidence against the agreed relations. Keep custom-key
   controls separate. Confirm unknown-line, no-frame and recursive omission acceptance;
   do not infer these from the positive-line baseline.
5. Record unresolved routing, display, privacy and classification questions separately.
   Cleanup/retention in the disposable app requires its own authorized owner action.

Until those steps occur, this consumer closes only the reproducible **local observation**
gap. It cannot close the real backend acceptance/grouping release gate.

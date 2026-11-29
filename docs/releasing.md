# Qualify and release a candidate

Use this procedure to prepare a reviewable local candidate. Local qualification does not approve publication or establish real Raygun acceptance and grouping. The [release-candidate checklist](release-candidate.md) records executed work; the [candidate changes](../CHANGELOG.md) describe the intended release surface.

## Prepare a revisioned candidate

1. Install JDK 17, 21, and 25, Python 3, and Git. Before executing Gradle, run `python3 qualification/rehearse-release.py --verify-wrapper-only` to check its pinned bootstrap JAR. Gradle must discover all three JDKs; check `./gradlew -q javaToolchains`. The wrapper downloads the checksum-pinned distribution and dependencies. No Raygun credentials are required. Review the [build-tool security and compatibility limits](dependencies.md#build-tool-security-and-compatibility), including the distinction between local qualification and JetBrains' fully supported Gradle ranges.
2. Stop other builds and qualification commands using this checkout. The rehearsal serializes its own Gradle calls; it cannot coordinate an unrelated command you start separately.
3. Commit the candidate and confirm `git status --short` is empty. The default rehearsal rejects a dirty worktree and rejects a candidate that changes during the run. `--allow-dirty` is only for development: it records source/diff hashes and labels success `LOCAL_PASS_DIRTY`, not a revision-qualified candidate.
4. Preserve an earlier SDK JAR outside output directories that local publication replaces. Record the earlier source revision and build command. A baseline must genuinely precede the candidate, not be the replacement copied under another name.

For the first candidate, the initial local commit is `da21a671f329e823bd546386c3f8d7a6e793f9e7`. The CI workflow builds that exact Git archive for its narrow snapshot-upgrade check. This is not a previously released version or a general binary-compatibility guarantee.

For a disposable Linux qualification container running under a UID without a passwd entry, set `HOME` and the JVM `user.home` to the same writable absolute directory **outside the checkout**. For example, supply container-scoped `HOME=/tmp/rc-home` and `JAVA_TOOL_OPTIONS=-Duser.home=/tmp/rc-home`, and create that directory before Gradle runs. Preserve any other required JVM options. On the tested Temurin 17, `HOME` alone leaves `user.home` as `?`; Swing font initialization can then create a relative `?/.java/fonts` cache and correctly fail the clean-worktree gate. This is a qualification-environment requirement, not a reason to ignore generated source-tree changes or modify global JVM settings.

## Run the local rehearsal

From the repository root:

```sh
python3 qualification/rehearse-release.py --baseline-sdk-jar /PATH/TO/EARLIER_SDK.jar
```

Replace `/PATH/TO/EARLIER_SDK.jar` with the preserved earlier JAR. Omitting this argument explicitly leaves binary upgrade `NOT_RUN`; it does not silently qualify an upgrade. No option enables live ingestion, tagging, external publication, or pushing.

The rehearsal performs these checks in order:

- Rerun core, Ktor adapter, real-engine Ktor sample, and JDK HTTP server sample tests on JDK 17, 21, and 25. Retain each runtime's XML and actual runtime/vendor/path logs. Missing tests, failures, errors, or skips fail qualification. Server process checks use ephemeral loopback ports and verify SIGTERM shutdown without touching services on 8080 or 18081.
- Generate core and adapter binary/source artifacts in `build/qualification-repository`, and verify exact POM/module dependencies, sources, hashes, SDK manifests, and JVM-17 bytecode. Ktor/coroutines must remain outside the core graph; Gson must remain runtime-only.
- Retain resolved third-party runtime JAR coordinates and SHA-256 inventories for both libraries. See the [dependency review](dependencies.md) for the core/adapter distinction and separate notice/security gates; an inventory is not a vulnerability scan or complete SBOM.
- Compile isolated core Kotlin/Java and Ktor application consumers with Kotlin 2.4.21 and 2.3.21, through both Gradle metadata and POM-only resolution. Run each on 17 and run the same bytecode on 21 and 25 with compile tasks excluded. Verify class hashes, actual runtime, and loaded SDK artifact. The declared stdlib remains 2.4.21: this does not test forcing an earlier stdlib.
- Check maintained documentation links and compile the complete Kotlin/Java guide examples against actual artifacts. API signatures and Gradle fragments are reference-only, not executable example qualification.
- Run all 13 independently asserted loopback wire fixtures on 17, 21, and 25, retaining synthetic payloads and hashes. Keep backend acceptance `NOT_RUN` and grouping `UNKNOWN`.
- Run manual, uncaught-child, and restart/replay CLI examples, then the headless Swing action verifier. These modes use dummy-key loopback ingestion.
- If supplied, compile Kotlin/Java callers against the earlier JAR and execute their unchanged bytecode with the candidate on 17, 21, and 25.
- Confirm that neither the candidate's source/revision nor the locally published artifacts changed during the run.

Results go to `build/release-rehearsal/TIMESTAMP-REVISION/`. Inspect `manifest.json`, individual step logs, test XML, artifact/class hashes, and wire-fixture manifests together. `LOCAL_PASS` means those local checks completed for the recorded revision. A failed or interrupted run must not be presented as successful evidence; its manifest records failure when the process can finish cleanup. A forced process kill can leave incomplete output or a lock: confirm no process is active before removing a stale lock.

The macOS/Linux [CI workflow](../.github/workflows/qualification.yml) verifies the wrapper JAR before any Gradle execution, then runs the same rehearsal with all three installed JDKs and a pinned initial baseline. Actions are pinned to exact revisions and repository permissions are read-only; it defines no credentials, live mode, deploy, or external publication. Adding the workflow locally is not evidence that GitHub Actions has run. Review its actual results after an authorized push.

## Qualify packaged desktop behavior separately

On macOS with JDK 17, run `./qualification/qualify-desktop-image.sh` to build and exercise an unsigned self-contained application image, bundled TLS behavior, and a missing-HTTP-module negative control. With a graphical session, `--native-window` also executes the shown window's actions and close listener. Review the generated captures and lifecycle assertions together. This does not qualify signing/notarization, other operating systems, OS mouse input, or production release packaging.

## Close external gates before publication

After local qualification, the release owner must separately approve and arrange:

1. A dedicated disposable Raygun test application, ingestion key, synthetic fixture budget, execution window, and permission to send. Do not discover or reuse unrelated application credentials. Follow the [backend qualification procedure](../qualification/backend/README.md#credential-and-approval-boundary).
2. Real acceptance and stored raw-data inspection, truthful Kotlin routing and selected hasher, original causes/frames, unknown-line and frameless acceptance, recursive privacy, default grouping relationships, and custom-grouping controls. A local or remote HTTP 202 alone is insufficient.
3. Dependency notices, approved public coordinates, maintainers, support policy, and security-reporting route. Preserve the project's [MIT license and copyright notice](../LICENSE) in distributions, and don't publish with placeholder metadata.
4. An approved SDK version, release notes, signing/provenance policy, and publication destination. The root build version drives SDK payload identity and JAR manifests; qualification Maven aliases are not release coordinates. Review independently pinned wire expectations when deliberately changing identity.
5. Separate authorization to push, tag, merge, sign, publish, and announce. Rehearse approved external steps against their actual destination before executing them; this repository defines only a local qualification publication.

If a gate remains open, record it and stop that release action. Do not replace missing evidence with a stronger claim, an invented stack location, or another provider's identity.

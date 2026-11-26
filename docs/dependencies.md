# Review runtime dependencies before release

The core and optional Ktor adapter have different dependency costs. This inventory records the candidate resolved on November 26, 2026; it is not a project license, approved notice bundle, vulnerability clearance, dependency lock, or support promise. Release ownership and legal decisions remain open in the [release checklist](release-candidate.md).

## Core runtime

The standalone core resolves four third-party JARs:

| Component | Version | Role | Published license declaration |
| --- | --- | --- | --- |
| `org.jetbrains.kotlin:kotlin-stdlib` | 2.4.21 | Kotlin runtime and public Kotlin types | Apache-2.0 |
| `org.jetbrains:annotations` | 13.0 | Transitive annotations | Apache-2.0 |
| `com.google.code.gson:gson` | 2.14.0 | Internal JSON implementation; runtime-only to consumers | Apache-2.0 |
| `com.google.errorprone:error_prone_annotations` | 2.48.0 | Transitive Gson annotations | Apache-2.0 |

The core uses the JDK's HTTP implementation. It does not resolve Ktor, coroutines, Kotlin reflection, Jackson, SLF4J, or a separate HTTP client library. Do not exclude transitive dependencies merely because they are annotations: the qualified graph includes them.

## Optional Ktor adapter runtime

The adapter resolves 20 third-party JARs, including the core's dependencies. This is a distinct optional artifact, not a mandatory addition to the core.

| Components | Selected version | Published license declaration |
| --- | --- | --- |
| Core components above, except annotations | Same as core | Apache-2.0 |
| `org.jetbrains:annotations` | 23.0.0, replacing 13.0 in this graph | Apache-2.0 |
| `org.jetbrains.kotlin:kotlin-reflect` | 2.3.21 | Apache-2.0 |
| `io.ktor:ktor-server-core-jvm`, `ktor-utils-jvm`, `ktor-io-jvm`, `ktor-http-jvm`, `ktor-serialization-jvm`, `ktor-websockets-jvm`, `ktor-events-jvm`, `ktor-http-cio-jvm`, `ktor-network-jvm` | 3.6.2 | Apache-2.0 |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm` | 1.11.0 | Apache-2.0 |
| `org.jetbrains.kotlinx:kotlinx-serialization-core-jvm` | 1.11.0 | Apache-2.0 |
| `org.jetbrains.kotlinx:kotlinx-io-core-jvm`, `kotlinx-io-bytestring-jvm` | 0.9.3 | Apache-2.0 |
| `com.typesafe:config` | 1.4.10 | Apache-2.0 |
| `org.slf4j:slf4j-api` | 2.0.20 | MIT |

Ktor server-core brings reflection, configuration, logging API, serialization, and CIO/network utilities transitively. These do not imply automatic collection by the Raygun adapter. The actual `ktor-server-cio` engine, `ktor-server-status-pages`, and an SLF4J backend remain application choices. The sample and isolated Ktor application consumer add those dependencies separately; their complete application graphs are larger than this adapter inventory.

Kotlin stdlib resolves to 2.4.21, while Ktor's reflection dependency remains 2.3.21. The exercised compiler/runtime matrix uses this resolved graph; it does not establish arbitrary forced-version or older-stdlib compatibility. Review a new graph after any dependency or constraint change.

## Regenerate exact JAR inventories

From the repository root, with exclusive Gradle access:

```sh
./gradlew :runtimeDependencyInventory :integrations:ktor:runtimeDependencyInventory
```

The tasks write coordinates, filenames, and SHA-256 hashes of the actual resolved third-party JARs to:

- `build/reports/dependencies/runtime-inventory.json`
- `integrations/ktor/build/reports/dependencies/runtime-inventory.json`

Project-produced SDK JARs and platform/BOM constraints are excluded from these JAR lists. The release rehearsal separately records SDK publication hashes and copies both runtime inventories into its evidence directory. These lists are not a complete software bill of materials: they omit build/test tools, source/license documents, graph edges, and the application's other dependencies. They do not authenticate the first downloaded artifact or prevent future resolution changes.

Inspect selection paths separately. Pass `--configuration` to each task, not only the final task in a multi-task command:

```sh
./gradlew :dependencies --configuration runtimeClasspath
./gradlew :integrations:ktor:dependencies --configuration runtimeClasspath
```

## Point-in-time advisory check

On November 26, 2026, at 10:57–10:59 UTC, an [OSV batch query](https://google.github.io/osv.dev/post-v1-querybatch/) returned no matching advisories for the 21 unique runtime coordinates/versions across these two inventories. A second query covered 13 observed multiplatform root metadata coordinates behind the JVM artifacts and also returned no matches. A known-vulnerable `org.apache.logging.log4j:log4j-core:2.14.1` query returned eight advisories as a positive control; that dependency was neither downloaded nor added to this project.

The exact requests, responses, and timestamps are retained locally as `.amp/in/artifacts/rc-osv-advisory-query.json` and `rc-osv-metadata-aliases.json`. This was a read-only package/version lookup, not a source audit, exploitability assessment, automated rehearsal gate, or assurance that the software has no vulnerabilities. It excludes build/test tools, JDKs, other application dependencies, and vulnerabilities not represented under the queried coordinates in that database. Repeat the review for the final graph and release date; do not interpret empty results as security clearance.

## Build-tool security and compatibility

A separate November 26 review found that the previous Gradle 9.4.1 pin is within the affected ranges of the published [stale-daemon-registry](https://github.com/gradle/gradle/security/advisories/GHSA-pcp8-98xm-c6pr), [project-controlled registry](https://github.com/gradle/gradle/security/advisories/GHSA-gqrr-4j89-5267), and [registry-creation permissions](https://github.com/gradle/gradle/security/advisories/GHSA-35pj-rg5r-8rpv) advisories. These are build-host risks, not libraries shipped in the SDK. Affected-version matching is not evidence of exploitation; no incident assessment or credential review was performed.

The wrapper now pins the patched OSS Gradle 9.9.2 distribution and its [official ZIP checksum](https://services.gradle.org/distributions/gradle-9.9.2-bin.zip.sha256). Its JAR and scripts were regenerated by that vendor-checksummed distribution. The release runner checks the JAR against the [official wrapper checksum](https://services.gradle.org/distributions/gradle-9.9.2-wrapper.jar.sha256) before executing Gradle; CI performs this check before its baseline build too. Run `python3 qualification/rehearse-release.py --verify-wrapper-only` for this standalone check. It authenticates this pinned JAR's bytes, not arbitrary repository scripts, all dependencies or the host. Review any wrapper upgrade and update the checked hash deliberately.

This choice retains Kotlin 2.4.21 and JVM target 17. [Gradle 9.9.2 supports Java 25 toolchains](https://docs.gradle.org/9.9.2/userguide/compatibility.html); the alternative patched OSS 8.14.8 does not officially support Java 25 test launchers, even when Gradle runs on 21. However, 9.9.2 exceeds [JetBrains' fully supported Gradle ranges](https://kotlinlang.org/docs/gradle-configure-project.html): 7.6.3–9.7.0 for KGP 2.4.21 and 7.6.3–9.3.0 for the selected 2.3.21 consumer compiler. Kotlin's pinned plugin checks a minimum version rather than rejecting this newer maximum, and Gradle's [version-specific JVM plugin smoke-test inputs](https://github.com/gradle/gradle/blob/53873705aa44e5f145f335eefd2a254f2adff009/gradle/dependency-management/kotlin-versions.properties) include both Kotlin versions. Those facts are not project qualification or an expanded JetBrains support promise. The [release work record](release-candidate.md) records the actual local checks; requalify the full matrix after this build-tool change.

Keep build hosts and Gradle user homes private to their intended users. Even fixed Gradle versions do not make an untrusted project safe: review build scripts, project-set daemon registry locations and committed registry files before execution. This repository declares no custom registry location, committed registry, external version catalog or SFTP repository. The advisory review above is targeted, not a complete build-tool or JDK security clearance.

## Close notice and security gates

License labels above were read from the resolved versions' Maven POM declarations, not inferred from a package name. SLF4J's declaration is inherited through `slf4j-parent` to `slf4j-bom`; its JAR also contains `META-INF/LICENSE.txt`. A license label alone is not all required attribution text or a legal determination.

Before distribution, the release owner must:

1. Choose the SDK's own license and copyright holder. Dependency licenses do not select a license for this project.
2. Review the exact upstream license, copyright, and notice requirements for each distributed component, and preserve applicable texts. Do not assume every JAR embeds every required notice.
3. Distinguish publishing unshaded SDK artifacts from shipping a bundled sample application or trimmed JDK image. A bundled image adds JDK/vendor licensing and application-only dependencies to the review.
4. Review current advisories against the resolved release graph, including transitive dependencies, and record the review date and source. The dated lookup above does not replace that release review; no vulnerability scan or advisory clearance is claimed by the local rehearsal.
5. Approve maintainers, update policy, supported versions, and a private security-reporting route. Do not publish sensitive vulnerability details, credentials, or customer reports in public issues while that route is unresolved.

The [release procedure](releasing.md) keeps these owner decisions separate from local artifact, runtime, and payload qualification.

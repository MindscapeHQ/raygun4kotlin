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

## Close notice and security gates

License labels above were read from the resolved versions' Maven POM declarations, not inferred from a package name. SLF4J's declaration is inherited through `slf4j-parent` to `slf4j-bom`; its JAR also contains `META-INF/LICENSE.txt`. A license label alone is not all required attribution text or a legal determination.

Before distribution, the release owner must:

1. Choose the SDK's own license and copyright holder. Dependency licenses do not select a license for this project.
2. Review the exact upstream license, copyright, and notice requirements for each distributed component, and preserve applicable texts. Do not assume every JAR embeds every required notice.
3. Distinguish publishing unshaded SDK artifacts from shipping a bundled sample application or trimmed JDK image. A bundled image adds JDK/vendor licensing and application-only dependencies to the review.
4. Review current advisories against the resolved release graph, including transitive dependencies, and record the review date and source. The dated lookup above does not replace that release review; no vulnerability scan or advisory clearance is claimed by the local rehearsal.
5. Approve maintainers, update policy, supported versions, and a private security-reporting route. Do not publish sensitive vulnerability details, credentials, or customer reports in public issues while that route is unresolved.

The [release procedure](releasing.md) keeps these owner decisions separate from local artifact, runtime, and payload qualification.

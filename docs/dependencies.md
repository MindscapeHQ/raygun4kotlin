# Review runtime dependencies before release

The core and optional Ktor adapter have different dependency costs. The project uses the [MIT License](../LICENSE); dependencies keep their own licenses. This inventory records the candidate resolved on November 26, 2026; it is not an approved notice bundle, vulnerability clearance, dependency lock, or support promise. Release ownership and dependency-notice review remain open in the [release checklist](release-candidate.md).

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

### Incorporated protobuf in optional reflection

A separate source and bytecode review identifies code that the coordinate-only lookup does not enumerate. The selected `kotlin-reflect:2.3.21` binary has SHA-256 `33e37d9dfa86c7a29ab34e975b5f4a1287b458878611051f3485652220c1a2cb`. Its release build embeds Kotlin's custom `org.jetbrains.kotlin:protobuf-lite:2.6.1-2`, based on upstream protobuf-java 2.6.1 with a backported recursion fix, and relocates it under `kotlin.reflect.jvm.internal.impl.protobuf`. This is neither unmodified Maven protobuf-java 2.6.1 nor a modern 3.x/4.x runtime. The [fork version declaration](https://github.com/JetBrains/kotlin/blob/fea1ad8c18995b80d1ca0e3917056104613d23db/dependencies/protobuf/build.gradle.kts#L9-L14), [release dependency selection](https://github.com/JetBrains/kotlin/blob/fea1ad8c18995b80d1ca0e3917056104613d23db/gradle/versions.properties#L41), and [upstream update explanation](https://github.com/JetBrains/kotlin/commit/c5037a08960c39c37666137f80c6f4a6191a9c30) establish that provenance.

Two advisory questions have different outcomes:

- **CVE-2024-7254 unknown-group recursion: relevant backport present.** Kotlin's [patch commit](https://github.com/JetBrains/kotlin/commit/8d859e15398d1e8722e8617cb79f416d9c5b6b8d) applies the [upstream recursion fix](https://github.com/protocolbuffers/protobuf/security/advisories/GHSA-735f-pc8j-v9w8). Release source and the actual selected binary's `CodedInputStream.skipMessage(CodedOutputStream)` check the recursion limit and account for depth around `skipField`. The binary initializes the limit to 64. Do not label this path unpatched solely by comparing its baseline version with upstream fixed-release numbers. This targeted check is not whole-library security clearance.
- **CVE-2022-3171 repeated-message resource exhaustion: affected pattern present; applicability unresolved.** The [official advisory](https://github.com/protocolbuffers/protobuf/security/advisories/GHSA-h4h5-3hr4-j3g2) covers Java full/lite runtime and generated code. Kotlin's [release `ProtoBuf.Type` parser](https://github.com/JetBrains/kotlin/blob/fea1ad8c18995b80d1ca0e3917056104613d23db/core/metadata/src/org/jetbrains/kotlin/metadata/ProtoBuf.java#L4967-L4978) retains the `toBuilder → readMessage → mergeFrom → buildPartial` cycle and associated repeated-list copies that the [upstream fix](https://github.com/protocolbuffers/protobuf/commit/42e47e5a3fa7219b136f6a5de7c74a89a79245c6) changes. These paths survive in the actual reflection binary. This is a substantive algorithm match, but no malicious class-metadata payload, measured exhaustion, or attacker-controlled Ktor path was demonstrated. The separate 2024 backport does not settle this question.

Kotlin uses this parser to decode class/package/function metadata; see [JvmProtoBufUtil](https://github.com/JetBrains/kotlin/blob/fea1ad8c18995b80d1ca0e3917056104613d23db/core/metadata.jvm/src/org/jetbrains/kotlin/metadata/jvm/deserialization/JvmProtoBufUtil.kt#L30-L57). The core SDK has no reflection/protobuf dependency: it projects supplied errors/context and sends JSON, and its stored-report validation parses JSON. The optional adapter adds reflection through Ktor. This is a class-metadata trust-boundary question, not evidence that Raygun JSON is interpreted as protobuf or that an arbitrary HTTP request can supply such metadata.

A bounded Oracle source review of candidate `373c159` traces incoming requests, captured errors/context, retained reports, and ingestion responses. It finds no path carrying those contents into Kotlin metadata protobuf parsing. Names supplied in `ErrorInfo` are serialized, not loaded as classes; supported context is traversed without reflective object serialization; replay validates JSON and sends retained bytes; ingestion response bodies are not parsed. Ktor's [response machinery](https://github.com/ktorio/ktor/blob/60750836b699bb3f138c8c5dca3828e780b17eeb/ktor-server/ktor-server-core/common/src/io/ktor/server/response/ApplicationResponseFunctions.kt#L124-L131) does have a source-level route through reflection for a fixed classpath type. A request triggering that route does not supply its metadata. This is a source trace, not runtime parser instrumentation or an exploit test.

The reviewed boundary assumes attackers cannot replace classpath classes/resources or supply dynamically loaded metadata-bearing classes. Application callbacks, overridden throwable/container methods, custom loaders, plugins, and independent application reflection can create additional paths. No provider code or dependency substitution is justified by this review alone; preserve the repeated-message concern for the release owner's dependency/application risk assessment. If a deployment accepts untrusted metadata-bearing classes, obtain upstream confirmation or a bounded applicability assessment for that boundary. Do not force exclusions, substitute an unqualified reflection version, claim a confirmed exploitable provider vulnerability, or mark the underlying parser concern fixed/irrelevant based on the 2024 backport or empty coordinate results. The core and optional-adapter decisions remain distinct; this review does not clear an arbitrary hosting application.

## Build-tool security and compatibility

A separate November 26 review found that the previous Gradle 9.4.1 pin is within the affected ranges of the published [stale-daemon-registry](https://github.com/gradle/gradle/security/advisories/GHSA-pcp8-98xm-c6pr), [project-controlled registry](https://github.com/gradle/gradle/security/advisories/GHSA-gqrr-4j89-5267), and [registry-creation permissions](https://github.com/gradle/gradle/security/advisories/GHSA-35pj-rg5r-8rpv) advisories. These are build-host risks, not libraries shipped in the SDK. Affected-version matching is not evidence of exploitation; no incident assessment or credential review was performed.

The wrapper now pins the patched OSS Gradle 9.9.2 distribution and its [official ZIP checksum](https://services.gradle.org/distributions/gradle-9.9.2-bin.zip.sha256). Its JAR and scripts were regenerated by that vendor-checksummed distribution. The release runner checks the JAR against the [official wrapper checksum](https://services.gradle.org/distributions/gradle-9.9.2-wrapper.jar.sha256) before executing Gradle; CI performs this check before its baseline build too. Run `python3 qualification/rehearse-release.py --verify-wrapper-only` for this standalone check. It authenticates this pinned JAR's bytes, not arbitrary repository scripts, all dependencies or the host. Review any wrapper upgrade and update the checked hash deliberately.

This choice retains Kotlin 2.4.21 and JVM target 17. [Gradle 9.9.2 supports Java 25 toolchains](https://docs.gradle.org/9.9.2/userguide/compatibility.html); the alternative patched OSS 8.14.8 does not officially support Java 25 test launchers, even when Gradle runs on 21. However, 9.9.2 exceeds [JetBrains' fully supported Gradle ranges](https://kotlinlang.org/docs/gradle-configure-project.html): 7.6.3–9.7.0 for KGP 2.4.21 and 7.6.3–9.3.0 for the selected 2.3.21 consumer compiler. Kotlin's pinned plugin checks a minimum version rather than rejecting this newer maximum, and Gradle's [version-specific JVM plugin smoke-test inputs](https://github.com/gradle/gradle/blob/53873705aa44e5f145f335eefd2a254f2adff009/gradle/dependency-management/kotlin-versions.properties) include both Kotlin versions. Those facts are not project qualification or an expanded JetBrains support promise. The [release work record](release-candidate.md) records the actual local checks; requalify the full matrix after this build-tool change.

Keep build hosts and Gradle user homes private to their intended users. Even fixed Gradle versions do not make an untrusted project safe: review build scripts, project-set daemon registry locations and committed registry files before execution. This repository declares no custom registry location, committed registry, external version catalog or SFTP repository. The advisory review above is targeted, not a complete build-tool or JDK security clearance.

## Attribution evidence for runtime components

A November 26 source inventory covers all 21 unique JAR/version pairs across the core and optional adapter graphs. Of these, only SLF4J API 2.0.20 embeds a standalone license text, at `META-INF/LICENSE.txt`; embedded POM declarations are not complete license copies. The initial four core components and SLF4J are recorded in `.amp/in/artifacts/rc-core-attribution-evidence.json`. The remaining 16 JARs are recorded in `rc-ktor-attribution-evidence-20261126T131257Z.json`, including cached/publisher byte agreement, source-archive hashes and representative source comparisons. This bounded source inventory is not an approved notice bundle, exhaustive incorporated-code audit, or review of application-only dependencies and JDK images.

Use version-matched component sources rather than replacing missing texts with current repository files:

| Component | Authentic attribution sources and remaining cautions |
| --- | --- |
| Kotlin stdlib 2.4.21 | Release-matched [Apache text](https://github.com/JetBrains/kotlin/blob/9180ce6a7a7d3627f88b424717583f28ddca052d/license/LICENSE.txt), [copyright text](https://github.com/JetBrains/kotlin/blob/9180ce6a7a7d3627f88b424717583f28ddca052d/license/COPYRIGHT.txt), and [incorporated-code map](https://github.com/JetBrains/kotlin/blob/9180ce6a7a7d3627f88b424717583f28ddca052d/license/README.md). The upstream `license/NOTICE.txt` expressly labels itself for the **Kotlin Compiler distribution**; do not silently relabel it as a stdlib notice. Its applicability needs owner review. |
| JetBrains annotations 13.0 | The exact [published source archive](https://repo.maven.apache.org/maven2/org/jetbrains/annotations/13.0/annotations-13.0-sources.jar) preserves Apache-licensed headers, including JetBrains and Sascha Weinreuter copyrights. It also lacks standalone LICENSE/NOTICE texts; its headers/POM refer to the [Apache 2.0 text](https://www.apache.org/licenses/LICENSE-2.0.txt). No exact repository revision was established; do not substitute current copyright years. |
| Gson 2.14.0 | Component [gson/LICENSE](https://github.com/google/gson/blob/93c8c0cc7fa991833b8c4da0cee487d52f85b092/gson/LICENSE) includes the full Apache text and Google Inc. attribution. Individual source headers also preserve Android Open Source Project and Gson-author notices; the embedded POM's Google LLC copyright alone is not a complete ownership inventory. |
| Error Prone annotations 2.48.0 | Release-matched [COPYING](https://github.com/google/error-prone/blob/7cec0a04b56cd79e72461ad771e532f503f0b407/COPYING) contains the Apache text. The exact [annotations POM](https://github.com/google/error-prone/blob/7cec0a04b56cd79e72461ad771e532f503f0b407/annotations/pom.xml) preserves “Copyright 2015 The Error Prone Authors.” Individual source years differ. |
| SLF4J API 2.0.20 | The [component license](https://github.com/qos-ch/slf4j/blob/58d80a4fe8f2e811707fcfba4d292b5d62fc2fe9/slf4j-api/LICENSE.txt) matches the embedded MIT text, including “Copyright (c) 2004-2023 QOS.ch.” Use that complete component text, not the repository-root license with different wording/years. |

The annotations source archive's SHA-256 is `42a5e144b8e81d50d6913d1007b695e62e614705268d8cf9f13dbdc478c2c68e`. The selected binary hashes match the runtime inventories. Matching publisher downloads is byte-agreement evidence, not signature verification or legal clearance.

Kotlin's main POM label does not enumerate all incorporated licenses. The release map identifies these stdlib sources, and the corresponding classes are present in the selected binary:

- GWT-derived collections and Guava-derived unsigned operations preserve additional Apache-licensed author notices.
- ThreeTenBP-derived `kotlin.time` code uses the [BSD-3-Clause text](https://github.com/JetBrains/kotlin/blob/9180ce6a7a7d3627f88b424717583f28ddca052d/license/third_party/threetenbp_license.txt), with “Copyright (c) 2007-present, Stephen Colebourne & Michael Nascimento Santos.” Its binary-redistribution clause explicitly requires the copyright, conditions and disclaimer in documentation/materials supplied with the distribution.
- Inverse hyperbolic math uses the [Boost Software License 1.0 text](https://github.com/JetBrains/kotlin/blob/9180ce6a7a7d3627f88b424717583f28ddca052d/license/third_party/boost_LICENSE.txt), with an exception for solely machine-executable object-code copies. Do not assert identical source/binary conditions or omit the rest of that text from the review.

### Additional optional-adapter components

None of these 16 selected binaries or their published source archives contains a standalone LICENSE, NOTICE, COPYRIGHT or COPYING-named entry. Authentic version-matched repository texts supply evidence that a JAR-only scan misses:

| Components | Authentic attribution sources and remaining cautions |
| --- | --- |
| JetBrains annotations 23.0.0 | Release [LICENSE.txt](https://github.com/JetBrains/java-annotations/blob/5d06c0c48e0a4fe44b2bc0d5d3e8b113c7a57de2/LICENSE.txt) contains the full Apache text. Its JetBrains appendix years differ from preserved source headers; do not harmonize them or reuse annotations 13.0's attribution. |
| Kotlin reflect 2.3.21 | Release [Apache text](https://github.com/JetBrains/kotlin/blob/fea1ad8c18995b80d1ca0e3917056104613d23db/license/LICENSE.txt) and [copyright text](https://github.com/JetBrains/kotlin/blob/fea1ad8c18995b80d1ca0e3917056104613d23db/license/COPYRIGHT.txt), plus the incorporated protobuf license below. Its upstream NOTICE describes the compiler distribution, not a reflection-specific notice. |
| Nine Ktor JVM artifacts 3.6.2 | Release [LICENSE](https://github.com/ktorio/ktor/blob/60750836b699bb3f138c8c5dca3828e780b17eeb/LICENSE) contains the full Apache text; source headers preserve varying years and contributors. [THIRDPARTY.md](https://github.com/ktorio/ktor/blob/60750836b699bb3f138c8c5dca3828e780b17eeb/THIRDPARTY.md) spans repository/plugin integrations, including build/test/optional components. It is not an incorporated-code inventory for these nine JARs. |
| Coroutines core JVM 1.11.0 | Full [LICENSE.txt](https://github.com/Kotlin/kotlinx.coroutines/blob/8564f65764d3d05893cec026c6e94250e2b23874/LICENSE.txt) and explicitly library-scoped [NOTICE.txt](https://github.com/Kotlin/kotlinx.coroutines/blob/8564f65764d3d05893cec026c6e94250e2b23874/license/NOTICE.txt), preserving “Copyright 2016-2025 JetBrains s.r.o and contributors.” The absent binary notice does not erase that upstream text. |
| Serialization core JVM 1.11.0 | Root [LICENSE.txt](https://github.com/Kotlin/kotlinx.serialization/blob/6956af2e6073347c7832c3c5b374fa3b5a345956/LICENSE.txt) is the full Apache text. In contrast, `license/LICENSE.txt` is only a short source header. Preserve the library [NOTICE.txt](https://github.com/Kotlin/kotlinx.serialization/blob/6956af2e6073347c7832c3c5b374fa3b5a345956/license/NOTICE.txt), including its original attribution/spelling, and applicable source headers. |
| kotlinx-io core and bytestring JVM 0.9.3 | Full [LICENSE](https://github.com/Kotlin/kotlinx-io/blob/6dd18cd2725ae89607f81ae315a6b3d6d50f6bf8/LICENSE) and library [NOTICE](https://github.com/Kotlin/kotlinx-io/blob/6dd18cd2725ae89607f81ae315a6b3d6d50f6bf8/NOTICE). [Buffer.kt](https://github.com/Kotlin/kotlinx-io/blob/6dd18cd2725ae89607f81ae315a6b3d6d50f6bf8/core/common/src/Buffer.kt) and [ByteString.kt](https://github.com/Kotlin/kotlinx-io/blob/6dd18cd2725ae89607f81ae315a6b3d6d50f6bf8/bytestring/common/src/ByteString.kt) also preserve Apache-licensed Square/Okio attribution; the JetBrains-only NOTICE is not a complete author inventory. |
| Typesafe Config 1.4.10 | Full [LICENSE-2.0.txt](https://github.com/lightbend/config/blob/a9e5a9d1c6c9e73a520628a0d30ac92eb41a66d7/LICENSE-2.0.txt) and original Typesafe Inc. source headers. The binary manifest's `Bundle-License` is only a declaration/URL; current repository-owner branding is not a substitute for original attribution. |

Kotlin reflection's [release build](https://github.com/JetBrains/kotlin/blob/fea1ad8c18995b80d1ca0e3917056104613d23db/libraries/reflect/build.gradle.kts) embeds protobuf and relocates internal packages. The exact binary contains `kotlin/reflect/jvm/internal/impl/protobuf/CodedInputStream.class` and `ByteString.class`, while its published sources JAR omits those runtime sources. The release's [protobuf BSD-3-Clause text](https://github.com/JetBrains/kotlin/blob/fea1ad8c18995b80d1ca0e3917056104613d23db/license/third_party/protobuf_license.txt) preserves “Copyright 2008, Google Inc.” and requires the copyright, conditions and disclaimer in materials accompanying binary redistribution. The Apache POM label and sources JAR alone miss this incorporated license. This finding does not establish that every other compiler/JS/Native license applies to reflection, or that no other incorporated notices exist.

These are incorporated code, not extra dependency JARs. Distinguish the SDK's unshaded JAR/POM/module publication from redistribution of dependency binaries, fat JARs or a bundled application. A dependency declaration is not itself a copy of a dependency JAR, but “unshaded” alone does not settle attribution for copied or compiler-inlined upstream code. Bundled/trimmed JDK images require the exact JDK vendor/build's licensing and application-only dependencies to be reviewed too. No package-specific legal conclusion follows from this inventory.

## Close notice and security gates

License labels above were read from the resolved versions' Maven POM declarations, not inferred from a package name. SLF4J's declaration is inherited through `slf4j-parent` to `slf4j-bom`; its JAR also contains `META-INF/LICENSE.txt`. A license label alone is not all required attribution text or a legal determination.

Before distribution, the release owner must:

1. Include the project's [MIT license and copyright notice](../LICENSE) in source and binary distributions. This license doesn't replace dependency licenses or notices.
2. Review the exact upstream license, copyright, and notice requirements for each distributed component, and preserve applicable texts. Do not assume every JAR embeds every required notice.
3. Distinguish publishing unshaded SDK artifacts from shipping a bundled sample application or trimmed JDK image. A bundled image adds JDK/vendor licensing and application-only dependencies to the review.
4. Review current advisories against the resolved release graph, including transitive dependencies, and record the review date and source. The dated lookup above does not replace that release review; no vulnerability scan or advisory clearance is claimed by the local rehearsal.
5. Approve maintainers, update policy, supported versions, and a private security-reporting route. Do not publish sensitive vulnerability details, credentials, or customer reports in public issues while that route is unresolved.

The [release procedure](releasing.md) keeps these owner decisions separate from local artifact, runtime, and payload qualification.

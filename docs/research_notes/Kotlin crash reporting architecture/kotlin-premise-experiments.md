# Bounded Kotlin library/consumer premise experiments

Performed **25 November 2026**, using only pre-existing local compiler/runtime caches. This is empirical research on a disposable **generic** library, not SDK implementation, SDK validation, or publication. No Raygun classes, dependencies, network calls, build-file changes, or sibling-note edits were involved. The tested versions are experimental coordinates, not user-confirmed product compatibility floors.

## 1. Available tools, predictions, and reproducible experiment

### Local inventory and exact tools

Initial commands, from the repository root:

```sh
command -v kotlinc
command -v kotlin
command -v gradle
java -version
ls -d "$HOME"/.gradle/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-compiler-embeddable/*
find "$HOME/.gradle/wrapper/dists" -path '*/bin/gradle' -type f
git rev-parse --git-path info/exclude
cat .git/info/exclude
/usr/libexec/java_home -V
```

- No `kotlinc`, `kotlin`, or `gradle` executable was found on PATH. However, cached **Kotlin compiler-embeddable 2.1.20 and 2.2.21** and their required dependencies were present. Other cached compiler directories existed: 2.2.10, 2.3.20, 2.4.0, 2.4.20, 2.4.21. They were not used or taken as evidence of additional compatibility.
- Cached Gradle distributions: **8.14, 9.4.1, 9.8.2**. Only **8.14 `--offline --no-daemon --version`** was executed; no Gradle project/build, wrapper resolution, or plugin resolution was run.
- The repository-local exclude file was `.git/info/exclude` and **already contained `/.amp/in/`**. No exclude edit was required. `git check-ignore .amp/in/kotlin-premises-20261125/probe` returned that path. All owned temporary files were placed in `.amp/in/kotlin-premises-20261125/`.
- Default build/compiler JVM and first runtime:

```text
openjdk version "21.0.11" 2026-04-21
OpenJDK Runtime Environment JBR-21.0.11+10-1163.116-nomod
  (build 21.0.11+10-b1163.116)
OpenJDK 64-Bit Server VM JBR-21.0.11+10-1163.116-nomod
  (build 21.0.11+10-b1163.116, mixed mode, sharing)
```

- Additional installed JVM, used for subsequent runtime checks, not compilation:

```text
openjdk version "17.0.21.1" 2026-11-17
OpenJDK Runtime Environment Temurin-17.0.21.1+2 (build 17.0.21.1+2)
OpenJDK 64-Bit Server VM Temurin-17.0.21.1+2
  (build 17.0.21.1+2, mixed mode, sharing)
```

- Direct compiler version outputs:

```text
info: kotlinc-jvm 2.2.21 (JRE 21.0.11+10-b1163.116)
info: kotlinc-jvm 2.1.20 (JRE 21.0.11+10-b1163.116)
```

- Cached Gradle version output: **Gradle 8.14**, revision `34c560e3be961658a6fbcd7170ec2443a228b109`, build time `2025-04-25 09:29:08 UTC`, embedded Kotlin **2.0.21**, Groovy 3.0.24, Ant 1.10.15. Launcher JVM was JBR 21.0.11; output identified `Mac OS X 26.7.2 aarch64`. Gradle's embedded Kotlin is **not** the compiler used to produce/consume the experimental library. `javap -version` reported **21.0.11**; inspected library bytecode had **major version 61**, minor 0, matching the requested JVM target 17.

Exact SHA-256 fingerprints of the four principal pre-existing artifacts:

| Cached artifact | SHA-256 |
| --- | --- |
| `kotlin-compiler-embeddable-2.1.20.jar` | `c54a00718c8c0e3ee858bf42771c7f401c5e3c1738861e18e9536371042fa1b3` |
| `kotlin-compiler-embeddable-2.2.21.jar` | `9588fa696ac5507af764fd5660df6894185e12704ec1bc3f5cb772af4987f295` |
| `kotlin-stdlib-2.1.20.jar` | `1bcc74e8ce84e2c25eaafde10f1248349cce3062b6e36978cbeec610db1e930a` |
| `kotlin-stdlib-2.2.21.jar` | `6558a3d233da56a20934b32159f9db5f86ed5816ef098f78a2c223dc6abb79dd` |

### Predictions established before compiling the mini-library

The scratch runner printed these predictions before building the producers:

1. A final class and same-named top-level receiver-DSL factory should compile when their parameter signatures differ. An identical constructor/factory signature should fail, even if the constructor is private.
2. A nullable builder property needs an explicit assignment bit to distinguish **omitted** from **assigned null**. Building independent snapshots should preserve that distinction after later builder mutation.
3. Adding a defaulted function parameter should remove the old function and `$default` JVM descriptors unless compatibility entry points are deliberately retained. Unrecompiled old explicit/default callers should fail at linkage.
4. Adding an unrelated property to a final builder while retaining factory, constructor, and existing accessor descriptors should leave the old DSL caller usable.
5. The printed metadata prediction explicitly left the result empirical: `2.1.20 reading default 2.2.21 metadata: record actual result; do not assume arbitrary forward compatibility.` The consumer step subsequently asserted the narrow success hypothesis for this fixture. A separate producer lowered language/API settings to 2.1 for comparison. No metadata-skip flags were allowed.

These predictions came from source signatures, assignment semantics, and the distinction between source defaults and binary descriptors—not from the eventual test outputs or existing SDK code. They did not assume adding a default argument was binary-safe.

### Generic library source

The v1 library was compiled from `src1/Api.kt`:

```kotlin
package premise

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

class Courier internal constructor(val endpoint: String, val timeout: Duration) {
    fun waitFor(timeout: Duration = 250.milliseconds): String =
        "wait=${timeout.inWholeMilliseconds}"
}

class CourierBuilder {
    var timeout: Duration = 125.milliseconds
}

fun Courier(endpoint: String, configure: CourierBuilder.() -> Unit = {}): Courier {
    val builder = CourierBuilder().apply(configure)
    return Courier(endpoint, builder.timeout)
}

class Context private constructor(val user: String?, val userAssigned: Boolean) {
    class Builder {
        private var assigned = false
        var user: String? = null
            set(value) { field = value; assigned = true }
        fun build(): Context = Context(user, assigned)
    }
}

fun token(label: String = "base"): String = label
```

No class was declared `open`; `javap` confirmed the classes were final. Endpoint strings were inert values, never parsed or used for I/O. The public `userAssigned` property was solely an observable probe; it is **not a recommendation to expose an SDK context's internal presence representation**.

The replacement library was compiled from **the same basename `src2/Api.kt`**, preserving the `premise.ApiKt` file facade. It contained identical code except these two changes:

```kotlin
class CourierBuilder {
    var timeout: Duration = 125.milliseconds
    var label: String = "added" // additive property, not a new constructor argument
}

fun token(label: String = "base", suffix: String = "!"): String = label + suffix
```

These changes coexist in the replacement JAR but have disjoint call paths: the stable DSL consumer never invokes `token`; the failing ABI consumers invoke only `token`. Thus the preserved builder path is not inferred from recompiling the failing function call. Both versions deliberately used the same file-facade name; failure was not caused by moving/renaming a file.

### Consumer sources and negative control

`consumer.kt`, always compiled separately with **2.1.20**, contained:

```kotlin
package consumer

import premise.Context
import premise.Courier
import kotlin.time.Duration.Companion.milliseconds

fun main() {
    val configured: Courier = Courier(endpoint = "local-example") {
        timeout = 300.milliseconds
    }
    val defaults: Courier = Courier(endpoint = "default-example")
    check(configured.timeout == 300.milliseconds)
    check(defaults.timeout == 125.milliseconds)
    check(configured.waitFor() == "wait=250")
    check(configured.waitFor(timeout = 700.milliseconds) == "wait=700")
    val builder = Context.Builder()
    val omitted = builder.build()
    builder.user = null
    val cleared = builder.build()
    builder.user = "next"
    check(!omitted.userAssigned && omitted.user == null)
    check(cleared.userAssigned && cleared.user == null)
    check(builder.build().user == "next")
    check(omitted.user == null && cleared.user == null)
    println("PASS same-name DSL; Duration named/default; omitted=false:null; clear=true:null; snapshots stable")
}
```

Two independent ABI consumers:

```kotlin
// default-consumer.kt
package consumer
fun main() { println(premise.token()) }
```

```kotlin
// explicit-consumer.kt
package consumer
fun main() { println(premise.token(label = "chosen")) }
```

The expected-failure naming control was `conflict.kt`:

```kotlin
package conflict

class Builder
class Widget private constructor(configure: Builder.() -> Unit)
fun Widget(configure: Builder.() -> Unit): Widget = error("not executed")
```

### Commands: direct cached compiler, no dependency resolution

The cached compiler POMs were read before constructing their process classpaths. Both required their matching stdlib/script-runtime/daemon artifacts, `kotlin-reflect:1.6.10`, and `kotlinx-coroutines-core-jvm:1.8.0`; 2.1.20 additionally listed `trove4j:1.0.20200330`. The runner included that cached Trove artifact for both processes and cached `org.jetbrains:annotations:13.0` for code generation. **These are compiler-process dependencies, not mini-library runtime dependencies**. The consumers' execution classpaths contained only consumer JAR, library JAR, and the explicitly chosen stdlib JAR.

Reproduction helper, run inside the disposable scratch directory after saving the source blocks above to their indicated paths (library blocks to `src1/Api.kt` and `src2/Api.kt`). Source excerpts preserve semantics but wrap two long lines for readability. Create `tmp`, `src1`, and `src2` before saving/compiling:

```sh
mkdir -p tmp src1 src2
C="$HOME/.gradle/caches/modules-2/files-2.1"
jar_for() { find "$C/$1/$2/$3" -name '*.jar' -type f | head -n 1; }
stdlib() { jar_for org.jetbrains.kotlin kotlin-stdlib "$1"; }
compiler_cp() {
    v="$1"
    printf '%s:' "$(jar_for org.jetbrains.kotlin kotlin-compiler-embeddable "$v")"
    printf '%s:' "$(stdlib "$v")"
    printf '%s:' "$(jar_for org.jetbrains.kotlin kotlin-script-runtime "$v")"
    printf '%s:' "$(jar_for org.jetbrains.kotlin kotlin-reflect 1.6.10)"
    printf '%s:' "$(jar_for org.jetbrains.kotlin kotlin-daemon-embeddable "$v")"
    printf '%s:' "$(jar_for org.jetbrains.kotlinx kotlinx-coroutines-core-jvm 1.8.0)"
    printf '%s:' "$(jar_for org.jetbrains.intellij.deps trove4j 1.0.20200330)"
    printf '%s' "$(jar_for org.jetbrains annotations 13.0)"
}
compile() {
    version="$1"; shift
    java -Djava.io.tmpdir="$PWD/tmp" -cp "$(compiler_cp "$version")" \
      org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
      -no-stdlib -no-reflect -jvm-target 17 "$@"
}
```

Actual compile commands, omitting only the helper's already-specified expanded cache hash paths:

```sh
compile 2.2.21 -version
compile 2.1.20 -version

GRADLE_USER_HOME="$PWD/gradle-home" \
  "$HOME/.gradle/wrapper/dists/gradle-8.14-bin/38aieal9i53h9rfe7vjup95b9/gradle-8.14/bin/gradle" \
  --offline --no-daemon --version

compile 2.2.21 -classpath "$(stdlib 2.2.21)" \
  -d lib-default.jar src1/Api.kt
compile 2.2.21 -language-version 2.1 -api-version 2.1 \
  -classpath "$(stdlib 2.1.20)" -d lib-floor.jar src1/Api.kt
compile 2.2.21 -language-version 2.1 -api-version 2.1 \
  -classpath "$(stdlib 2.1.20)" -d lib-v2.jar src2/Api.kt

compile 2.2.21 -classpath "$(stdlib 2.2.21)" -d conflict.jar conflict.kt
# Expected nonzero; runner checked this rather than stopping the other tests.

compile 2.1.20 -classpath "lib-default.jar:$(stdlib 2.1.20)" \
  -d consumer-default.jar consumer.kt
compile 2.1.20 -classpath "lib-floor.jar:$(stdlib 2.1.20)" \
  -d consumer-floor.jar consumer.kt
compile 2.1.20 -classpath "lib-floor.jar:$(stdlib 2.1.20)" \
  -d consumer-abi-default.jar default-consumer.kt
compile 2.1.20 -classpath "lib-floor.jar:$(stdlib 2.1.20)" \
  -d consumer-abi-explicit.jar explicit-consumer.kt

for version in 2.1.20 2.2.21; do
  for mode in default floor; do
    java -cp "consumer-$mode.jar:lib-$mode.jar:$(stdlib "$version")" consumer.ConsumerKt
  done
done

java -cp "consumer-abi-default.jar:lib-floor.jar:$(stdlib 2.1.20)" consumer.Default_consumerKt
java -cp "consumer-abi-explicit.jar:lib-floor.jar:$(stdlib 2.1.20)" consumer.Explicit_consumerKt
java -cp "consumer-abi-default.jar:lib-v2.jar:$(stdlib 2.1.20)" consumer.Default_consumerKt
java -cp "consumer-abi-explicit.jar:lib-v2.jar:$(stdlib 2.1.20)" consumer.Explicit_consumerKt
# Both v2 ABI runs above intentionally fail; runner checked nonzero exits.
java -cp "consumer-floor.jar:lib-v2.jar:$(stdlib 2.1.20)" consumer.ConsumerKt

compile 2.1.20 -classpath "lib-v2.jar:$(stdlib 2.1.20)" \
  -d recompiled-default.jar default-consumer.kt
java -cp "recompiled-default.jar:lib-v2.jar:$(stdlib 2.1.20)" consumer.Default_consumerKt

for lib in lib-default.jar lib-floor.jar lib-v2.jar; do
  javap -classpath "$lib" -p premise.ApiKt premise.Courier premise.CourierBuilder
  javap -classpath "$lib" -v premise.ApiKt
done
javap -classpath consumer-floor.jar -c consumer.ConsumerKt
javap -classpath lib-floor.jar -v premise.Courier
```

The actual runner used local shell variables and printed each compiler command, expected exit class, observed exit, and runtime output into a scratch log. Expected-negative exits were asserted as nonzero, not hidden. It reached `=== DONE ===` and exited **0**. The two v1 ABI runs returned `base` / `chosen`, respectively, before replacement; no consumer JAR was rebuilt between those controls and the failing replacement runs.

Additional oldest-installed-runtime checks used:

```sh
J17=/Library/Java/JavaVirtualMachines/temurin-17.jdk/Contents/Home/bin/java
"$J17" -version
for version in 2.1.20 2.2.21; do
  for mode in default floor; do
    "$J17" -cp "consumer-$mode.jar:lib-$mode.jar:$(stdlib "$version")" consumer.ConsumerKt
  done
  "$J17" -cp "consumer-floor.jar:lib-v2.jar:$(stdlib "$version")" consumer.ConsumerKt
done
```

## 2. Observed results and bytecode evidence

### Metadata and exact runtime matrix

| Producer compiler / settings | Producer compilation stdlib | Observed metadata `mv` | Consumer compiler / compilation stdlib | Runtime JVM / stdlib | Observation |
| --- | --- | --- | --- | --- | --- |
| 2.2.21, default language/API | 2.2.21 | `[2,2,0]` | 2.1.20 / 2.1.20 | JBR 21.0.11 / 2.1.20 | Compile **0**, run **0**, all assertions passed |
| Same default producer | 2.2.21 | `[2,2,0]` | Same consumer binary | JBR 21.0.11 / 2.2.21 | Run **0**, all assertions passed |
| Same default producer | 2.2.21 | `[2,2,0]` | Same consumer binary | Temurin 17.0.21.1 / 2.1.20 | Run **0**, all assertions passed |
| Same default producer | 2.2.21 | `[2,2,0]` | Same consumer binary | Temurin 17.0.21.1 / 2.2.21 | Run **0**, all assertions passed |
| 2.2.21, `-language-version 2.1 -api-version 2.1` | 2.1.20 | `[2,1,0]` | 2.1.20 / 2.1.20 | JBR 21.0.11 / 2.1.20 | Compile **0**, run **0**, all assertions passed |
| Same lowered producer | 2.1.20 | `[2,1,0]` | Same consumer binary | JBR 21.0.11 / 2.2.21 | Run **0**, all assertions passed |
| Same lowered producer | 2.1.20 | `[2,1,0]` | Same consumer binary | Temurin 17.0.21.1 / 2.1.20 | Run **0**, all assertions passed |
| Same lowered producer | 2.1.20 | `[2,1,0]` | Same consumer binary | Temurin 17.0.21.1 / 2.2.21 | Run **0**, all assertions passed |

Each run printed exactly:

```text
PASS same-name DSL; Duration named/default; omitted=false:null; clear=true:null; snapshots stable
```

The lower-settings experiment changed **both** language/API flags and the producer compilation stdlib. The metadata annotation was observed directly; this is not an isolation experiment proving that `apiVersion` alone changes metadata. The default-settings experiment independently demonstrates that lowering was **not necessary for this particular 2.1.20 consumer/library**. No `-Xskip-metadata-version-check`, pre-release suppression, or unstable-dependency bypass was used.

### Naming and Duration observations

- The final `Courier` class and top-level `Courier(endpoint, configure)` factory compiled and were imported together by `import premise.Courier`. Typed calls, named endpoint, receiver DSL assignment, and default DSL invocation succeeded in both metadata variants. Disassembly showed calls to `premise.ApiKt.Courier` and `Courier$default`, **not direct consumer calls to the constructor**.
- The negative control failed as predicted, exit **1**:

```text
conflict.kt:4:22: error: conflicting overloads:
fun Widget(configure: Builder.() -> Unit): Widget
class Widget private constructor(configure: Builder.() -> Unit)
```

- Public `kotlin.time.Duration` properties, a named explicit Duration argument, and an omitted default Duration argument worked across the exact matrix. `javap` exposed the JVM lowering and mangled methods:

```text
public final long getTimeout-UwyO8pc();
public final java.lang.String waitFor-LRDsOJo(long);
public static java.lang.String waitFor-LRDsOJo$default(
    premise.Courier, long, int, java.lang.Object);
```

The old consumer's bytecode called `waitFor-LRDsOJo$default` for `waitFor()` and `waitFor-LRDsOJo(long)` for `waitFor(timeout = 700.milliseconds)`. Thus the experiment exercised the actual **binary default bridge**, not just a source-level default rewritten by a new consumer. It does not establish Java-source ergonomics for these mangled members.

### Context presence and immutability observations

The separately compiled consumer asserted:

1. `Context.Builder().build()` had `user == null`, `userAssigned == false`.
2. Assigning `builder.user = null` then building yielded `user == null`, `userAssigned == true`.
3. Assigning `builder.user = "next"` afterward changed later builds, but neither earlier snapshot.

All assertions passed in all eight v1 runtime combinations and the three replacement-builder runs. The snapshots here contain only a nullable immutable String and Boolean; this is **not** evidence for deep immutability of arbitrary maps/JSON trees, thread safety of a mutable builder, serialization of presence, or context-merge semantics.

### Binary replacement: default argument versus additive builder property

Observed public function descriptors:

```text
# v1
token(java.lang.String)
token$default(java.lang.String, int, java.lang.Object)

# v2 after adding suffix: String = "!"
token(java.lang.String, java.lang.String)
token$default(java.lang.String, java.lang.String, int, java.lang.Object)
```

| Experiment | Expected independently | Observed |
| --- | --- | --- |
| Old default caller + v1 | Success | Exit **0**, `base` |
| Old explicit caller + v1 | Success | Exit **0**, `chosen` |
| Same old default caller + v2 | Linkage failure | Exit **1**, `NoSuchMethodError` for old `token$default(String,int,Object)` |
| Same old explicit caller + v2 | Linkage failure | Exit **1**, `NoSuchMethodError` for old `token(String)` |
| Same old DSL/Duration/context caller + v2 with added builder property | Success | Exit **0**, all assertions; JBR21/stdlib2.1.20 and Temurin17 with each stdlib |
| Recompiled default caller + v2 | Source remains usable | Compile **0**, run **0**, `base!` |

Exact failure headers on JBR21 / stdlib2.1.20:

```text
Exception in thread "main" java.lang.NoSuchMethodError:
  'java.lang.String premise.ApiKt.token$default(java.lang.String, int, java.lang.Object)'

Exception in thread "main" java.lang.NoSuchMethodError:
  'java.lang.String premise.ApiKt.token(java.lang.String)'
```

The fixture used **no `@JvmOverloads`, inline public functions, hand-written compatibility overloads, or data-class-generated `copy` methods**. The default-parameter result concerns direct replacement of the original signature without keeping binary entry points. The builder result concerns a concrete final class with an added independent property; it is not a theorem that every builder edit is safe.

## 3. Corrections, limits, and cleanup

### Concrete planning corrections supported by these observations

1. **Naming:** do not reject a class-named top-level receiver-DSL factory merely because the class is final or shares its name. That arrangement worked. However, a private constructor does **not** avoid a conflicting overload when it has the exact same parameter signature as the factory. Keep signatures distinct, or use an explicit `create`/companion factory if the intended constructor shape collides. This is a syntax/naming correction, not a demand to redesign the SDK.
2. **Kotlin metadata:** a blanket statement that a 2.1.20 Kotlin consumer cannot read any 2.2.21-produced library is contradicted by this exact experiment. Both default metadata `[2,2,0]` and deliberately lowered `[2,1,0]` were consumed without bypass flags. Conversely, this success does **not** justify arbitrary newer-producer/older-consumer claims. Publish a tested consumer matrix, not a compiler-version slogan.
3. **Duration:** the tested public Duration shape was usable by the older Kotlin consumer and on the installed JDK17 runtime. There is no demonstrated need here to replace it with milliseconds merely for Kotlin 2.1.20 consumption. Preserve its public signatures, account for JVM mangling, and evaluate Java convenience separately rather than claiming Java equivalence.
4. **Nullable context:** nullable value alone cannot encode omission versus explicit clearing. A separate presence bit worked without a verbose consumer call; a user can simply assign null. Keep such state in a stable implementation and define merge semantics separately. No public presence enum/framework is required by this experiment.
5. **ABI:** appending a defaulted parameter is source-friendly in this case but **not binary-safe** for either default or explicit old callers. Stable facade/receiver-builder signatures with additive independent properties were a successful alternative in the tested shape. Preserve old entry points or use additive API evolution; do not treat default arguments as an ABI escape hatch. Compatibility-overload strategies were not themselves tested.

### Explicitly unverified

- No Gradle/Maven artifact-consumer build, publication/POM/module metadata, dependency conflict resolution, BOM alignment, Gradle-plugin matrix, or ABI-validator integration was tested. Direct classpaths intentionally forced one stdlib version, bypassing real dependency resolution. A successful runtime with stdlib2.1.20 does not mean a future published artifact will resolve that version automatically.
- No compiler older than 2.1.20 or newer producer than 2.2.21 was exercised. Other cached versions were not a reason to expand the bounded task. Neither 2.2-language-specific API constructs nor serialization/coroutine libraries in the generic public surface were tested.
- The JVM bytecode target was 17 and runtime checks used installed **17.0.21.1** and **21.0.11**; initial JDK17 GA, older JDKs, other vendors/OS/architectures, Android, JS, Native, Wasm, and KMP metadata were not tested. Compiler processes ran only on JBR21.
- No Java-source consumer, public inline ABI, overload-preservation fix, data-class evolution, reflection behavior, concurrency, deep-copy JSON semantics, request lifecycle, crash capture, persistence, networking, or Raygun ingestion was tested.
- The implementation exercised a generic immutable snapshot, not the actual planned SDK's context merge, validation, binary compatibility, or user-clearing contract. These observations narrow premises; they do not verify a nonexistent SDK.

### Cleanup and retained output

All compiler invocations were foreground CLI processes; the shell runner completed. Gradle was invoked only for version output using a scratch-local `GRADLE_USER_HOME`, with `--no-daemon`; a process listing filtered by the scratch-directory name showed no surviving owned processes before cleanup. No compiler/toolchain/dependency installation or download was performed.

After preserving evidence in this note, the **entire owned** `.amp/in/kotlin-premises-20261125/` directory was removed, including generic sources, source copies, shell runner, logs, classes/JARs, temporary directory, and Gradle version-command cache/native files. The pre-existing exclude rule and shared user compiler/Gradle caches were left unchanged. Cleanup verification checked that the owned directory no longer existed and no scratch-named process remained. The sole retained task output is **this note**; no SDK/build files, sibling documents, published artifacts, or commits were changed.

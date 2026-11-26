import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.attributes.java.TargetJvmVersion
import java.util.zip.ZipFile

plugins {
    kotlin("jvm")
    application
}

kotlin { jvmToolchain(17) }
java { toolchain { languageVersion = JavaLanguageVersion.of(17) } }

// Compile the exact documentation excerpts against artifacts, never SDK source.
providers.gradleProperty("guideSources").orNull?.let { directory ->
    kotlin.sourceSets.named("main") { kotlin.srcDir("$directory/kotlin") }
    sourceSets.main { java.srcDir("$directory/java") }
}

val sdk = "local.raygun.qualification:raygun-kotlin-jvm:0.0.0-local"
val baselineSdkJar = providers.gradleProperty("baselineSdkJar").map { file(it) }
dependencies {
    if (baselineSdkJar.isPresent) {
        compileOnly(files(baselineSdkJar))
        runtimeOnly(sdk)
    } else implementation(sdk)
}
application { mainClass.set("qualification.ConsumerKt") }

val publishedSources = configurations.create("publishedSources") {
    isCanBeConsumed = false
    isTransitive = false
}
dependencies { add(publishedSources.name, "$sdk:sources@jar") }

val verifyPublishedResolution = tasks.register("verifyPublishedResolution") {
    doLast {
        val compile = configurations.compileClasspath.get()
        val runtime = configurations.runtimeClasspath.get()
        for (configuration in listOf(compile, runtime)) {
            val components = configuration.incoming.resolutionResult.allComponents
            check(components.none { it.id is org.gradle.api.artifacts.component.ProjectComponentIdentifier && it != configuration.incoming.resolutionResult.rootComponent.get() }) {
                "Consumer must not resolve project/composite dependencies"
            }
            val resolved = configuration.resolvedConfiguration.resolvedArtifacts
            if (baselineSdkJar.isPresent && configuration == compile) {
                check(baselineSdkJar.get().isFile && baselineSdkJar.get() in compile.files)
                check(resolved.none { it.moduleVersion.id.group == "local.raygun.qualification" }) {
                    "Binary-upgrade compilation must use only the baseline SDK JAR"
                }
                println("compileClasspath: baseline SDK ${baselineSdkJar.get()}")
                continue
            }
            if (baselineSdkJar.isPresent) check(baselineSdkJar.get() !in runtime.files) {
                "Baseline SDK must not leak into the replacement runtime"
            }
            check(resolved.any {
                val id = it.moduleVersion.id
                id.group == "local.raygun.qualification" && id.name == "raygun-kotlin-jvm" && id.version == "0.0.0-local"
            }) { "Published SDK JAR is missing" }
            val sdkEdge = configuration.incoming.resolutionResult.allDependencies
                .filterIsInstance<ResolvedDependencyResult>().single {
                    (it.selected.id as? ModuleComponentIdentifier)?.group == "local.raygun.qualification"
                }
            if (providers.gradleProperty("metadataMode").get() == "module") {
                check(sdkEdge.resolvedVariant.attributes.getAttribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE) == 17) {
                    "Published JVM variant must target Java 17"
                }
            }
            println("${configuration.name}: ${sdkEdge.selected.id} / ${sdkEdge.resolvedVariant.displayName}")
            resolved.forEach { println("  ${it.moduleVersion.id} -> ${it.file}") }
        }
        val runtimeIds = runtime.resolvedConfiguration.resolvedArtifacts.map { it.moduleVersion.id.toString() }
        check("com.google.code.gson:gson:2.14.0" in runtimeIds)
        check(runtimeIds.any { it.startsWith("org.jetbrains.kotlin:kotlin-stdlib:") })
        check(compile.resolvedConfiguration.resolvedArtifacts.none { it.moduleVersion.id.group == "com.google.code.gson" }) {
            "Gson is an implementation dependency, not consumer compile API"
        }
        val sourceJar = publishedSources.singleFile
        ZipFile(sourceJar).use { zip ->
            check(zip.entries().asSequence().any { it.name.endsWith("com/raygun/kotlin/RaygunClient.kt") })
        }
        println("Published sources resolved: $sourceJar")
    }
}

tasks.named<JavaExec>("run") {
    dependsOn(verifyPublishedResolution)
    javaLauncher = javaToolchains.launcherFor {
        languageVersion = JavaLanguageVersion.of(providers.gradleProperty("runJava").orElse("17").get().toInt())
    }
}

import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.attributes.java.TargetJvmVersion
import java.util.zip.ZipFile

plugins {
    kotlin("jvm")
    application
}

kotlin { jvmToolchain(17) }

providers.gradleProperty("guideSources").orNull?.let { directory ->
    kotlin.sourceSets.named("main") { kotlin.srcDir("$directory/kotlin") }
}

val adapter = "local.raygun.qualification:raygun-kotlin-ktor:0.0.0-local"
dependencies {
    // Deliberately no direct core dependency: the adapter must expose its public types.
    implementation(adapter)
    implementation("io.ktor:ktor-server-cio:3.6.2")
    implementation("io.ktor:ktor-server-status-pages:3.6.2")
    implementation("com.fasterxml.jackson.core:jackson-databind:2.18.3")
    runtimeOnly("org.slf4j:slf4j-nop:2.0.20")
}
application { mainClass.set("qualification.ktor.ConsumerKt") }

val publishedSources = configurations.create("publishedSources") {
    isCanBeConsumed = false
    isTransitive = false
}
dependencies { add(publishedSources.name, "$adapter:sources@jar") }

val verifyPublishedResolution = tasks.register("verifyPublishedResolution") {
    doLast {
        val repository = file(providers.gradleProperty("qualificationRepository").get()).canonicalFile.toPath()
        for (configuration in listOf(configurations.compileClasspath.get(), configurations.runtimeClasspath.get())) {
            val resolution = configuration.incoming.resolutionResult
            check(resolution.allComponents.none {
                it.id is ProjectComponentIdentifier && it != resolution.rootComponent.get()
            }) { "Consumer must not resolve project/composite dependencies" }
            val sdkEdges = resolution.allDependencies.filterIsInstance<ResolvedDependencyResult>().filter {
                (it.selected.id as? ModuleComponentIdentifier)?.group == "local.raygun.qualification"
            }
            check(sdkEdges.map { (it.selected.id as ModuleComponentIdentifier).module }.toSet() ==
                setOf("raygun-kotlin-jvm", "raygun-kotlin-ktor"))
            sdkEdges.forEach { edge ->
                check((edge.selected.id as ModuleComponentIdentifier).version == "0.0.0-local")
                if (providers.gradleProperty("metadataMode").get() == "module") {
                    check(edge.resolvedVariant.attributes.getAttribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE) == 17)
                }
                println("${configuration.name}: ${edge.selected.id} / ${edge.resolvedVariant.displayName}")
            }
            configuration.resolvedConfiguration.resolvedArtifacts.filter {
                it.moduleVersion.id.group == "local.raygun.qualification"
            }.forEach { check(it.file.canonicalFile.toPath().startsWith(repository)) }
            check(configuration.resolvedConfiguration.resolvedArtifacts.any {
                it.moduleVersion.id.group == "io.ktor" && it.moduleVersion.id.name == "ktor-server-core-jvm"
            }) { "Ktor server-core public API dependency must resolve" }
        }
        check(configurations.compileClasspath.get().resolvedConfiguration.resolvedArtifacts.none {
            it.moduleVersion.id.group == "com.google.code.gson"
        }) { "Core Gson implementation must not leak into adapter compile API" }
        ZipFile(publishedSources.singleFile).use { jar ->
            check(jar.getEntry("com/raygun/kotlin/ktor/RaygunKtorReporter.kt") != null)
        }
        println("PASS: adapter/core artifacts and sources from local Maven; no project substitution")
    }
}

tasks.named<JavaExec>("run") {
    dependsOn(verifyPublishedResolution)
    javaLauncher = javaToolchains.launcherFor {
        languageVersion = JavaLanguageVersion.of(providers.gradleProperty("runJava").orElse("17").get().toInt())
    }
}

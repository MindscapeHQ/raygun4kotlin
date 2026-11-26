import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ProjectComponentIdentifier

plugins {
    kotlin("jvm") version "2.4.21"
    application
}

kotlin { jvmToolchain(17) }
dependencies {
    implementation("local.raygun.qualification:raygun-kotlin-jvm:0.0.0-local")
    // Independent wire oracle: do not reuse the SDK's Gson serializer/parser.
    implementation("com.fasterxml.jackson.core:jackson-databind:2.18.3")
}
application { mainClass.set("qualification.backend.BackendQualificationKt") }

val verifyArtifact = tasks.register("verifyArtifact") {
    doLast {
        val repository = rootDir.resolve("../../build/qualification-repository").canonicalFile.toPath()
        for (configuration in listOf(configurations.compileClasspath.get(), configurations.runtimeClasspath.get())) {
            val resolution = configuration.incoming.resolutionResult
            check(resolution.allComponents.none {
                it.id is ProjectComponentIdentifier && it != resolution.rootComponent.get()
            }) { "Project/composite substitution is forbidden" }
            val sdk = resolution.allComponents.single {
                (it.id as? ModuleComponentIdentifier)?.group == "local.raygun.qualification"
            }.id as ModuleComponentIdentifier
            check(sdk.module == "raygun-kotlin-jvm" && sdk.version == "0.0.0-local")
            val artifact = configuration.resolvedConfiguration.resolvedArtifacts.single {
                it.moduleVersion.id.group == sdk.group
            }.file.canonicalFile.toPath()
            check(artifact.startsWith(repository)) { "SDK must resolve from build/qualification-repository" }
        }
        println("PASS: SDK resolved as the provisional local Maven artifact; no project substitution")
    }
}
tasks.named<JavaExec>("run") {
    dependsOn(verifyArtifact)
    javaLauncher = javaToolchains.launcherFor {
        languageVersion = JavaLanguageVersion.of(providers.gradleProperty("runJava").orElse("17").get().toInt())
    }
}

plugins {
    kotlin("jvm") version "2.4.21"
    `java-library`
    `maven-publish`
}

group = "com.raygun"
version = "0.1.0-prototype"

// One source for the distributed JAR version and the SDK version in report payloads.
// Qualification publication coordinates remain a separate, deliberately local alias.
val sdkIdentitySources = layout.buildDirectory.dir("generated/sources/sdkIdentity/kotlin")
val generateSdkIdentity by tasks.registering {
    inputs.property("sdkVersion", project.version.toString())
    outputs.dir(sdkIdentitySources)
    doLast {
        val source = sdkIdentitySources.get().file("com/raygun/kotlin/SdkIdentity.kt").asFile
        source.parentFile.mkdirs()
        source.writeText("package com.raygun.kotlin\n\ninternal const val SDK_VERSION: String = \"${inputs.properties["sdkVersion"]}\"\n")
    }
}

kotlin {
    jvmToolchain(17)
    explicitApi()
}
kotlin.sourceSets.named("main") { kotlin.srcDir(generateSdkIdentity) }
java { withSourcesJar() }

// Qualification coordinates only: this does not define release coordinates or policy.
publishing {
    publications {
        create<MavenPublication>("localQualification") {
            from(components["java"])
            groupId = "local.raygun.qualification"
            artifactId = "raygun-kotlin-jvm"
            version = "0.0.0-local"
        }
    }
    repositories {
        maven {
            name = "localQualification"
            url = layout.buildDirectory.dir("qualification-repository").get().asFile.toURI()
        }
    }
}

dependencies {
    implementation("com.google.code.gson:gson:2.14.0")
    testImplementation(platform("org.junit:junit-bom:5.12.2"))
    testImplementation(kotlin("test-junit5"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
    systemProperty("raygun.test.classpath", sourceSets.test.get().runtimeClasspath.asPath)
}

// Apply the selected runtime to every test project, including real-engine integrations.
allprojects {
    tasks.withType<Jar>().configureEach {
        manifest.attributes("Implementation-Version" to rootProject.version.toString())
    }
    tasks.withType<Test>().configureEach {
        javaLauncher = project.extensions.getByType<JavaToolchainService>().launcherFor {
            languageVersion = JavaLanguageVersion.of(providers.gradleProperty("testJava").orElse("17").get().toInt())
        }
        doFirst {
            val runtime = javaLauncher.get().metadata
            logger.lifecycle("Test runtime for $path: ${runtime.javaRuntimeVersion}; ${runtime.vendor}; ${runtime.installationPath}")
        }
    }
}

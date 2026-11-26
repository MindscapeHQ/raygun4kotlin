plugins {
    kotlin("jvm")
    `java-library`
    `maven-publish`
}

group = rootProject.group
version = rootProject.version

kotlin {
    jvmToolchain(17)
    explicitApi()
}
java { withSourcesJar() }

dependencies {
    api(project(":"))
    api("io.ktor:ktor-server-core:3.6.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    testImplementation("io.ktor:ktor-server-cio:3.6.2")
    testImplementation("io.ktor:ktor-server-status-pages:3.6.2")
    testImplementation(platform("org.junit:junit-bom:5.12.2"))
    testImplementation(kotlin("test-junit5"))
    testImplementation("com.google.code.gson:gson:2.14.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testRuntimeOnly("org.slf4j:slf4j-nop:2.0.20")
}

tasks.test { useJUnitPlatform() }

// Local qualification only; external publication and release coordinates need approval.
publishing {
    publications {
        create<MavenPublication>("localQualification") {
            from(components["java"])
            groupId = "local.raygun.qualification"
            artifactId = "raygun-kotlin-ktor"
            version = "0.0.0-local"
        }
    }
    repositories {
        maven {
            name = "localQualification"
            url = rootProject.layout.buildDirectory.dir("qualification-repository").get().asFile.toURI()
        }
    }
}

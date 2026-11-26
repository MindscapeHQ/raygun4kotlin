plugins {
    kotlin("jvm") version "2.4.21"
    `java-library`
    `maven-publish`
}

group = "com.raygun"
version = "0.1.0-prototype"

kotlin {
    jvmToolchain(17)
    explicitApi()
}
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

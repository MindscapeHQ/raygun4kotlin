plugins {
    kotlin("jvm")
    application
}

kotlin { jvmToolchain(17) }
kotlin.sourceSets.named("main") { kotlin.srcDir("../common/src/main/kotlin") }

val ktorVersion = "3.6.2"
dependencies {
    implementation(project(":integrations:ktor"))
    implementation("io.ktor:ktor-server-cio:$ktorVersion")
    implementation("io.ktor:ktor-server-status-pages:$ktorVersion")
    // Matches Ktor's POM; coroutine APIs belong to the adapter/application, not the core.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    runtimeOnly("org.slf4j:slf4j-nop:2.0.20")
    testImplementation(platform("org.junit:junit-bom:5.12.2"))
    testImplementation(kotlin("test-junit5"))
    testImplementation("com.google.code.gson:gson:2.14.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

application { mainClass.set("com.raygun.samples.ktor.MainKt") }
tasks.test {
    useJUnitPlatform()
    systemProperty("sample.runtimeClasspath", sourceSets.main.get().runtimeClasspath.asPath)
}

plugins {
    kotlin("jvm")
    application
}

kotlin { jvmToolchain(17) }
dependencies {
    implementation(project(":"))
    testImplementation(platform("org.junit:junit-bom:5.12.2"))
    testImplementation(kotlin("test-junit5"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
kotlin.sourceSets.named("main") { kotlin.srcDir("../common/src/main/kotlin") }
application { mainClass.set("com.raygun.samples.server.MainKt") }
tasks.test {
    useJUnitPlatform()
    systemProperty("sample.runtimeClasspath", sourceSets.main.get().runtimeClasspath.asPath)
}

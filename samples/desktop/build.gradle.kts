plugins {
    kotlin("jvm")
    application
}

kotlin { jvmToolchain(17) }
dependencies { implementation(project(":")) }
kotlin.sourceSets.named("main") { kotlin.srcDir("../common/src/main/kotlin") }
application { mainClass.set("com.raygun.samples.desktop.MainKt") }

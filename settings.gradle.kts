pluginManagement { repositories { gradlePluginPortal(); mavenCentral() } }
dependencyResolutionManagement { repositories { mavenCentral() } }
rootProject.name = "raygun4Kotlin"
include("samples:cli", "samples:server", "samples:desktop")
include("samples:ktor-server")
include("integrations:ktor")

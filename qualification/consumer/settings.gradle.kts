pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
    plugins {
        id("org.jetbrains.kotlin.jvm") version providers.gradleProperty("consumerKotlin").orElse("2.4.21").get()
    }
}

rootProject.name = "isolated-published-sdk-consumer"

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        exclusiveContent {
            forRepository {
                maven {
                    name = "qualifiedLocalArtifact"
                    url = uri(providers.gradleProperty("qualificationRepository").get())
                    metadataSources {
                        when (providers.gradleProperty("metadataMode").get()) {
                            "module" -> gradleMetadata()
                            "pom" -> {
                                mavenPom()
                                ignoreGradleMetadataRedirection()
                            }
                            else -> error("metadataMode must be module or pom")
                        }
                    }
                }
            }
            filter { includeGroup("local.raygun.qualification") }
        }
        mavenCentral()
    }
}

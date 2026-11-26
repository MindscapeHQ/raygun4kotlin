pluginManagement {
    repositories { gradlePluginPortal(); mavenCentral() }
}

rootProject.name = "isolated-backend-qualification"

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        exclusiveContent {
            forRepository {
                maven {
                    name = "qualificationArtifactOnly"
                    url = uri(rootDir.resolve("../../build/qualification-repository"))
                    metadataSources { gradleMetadata(); mavenPom() }
                }
            }
            filter { includeGroup("local.raygun.qualification") }
        }
        mavenCentral()
    }
}

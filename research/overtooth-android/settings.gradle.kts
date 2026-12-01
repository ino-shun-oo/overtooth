pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com.android.*")
                includeGroupByRegex("com.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // The SDK as published by `./gradlew :sdk:publish`. Only :sample-minimal uses it: it builds against
        // the artifact an outside developer would get, not against the sources next door.
        maven {
            url = uri("dist/maven")
            content { includeGroup("dev.overtooth") }
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "overtooth-android"
include(":sdk-core", ":sdk", ":showcase", ":sample-minimal")

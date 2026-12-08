pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "eyes"

// Pure Kotlin detection logic. It is a separate build so that it can be compiled
// and tested on its own (`./gradlew -p core test`) without the Android SDK.
includeBuild("core")

include(":app")

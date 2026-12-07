pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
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
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "trackday-buddy"

// Pure-JVM modules. These build and test anywhere a JDK exists — no Android SDK needed.
// That is deliberate: phases 1-5 are desktop work (handbook/11-engineering.html §7).
include(":core")
include(":format")
include(":replay")

// :app needs an Android SDK. Include it only when one is actually present, so that
// `./gradlew check` works on a bare machine and in the CI job that has no SDK.
val androidSdkDir: String? =
    System.getenv("ANDROID_HOME")
        ?: System.getenv("ANDROID_SDK_ROOT")
        ?: file("local.properties")
            .takeIf { it.exists() }
            ?.readLines()
            ?.firstOrNull { it.startsWith("sdk.dir=") }
            ?.substringAfter("=")
            ?.trim()

if (androidSdkDir != null && file(androidSdkDir).isDirectory) {
    include(":app")
} else {
    logger.lifecycle(
        "No Android SDK found - skipping :app. " +
            "Set ANDROID_HOME or sdk.dir in local.properties to build it. " +
            "See handbook/dev-setup.html.",
    )
}

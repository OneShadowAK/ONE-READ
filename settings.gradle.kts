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
        maven {
            url = uri(File(rootDir, "third_party/maven"))
        }
    }
}

rootProject.name = "OneRead"

include(":core-database")
include(":document-engine")
include(":model-catalog")
include(":speech-engine")
include(":update-manager")
include(":shared")
include(":androidApp")
include(":desktopApp")

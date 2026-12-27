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
        google()
        mavenCentral()
    }
}

rootProject.name = "YuaNav"

include(":core-protocol")
include(":link-resolver")
include(":navigation-core")
include(":route-filter")
include(":test-fixtures")
include(":backend-adapter")
include(":transport-ble")
include(":transport-lan")
include(":map-renderer")
include(":navigation-web")
include(":ui-core")
include(":updater")
include(":headunit")
include(":mobile")

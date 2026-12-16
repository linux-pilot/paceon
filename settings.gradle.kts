pluginManagement {
    includeBuild("build-logic")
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

rootProject.name = "paceon"

include(":app")
include(":core:designsystem")
include(":core:model")
include(":core:database")
include(":core:common")
include(":core:data")
include(":core:location")
include(":core:maps")
include(":core:network")
include(":core:update")
include(":feature:activities")
include(":feature:auth")
include(":feature:analytics")
include(":feature:profile")
include(":feature:recording")
include(":feature:settings")
include(":feature:social")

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

rootProject.name = "Openfriday"
include(":app")
include(":core:parsing")
include(":core:finance")
include(":core:health")
include(":core:wearproto")
include(":core:home")
include(":core:assistant")
include(":wear")


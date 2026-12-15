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
        // sherpa-onnx (on-device neural text to speech) is published only as a GitHub release AAR.
        ivy {
            name = "sherpa-onnx releases"
            url = uri("https://github.com/k2-fsa/sherpa-onnx/releases/download")
            patternLayout { artifact("v[revision]/[module]-[revision].[ext]") }
            metadataSources { artifact() }
            content { includeModule("com.k2fsa", "sherpa-onnx") }
        }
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


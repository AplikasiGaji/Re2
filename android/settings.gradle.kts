pluginManagement {
    repositories {
        google()
        // Google's copy of Maven Central first: Central answers shared CI runners with 429 Too Many Requests
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral(); gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral(); maven("https://jitpack.io")
    }
}
rootProject.name = "ResidentEvil2Recomp"
include(":app")

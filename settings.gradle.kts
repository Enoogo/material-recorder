pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
// The foojay toolchain resolver is intentionally not applied: it is only a convenience for
// downloading a JDK on demand, and this fork builds with any installed JDK 17+.
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "MaterialRecorder"
include(":app")
 